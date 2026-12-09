import crypto from 'node:crypto';
import dotenv from 'dotenv';
import {
  ALL_EXCHANGES,
  ALL_TIMEFRAMES,
  ExchangeId,
  PerformanceCostConfig,
  RiskConfig,
  Timeframe,
} from './types.js';

export interface ContextFilterConfig {
  /** block = skip counter-regime alt signals, penalty = deduct points, off = disabled */
  regimeFilter: 'block' | 'penalty' | 'off';
  regimePenalty: number;
  regimeExchange: ExchangeId;
  /** Skip a signal if live price already ran this many R toward TP1 (0 disables). */
  maxFavorableDriftR: number;
  /** Skip a signal if live price already moved this many R toward the stop (0 disables). */
  maxAdverseDriftR: number;
  /** Funding rate / open-interest filter using OKX perpetual swaps. */
  derivativesFilter: boolean;
  /** Use nearest swing support/resistance for the stop when it is within sane ATR bounds. */
  structureStops: boolean;
}

export interface BackendConfig {
  nodeEnv: 'development' | 'production' | 'test';
  port: number;
  requireHttps: boolean;
  jwtSecret: string;
  accessTokenTtlSec: number;
  refreshTokenTtlSec: number;
  /**
   * Optional server-only administrative automation token (NEVER distributed inside the Android APK).
   */
  adminApiToken: string;
  adminSeedEmail: string;
  adminSeedPassword: string;
  allowFirstAdminBootstrap: boolean;
  allowedOrigins: string[];
  sqlitePath: string;
  databaseUrl: string;
  telegramBotToken: string;
  telegramChatId: string;
  autoStartScanner: boolean;
  scanIntervalMs: number;
  enabledExchanges: ExchangeId[];
  enabledTimeframes: Timeframe[];
  minQuoteVolumeUsdt: number;
  minSignalScore: number;
  maxPairsPerExchange: number;
  concurrencyLimit: number;
  riskConfig: RiskConfig;
  costConfig: PerformanceCostConfig;
  /** V5 context filters */
  contextConfig: ContextFilterConfig;
  /** Signal engine: 'v6' trend breakout + trailing stop (default from loadConfig), 'v5' score-based. Unset = v5. */
  strategy?: 'v5' | 'v6';
  rateLimitWindowMs: number;
  rateLimitMax: number;
  authRateLimitMax: number;
}

function parseExchanges(raw: string | undefined): ExchangeId[] {
  if (!raw?.trim()) return [...ALL_EXCHANGES];
  const valid = new Set<string>(ALL_EXCHANGES);
  const parsed = raw
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter((s): s is ExchangeId => valid.has(s));
  return parsed.length > 0 ? parsed : [...ALL_EXCHANGES];
}

function parseTimeframes(raw: string | undefined): Timeframe[] {
  if (!raw?.trim()) return [...ALL_TIMEFRAMES];
  const valid = new Set<string>(ALL_TIMEFRAMES);
  const parsed = raw
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter((s): s is Timeframe => valid.has(s));
  return parsed.length > 0 ? parsed : [...ALL_TIMEFRAMES];
}

function parsePositiveNumber(
  raw: string | undefined,
  fallback: number,
  min: number,
  max: number
): number {
  const n = Number(raw);
  if (!Number.isFinite(n)) return fallback;
  return Math.min(Math.max(n, min), max);
}

/**
 * Loads .env via dotenv and validates mandatory V4 security invariants:
 * - Per-user JWT authentication is ALWAYS enforced; authentication is NEVER bypassed silently.
 * - In production, JWT_SECRET is mandatory and must be >= 32 characters (fails startup if missing/short).
 * - In development/test, an ephemeral in-memory 32-byte key is used if JWT_SECRET is unset.
 * - Optional server-only ADMIN_API_TOKEN (never shipped in APK) must be >= 24 chars if provided in production.
 * - Production enforces HTTPS by default (REQUIRE_HTTPS=true).
 */
function parseNonNegative(raw: string | undefined, fallback: number): number {
  if (raw === undefined || raw.trim() === '') return fallback;
  const v = Number(raw);
  return Number.isFinite(v) && v >= 0 && v <= 10 ? v : fallback;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env, loadDotEnv = true): BackendConfig {
  if (loadDotEnv) {
    dotenv.config();
  }

  const rawEnv = (env.NODE_ENV || 'development').trim().toLowerCase();
  const nodeEnv: BackendConfig['nodeEnv'] =
    rawEnv === 'production' ? 'production' : rawEnv === 'test' ? 'test' : 'development';

  const rawJwtSecret = (env.JWT_SECRET || '').trim();
  if (nodeEnv === 'production' && rawJwtSecret.length < 32) {
    throw new Error(
      'FATAL: JWT_SECRET environment variable (>= 32 characters) is required in production (generate with: openssl rand -hex 32).'
    );
  }
  const jwtSecret = rawJwtSecret || crypto.randomBytes(32).toString('hex');

  const adminApiToken = (env.ADMIN_API_TOKEN || '').trim();
  if (nodeEnv === 'production' && adminApiToken && adminApiToken.length < 24) {
    throw new Error(
      'FATAL: ADMIN_API_TOKEN must be at least 24 characters when set in production.'
    );
  }

  const requireHttps =
    env.REQUIRE_HTTPS !== undefined
      ? env.REQUIRE_HTTPS.trim().toLowerCase() === 'true'
      : nodeEnv === 'production';

  const allowedOrigins = (env.ALLOWED_ORIGINS || '')
    .split(',')
    .map((s) => s.trim())
    .filter((s) => s.length > 0 && s !== '*');

  return {
    nodeEnv,
    port: parsePositiveNumber(env.PORT, 8080, 1, 65535),
    requireHttps,
    jwtSecret,
    accessTokenTtlSec: Math.round(parsePositiveNumber(env.ACCESS_TOKEN_TTL_SEC, 900, 60, 86_400)),
    refreshTokenTtlSec: Math.round(
      parsePositiveNumber(env.REFRESH_TOKEN_TTL_SEC, 2_592_000, 300, 7_776_000)
    ),
    adminApiToken,
    adminSeedEmail: (env.ADMIN_EMAIL || '').trim().toLowerCase(),
    adminSeedPassword: (env.ADMIN_PASSWORD || '').trim(),
    allowFirstAdminBootstrap:
      (env.ALLOW_FIRST_ADMIN_BOOTSTRAP || 'true').trim().toLowerCase() === 'true',
    allowedOrigins,
    sqlitePath: (env.SQLITE_PATH || './data/tradepulse.sqlite').trim(),
    databaseUrl: (env.DATABASE_URL || '').trim(),
    telegramBotToken: (env.TELEGRAM_BOT_TOKEN || '').trim(),
    telegramChatId: (env.TELEGRAM_CHAT_ID || '').trim(),
    autoStartScanner: (env.AUTO_START_SCANNER || 'true').trim().toLowerCase() === 'true',
    scanIntervalMs: parsePositiveNumber(env.SCAN_INTERVAL_MS, 180_000, 10_000, 3_600_000),
    enabledExchanges: parseExchanges(env.ENABLED_EXCHANGES),
    strategy: (env.STRATEGY || 'v6').trim().toLowerCase() === 'v5' ? 'v5' : 'v6',
    // V6 was validated on 4h only (1h loses to costs), so it uses V6_TIMEFRAMES (default 4h).
    enabledTimeframes:
      (env.STRATEGY || 'v6').trim().toLowerCase() === 'v5'
        ? parseTimeframes(env.ENABLED_TIMEFRAMES)
        : parseTimeframes(env.V6_TIMEFRAMES || '4h'),
    minQuoteVolumeUsdt: parsePositiveNumber(
      env.MIN_QUOTE_VOLUME_USDT,
      5_000_000,
      100_000,
      10_000_000_000
    ),
    minSignalScore: Math.round(parsePositiveNumber(env.MIN_SIGNAL_SCORE, 80, 70, 98)),
    maxPairsPerExchange: Math.round(parsePositiveNumber(env.MAX_PAIRS_PER_EXCHANGE, 15, 1, 100)),
    concurrencyLimit: Math.round(parsePositiveNumber(env.CONCURRENCY_LIMIT, 3, 1, 10)),
    riskConfig: {
      stopLossAtrMultiplier: parsePositiveNumber(env.STOP_LOSS_ATR_MULTIPLIER, 1.5, 0.5, 5.0),
      tp1RMultiple: parsePositiveNumber(env.TP1_R_MULTIPLE, 1.0, 0.5, 5.0),
      tp2RMultiple: parsePositiveNumber(env.TP2_R_MULTIPLE, 2.0, 1.0, 10.0),
      tp3RMultiple: parsePositiveNumber(env.TP3_R_MULTIPLE, 3.0, 1.5, 15.0),
    },
    costConfig: {
      feePercentPerSide: parsePositiveNumber(env.PERF_FEE_PERCENT_PER_SIDE, 0.1, 0, 2.0),
      spreadPercent: parsePositiveNumber(env.PERF_SPREAD_PERCENT, 0.04, 0, 2.0),
      slippagePercent: parsePositiveNumber(env.PERF_SLIPPAGE_PERCENT, 0.05, 0, 2.0),
    },
    contextConfig: {
      regimeFilter: (['block', 'penalty', 'off'] as const).includes(
        (env.REGIME_FILTER || 'block').trim().toLowerCase() as 'block'
      )
        ? ((env.REGIME_FILTER || 'block').trim().toLowerCase() as 'block' | 'penalty' | 'off')
        : 'block',
      regimePenalty: parsePositiveNumber(env.REGIME_PENALTY, 10, 0, 50),
      regimeExchange: parseExchanges(env.REGIME_EXCHANGE || 'okx')[0] ?? 'okx',
      maxFavorableDriftR: parseNonNegative(env.MAX_FAVORABLE_DRIFT_R, 0.35),
      maxAdverseDriftR: parseNonNegative(env.MAX_ADVERSE_DRIFT_R, 0.5),
      derivativesFilter: (env.DERIVATIVES_FILTER || 'true').trim().toLowerCase() === 'true',
      structureStops: (env.STRUCTURE_STOPS || 'true').trim().toLowerCase() === 'true',
    },
    rateLimitWindowMs: parsePositiveNumber(env.RATE_LIMIT_WINDOW_MS, 60_000, 1_000, 3_600_000),
    rateLimitMax: Math.round(parsePositiveNumber(env.RATE_LIMIT_MAX, 120, 10, 10_000)),
    authRateLimitMax: Math.round(parsePositiveNumber(env.AUTH_RATE_LIMIT_MAX, 30, 5, 1_000)),
  };
}
