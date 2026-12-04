import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { describe, it } from 'node:test';
import { createApp } from '../src/app.js';
import { BackendConfig, loadConfig } from '../src/config.js';
import { TradePulseStore } from '../src/db.js';
import { MarketDataProvider, SpotTickerFetchResult } from '../src/exchangeClient.js';
import { calculatePerformanceAnalytics, computeRoundTripCostInR } from '../src/performance.js';
import { MarketScannerService } from '../src/scanner.js';
import {
  computeRealizedRForTransition,
  evaluateCompletedCandles,
  evaluateSubsequentOutcome,
  evaluateSubsequentOutcomes,
  extractCompletedCandles,
  isDataFresh,
} from '../src/scoring.js';
import { TelegramNotifier, TelegramTransport } from '../src/telegram.js';
import {
  ALL_EXCHANGES,
  ALL_TIMEFRAMES,
  Candle,
  ExchangeId,
  MarketTicker,
  SignalStatus,
  Timeframe,
  TIMEFRAME_DURATION_MS,
  TradingSignal,
} from '../src/types.js';

function buildBullishBreakoutDataset(
  timeframe: Timeframe,
  endTimeMs: number,
  count = 260
): Candle[] {
  const dur = TIMEFRAME_DURATION_MS[timeframe];
  const firstOpen = endTimeMs - count * dur;
  const list: Candle[] = [];
  let price = 40_000;
  for (let i = 0; i < count; i++) {
    const openTimeMs = firstOpen + i * dur;
    const isPullback = i >= count - 12 && i <= count - 5;
    const isBreakout = i >= count - 4;
    const step = isPullback ? -35 : isBreakout ? 95 : 32 + Math.sin(i * 0.35) * 45;
    const open = price;
    const close = Math.max(100, price + step);
    const high = i === count - 16 ? Math.max(open, close) + 1450 : Math.max(open, close) + 90;
    const low = i === count - 6 ? Math.min(open, close) - 240 : Math.min(open, close) - 80;
    const volume = i === count - 1 ? 2800 : 1000 + (i % 5) * 60;
    list.push({ openTimeMs, open, high, low, close, volume, closeTimeMs: openTimeMs + dur });
    price = close;
  }
  return list;
}

function buildBearishBreakdownDataset(
  timeframe: Timeframe,
  endTimeMs: number,
  count = 260
): Candle[] {
  const dur = TIMEFRAME_DURATION_MS[timeframe];
  const firstOpen = endTimeMs - count * dur;
  const list: Candle[] = [];
  let price = 60_000;
  for (let i = 0; i < count; i++) {
    const openTimeMs = firstOpen + i * dur;
    const isBounce = i >= count - 12 && i <= count - 5;
    const isBreakdown = i >= count - 4;
    const step = isBounce ? 35 : isBreakdown ? -95 : -32 + Math.sin(i * 0.35) * 45;
    const open = price;
    const close = Math.max(100, price + step);
    const high = i === count - 6 ? Math.max(open, close) + 240 : Math.max(open, close) + 80;
    const low = i === count - 16 ? Math.min(open, close) - 1450 : Math.min(open, close) - 90;
    const volume = i === count - 1 ? 2800 : 1000 + (i % 5) * 60;
    list.push({ openTimeMs, open, high, low, close, volume, closeTimeMs: openTimeMs + dur });
    price = close;
  }
  return list;
}

function buildSidewaysChopDataset(timeframe: Timeframe, endTimeMs: number, count = 260): Candle[] {
  const dur = TIMEFRAME_DURATION_MS[timeframe];
  const firstOpen = endTimeMs - count * dur;
  const list: Candle[] = [];
  for (let i = 0; i < count; i++) {
    const openTimeMs = firstOpen + i * dur;
    const open = 50_000 + Math.sin(i * 0.9) * 120;
    const close = 50_000 + Math.sin((i + 1) * 0.9) * 120;
    list.push({
      openTimeMs,
      open,
      high: Math.max(open, close) + 60,
      low: Math.min(open, close) - 60,
      close,
      volume: 500,
      closeTimeMs: openTimeMs + dur,
    });
  }
  return list;
}

function makeTestConfig(overrides: Partial<BackendConfig> = {}): BackendConfig {
  return {
    nodeEnv: 'test',
    port: 0,
    requireHttps: false,
    jwtSecret: 'test-jwt-signing-secret-with-at-least-32-chars!!',
    accessTokenTtlSec: 900,
    refreshTokenTtlSec: 7 * 24 * 3600,
    adminApiToken: '',
    adminSeedEmail: '',
    adminSeedPassword: '',
    allowFirstAdminBootstrap: true,
    allowedOrigins: [],
    sqlitePath: ':memory:',
    databaseUrl: '',
    telegramBotToken: '123456:TEST_BOT_TOKEN_ONLY',
    telegramChatId: '-100999888',
    autoStartScanner: false,
    scanIntervalMs: 60_000,
    enabledExchanges: ['okx'],
    enabledTimeframes: ['15m'],
    minQuoteVolumeUsdt: 1_000_000,
    minSignalScore: 80,
    maxPairsPerExchange: 10,
    concurrencyLimit: 2,
    riskConfig: {
      stopLossAtrMultiplier: 1.5,
      tp1RMultiple: 1.0,
      tp2RMultiple: 2.0,
      tp3RMultiple: 3.0,
    },
    costConfig: {
      feePercentPerSide: 0.1,
      spreadPercent: 0.04,
      slippagePercent: 0.05,
    },
    rateLimitWindowMs: 60_000,
    rateLimitMax: 200,
    authRateLimitMax: 60,
    ...overrides,
  };
}

function makeSyntheticSignal(overrides: Partial<TradingSignal> = {}): TradingSignal {
  const ts = 1_725_000_000_000;
  return {
    id: 'sig-synth-1',
    exchange: 'okx',
    symbol: 'BTC/USDT',
    rawSymbol: 'BTC-USDT',
    direction: 'LONG',
    timeframe: '15m',
    score: 88,
    scoreBreakdown: {
      trendAlignment: 22,
      momentum: 17,
      volumeConfirmation: 14,
      rsiMacdConfirmation: 13,
      supportResistance: 12,
      multiTimeframe: 10,
      total: 88,
    },
    entryPrice: 100,
    stopLoss: 97, // risk = 3.0 (3%)
    takeProfit1: 103, // +1R
    takeProfit2: 106, // +2R
    takeProfit3: 109, // +3R
    riskRewardRatio: 3.0,
    status: 'ACTIVE',
    realizedRMultiple: null,
    createdAtMs: ts,
    candleCloseTimeMs: ts,
    updatedAtMs: ts,
    indicators: {
      ema9: 99.5,
      ema21: 99,
      ema50: 98,
      ema200: 95,
      rsi14: 60,
      macdLine: 0.5,
      macdSignal: 0.2,
      macdHistogram: 0.3,
      bollingerUpper: 105,
      bollingerMiddle: 100,
      bollingerLower: 95,
      atr14: 2,
      vwap: 99.5,
      volume: 2000,
      volumeSma20: 1000,
      adx14: 28,
      plusDi14: 30,
      minusDi14: 12,
      nearestSupport: 96,
      nearestResistance: 112,
    },
    htfConfirmation: {
      higherTimeframe: '1h',
      agreed: true,
      htfTrend: 'BULLISH',
      htfEma50: 99,
      htfEma200: 95,
      htfRsi14: 60,
      isHighestTimeframe: false,
      confirmationNote: 'Confirmed on 1h',
    },
    quoteVolume24h: 100_000_000,
    ...overrides,
  };
}

class DeterministicTestMarketProvider implements MarketDataProvider {
  public tickers: MarketTicker[] = [];
  public candleMap = new Map<string, Candle[]>();

  async fetchSpotTickers(
    exchange: ExchangeId,
    minQuoteVolumeUsdt: number
  ): Promise<SpotTickerFetchResult> {
    const matched = this.tickers.filter((t) => t.exchange === exchange);
    const liquid = matched.filter((t) => t.quoteVolume24h >= minQuoteVolumeUsdt);
    return {
      tickers: liquid,
      health: {
        exchange,
        state: 'CONNECTED',
        latencyMs: 18,
        discoveredUsdtPairs: matched.length,
        liquidUsdtPairs: liquid.length,
        lastCheckedMs: Date.now(),
        errorMessage: null,
      },
    };
  }

  async fetchCandles(
    exchange: ExchangeId,
    symbol: string,
    timeframe: Timeframe
  ): Promise<Candle[]> {
    return this.candleMap.get(`${exchange}:${symbol}:${timeframe}`) ?? [];
  }
}

async function startTestServer(app: ReturnType<typeof createApp>): Promise<{
  baseUrl: string;
  close: () => Promise<void>;
}> {
  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  assert.ok(addr && typeof addr === 'object');
  return {
    baseUrl: `http://127.0.0.1:${addr.port}`,
    close: () => new Promise<void>((resolve) => server.close(() => resolve())),
  };
}

describe('TRADE PULSE AI Backend V4 Suite', () => {
  it('fails startup when JWT_SECRET is missing or too short in production and requires HTTPS', () => {
    assert.throws(() => loadConfig({ NODE_ENV: 'production' }, false), /JWT_SECRET/);
    assert.throws(
      () => loadConfig({ NODE_ENV: 'production', JWT_SECRET: 'too-short-secret' }, false),
      /32 characters/
    );
    const valid = loadConfig(
      { NODE_ENV: 'production', JWT_SECRET: 's'.repeat(40) },
      false
    );
    assert.equal(valid.requireHttps, true);
    assert.equal(valid.jwtSecret.length, 40);

    // Development/test auto-generates an ephemeral in-memory secret
    const dev = loadConfig({ NODE_ENV: 'development' }, false);
    assert.ok(dev.jwtSecret.length >= 32);
    assert.equal(dev.requireHttps, false);
  });

  it('enforces per-user JWT auth, refresh token rotation, one-time admin bootstrap, RBAC, HTTPS, and secret boundaries', async () => {
    const config = makeTestConfig({ requireHttps: true, rateLimitMax: 100 });
    const store = new TradePulseStore(':memory:');
    const provider = new DeterministicTestMarketProvider();
    const sentMessages: string[] = [];
    const transport: TelegramTransport = async (_url, body) => {
      sentMessages.push(String(body.text));
      return { ok: true, status: 200 };
    };
    const telegram = new TelegramNotifier(
      store,
      config.telegramBotToken,
      config.telegramChatId,
      transport
    );
    const scanner = new MarketScannerService(config, store, provider, telegram);
    const app = createApp({ config, store, scanner, telegram });
    const srv = await startTestServer(app);

    const httpsHeaders = {
      'X-Forwarded-Proto': 'https',
      'Content-Type': 'application/json',
    };

    try {
      // 1. Plain HTTP rejected with 426 when requireHttps=true
      const plainResp = await fetch(`${srv.baseUrl}/api/health`);
      assert.equal(plainResp.status, 426);

      // 2. Unauthenticated HTTPS request rejected with 401
      const noAuth = await fetch(`${srv.baseUrl}/api/health`, {
        headers: { 'X-Forwarded-Proto': 'https' },
      });
      assert.equal(noAuth.status, 401);

      // 3. Public registration ALWAYS creates role 'USER'
      const regResp = await fetch(`${srv.baseUrl}/api/auth/register`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({
          email: 'trader@example.com',
          password: 'TraderPassword123!',
          displayName: 'Quant Trader',
          role: 'ADMIN', // must be ignored
        }),
      });
      assert.equal(regResp.status, 201);
      const regText = await regResp.text();
      assert.ok(!regText.includes(config.jwtSecret));
      assert.ok(!regText.includes('passwordHash'));
      const traderSession = JSON.parse(regText) as {
        user: { email: string; role: string };
        accessToken: string;
        refreshToken: string;
      };
      assert.equal(traderSession.user.role, 'USER');

      // 4. Trader USER can read /api/health, /api/signals, /api/performance, /api/auth/me
      const traderHealth = await fetch(`${srv.baseUrl}/api/health`, {
        headers: {
          'X-Forwarded-Proto': 'https',
          Authorization: `Bearer ${traderSession.accessToken}`,
        },
      });
      assert.equal(traderHealth.status, 200);
      const healthBodyText = await traderHealth.text();
      assert.ok(!healthBodyText.includes(config.telegramBotToken));
      assert.ok(!healthBodyText.includes(config.jwtSecret));
      const healthJson = JSON.parse(healthBodyText) as {
        authMode: string;
        userRole: string;
        hasAdminConfigured: boolean;
      };
      assert.equal(healthJson.authMode, 'USER_JWT_RBAC');
      assert.equal(healthJson.userRole, 'USER');
      assert.equal(healthJson.hasAdminConfigured, false);

      const traderPerf = await fetch(`${srv.baseUrl}/api/performance`, {
        headers: {
          'X-Forwarded-Proto': 'https',
          Authorization: `Bearer ${traderSession.accessToken}`,
        },
      });
      assert.equal(traderPerf.status, 200);

      // 5. RBAC: Trader USER gets 403 Forbidden on ALL admin operations
      const adminPaths = [
        { method: 'POST', path: '/api/scanner/start' },
        { method: 'POST', path: '/api/scanner/stop' },
        { method: 'POST', path: '/api/scanner/run-once' },
        { method: 'POST', path: '/api/telegram/test' },
        { method: 'POST', path: '/api/telegram/notify' },
        { method: 'GET', path: '/api/admin/users' },
      ];
      for (const ep of adminPaths) {
        const res = await fetch(`${srv.baseUrl}${ep.path}`, {
          method: ep.method,
          headers: {
            ...httpsHeaders,
            Authorization: `Bearer ${traderSession.accessToken}`,
          },
          body: ep.method === 'POST' ? '{}' : undefined,
        });
        assert.equal(res.status, 403, `Expected 403 for USER on ${ep.method} ${ep.path}`);
      }

      // 6. Refresh token rotation: succeeds once, then rejects replay of old refresh token
      const refresh1 = await fetch(`${srv.baseUrl}/api/auth/refresh`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({ refreshToken: traderSession.refreshToken }),
      });
      assert.equal(refresh1.status, 200);
      const rotated = (await refresh1.json()) as { accessToken: string; refreshToken: string };
      assert.notEqual(rotated.refreshToken, traderSession.refreshToken);

      const replayOldRefresh = await fetch(`${srv.baseUrl}/api/auth/refresh`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({ refreshToken: traderSession.refreshToken }),
      });
      assert.equal(replayOldRefresh.status, 401);

      // Logout revokes the active rotated refresh token
      const logoutResp = await fetch(`${srv.baseUrl}/api/auth/logout`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({ refreshToken: rotated.refreshToken }),
      });
      assert.equal(logoutResp.status, 200);
      const afterLogoutRefresh = await fetch(`${srv.baseUrl}/api/auth/refresh`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({ refreshToken: rotated.refreshToken }),
      });
      assert.equal(afterLogoutRefresh.status, 401);

      // 7. One-time admin bootstrap succeeds once and permanently locks on second attempt (409)
      const boot1 = await fetch(`${srv.baseUrl}/api/auth/bootstrap-admin`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({
          email: 'admin@example.com',
          password: 'AdminStrongPassword123!',
          displayName: 'Lead Admin',
        }),
      });
      assert.equal(boot1.status, 201);
      const adminSession = (await boot1.json()) as {
        user: { role: string };
        accessToken: string;
      };
      assert.equal(adminSession.user.role, 'ADMIN');

      const boot2 = await fetch(`${srv.baseUrl}/api/auth/bootstrap-admin`, {
        method: 'POST',
        headers: httpsHeaders,
        body: JSON.stringify({
          email: 'attacker@example.com',
          password: 'AttackerPassword123!',
        }),
      });
      assert.equal(boot2.status, 409);

      // 8. ADMIN can access admin routes and input validation still rejects malformed payloads
      const usersResp = await fetch(`${srv.baseUrl}/api/admin/users`, {
        headers: {
          'X-Forwarded-Proto': 'https',
          Authorization: `Bearer ${adminSession.accessToken}`,
        },
      });
      assert.equal(usersResp.status, 200);
      const usersJson = (await usersResp.json()) as { users: Array<{ email: string }> };
      assert.equal(usersJson.users.length, 2);

      const badNotify = await fetch(`${srv.baseUrl}/api/telegram/notify`, {
        method: 'POST',
        headers: {
          ...httpsHeaders,
          Authorization: `Bearer ${adminSession.accessToken}`,
        },
        body: JSON.stringify({ signalId: '', eventType: 'INVALID', message: '' }),
      });
      assert.equal(badNotify.status, 400);

      const okTestTg = await fetch(`${srv.baseUrl}/api/telegram/test`, {
        method: 'POST',
        headers: {
          ...httpsHeaders,
          Authorization: `Bearer ${adminSession.accessToken}`,
        },
        body: '{}',
      });
      assert.equal(okTestTg.status, 200);
      assert.equal(sentMessages.length, 1);
    } finally {
      await srv.close();
      await scanner.shutdown();
      store.close();
    }
  });

  it('tracks every sequential TP1 -> TP2 -> TP3 transition without skips, handles SL after partial TPs, and resolves same-candle SL+TP conservatively', () => {
    const risk = { stopLossAtrMultiplier: 1.5, tp1RMultiple: 1.0, tp2RMultiple: 2.0, tp3RMultiple: 3.0 };
    const sig = makeSyntheticSignal({ direction: 'LONG' });
    const dur = TIMEFRAME_DURATION_MS['15m'];

    // Case A: Single strong candle sweeps through TP1, TP2, AND TP3 -> must emit ALL 3 transitions in order!
    const megaGreenBar: Candle = {
      openTimeMs: sig.candleCloseTimeMs,
      open: 100,
      high: 111, // crosses 103 (TP1), 106 (TP2), 109 (TP3)
      low: 99,
      close: 110,
      volume: 3000,
      closeTimeMs: sig.candleCloseTimeMs + dur,
    };
    const allThree = evaluateSubsequentOutcomes({
      signal: sig,
      subsequentCandles: [megaGreenBar],
      livePrice: 110,
      riskConfig: risk,
      nowMs: sig.candleCloseTimeMs + dur + 1000,
    });
    assert.deepEqual(
      allThree.map((t) => t.newStatus),
      ['TP1_HIT', 'TP2_HIT', 'TP3_HIT']
    );
    assert.deepEqual(
      allThree.map((t) => t.previousStatus),
      ['ACTIVE', 'TP1_HIT', 'TP2_HIT']
    );
    assert.ok(Math.abs(allThree[0].realizedRMultiple - 1 / 3) < 0.001);
    assert.ok(Math.abs(allThree[1].realizedRMultiple - 1.0) < 0.001);
    assert.ok(Math.abs(allThree[2].realizedRMultiple - 2.0) < 0.001);

    // Case B: Bar 1 hits TP1, Bar 2 hits STOP_LOSS -> emits TP1_HIT (+0.3333R) then STOP_LOSS_HIT ((1 - 2)/3 = -0.3333R)
    const bar1Tp1: Candle = {
      openTimeMs: sig.candleCloseTimeMs,
      open: 100,
      high: 104,
      low: 99,
      close: 103.5,
      volume: 1500,
      closeTimeMs: sig.candleCloseTimeMs + dur,
    };
    const bar2Sl: Candle = {
      openTimeMs: sig.candleCloseTimeMs + dur,
      open: 103.5,
      high: 104,
      low: 96, // breaches SL 97
      close: 96.5,
      volume: 2000,
      closeTimeMs: sig.candleCloseTimeMs + 2 * dur,
    };
    const tp1ThenSl = evaluateSubsequentOutcomes({
      signal: sig,
      subsequentCandles: [bar1Tp1, bar2Sl],
      livePrice: 96.5,
      riskConfig: risk,
      nowMs: sig.candleCloseTimeMs + 2 * dur + 1000,
    });
    assert.deepEqual(
      tp1ThenSl.map((t) => t.newStatus),
      ['TP1_HIT', 'STOP_LOSS_HIT']
    );
    assert.ok(Math.abs(tp1ThenSl[1].realizedRMultiple - (1 - 2) / 3) < 0.001);

    // Case C: Already at TP2_HIT, subsequent bar hits SL -> emits STOP_LOSS_HIT with (1 + 2 - 1)/3 = +0.6667R
    const sigAtTp2 = makeSyntheticSignal({ status: 'TP2_HIT', realizedRMultiple: 1.0 });
    const tp2ThenSl = evaluateSubsequentOutcomes({
      signal: sigAtTp2,
      subsequentCandles: [bar2Sl],
      livePrice: 96.5,
      riskConfig: risk,
      nowMs: sig.candleCloseTimeMs + 2 * dur + 1000,
    });
    assert.equal(tp2ThenSl.length, 1);
    assert.equal(tp2ThenSl[0].newStatus, 'STOP_LOSS_HIT');
    assert.ok(Math.abs(tp2ThenSl[0].realizedRMultiple - 2 / 3) < 0.001);

    // Case D: Already at TP1_HIT, single volatile candle hits BOTH SL (97) and TP3 (109) -> conservative SL wins, TP2/TP3 NOT credited
    const sigAtTp1 = makeSyntheticSignal({ status: 'TP1_HIT', realizedRMultiple: 1 / 3 });
    const dualVolatile: Candle = {
      openTimeMs: sig.candleCloseTimeMs,
      open: 102,
      high: 112,
      low: 95,
      close: 110,
      volume: 4000,
      closeTimeMs: sig.candleCloseTimeMs + dur,
    };
    const conservativeAfterTp1 = evaluateSubsequentOutcomes({
      signal: sigAtTp1,
      subsequentCandles: [dualVolatile],
      livePrice: 110,
      riskConfig: risk,
      nowMs: sig.candleCloseTimeMs + dur + 1000,
    });
    assert.equal(conservativeAfterTp1.length, 1);
    assert.equal(conservativeAfterTp1[0].newStatus, 'STOP_LOSS_HIT');
    assert.ok(Math.abs(conservativeAfterTp1[0].realizedRMultiple - -1 / 3) < 0.001);

    // Case E: Expiry after 48 bars works for TP1_HIT as well as ACTIVE
    const expiredTp1 = evaluateSubsequentOutcome({
      signal: sigAtTp1,
      subsequentCandles: [],
      livePrice: 101.5, // +0.5R open mark-to-market on remaining 2/3
      riskConfig: risk,
      nowMs: sig.createdAtMs + dur * 49,
    });
    assert.equal(expiredTp1?.status, 'EXPIRED');
    const expectedExpR = computeRealizedRForTransition({
      previousStatus: 'TP1_HIT',
      newStatus: 'EXPIRED',
      riskConfig: risk,
      marketR: 0.5,
    });
    assert.ok(Math.abs((expiredTp1?.realizedRMultiple ?? 0) - expectedExpR) < 0.001);
  });

  it('never treats missing or stale HTF data as confirmed, marks 4h as highest available TF, and validates freshness/completion', () => {
    const nowMs = 1_725_000_000_000;
    const dur15 = TIMEFRAME_DURATION_MS['15m'];
    const bull15 = buildBullishBreakoutDataset('15m', nowMs - dur15);
    const staleH1 = buildBullishBreakoutDataset('1h', nowMs - TIMEFRAME_DURATION_MS['1h'] * 10);
    const bullH4 = buildBullishBreakoutDataset('4h', nowMs - TIMEFRAME_DURATION_MS['4h']);

    // 1. Missing HTF -> UNAVAILABLE, agreed=false, 0 MTF pts
    const missingHtf = evaluateCompletedCandles({
      completedCandles: bull15,
      timeframe: '15m',
      htfCandles: null,
      minScore: 1,
      nowMs,
      enforceFreshness: true,
    });
    assert.ok(missingHtf);
    assert.equal(missingHtf.htfConfirmation.htfTrend, 'UNAVAILABLE');
    assert.equal(missingHtf.htfConfirmation.agreed, false);
    assert.equal(missingHtf.htfConfirmation.isHighestTimeframe, false);
    assert.equal(missingHtf.breakdown.multiTimeframe, 0);

    // 2. Stale HTF -> UNAVAILABLE, agreed=false, 0 MTF pts
    const staleHtfEval = evaluateCompletedCandles({
      completedCandles: bull15,
      timeframe: '15m',
      htfCandles: staleH1,
      minScore: 1,
      nowMs,
      enforceFreshness: true,
    });
    assert.ok(staleHtfEval);
    assert.equal(staleHtfEval.htfConfirmation.htfTrend, 'UNAVAILABLE');
    assert.equal(staleHtfEval.htfConfirmation.agreed, false);
    assert.equal(staleHtfEval.breakdown.multiTimeframe, 0);

    // 3. 4h timeframe -> explicitly identified as highest available timeframe
    const h4Eval = evaluateCompletedCandles({
      completedCandles: bullH4,
      timeframe: '4h',
      htfCandles: null,
      minScore: 80,
      nowMs,
      enforceFreshness: true,
    });
    assert.ok(h4Eval);
    assert.equal(h4Eval.htfConfirmation.isHighestTimeframe, true);
    assert.equal(h4Eval.htfConfirmation.higherTimeframe, null);
    assert.equal(h4Eval.htfConfirmation.htfTrend, 'HIGHEST_TIMEFRAME');
    assert.match(h4Eval.htfConfirmation.confirmationNote, /highest available timeframe/i);

    // 4. Forming/unconfirmed candle stripping & freshness guard
    const withForming: Candle[] = [
      ...bull15,
      {
        openTimeMs: nowMs - dur15 / 2,
        open: 50_000,
        high: 51_000,
        low: 49_500,
        close: 50_800,
        volume: 500,
        closeTimeMs: nowMs + dur15 / 2,
      },
    ];
    const completed = extractCompletedCandles(withForming, '15m', nowMs);
    assert.equal(completed.length, bull15.length);
    assert.equal(isDataFresh(completed, '15m', nowMs), true);
    assert.equal(isDataFresh(staleH1, '1h', nowMs), false);
  });

  it('scans all 6 exchanges across all 4 timeframes, enforces DB immutability, emits sequential TP alerts, and computes cost-adjusted performance analytics', async () => {
    const nowMs = 1_725_000_000_000;
    const config = makeTestConfig({
      enabledExchanges: [...ALL_EXCHANGES],
      enabledTimeframes: [...ALL_TIMEFRAMES],
      maxPairsPerExchange: 4,
    });
    const store = new TradePulseStore(':memory:');
    const provider = new DeterministicTestMarketProvider();

    // Populate all 6 exchanges x all 4 timeframes (BTC bullish LONG + ETH bearish SHORT)
    for (const ex of ALL_EXCHANGES) {
      const bullM5 = buildBullishBreakoutDataset('5m', nowMs - TIMEFRAME_DURATION_MS['5m']);
      const bearM5 = buildBearishBreakdownDataset('5m', nowMs - TIMEFRAME_DURATION_MS['5m']);
      provider.tickers.push(
        {
          exchange: ex,
          symbol: 'BTC/USDT',
          rawSymbol: 'BTC/USDT',
          baseAsset: 'BTC',
          quoteAsset: 'USDT',
          lastPrice: bullM5[bullM5.length - 1].close,
          priceChangePercent24h: 3.1,
          high24h: bullM5[bullM5.length - 1].high,
          low24h: bullM5[bullM5.length - 1].low,
          quoteVolume24h: 250_000_000,
          timestampMs: nowMs,
        },
        {
          exchange: ex,
          symbol: 'ETH/USDT',
          rawSymbol: 'ETH/USDT',
          baseAsset: 'ETH',
          quoteAsset: 'USDT',
          lastPrice: bearM5[bearM5.length - 1].close,
          priceChangePercent24h: -3.2,
          high24h: bearM5[bearM5.length - 1].high,
          low24h: bearM5[bearM5.length - 1].low,
          quoteVolume24h: 180_000_000,
          timestampMs: nowMs,
        }
      );
      for (const tf of ALL_TIMEFRAMES) {
        provider.candleMap.set(
          `${ex}:BTC/USDT:${tf}`,
          buildBullishBreakoutDataset(tf, nowMs - TIMEFRAME_DURATION_MS[tf])
        );
        provider.candleMap.set(
          `${ex}:ETH/USDT:${tf}`,
          buildBearishBreakdownDataset(tf, nowMs - TIMEFRAME_DURATION_MS[tf])
        );
      }
    }

    const telegramCalls: Array<{ text: string }> = [];
    const transport: TelegramTransport = async (_url, body) => {
      telegramCalls.push({ text: String(body.text) });
      return { ok: true, status: 200 };
    };
    const telegram = new TelegramNotifier(
      store,
      config.telegramBotToken,
      config.telegramChatId,
      transport
    );
    const scanner = new MarketScannerService(config, store, provider, telegram);

    try {
      // Pass 1: 6 exchanges x 2 symbols x 4 timeframes = 48 evaluations, 48 valid >= 80 signals
      const run1 = await scanner.runScanPass(nowMs);
      assert.equal(run1.status, 'SUCCESS');
      assert.equal(run1.tasksEvaluated, 48);
      assert.equal(run1.signalsGenerated, 48);
      assert.equal(store.countSignals(), 48);

      const allSignals = store.querySignals({ limit: 100 });
      for (const ex of ALL_EXCHANGES) {
        for (const tf of ALL_TIMEFRAMES) {
          assert.ok(
            allSignals.some((s) => s.exchange === ex && s.timeframe === tf && s.direction === 'LONG'),
            `Missing LONG signal for ${ex} ${tf}`
          );
          assert.ok(
            allSignals.some((s) => s.exchange === ex && s.timeframe === tf && s.direction === 'SHORT'),
            `Missing SHORT signal for ${ex} ${tf}`
          );
        }
      }

      // Duplicate suppression on Pass 2
      const run2 = await scanner.runScanPass(nowMs + 30_000);
      assert.equal(run2.signalsGenerated, 0);
      assert.equal(run2.duplicatesSkipped, 48);

      // Historical signal immutability: SQLite BEFORE UPDATE trigger must block entry/SL/TP/score tampering
      const okxBtc15 = allSignals.find(
        (s) => s.exchange === 'okx' && s.symbol === 'BTC/USDT' && s.timeframe === '15m'
      )!;
      assert.throws(
        () => store.attemptUnsafePriceMutationForTest(okxBtc15.id, 999_999),
        /immutable/i
      );

      // Drive okx BTC 15m from ACTIVE straight through TP1, TP2, TP3 on a single candle -> must persist 3 status updates and send 3 Telegram alerts!
      const okxCandles = provider.candleMap.get('okx:BTC/USDT:15m')!;
      const beforeAlerts = telegramCalls.length;
      provider.candleMap.set('okx:BTC/USDT:15m', [
        ...okxCandles,
        {
          openTimeMs: okxBtc15.candleCloseTimeMs,
          open: okxBtc15.entryPrice,
          high: okxBtc15.takeProfit3 * 1.02,
          low: okxBtc15.entryPrice,
          close: okxBtc15.takeProfit3 * 1.01,
          volume: 3000,
          closeTimeMs: okxBtc15.candleCloseTimeMs + TIMEFRAME_DURATION_MS['15m'],
        },
      ]);

      await scanner.runScanPass(nowMs + TIMEFRAME_DURATION_MS['15m'] + 5_000);
      const updatedBtc = store.getSignalById(okxBtc15.id)!;
      assert.equal(updatedBtc.status, 'TP3_HIT');
      assert.ok(Math.abs((updatedBtc.realizedRMultiple ?? 0) - 2.0) < 0.001);

      const updates = store.getSignalStatusUpdates(okxBtc15.id);
      assert.deepEqual(
        updates.map((u) => u.newStatus),
        ['TP1_HIT', 'TP2_HIT', 'TP3_HIT']
      );
      const newAlerts = telegramCalls.slice(beforeAlerts).map((c) => c.text);
      assert.ok(newAlerts.some((t) => t.includes('TP1 REACHED')));
      assert.ok(newAlerts.some((t) => t.includes('TP2 REACHED')));
      assert.ok(newAlerts.some((t) => t.includes('TP3 REACHED')));

      // Terminal status immutability: once TP3_HIT, cannot mutate back to STOP_LOSS_HIT
      const mutatedTerminal = store.updateSignalStatus({
        signalId: okxBtc15.id,
        previousStatus: 'TP3_HIT',
        newStatus: 'STOP_LOSS_HIT',
        triggerPrice: okxBtc15.stopLoss,
        realizedRMultiple: -1.0,
        updatedAtMs: Date.now(),
      });
      assert.equal(mutatedTerminal, false);
      assert.equal(store.getSignalById(okxBtc15.id)?.status, 'TP3_HIT');
    } finally {
      await scanner.shutdown();
      store.close();
    }
  });

  it('computes accurate performance analytics excluding incomplete signals and deducting transaction costs and slippage', () => {
    const costConfig = { feePercentPerSide: 0.1, spreadPercent: 0.04, slippagePercent: 0.05 };
    const signals: TradingSignal[] = [
      makeSyntheticSignal({ id: 'active-1', status: 'ACTIVE', realizedRMultiple: null }),
      makeSyntheticSignal({ id: 'tp1-open', status: 'TP1_HIT', realizedRMultiple: 0.3333 }),
      makeSyntheticSignal({ id: 'tp2-open', status: 'TP2_HIT', realizedRMultiple: 1.0 }),
      makeSyntheticSignal({ id: 'expired-1', status: 'EXPIRED', realizedRMultiple: 0.1 }),
      makeSyntheticSignal({ id: 'win-tp3', status: 'TP3_HIT', realizedRMultiple: 2.0 }),
      makeSyntheticSignal({ id: 'loss-sl', status: 'STOP_LOSS_HIT', realizedRMultiple: -1.0 }),
      makeSyntheticSignal({ id: 'win-partial-sl', status: 'STOP_LOSS_HIT', realizedRMultiple: 0.6667 }),
    ];

    const report = calculatePerformanceAnalytics(signals, costConfig);
    assert.equal(report.totalSignals, 7);
    // ACTIVE + TP1_HIT + TP2_HIT are incomplete and MUST NOT be counted as wins or losses
    assert.equal(report.incompleteSignals, 3);
    assert.equal(report.expiredSignals, 1);
    assert.equal(report.closedSignals, 3); // win-tp3, loss-sl, win-partial-sl

    // Round-trip cost on 3% stop distance: (2*0.10 + 0.04 + 2*0.05)% = 0.34% -> 0.34 / 3.0 = 0.11333R
    const costR = computeRoundTripCostInR(signals[4], costConfig);
    assert.ok(Math.abs(costR - 0.34 / 3.0) < 0.001);

    // win-tp3 net = +1.8867 (WIN), win-partial-sl net = +0.5533 (WIN), loss-sl net = -1.1133 (LOSS)
    assert.equal(report.winningSignals, 2);
    assert.equal(report.losingSignals, 1);
    assert.ok(Math.abs(report.winRatePercent - (2 / 3) * 100) < 0.05);
    assert.ok(report.averageNetRMultiple < report.averageGrossRMultiple);
    assert.ok(report.averageCostRMultiple > 0);
  });

  it('recovers signals, users, notification dedup keys, and desired scanner running state safely after server restart', async () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'tradepulse-v4-'));
    const dbFile = path.join(tmpDir, 'tradepulse.sqlite');
    const nowMs = 1_725_000_000_000;

    try {
      const config1 = makeTestConfig({ sqlitePath: dbFile });
      const store1 = new TradePulseStore(dbFile);
      const provider1 = new DeterministicTestMarketProvider();
      const bullM15 = buildBullishBreakoutDataset('15m', nowMs - TIMEFRAME_DURATION_MS['15m']);
      const bullH1 = buildBullishBreakoutDataset('1h', nowMs - TIMEFRAME_DURATION_MS['1h']);
      provider1.tickers = [
        {
          exchange: 'okx',
          symbol: 'BTC/USDT',
          rawSymbol: 'BTC-USDT',
          baseAsset: 'BTC',
          quoteAsset: 'USDT',
          lastPrice: bullM15[bullM15.length - 1].close,
          priceChangePercent24h: 2.5,
          high24h: bullM15[bullM15.length - 1].high,
          low24h: bullM15[bullM15.length - 1].low,
          quoteVolume24h: 300_000_000,
          timestampMs: nowMs,
        },
      ];
      provider1.candleMap.set('okx:BTC/USDT:15m', bullM15);
      provider1.candleMap.set('okx:BTC/USDT:1h', bullH1);

      let sendCount = 0;
      const transport: TelegramTransport = async () => {
        sendCount++;
        return { ok: true, status: 200 };
      };
      const tg1 = new TelegramNotifier(store1, config1.telegramBotToken, config1.telegramChatId, transport);
      const scanner1 = new MarketScannerService(config1, store1, provider1, tg1);

      scanner1.start(false);
      const run1 = await scanner1.runScanPass(nowMs);
      assert.equal(run1.signalsGenerated, 1);
      assert.equal(sendCount, 1);
      const sigId = store1.querySignals()[0].id;

      await scanner1.shutdown();
      store1.close();

      // Simulated restart
      const config2 = makeTestConfig({ sqlitePath: dbFile, autoStartScanner: false });
      const store2 = new TradePulseStore(dbFile);
      const tg2 = new TelegramNotifier(store2, config2.telegramBotToken, config2.telegramChatId, transport);
      const scanner2 = new MarketScannerService(config2, store2, provider1, tg2);

      assert.equal(store2.countSignals(), 1);
      assert.equal(store2.getSignalById(sigId)?.symbol, 'BTC/USDT');

      const replay = await tg2.dispatch({
        signalId: sigId,
        eventType: 'NEW_SIGNAL',
        message: 'should deduplicate after restart',
      });
      assert.equal(replay.deduplicated, true);
      assert.equal(sendCount, 1);

      const resumed = scanner2.resumeIfDesired();
      assert.equal(resumed, true);
      assert.equal(scanner2.isScheduled, true);

      scanner2.stop();
      await scanner2.shutdown();
      store2.close();
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
