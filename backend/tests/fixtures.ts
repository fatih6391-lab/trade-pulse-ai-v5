import type { BackendConfig } from '../src/config.js';
import { Candle, Timeframe, TIMEFRAME_DURATION_MS } from '../src/types.js';

export function buildBullishBreakoutDataset(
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

export function buildBearishBreakdownDataset(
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

export function buildSidewaysChopDataset(timeframe: Timeframe, endTimeMs: number, count = 260): Candle[] {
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


export function makeTestConfig(overrides: Partial<BackendConfig> = {}): BackendConfig {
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
    contextConfig: {
      regimeFilter: 'off',
      regimePenalty: 10,
      regimeExchange: 'okx',
      maxFavorableDriftR: 0,
      maxAdverseDriftR: 0,
      derivativesFilter: false,
      structureStops: true,
    },
    rateLimitWindowMs: 60_000,
    rateLimitMax: 200,
    authRateLimitMax: 60,
    ...overrides,
  };
}
