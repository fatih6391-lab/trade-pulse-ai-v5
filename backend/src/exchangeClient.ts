import ccxt, { type Exchange } from 'ccxt';
import {
  Candle,
  ExchangeHealthRecord,
  ExchangeId,
  MarketTicker,
  Timeframe,
  TIMEFRAME_DURATION_MS,
} from './types.js';

export interface SpotTickerFetchResult {
  tickers: MarketTicker[];
  health: ExchangeHealthRecord;
}

export interface MarketDataProvider {
  fetchSpotTickers(exchange: ExchangeId, minQuoteVolumeUsdt: number): Promise<SpotTickerFetchResult>;
  fetchCandles(
    exchange: ExchangeId,
    symbol: string,
    timeframe: Timeframe,
    limit?: number
  ): Promise<Candle[]>;
  close?(): Promise<void>;
}

const EXCLUDED_BASE_ASSETS = new Set([
  'USDC',
  'FDUSD',
  'TUSD',
  'DAI',
  'BUSD',
  'USDP',
  'USDE',
  'USDD',
  'PYUSD',
  'USD1',
  'RLUSD',
  'EUR',
  'AEUR',
  'EURI',
  'TUSDOLD',
  'USTC',
]);

export function isEligibleSpotBase(base: string): boolean {
  const upper = base.toUpperCase().trim();
  if (!upper || upper === 'USDT') return false;
  if (EXCLUDED_BASE_ASSETS.has(upper)) return false;
  if (
    upper.endsWith('3L') ||
    upper.endsWith('3S') ||
    upper.endsWith('5L') ||
    upper.endsWith('5S') ||
    upper.endsWith('2L') ||
    upper.endsWith('2S') ||
    (upper.endsWith('UP') && upper.length > 4) ||
    (upper.endsWith('DOWN') && upper.length > 5)
  ) {
    return false;
  }
  return true;
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function isRetryableError(err: unknown): boolean {
  if (!err || typeof err !== 'object') return false;
  const name = (err as { name?: string }).name || '';
  const msg = ((err as { message?: string }).message || '').toLowerCase();
  return (
    name === 'RateLimitExceeded' ||
    name === 'DDoSProtection' ||
    name === 'NetworkError' ||
    name === 'RequestTimeout' ||
    name === 'ExchangeNotAvailable' ||
    msg.includes('429') ||
    msg.includes('timeout') ||
    msg.includes('econnreset') ||
    msg.includes('temporarily unavailable')
  );
}

/**
 * Real public CCXT market data client supporting all six required exchanges:
 * OKX, Binance, Bybit, MEXC, Gate.io, and BingX.
 *
 * Strictly public spot market data only — zero exchange API keys, zero order execution.
 */
export class CcxtMarketDataClient implements MarketDataProvider {
  private readonly instances = new Map<ExchangeId, Exchange>();
  private readonly marketsLoaded = new Set<ExchangeId>();

  private getExchangeInstance(exchangeId: ExchangeId): Exchange {
    const existing = this.instances.get(exchangeId);
    if (existing) return existing;

    const common = {
      enableRateLimit: true,
      timeout: 15_000,
      options: { defaultType: 'spot' as const },
    };

    let instance: Exchange;
    switch (exchangeId) {
      case 'okx':
        instance = new ccxt.okx(common);
        break;
      case 'binance':
        // Use public market-data mirror data-api.binance.vision so cloud regions are never geo-blocked
        instance = new ccxt.binance({
          ...common,
          urls: {
            api: {
              public: 'https://data-api.binance.vision/api/v3',
              spot: 'https://data-api.binance.vision/api/v3',
            },
          },
        });
        break;
      case 'bybit':
        instance = new ccxt.bybit(common);
        break;
      case 'mexc':
        instance = new ccxt.mexc(common);
        break;
      case 'gateio':
        instance = new ccxt.gate(common);
        break;
      case 'bingx':
        instance = new ccxt.bingx(common);
        break;
    }

    this.instances.set(exchangeId, instance);
    return instance;
  }

  private async ensureMarketsLoaded(exchangeId: ExchangeId): Promise<Exchange> {
    const ex = this.getExchangeInstance(exchangeId);
    if (!this.marketsLoaded.has(exchangeId)) {
      await this.withRetry(() => ex.loadMarkets());
      this.marketsLoaded.add(exchangeId);
    }
    return ex;
  }

  private async withRetry<T>(fn: () => Promise<T>, maxAttempts = 3): Promise<T> {
    let lastErr: unknown;
    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        return await fn();
      } catch (err) {
        lastErr = err;
        if (attempt >= maxAttempts || !isRetryableError(err)) {
          throw err;
        }
        const backoffMs = 450 * Math.pow(2, attempt - 1);
        await sleep(backoffMs);
      }
    }
    throw lastErr;
  }

  async fetchSpotTickers(
    exchangeId: ExchangeId,
    minQuoteVolumeUsdt: number
  ): Promise<SpotTickerFetchResult> {
    const started = Date.now();
    try {
      const ex = await this.ensureMarketsLoaded(exchangeId);
      const rawTickers = await this.withRetry(() => ex.fetchTickers());
      const now = Date.now();
      const discovered: MarketTicker[] = [];

      for (const [symbol, t] of Object.entries(rawTickers)) {
        if (!symbol.endsWith('/USDT')) continue;
        const market = ex.markets?.[symbol];
        if (!market || !market.spot || market.active === false) continue;

        const base = symbol.split('/')[0];
        if (!isEligibleSpotBase(base)) continue;

        const last = Number(t.last ?? t.close ?? 0);
        if (!Number.isFinite(last) || last <= 0) continue;

        const baseVol = Number(t.baseVolume ?? 0);
        const quoteVol = Number(t.quoteVolume ?? (baseVol > 0 ? baseVol * last : 0));
        if (!Number.isFinite(quoteVol) || quoteVol < 0) continue;

        const pct = Number(t.percentage ?? 0);
        const high24h = Number(t.high ?? last);
        const low24h = Number(t.low ?? last);

        discovered.push({
          exchange: exchangeId,
          symbol,
          rawSymbol: market.id || symbol,
          baseAsset: base,
          quoteAsset: 'USDT',
          lastPrice: last,
          priceChangePercent24h: Number.isFinite(pct) ? pct : 0,
          high24h: Number.isFinite(high24h) && high24h > 0 ? high24h : last,
          low24h: Number.isFinite(low24h) && low24h > 0 ? low24h : last,
          quoteVolume24h: quoteVol,
          timestampMs: Number(t.timestamp ?? now),
        });
      }

      const liquid = discovered
        .filter((item) => item.quoteVolume24h >= minQuoteVolumeUsdt)
        .sort((a, b) => b.quoteVolume24h - a.quoteVolume24h);

      const latencyMs = Math.max(1, Date.now() - started);
      return {
        tickers: liquid,
        health: {
          exchange: exchangeId,
          state: discovered.length > 0 ? 'CONNECTED' : 'DEGRADED',
          latencyMs,
          discoveredUsdtPairs: discovered.length,
          liquidUsdtPairs: liquid.length,
          lastCheckedMs: Date.now(),
          errorMessage: discovered.length > 0 ? null : 'No active USDT spot tickers returned',
        },
      };
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      return {
        tickers: [],
        health: {
          exchange: exchangeId,
          state: 'DISCONNECTED',
          latencyMs: Math.max(1, Date.now() - started),
          discoveredUsdtPairs: 0,
          liquidUsdtPairs: 0,
          lastCheckedMs: Date.now(),
          errorMessage: msg.slice(0, 180),
        },
      };
    }
  }

  async fetchCandles(
    exchangeId: ExchangeId,
    symbol: string,
    timeframe: Timeframe,
    limit = 260
  ): Promise<Candle[]> {
    const ex = await this.ensureMarketsLoaded(exchangeId);
    const tfDuration = TIMEFRAME_DURATION_MS[timeframe];
    const effectiveLimit = Math.min(Math.max(limit, 50), 500);

    // CCXT handles exchange-specific interval mapping (e.g., MEXC 60m for 1h, Bybit 60, OKX 1H, etc.)
    // For OKX when limit > 300, fetch in two pages using since
    let rawOhlcv: number[][];
    if (exchangeId === 'okx' && effectiveLimit > 300) {
      const page1 = (await this.withRetry(() =>
        ex.fetchOHLCV(symbol, timeframe, undefined, 300)
      )) as number[][];
      const oldestTs = page1[0]?.[0];
      if (oldestTs) {
        const remaining = effectiveLimit - page1.length;
        const since = oldestTs - remaining * tfDuration;
        const page2 = (await this.withRetry(() =>
          ex.fetchOHLCV(symbol, timeframe, since, remaining)
        )) as number[][];
        rawOhlcv = [...page2, ...page1];
      } else {
        rawOhlcv = page1;
      }
    } else {
      rawOhlcv = (await this.withRetry(() =>
        ex.fetchOHLCV(symbol, timeframe, undefined, effectiveLimit)
      )) as number[][];
    }

    const dedup = new Map<number, Candle>();
    for (const row of rawOhlcv) {
      const openTimeMs = Number(row[0]);
      const open = Number(row[1]);
      const high = Number(row[2]);
      const low = Number(row[3]);
      const close = Number(row[4]);
      const volume = Number(row[5] ?? 0);
      if (
        !Number.isFinite(openTimeMs) ||
        openTimeMs <= 0 ||
        !Number.isFinite(open) ||
        !Number.isFinite(high) ||
        !Number.isFinite(low) ||
        !Number.isFinite(close) ||
        close <= 0
      ) {
        continue;
      }
      dedup.set(openTimeMs, {
        openTimeMs,
        open,
        high,
        low,
        close,
        volume: Number.isFinite(volume) ? volume : 0,
        closeTimeMs: openTimeMs + tfDuration,
      });
    }

    return Array.from(dedup.values())
      .sort((a, b) => a.openTimeMs - b.openTimeMs)
      .slice(-effectiveLimit);
  }

  async close(): Promise<void> {
    for (const ex of this.instances.values()) {
      if (typeof (ex as { close?: () => Promise<void> }).close === 'function') {
        await (ex as { close: () => Promise<void> }).close().catch(() => {});
      }
    }
    this.instances.clear();
    this.marketsLoaded.clear();
  }
}
