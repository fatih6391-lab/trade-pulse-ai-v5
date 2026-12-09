import ccxt, { type Exchange } from 'ccxt';
import type { DerivativesSnapshot } from './context.js';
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
  /** V5 optional: perpetual-swap funding / open-interest context for a base asset (null when unavailable). */
  fetchDerivativesSnapshot?(baseAsset: string): Promise<DerivativesSnapshot | null>;
  close?(): Promise<void>;
}

const EXCLUDED_BASE_ASSETS = new Set([
  'USDG',
  'USDS',
  'XAUT',
  'PAXG',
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
  const extra = (process.env.EXCLUDED_BASES || '')
    .split(',')
    .map((x) => x.trim().toUpperCase())
    .filter(Boolean);
  if (extra.includes(upper)) return false;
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

/** OKX tokenized US stocks / ETFs: 'X' + ticker. Kept explicit so real coins like XRP, XLM, XTZ stay in. */
const TOKENIZED_STOCKS = new Set([
  'XNVDA', 'XSOXL', 'XMSTR', 'XCRCL', 'XTSLA', 'XAAPL', 'XMSFT', 'XAMZN', 'XGOOGL', 'XMETA',
  'XCOIN', 'XHOOD', 'XSPY', 'XQQQ', 'XTQQQ', 'XPLTR', 'XAMD', 'XNFLX', 'XGME', 'XSTRC', 'STRN',
]);
export function isLikelyTokenizedStock(base: string): boolean {
  return TOKENIZED_STOCKS.has(base.toUpperCase());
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
  private swapClient: Exchange | null = null;
  private swapMarketsLoaded = false;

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
        // OKX lists tokenized stocks / commodities (e.g. XNVDA, XMSTR) as spot pairs: crypto only.
        const cat = (market.info as { instCategory?: string } | undefined)?.instCategory;
        if (cat != null && String(cat) !== '' && String(cat) !== '1') continue;
        if (isLikelyTokenizedStock(base)) continue;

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

  /**
   * OKX USDT-margined perpetual context. OKX is used for every source exchange because it is reachable
   * from cloud regions (Binance/Bybit futures APIs geo-block many datacenter IPs).
   */
  async fetchDerivativesSnapshot(baseAsset: string): Promise<DerivativesSnapshot | null> {
    try {
      if (!this.swapClient) {
        this.swapClient = new ccxt.okx({
          enableRateLimit: true,
          timeout: 15_000,
          options: { defaultType: 'swap' },
        });
      }
      const ex = this.swapClient;
      if (!this.swapMarketsLoaded) {
        await this.withRetry(() => ex.loadMarkets());
        this.swapMarketsLoaded = true;
      }
      const symbol = `${baseAsset.toUpperCase()}/USDT:USDT`;
      if (!ex.markets?.[symbol]) return null;

      let fundingRate: number | null = null;
      try {
        const fr = await ex.fetchFundingRate(symbol);
        const v = Number(fr?.fundingRate);
        fundingRate = Number.isFinite(v) ? v : null;
      } catch {
        fundingRate = null;
      }

      let openInterestChangePct: number | null = null;
      try {
        const hist = (await ex.fetchOpenInterestHistory(symbol, '1h', undefined, 6)) as Array<{
          timestamp?: number;
          openInterestValue?: number;
          openInterestAmount?: number;
        }>;
        const sorted = [...hist].sort((a, b) => (a.timestamp ?? 0) - (b.timestamp ?? 0)).slice(-5);
        const val = (h: (typeof sorted)[number]) => Number(h.openInterestAmount ?? h.openInterestValue);
        if (sorted.length >= 2) {
          const first = val(sorted[0]);
          const last = val(sorted[sorted.length - 1]);
          if (Number.isFinite(first) && Number.isFinite(last) && first > 0) {
            openInterestChangePct = ((last - first) / first) * 100;
          }
        }
      } catch {
        openInterestChangePct = null;
      }

      let priceChangePct: number | null = null;
      try {
        const ohlcv = (await ex.fetchOHLCV(symbol, '1h', undefined, 5)) as number[][];
        if (ohlcv.length >= 2) {
          const first = Number(ohlcv[0][1]);
          const last = Number(ohlcv[ohlcv.length - 1][4]);
          if (first > 0 && Number.isFinite(last)) priceChangePct = ((last - first) / first) * 100;
        }
      } catch {
        priceChangePct = null;
      }

      return { fundingRate, openInterestChangePct, priceChangePct };
    } catch {
      return null;
    }
  }

  /**
   * Paged historical OHLCV download for backtesting (oldest -> newest, deduplicated).
   */
  async fetchCandleHistory(
    exchangeId: ExchangeId,
    symbol: string,
    timeframe: Timeframe,
    sinceMs: number,
    untilMs = Date.now()
  ): Promise<Candle[]> {
    const ex = await this.ensureMarketsLoaded(exchangeId);
    const tf = TIMEFRAME_DURATION_MS[timeframe];
    const pageSize = exchangeId === 'okx' ? 100 : exchangeId === 'bybit' ? 1000 : 500;
    const byOpen = new Map<number, Candle>();
    let cursor = sinceMs;
    let guard = 0;
    while (cursor < untilMs && guard++ < 2000) {
      const rows = (await this.withRetry(() =>
        ex.fetchOHLCV(symbol, timeframe, cursor, pageSize)
      )) as number[][];
      if (!rows || rows.length === 0) break;
      let maxTs = cursor;
      for (const r of rows) {
        const openTimeMs = Number(r[0]);
        if (!Number.isFinite(openTimeMs) || openTimeMs < sinceMs || openTimeMs > untilMs) continue;
        byOpen.set(openTimeMs, {
          openTimeMs,
          open: Number(r[1]),
          high: Number(r[2]),
          low: Number(r[3]),
          close: Number(r[4]),
          volume: Number(r[5] ?? 0),
          closeTimeMs: openTimeMs + tf,
        });
        if (openTimeMs > maxTs) maxTs = openTimeMs;
      }
      const next = maxTs + tf;
      if (next <= cursor) break;
      cursor = next;
    }
    return Array.from(byOpen.values()).sort((a, b) => a.openTimeMs - b.openTimeMs);
  }

  async close(): Promise<void> {
    for (const ex of this.instances.values()) {
      if (typeof (ex as { close?: () => Promise<void> }).close === 'function') {
        await (ex as { close: () => Promise<void> }).close().catch(() => {});
      }
    }
    this.instances.clear();
    this.marketsLoaded.clear();
    this.swapClient = null;
    this.swapMarketsLoaded = false;
  }
}
