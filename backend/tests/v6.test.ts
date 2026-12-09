import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { TradePulseStore } from '../src/db.js';
import { PaperAccount } from '../src/paper.js';
import { computeLabSeries, findSetup, runLab } from '../src/strategyLab.js';
import { Candle, TradingSignal } from '../src/types.js';
import { evaluateV6, trackV6, v6Transitions } from '../src/v6Live.js';

const H4 = 4 * 3600_000;

function synth(n: number, seed: number, driftEvery = 400): Candle[] {
  let x = seed;
  const rnd = () => {
    x = (x * 16807) % 2147483647;
    return x / 2147483647;
  };
  const out: Candle[] = [];
  let p = 100;
  let drift = 0;
  for (let i = 0; i < n; i++) {
    if (i % driftEvery === 0) drift = (rnd() - 0.5) * 0.008;
    const o = p;
    p = p * (1 + drift + (rnd() - 0.5) * 0.03);
    out.push({
      openTimeMs: i * H4,
      closeTimeMs: (i + 1) * H4 - 1,
      open: o,
      high: Math.max(o, p) * (1 + rnd() * 0.006),
      low: Math.min(o, p) * (1 - rnd() * 0.006),
      close: p,
      volume: 100 + rnd() * 100,
    } as Candle);
  }
  return out;
}

describe('V6 live strategy', () => {
  it('live trailing tracker reproduces the backtest TRAIL exit exactly', () => {
    let checked = 0;
    for (const seed of [3, 7, 11]) {
      const c = synth(3000, seed);
      const trades = runLab({
        symbol: 'ETH/USDT',
        candles: c,
        variant: { entry: 'BREAKOUT', exit: 'TRAIL', regime: 'none' },
        roundTripCostPct: 0,
      });
      const s = computeLabSeries(c);
      for (const t of trades) {
        const i = c.findIndex((x) => x.closeTimeMs === t.entryTimeMs);
        const setup = findSetup('BREAKOUT', c, s, i, null)!;
        const exitIdx = c.findIndex((x) => x.closeTimeMs === t.exitTimeMs);
        const tr = trackV6({
          direction: setup.direction,
          entry: setup.entry,
          initialStop: setup.stop,
          entryCandleCloseMs: c[i].closeTimeMs,
          candles: c.slice(0, exitIdx + 1),
        });
        assert.equal(tr.closed, true);
        assert.ok(Math.abs(tr.realizedR - t.grossR) < 1e-9, `R mismatch ${tr.realizedR} vs ${t.grossR}`);
        // one candle earlier the position must still be open
        const before = trackV6({
          direction: setup.direction,
          entry: setup.entry,
          initialStop: setup.stop,
          entryCandleCloseMs: c[i].closeTimeMs,
          candles: c.slice(0, exitIdx),
        });
        assert.equal(before.closed, false);
        checked++;
      }
    }
    assert.ok(checked > 20, `only ${checked} trades checked`);
  });

  it('evaluateV6 fires exactly where the lab entry rule fires, with 2 ATR stop and 2R/4R/6R milestones', () => {
    const c = synth(1500, 5);
    const s = computeLabSeries(c);
    let fired = 0;
    for (let i = 300; i < c.length; i += 1) {
      const cand = evaluateV6({ completed: c.slice(0, i + 1), symbol: 'SOL/USDT', btcTrend: null });
      const setup = findSetup('BREAKOUT', c, s, i, null);
      assert.equal(!!cand, !!setup, `bar ${i}`);
      if (cand && setup) {
        fired++;
        assert.equal(cand.direction, setup.direction);
        const R = Math.abs(cand.entryPrice - cand.stopLoss);
        assert.ok(Math.abs(Math.abs(cand.takeProfit3 - cand.entryPrice) - 6 * R) < 1e-9);
        assert.ok(cand.score >= 80 && cand.score <= 100);
      }
      if (fired > 15) break;
    }
    assert.ok(fired > 0);
  });

  it('BTC alignment blocks altcoin trades against a clear BTC trend', () => {
    const c = synth(1500, 5);
    const s = computeLabSeries(c);
    for (let i = 300; i < c.length; i++) {
      const setup = findSetup('BREAKOUT', c, s, i, null);
      if (!setup) continue;
      const against = setup.direction === 'LONG' ? -1 : 1;
      assert.equal(evaluateV6({ completed: c.slice(0, i + 1), symbol: 'SOL/USDT', btcTrend: against }), null);
      assert.ok(evaluateV6({ completed: c.slice(0, i + 1), symbol: 'BTC/USDT', btcTrend: against }));
      return;
    }
    assert.fail('no setup found');
  });

  it('transitions: +2R milestone, then trailing-stop profit closes as TP3_HIT with the real R', () => {
    const signal = {
      id: 'x', status: 'ACTIVE', direction: 'LONG', entryPrice: 100, stopLoss: 90,
    } as TradingSignal;
    const open = v6Transitions(signal, { closed: false, reason: null, exitPrice: null, exitTimeMs: null, realizedR: 0.4, currentStop: 104, bestR: 2.6, barsHeld: 10 }, 1);
    assert.deepEqual(open.map((t) => t.newStatus), ['TP1_HIT']);
    const closed = v6Transitions({ ...signal, status: 'TP1_HIT' }, { closed: true, reason: 'TRAIL', exitPrice: 112, exitTimeMs: 5, realizedR: 1.2, currentStop: 112, bestR: 3, barsHeld: 20 }, 9);
    assert.deepEqual(closed.map((t) => [t.newStatus, t.realizedRMultiple]), [['TP3_HIT', 1.2]]);
    const lost = v6Transitions(signal, { closed: true, reason: 'STOP', exitPrice: 90, exitTimeMs: 5, realizedR: -1, currentStop: 90, bestR: 0.3, barsHeld: 3 }, 9);
    assert.deepEqual(lost.map((t) => t.newStatus), ['STOP_LOSS_HIT']);
  });

  it('paper account books V6 trailing exits with their R and a clear Turkish message', async () => {
    const store = new TradePulseStore(':memory:');
    const msgs: string[] = [];
    const s: TradingSignal = {
      id: 'v6a', exchange: 'okx', symbol: 'ETH/USDT', rawSymbol: 'ETH-USDT', direction: 'LONG', timeframe: '4h', score: 90,
      scoreBreakdown: { trendAlignment: 25, momentum: 20, volumeConfirmation: 10, rsiMacdConfirmation: 15, supportResistance: 15, multiTimeframe: 10, total: 90 },
      entryPrice: 100, stopLoss: 95, takeProfit1: 110, takeProfit2: 120, takeProfit3: 130, riskRewardRatio: 6,
      status: 'ACTIVE', realizedRMultiple: null, createdAtMs: 0, candleCloseTimeMs: 0, updatedAtMs: 0,
      indicators: {} as TradingSignal['indicators'],
      htfConfirmation: {
        higherTimeframe: null, agreed: true, htfTrend: 'BULLISH', isHighestTimeframe: true,
        marketContext: { btcRegime: 'BULLISH', fundingRate: null, openInterestChangePct: null, priceChangePctSameWindow: null, entryDriftR: null, stopMethod: 'ATR', penalty: 0, notes: [], strategy: 'V6' },
      },
      quoteVolume24h: 1e9,
    };
    let cur = s;
    const paper = new PaperAccount(
      store.rawDb(),
      { enabled: true, startBalance: 300, maxOpen: 5, leverage: 3, timeframes: ['4h'], minScore: 80, feePct: 0, summaryHour: 23, summaryMinute: 59, timeZone: 'Europe/Istanbul' },
      async (t) => { msgs.push(t); },
      () => cur,
      () => Date.parse('2026-12-09T10:00:00Z')
    );
    await paper.run([s]);
    assert.match(msgs[0], /Sabit hedef yok/);
    cur = { ...s, status: 'TP3_HIT', realizedRMultiple: 2.5 };
    await paper.run([]);
    const last = msgs[msgs.length - 1];
    assert.match(last, /İz süren stop \(kârda\)/);
    // margin 60 $, 3x -> 180 $ notional, stop 5% -> risk 9 $, 2.5R -> +22.50 $
    assert.match(last, /\+22\.50 \$/);
    assert.ok(Math.abs(paper.balance() - 322.5) < 1e-6);
  });
});

describe('V6 scanner end-to-end', () => {
  it('scans 4h only, emits a V6 signal on a breakout and closes it with the trailing tracker', async () => {
    const { loadConfig } = await import('../src/config.js');
    const { MarketScannerService } = await import('../src/scanner.js');
    const { TelegramNotifier } = await import('../src/telegram.js');
    const base = synth(3000, 7);
    const trades = runLab({ symbol: 'BTC/USDT', candles: base, variant: { entry: 'BREAKOUT', exit: 'TRAIL', regime: 'none' }, roundTripCostPct: 0 });
    const t = trades.find((x) => base.findIndex((c) => c.closeTimeMs === x.entryTimeMs) > 450)!;
    const i = base.findIndex((c) => c.closeTimeMs === t.entryTimeMs);
    const exitIdx = base.findIndex((c) => c.closeTimeMs === t.exitTimeMs);

    const config = loadConfig({ NODE_ENV: 'test', ENABLED_EXCHANGES: 'okx', ENABLED_TIMEFRAMES: '1h,4h', TELEGRAM_BOT_TOKEN: '1:x', TELEGRAM_CHAT_ID: '1', MIN_QUOTE_VOLUME_USDT: '100000' }, false);
    assert.equal(config.strategy, 'v6');
    assert.deepEqual(config.enabledTimeframes, ['4h']);
    const store = new TradePulseStore(':memory:');
    const sent: string[] = [];
    const telegram = new TelegramNotifier(store, '1:x', '1', async (_u, body) => {
      sent.push(String(body.text));
      return { ok: true, status: 200 };
    });
    let upto = i;
    const fetched: string[] = [];
    const provider = {
      async fetchSpotTickers() {
        const p = base[upto].close;
        return {
          tickers: [{ exchange: 'okx', symbol: 'BTC/USDT', rawSymbol: 'BTC-USDT', baseAsset: 'BTC', quoteAsset: 'USDT', lastPrice: p, priceChangePercent24h: 0, high24h: p, low24h: p, quoteVolume24h: 1e9, timestampMs: 0 }],
          health: { exchange: 'okx', state: 'CONNECTED', latencyMs: 1, discoveredUsdtPairs: 1, liquidUsdtPairs: 1, lastCheckedMs: 0, errorMessage: null },
        };
      },
      async fetchCandles(_e: string, sym: string, tf: string, limit = 260) {
        fetched.push(tf);
        return base.slice(Math.max(0, upto + 1 - limit), upto + 1);
      },
    };
    const scanner = new MarketScannerService(config, store, provider as never, telegram);
    await scanner.runScanPass(base[i].closeTimeMs + 60_000);
    assert.ok(fetched.every((tf) => tf === '4h'));
    const open = store.getOpenSignals();
    assert.equal(open.length, 1);
    assert.equal(open[0].htfConfirmation.marketContext?.strategy, 'V6');
    assert.match(sent[0], /V6 — YENİ SİNYAL/);

    upto = exitIdx;
    await scanner.runScanPass(base[exitIdx].closeTimeMs + 60_000);
    const done = store.getSignalById(open[0].id)!;
    assert.ok(['TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED'].includes(done.status), done.status);
    assert.ok(Math.abs((done.realizedRMultiple ?? 0) - t.grossR) < 1e-3, `${done.realizedRMultiple} vs ${t.grossR}`);
    assert.match(sent[sent.length - 1], /TRADE PULSE AI V6/);
  });
});
