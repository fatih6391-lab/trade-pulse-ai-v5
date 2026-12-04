import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { TradePulseStore } from '../src/db.js';
import { MarketDataProvider, SpotTickerFetchResult } from '../src/exchangeClient.js';
import {
  classifyRegime,
  computeEntryDriftR,
  conflictsWithRegime,
  DerivativesSnapshot,
  derivativesPenalty,
  judgeEntryDrift,
} from '../src/context.js';
import { MarketScannerService } from '../src/scanner.js';
import { calculateRiskLevels } from '../src/scoring.js';
import { TelegramNotifier, TelegramTransport } from '../src/telegram.js';
import { runBacktest } from '../src/backtest.js';
import {
  Candle,
  ExchangeId,
  MarketTicker,
  Timeframe,
  TIMEFRAME_DURATION_MS,
} from '../src/types.js';
import {
  buildBearishBreakdownDataset,
  buildBullishBreakoutDataset,
  buildSidewaysChopDataset,
  makeTestConfig,
} from './fixtures.js';

class Provider implements MarketDataProvider {
  tickers: MarketTicker[] = [];
  candleMap = new Map<string, Candle[]>();
  deriv = new Map<string, DerivativesSnapshot>();
  derivCalls = 0;
  async fetchSpotTickers(exchange: ExchangeId, minVol: number): Promise<SpotTickerFetchResult> {
    const liquid = this.tickers.filter((t) => t.exchange === exchange && t.quoteVolume24h >= minVol);
    return {
      tickers: liquid,
      health: {
        exchange,
        state: 'CONNECTED',
        latencyMs: 5,
        discoveredUsdtPairs: liquid.length,
        liquidUsdtPairs: liquid.length,
        lastCheckedMs: Date.now(),
        errorMessage: null,
      },
    };
  }
  async fetchCandles(exchange: ExchangeId, symbol: string, tf: Timeframe): Promise<Candle[]> {
    return this.candleMap.get(`${exchange}:${symbol}:${tf}`) ?? [];
  }
  async fetchDerivativesSnapshot(base: string): Promise<DerivativesSnapshot | null> {
    this.derivCalls++;
    return this.deriv.get(base) ?? null;
  }
}

function ticker(exchange: ExchangeId, symbol: string, lastPrice: number, nowMs: number): MarketTicker {
  return {
    exchange,
    symbol,
    rawSymbol: symbol,
    baseAsset: symbol.split('/')[0],
    quoteAsset: 'USDT',
    lastPrice,
    priceChangePercent24h: 0,
    high24h: lastPrice,
    low24h: lastPrice,
    quoteVolume24h: 200_000_000,
    timestampMs: nowMs,
  };
}

function silentTelegram(store: TradePulseStore, sink: string[] = []): TelegramNotifier {
  const transport: TelegramTransport = async (_u, body) => {
    sink.push(String(body.text));
    return { ok: true, status: 200 };
  };
  return new TelegramNotifier(store, '123:TEST', '-1', transport);
}

describe('TRADE PULSE AI Backend V5 context filters', () => {
  it('classifies BTC regime and detects counter-regime altcoin trades', () => {
    const now = 1_725_000_000_000;
    assert.equal(classifyRegime(buildBullishBreakoutDataset('4h', now)), 'BULLISH');
    assert.equal(classifyRegime(buildBearishBreakdownDataset('4h', now)), 'BEARISH');
    assert.equal(classifyRegime([]), 'UNKNOWN');
    assert.equal(conflictsWithRegime('ETH/USDT', 'LONG', 'BEARISH'), true);
    assert.equal(conflictsWithRegime('ETH/USDT', 'SHORT', 'BULLISH'), true);
    assert.equal(conflictsWithRegime('ETH/USDT', 'LONG', 'BULLISH'), false);
    assert.equal(conflictsWithRegime('BTC/USDT', 'SHORT', 'BULLISH'), false, 'BTC itself is never regime-filtered');
    assert.equal(conflictsWithRegime('ETH/USDT', 'LONG', 'UNKNOWN'), false);
  });

  it('measures entry drift in R and judges missed / invalidated entries', () => {
    assert.equal(computeEntryDriftR('LONG', 100, 98, 101), 0.5);
    assert.equal(computeEntryDriftR('SHORT', 100, 102, 101), -0.5);
    assert.equal(computeEntryDriftR('LONG', 100, 98, null), null);
    assert.equal(judgeEntryDrift(0.5, 0.35, 0.5), 'MISSED');
    assert.equal(judgeEntryDrift(-0.6, 0.35, 0.5), 'INVALIDATED');
    assert.equal(judgeEntryDrift(0.1, 0.35, 0.5), 'OK');
    assert.equal(judgeEntryDrift(5, 0, 0), 'OK', '0 disables the check');
  });

  it('penalises crowded funding and open-interest-falling moves', () => {
    assert.equal(derivativesPenalty('LONG', null).penalty, 0);
    assert.equal(
      derivativesPenalty('LONG', { fundingRate: 0.0006, openInterestChangePct: 2, priceChangePct: 1 }).penalty,
      5
    );
    assert.equal(
      derivativesPenalty('LONG', { fundingRate: 0.0012, openInterestChangePct: -4, priceChangePct: 2 }).penalty,
      13
    );
    assert.equal(
      derivativesPenalty('SHORT', { fundingRate: -0.0011, openInterestChangePct: null, priceChangePct: null }).penalty,
      10
    );
    assert.equal(
      derivativesPenalty('SHORT', { fundingRate: 0.0012, openInterestChangePct: 1, priceChangePct: -1 }).penalty,
      0,
      'positive funding does not crowd a SHORT'
    );
  });

  it('anchors the stop to structure only when it lies within 0.75-3 ATR', () => {
    const atr = 2;
    // support 97 -> stop 96.5 -> 3.5 = 1.75 ATR -> STRUCTURE
    const s = calculateRiskLevels(100, atr, 'LONG', undefined, 97)!;
    assert.equal(s.stopMethod, 'STRUCTURE');
    assert.ok(Math.abs(s.stopLoss - 96.5) < 1e-9);
    assert.ok(Math.abs(s.tp1 - 103.5) < 1e-9);
    // support too close (99.9) -> 0.6 = 0.3 ATR -> ATR fallback (1.5 ATR = 3)
    const a = calculateRiskLevels(100, atr, 'LONG', undefined, 99.9)!;
    assert.equal(a.stopMethod, 'ATR');
    assert.ok(Math.abs(a.stopLoss - 97) < 1e-9);
    // resistance too far for SHORT -> ATR
    const far = calculateRiskLevels(100, atr, 'SHORT', undefined, 110)!;
    assert.equal(far.stopMethod, 'ATR');
    const near = calculateRiskLevels(100, atr, 'SHORT', undefined, 102)!;
    assert.equal(near.stopMethod, 'STRUCTURE');
    assert.ok(Math.abs(near.stopLoss - 102.5) < 1e-9);
  });

  it('scanner: blocks counter-regime alts, skips run-away entries, applies derivatives penalty, stores context', async () => {
    const nowMs = 1_725_000_000_000;
    const config = makeTestConfig({
      enabledExchanges: ['okx', 'binance'],
      enabledTimeframes: ['15m'],
      contextConfig: {
        regimeFilter: 'block',
        regimePenalty: 10,
        regimeExchange: 'okx',
        maxFavorableDriftR: 0.35,
        maxAdverseDriftR: 0.5,
        derivativesFilter: true,
        structureStops: true,
      },
    });
    const store = new TradePulseStore(':memory:');
    const p = new Provider();
    const end15 = nowMs - TIMEFRAME_DURATION_MS['15m'];
    const end1h = nowMs - TIMEFRAME_DURATION_MS['1h'];
    const end4h = nowMs - TIMEFRAME_DURATION_MS['4h'];
    const bull15 = buildBullishBreakoutDataset('15m', end15);
    const bear15 = buildBearishBreakdownDataset('15m', end15);
    for (const ex of ['okx', 'binance'] as const) {
      // BTC bullish (sets regime), ETH bearish (SHORT must be blocked), SOL bullish but price already ran away
      p.candleMap.set(`${ex}:BTC/USDT:15m`, bull15);
      p.candleMap.set(`${ex}:BTC/USDT:1h`, buildBullishBreakoutDataset('1h', end1h));
      p.candleMap.set(`${ex}:BTC/USDT:4h`, buildBullishBreakoutDataset('4h', end4h));
      p.candleMap.set(`${ex}:ETH/USDT:15m`, bear15);
      p.candleMap.set(`${ex}:ETH/USDT:1h`, buildBearishBreakdownDataset('1h', end1h));
      p.candleMap.set(`${ex}:SOL/USDT:15m`, bull15);
      p.candleMap.set(`${ex}:SOL/USDT:1h`, buildBullishBreakoutDataset('1h', end1h));
      const last = bull15[bull15.length - 1].close;
      p.tickers.push(
        ticker(ex, 'BTC/USDT', last, nowMs),
        ticker(ex, 'ETH/USDT', bear15[bear15.length - 1].close, nowMs),
        ticker(ex, 'SOL/USDT', last * 1.05, nowMs) // +5% after the close -> far beyond 0.35R
      );
    }
    p.deriv.set('BTC', { fundingRate: 0.0006, openInterestChangePct: 1, priceChangePct: 0.5 });

    const sink: string[] = [];
    const scanner = new MarketScannerService(config, store, p, silentTelegram(store, sink));
    try {
      const run = await scanner.runScanPass(nowMs);
      assert.equal(run.btcRegime, 'BULLISH');
      assert.equal(run.filteredByRegime, 2, 'ETH SHORT blocked on both exchanges');
      assert.equal(run.filteredByEntryDrift, 2, 'SOL skipped on both exchanges');
      const signals = store.querySignals({ limit: 50 });
      assert.equal(signals.length, 1, 'only one BTC signal across two exchanges');
      const btc = signals[0];
      assert.equal(btc.symbol, 'BTC/USDT');
      assert.equal(btc.exchange, 'okx');
      assert.equal(btc.scoreBreakdown.contextPenalty, 5);
      assert.equal(btc.htfConfirmation.marketContext?.btcRegime, 'BULLISH');
      assert.equal(btc.htfConfirmation.marketContext?.fundingRate, 0.0006);
      assert.equal(btc.htfConfirmation.marketContext?.penalty, 5);
      assert.ok(sink.some((t) => t.includes('YENİ SİNYAL') && t.includes('Funding')));
      assert.ok(p.derivCalls >= 1 && p.derivCalls <= 2, 'derivatives fetched once per base per pass');
    } finally {
      await scanner.shutdown();
      store.close();
    }
  });

  it('scanner: penalty mode keeps counter-regime trade only if score survives the penalty', async () => {
    const nowMs = 1_725_000_000_000;
    const config = makeTestConfig({
      enabledExchanges: ['okx'],
      enabledTimeframes: ['15m'],
      minSignalScore: 80,
      contextConfig: {
        regimeFilter: 'penalty',
        regimePenalty: 50,
        regimeExchange: 'okx',
        maxFavorableDriftR: 0,
        maxAdverseDriftR: 0,
        derivativesFilter: false,
        structureStops: true,
      },
    });
    const store = new TradePulseStore(':memory:');
    const p = new Provider();
    const end15 = nowMs - TIMEFRAME_DURATION_MS['15m'];
    p.candleMap.set('okx:BTC/USDT:4h', buildBullishBreakoutDataset('4h', nowMs - TIMEFRAME_DURATION_MS['4h']));
    p.candleMap.set('okx:ETH/USDT:15m', buildBearishBreakdownDataset('15m', end15));
    p.candleMap.set('okx:ETH/USDT:1h', buildBearishBreakdownDataset('1h', nowMs - TIMEFRAME_DURATION_MS['1h']));
    p.tickers.push(ticker('okx', 'ETH/USDT', 1, nowMs));
    const scanner = new MarketScannerService(config, store, p, silentTelegram(store));
    try {
      const run = await scanner.runScanPass(nowMs);
      assert.equal(run.filteredByContextScore, 1);
      assert.equal(store.countSignals(), 0);
    } finally {
      await scanner.shutdown();
      store.close();
    }
  });

  it('backtest: produces trades, train/test split and component diagnostics without look-ahead', () => {
    const now = 1_725_000_000_000;
    // Stitch trending + choppy regimes so the engine both fires and resolves trades
    const parts: Candle[] = [];
    const dur = TIMEFRAME_DURATION_MS['1h'];
    let t = now - 1200 * dur;
    for (const block of [
      buildBullishBreakoutDataset('1h', t + 300 * dur, 300),
      buildSidewaysChopDataset('1h', t + 600 * dur, 300),
      buildBearishBreakdownDataset('1h', t + 900 * dur, 300),
      buildBullishBreakoutDataset('1h', t + 1200 * dur, 300),
    ]) {
      const base = parts.length ? parts[parts.length - 1].close / block[0].open : 1;
      for (const c of block) {
        parts.push({
          ...c,
          open: c.open * base,
          high: c.high * base,
          low: c.low * base,
          close: c.close * base,
        });
      }
    }
    const report = runBacktest({
      candles: parts,
      timeframe: '1h',
      minScore: 70,
      trainFraction: 0.6,
      maxHoldBars: 48,
      costR: 0.05,
    });
    assert.ok(report.all.trades >= 1, 'should open at least one trade');
    assert.equal(report.all.trades, report.train.trades + report.test.trades);
    assert.ok(report.components.length === 6);
    for (const tr of report.tradeLog) {
      assert.ok(tr.exitIndex > tr.entryIndex, 'exit strictly after entry candle');
    }
  });
});
