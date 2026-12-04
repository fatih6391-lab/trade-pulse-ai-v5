import crypto from 'node:crypto';
import express, { Express, NextFunction, Request, Response } from 'express';
import rateLimit from 'express-rate-limit';
import helmet from 'helmet';
import { z } from 'zod';
import {
  generateRefreshToken,
  hashPassword,
  hashRefreshToken,
  signAccessToken,
  timingSafeEquals,
  verifyAccessToken,
  verifyPassword,
} from './auth.js';
import { BackendConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { calculatePerformanceAnalytics } from './performance.js';
import { MarketScannerService } from './scanner.js';
import { TelegramNotifier } from './telegram.js';
import {
  ALL_EXCHANGES,
  ALL_TIMEFRAMES,
  AuthenticatedPrincipal,
  ExchangeId,
  SignalDirection,
  Timeframe,
  UserAccount,
} from './types.js';

interface AuthedRequest extends Request {
  principal?: AuthenticatedPrincipal;
}

const registerBodySchema = z.object({
  email: z.string().trim().email().max(160),
  password: z.string().min(8).max(128),
  displayName: z.string().trim().min(1).max(80).optional(),
});

const loginBodySchema = z.object({
  email: z.string().trim().email().max(160),
  password: z.string().min(1).max(128),
});

const refreshBodySchema = z.object({
  refreshToken: z.string().trim().min(16).max(256),
});

const notifyBodySchema = z.object({
  signalId: z.string().trim().min(1).max(128),
  eventType: z.enum(['NEW_SIGNAL', 'TP1_HIT', 'TP2_HIT', 'TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED']),
  message: z.string().trim().min(1).max(4000),
});

const signalsQuerySchema = z.object({
  exchange: z.enum(ALL_EXCHANGES).optional(),
  direction: z.enum(['LONG', 'SHORT']).optional(),
  timeframe: z.enum(ALL_TIMEFRAMES).optional(),
  minScore: z.coerce.number().int().min(0).max(100).optional(),
  limit: z.coerce.number().int().min(1).max(500).optional(),
});

const performanceQuerySchema = z.object({
  feePercentPerSide: z.coerce.number().min(0).max(2).optional(),
  spreadPercent: z.coerce.number().min(0).max(2).optional(),
  slippagePercent: z.coerce.number().min(0).max(2).optional(),
});

export function ensureConfiguredAdminAccount(
  config: BackendConfig,
  store: TradePulseStore
): boolean {
  if (!config.adminSeedEmail || !config.adminSeedPassword) {
    return false;
  }
  const existing = store.findUserByEmail(config.adminSeedEmail);
  if (existing) {
    return false;
  }
  store.createUser({
    id: crypto.randomUUID(),
    email: config.adminSeedEmail,
    displayName: 'Terminal Administrator',
    passwordHash: hashPassword(config.adminSeedPassword),
    role: 'ADMIN',
  });
  return true;
}

export function createApp(deps: {
  config: BackendConfig;
  store: TradePulseStore;
  scanner: MarketScannerService;
  telegram: TelegramNotifier;
}): Express {
  const { config, store, scanner, telegram } = deps;
  ensureConfiguredAdminAccount(config, store);

  const app = express();

  app.set('trust proxy', 1);
  app.disable('x-powered-by');
  app.use(helmet());
  app.use(express.json({ limit: '64kb' }));

  // Strict CORS — never wildcard on authenticated endpoints
  app.use((req: Request, res: Response, next: NextFunction) => {
    const origin = req.header('Origin');
    if (origin && config.allowedOrigins.includes(origin)) {
      res.setHeader('Access-Control-Allow-Origin', origin);
      res.setHeader('Vary', 'Origin');
      res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type');
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
    }
    if (req.method === 'OPTIONS') {
      res.status(204).end();
      return;
    }
    next();
  });

  // Production HTTPS enforcement
  app.use((req: Request, res: Response, next: NextFunction) => {
    if (!config.requireHttps) {
      next();
      return;
    }
    const proto = (req.header('x-forwarded-proto') || '').split(',')[0].trim().toLowerCase();
    if (req.secure || proto === 'https') {
      next();
      return;
    }
    res.status(426).json({
      error: 'HTTPS is required in production. Connect via TLS or configure your HTTPS reverse proxy.',
    });
  });

  // Global rate limiter
  app.use(
    rateLimit({
      windowMs: config.rateLimitWindowMs,
      limit: config.rateLimitMax,
      standardHeaders: 'draft-7',
      legacyHeaders: false,
      message: { error: 'Too many requests. Please slow down.' },
    })
  );

  // Strict auth brute-force limiter
  const authLimiter = rateLimit({
    windowMs: config.rateLimitWindowMs,
    limit: config.authRateLimitMax,
    standardHeaders: 'draft-7',
    legacyHeaders: false,
    message: { error: 'Too many authentication attempts. Please try again shortly.' },
  });

  // Stricter rate limiter for administrative / outbound mutation endpoints
  const adminMutationLimiter = rateLimit({
    windowMs: config.rateLimitWindowMs,
    limit: Math.max(10, Math.floor(config.rateLimitMax / 4)),
    standardHeaders: 'draft-7',
    legacyHeaders: false,
    message: { error: 'Administrative endpoint rate limit exceeded.' },
  });

  const issueUserSession = (user: UserAccount, userAgent: string | undefined) => {
    const nowMs = Date.now();
    const accessToken = signAccessToken(
      { userId: user.id, email: user.email, role: user.role },
      config.jwtSecret,
      config.accessTokenTtlSec
    );
    const { rawToken: refreshToken, tokenHash } = generateRefreshToken();
    store.createSession({
      id: crypto.randomUUID(),
      userId: user.id,
      refreshTokenHash: tokenHash,
      expiresAtMs: nowMs + config.refreshTokenTtlSec * 1000,
      createdAtMs: nowMs,
      userAgent: userAgent ? userAgent.slice(0, 180) : null,
    });
    return {
      user,
      accessToken,
      refreshToken,
      expiresInSec: config.accessTokenTtlSec,
    };
  };

  /**
   * Resolves caller identity strictly from Authorization: Bearer <token>.
   * Accepts:
   *  1. Per-user signed HS256 JWT (for Android / public distribution users with role USER or ADMIN).
   *  2. Optional server-only ADMIN_API_TOKEN (for headless server ops scripts; NEVER shipped in APK).
   * Authentication is NEVER bypassed silently.
   */
  const resolvePrincipal = (req: Request): AuthenticatedPrincipal | null => {
    const authHeader = req.header('Authorization') || '';
    const prefix = 'Bearer ';
    if (!authHeader.startsWith(prefix)) return null;
    const token = authHeader.slice(prefix.length).trim();
    if (!token) return null;

    if (config.adminApiToken && timingSafeEquals(token, config.adminApiToken)) {
      return {
        userId: 'server-admin-token',
        email: 'admin@server.local',
        role: 'ADMIN',
        authMethod: 'ADMIN_API_TOKEN',
      };
    }

    const claims = verifyAccessToken(token, config.jwtSecret);
    if (!claims) return null;
    return {
      userId: claims.sub,
      email: claims.email,
      role: claims.role,
      authMethod: 'USER_JWT',
    };
  };

  const requireUserAuth = (req: AuthedRequest, res: Response, next: NextFunction): void => {
    const principal = resolvePrincipal(req);
    if (!principal) {
      res.status(401).json({ error: 'Unauthorized: sign in to obtain a valid user access token.' });
      return;
    }
    req.principal = principal;
    next();
  };

  const requireAdmin = (req: AuthedRequest, res: Response, next: NextFunction): void => {
    const principal = resolvePrincipal(req);
    if (!principal) {
      res.status(401).json({ error: 'Unauthorized: valid admin credentials required.' });
      return;
    }
    if (principal.role !== 'ADMIN') {
      res.status(403).json({ error: 'Forbidden: administrator privileges are required for this operation.' });
      return;
    }
    req.principal = principal;
    next();
  };

  // ==================== USER AUTHENTICATION ENDPOINTS ====================

  app.post('/api/auth/register', authLimiter, (req: Request, res: Response) => {
    const parsed = registerBodySchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid registration payload', details: parsed.error.issues });
      return;
    }
    const normalizedEmail = parsed.data.email.toLowerCase();
    if (store.findUserByEmail(normalizedEmail)) {
      res.status(409).json({ error: 'An account with this email already exists.' });
      return;
    }
    // Public registration ALWAYS creates role 'USER' — never trusts client-supplied roles.
    const user = store.createUser({
      id: crypto.randomUUID(),
      email: normalizedEmail,
      displayName: parsed.data.displayName || normalizedEmail.split('@')[0],
      passwordHash: hashPassword(parsed.data.password),
      role: 'USER',
    });
    const session = issueUserSession(user, req.header('User-Agent'));
    res.status(201).json(session);
  });

  /**
   * One-time admin bootstrap route. Permanently locks itself once any ADMIN account exists.
   */
  app.post('/api/auth/bootstrap-admin', authLimiter, (req: Request, res: Response) => {
    if (!config.allowFirstAdminBootstrap || store.countAdmins() > 0) {
      res.status(409).json({
        error: 'Admin account is already initialized. First-run bootstrap is locked.',
      });
      return;
    }
    const parsed = registerBodySchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid admin setup payload', details: parsed.error.issues });
      return;
    }
    const normalizedEmail = parsed.data.email.toLowerCase();
    if (store.findUserByEmail(normalizedEmail)) {
      res.status(409).json({ error: 'An account with this email already exists.' });
      return;
    }
    const admin = store.createUser({
      id: crypto.randomUUID(),
      email: normalizedEmail,
      displayName: parsed.data.displayName || 'Administrator',
      passwordHash: hashPassword(parsed.data.password),
      role: 'ADMIN',
    });
    const session = issueUserSession(admin, req.header('User-Agent'));
    res.status(201).json(session);
  });

  app.post('/api/auth/login', authLimiter, (req: Request, res: Response) => {
    const parsed = loginBodySchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid login payload', details: parsed.error.issues });
      return;
    }
    const stored = store.findUserByEmail(parsed.data.email);
    if (!stored || !verifyPassword(parsed.data.password, stored.passwordHash)) {
      res.status(401).json({ error: 'Invalid email or password.' });
      return;
    }
    const nowMs = Date.now();
    store.updateUserLastLogin(stored.id, nowMs);
    const user: UserAccount = {
      id: stored.id,
      email: stored.email,
      displayName: stored.displayName,
      role: stored.role,
      createdAtMs: stored.createdAtMs,
      lastLoginAtMs: nowMs,
    };
    const session = issueUserSession(user, req.header('User-Agent'));
    res.json(session);
  });

  app.post('/api/auth/refresh', authLimiter, (req: Request, res: Response) => {
    const parsed = refreshBodySchema.safeParse(req.body);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid refresh payload' });
      return;
    }
    const hash = hashRefreshToken(parsed.data.refreshToken);
    const activeSession = store.findActiveSessionByHash(hash);
    if (!activeSession) {
      res.status(401).json({ error: 'Refresh token is invalid, expired, or revoked.' });
      return;
    }
    const user = store.findUserById(activeSession.userId);
    if (!user) {
      store.revokeSessionByHash(hash);
      res.status(401).json({ error: 'Account no longer exists.' });
      return;
    }
    // Rotate refresh token on every refresh
    store.revokeSessionByHash(hash);
    const rotated = issueUserSession(user, req.header('User-Agent'));
    res.json(rotated);
  });

  app.post('/api/auth/logout', authLimiter, (req: Request, res: Response) => {
    const parsed = refreshBodySchema.safeParse(req.body);
    if (parsed.success) {
      store.revokeSessionByHash(hashRefreshToken(parsed.data.refreshToken));
    }
    res.json({ ok: true });
  });

  app.get('/api/auth/me', requireUserAuth, (req: AuthedRequest, res: Response) => {
    const principal = req.principal!;
    const user =
      principal.authMethod === 'USER_JWT' ? store.findUserById(principal.userId) : null;
    res.json({
      principal: {
        userId: principal.userId,
        email: principal.email,
        role: principal.role,
        authMethod: principal.authMethod,
      },
      user,
    });
  });

  // ==================== AUTHENTICATED USER READ ENDPOINTS ====================

  app.get('/api/health', requireUserAuth, (req: AuthedRequest, res: Response) => {
    const status = scanner.getStatus();
    const exchangeHealth = store.getExchangeHealth();
    res.json({
      ok: true,
      service: 'trade-pulse-ai-backend',
      version: '4.0.0',
      authMode: 'USER_JWT_RBAC',
      userRole: req.principal?.role ?? 'USER',
      hasAdminConfigured: store.countAdmins() > 0 || Boolean(config.adminApiToken),
      scannerRunning: status.running,
      scannerInFlight: status.inFlight,
      scanIntervalMs: status.intervalMs,
      telegramConfigured: telegram.isConfigured,
      signalCount: status.signalCount,
      lastScanAtMs: status.lastScanAtMs,
      latestScanRun: status.latestRun,
      exchangeHealth,
      timestampMs: Date.now(),
    });
  });

  app.get('/api/signals', requireUserAuth, (req: Request, res: Response) => {
    const parsed = signalsQuerySchema.safeParse(req.query);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid query parameters', details: parsed.error.issues });
      return;
    }
    const signals = store.querySignals({
      exchange: parsed.data.exchange as ExchangeId | undefined,
      direction: parsed.data.direction as SignalDirection | undefined,
      timeframe: parsed.data.timeframe as Timeframe | undefined,
      minScore: parsed.data.minScore,
      limit: parsed.data.limit,
    });
    res.json({
      signals,
      count: signals.length,
      lastScanAtMs: scanner.getStatus().lastScanAtMs,
      timestampMs: Date.now(),
    });
  });

  app.get('/api/signals/:id/updates', requireUserAuth, (req: Request, res: Response) => {
    const id = String(req.params.id || '').trim();
    if (!id || id.length > 128) {
      res.status(400).json({ error: 'Invalid signal ID' });
      return;
    }
    const signal = store.getSignalById(id);
    if (!signal) {
      res.status(404).json({ error: 'Signal not found' });
      return;
    }
    res.json({
      signalId: id,
      status: signal.status,
      updates: store.getSignalStatusUpdates(id),
    });
  });

  app.get('/api/exchanges/health', requireUserAuth, (_req: Request, res: Response) => {
    res.json({
      exchanges: store.getExchangeHealth(),
      timestampMs: Date.now(),
    });
  });

  app.get('/api/scanner/status', requireUserAuth, (_req: Request, res: Response) => {
    const status = scanner.getStatus();
    res.json({
      ...status,
      enabledExchanges: config.enabledExchanges,
      enabledTimeframes: config.enabledTimeframes,
      minSignalScore: config.minSignalScore,
      minQuoteVolumeUsdt: config.minQuoteVolumeUsdt,
      recentRuns: store.getRecentScanRuns(10),
      timestampMs: Date.now(),
    });
  });

  app.get('/api/performance', requireUserAuth, (req: Request, res: Response) => {
    const parsed = performanceQuerySchema.safeParse(req.query);
    if (!parsed.success) {
      res.status(400).json({ error: 'Invalid cost parameters', details: parsed.error.issues });
      return;
    }
    const costConfig = {
      feePercentPerSide: parsed.data.feePercentPerSide ?? config.costConfig.feePercentPerSide,
      spreadPercent: parsed.data.spreadPercent ?? config.costConfig.spreadPercent,
      slippagePercent: parsed.data.slippagePercent ?? config.costConfig.slippagePercent,
    };
    const signals = store.querySignals({ limit: 500 });
    const report = calculatePerformanceAnalytics(signals, costConfig);
    res.json({
      ...report,
      timestampMs: Date.now(),
    });
  });

  // ==================== PROTECTED ADMINISTRATIVE ENDPOINTS ====================

  app.get('/api/admin/users', requireAdmin, (_req: Request, res: Response) => {
    res.json({
      users: store.listUsers(100),
      timestampMs: Date.now(),
    });
  });

  app.post('/api/scanner/start', requireAdmin, adminMutationLimiter, (_req: Request, res: Response) => {
    scanner.start(true);
    res.json({
      ok: true,
      running: true,
      intervalMs: config.scanIntervalMs,
    });
  });

  app.post('/api/scanner/stop', requireAdmin, adminMutationLimiter, (_req: Request, res: Response) => {
    scanner.stop();
    res.json({
      ok: true,
      running: false,
    });
  });

  app.post(
    '/api/scanner/run-once',
    requireAdmin,
    adminMutationLimiter,
    async (_req: Request, res: Response) => {
      try {
        const run = await scanner.runScanPass();
        res.json({ ok: true, run });
      } catch (err) {
        res.status(500).json({
          error: err instanceof Error ? err.message : 'Scan execution failed',
        });
      }
    }
  );

  app.post(
    '/api/telegram/notify',
    requireAdmin,
    adminMutationLimiter,
    async (req: Request, res: Response) => {
      const parsed = notifyBodySchema.safeParse(req.body);
      if (!parsed.success) {
        res.status(400).json({
          error: 'Invalid notification payload',
          details: parsed.error.issues,
        });
        return;
      }
      const result = await telegram.dispatch(parsed.data);
      if (!result.ok) {
        res
          .status(result.skipped ? 503 : 502)
          .json({ error: result.error || 'Telegram delivery failed' });
        return;
      }
      res.json({ ok: true, deduplicated: result.deduplicated });
    }
  );

  app.post(
    '/api/telegram/test',
    requireAdmin,
    adminMutationLimiter,
    async (_req: Request, res: Response) => {
      const result = await telegram.sendTest();
      if (!result.ok) {
        res.status(502).json({ error: result.error || 'Telegram test failed' });
        return;
      }
      res.json({ ok: true });
    }
  );

  // JSON parse & fallback error handler (never leaks stack traces or env vars)
  app.use((err: unknown, _req: Request, res: Response, _next: NextFunction) => {
    if (
      err &&
      typeof err === 'object' &&
      'type' in err &&
      (err as { type?: string }).type === 'entity.parse.failed'
    ) {
      res.status(400).json({ error: 'Malformed JSON body.' });
      return;
    }
    res.status(500).json({ error: 'Internal server error.' });
  });

  return app;
}
