import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { TradePulseStore } from '../src/db.js';
import { localParts, PaperAccount, PaperConfig } from '../src/paper.js';
import { TradingSignal } from '../src/types.js';

function cfg(over: Partial<PaperConfig> = {}): PaperConfig {
  return {
    enabled: true, startBalance: 300, maxOpen: 5, leverage: 3, timeframes: ['1h', '4h'], minScore: 80,
    feePct: 0.1, summaryHour: 21, summaryMinute: 30, timeZone: 'Europe/Istanbul', ...over,
  };
}

function sig(id: string, symbol: string, over: Partial<TradingSignal> = {}): TradingSignal {
  return {
    id, exchange: 'okx', symbol, rawSymbol: symbol, direction: 'LONG', timeframe: '1h', score: 85,
    scoreBreakdown: { trendAlignment: 20, momentum: 15, volumeConfirmation: 12, rsiMacdConfirmation: 13, supportResistance: 15, multiTimeframe: 10, total: 85 },
    entryPrice: 100, stopLoss: 98, takeProfit1: 102, takeProfit2: 104, takeProfit3: 106, riskRewardRatio: 3,
    status: 'ACTIVE', realizedRMultiple: null, createdAtMs: 0, candleCloseTimeMs: 0, updatedAtMs: 0,
    indicators: {} as TradingSignal['indicators'], htfConfirmation: { higherTimeframe: '4h', agreed: true, htfTrend: 'BULLISH' },
    quoteVolume24h: 1e9, ...over,
  } as TradingSignal;
}

describe('V5 paper (virtual) account', () => {
  it('opens max 5 strong signals, one per coin, sized from a 300 $ balance', async () => {
    const store = new TradePulseStore(':memory:');
    const signals = new Map<string, TradingSignal>();
    const msgs: string[] = [];
    let clock = Date.parse('2026-12-06T10:00:00Z');
    const acc = new PaperAccount(store.rawDb(), cfg(), async (t) => msgs.push(t), (id) => signals.get(id) ?? null, () => clock);
    const batch = [
      sig('a', 'BTC/USDT'), sig('a2', 'BTC/USDT', { timeframe: '4h' }), sig('b', 'ETH/USDT'), sig('c', 'SOL/USDT'),
      sig('d', 'XRP/USDT'), sig('e', 'ADA/USDT'), sig('f', 'DOGE/USDT'), sig('g', 'LINK/USDT', { score: 70 }),
      sig('h', 'AVAX/USDT', { timeframe: '15m' }),
    ];
    batch.forEach((s) => signals.set(s.id, s));
    const r = await acc.run(batch);
    assert.equal(r.opened, 5, 'max 5 open');
    const open = acc.open();
    assert.equal(new Set(open.map((t) => t.symbol)).size, 5, 'one per coin');
    assert.ok(!open.some((t) => t.symbol === 'LINK/USDT' || t.symbol === 'AVAX/USDT'), 'weak/short-tf filtered');
    assert.equal(open[0].marginUsdt, 60); // 300 / 5
    assert.equal(open[0].notionalUsdt, 180); // x3
    assert.ok(Math.abs(open[0].riskUsdt - 3.6) < 1e-9); // 2% stop * 180
    assert.ok(msgs[0].includes('SANAL İŞLEM AÇILDI'));

    // BTC hits TP1 (notify), then TP3 (close)
    const btcId = open.find((t) => t.symbol === 'BTC/USDT')!.signalId;
    signals.set(btcId, { ...signals.get(btcId)!, status: 'TP1_HIT', realizedRMultiple: 0.3333 });
    await acc.run([]);
    assert.ok(msgs.some((m) => m.includes('TP1 geldi')));
    signals.set(btcId, { ...signals.get(btcId)!, status: 'TP3_HIT', realizedRMultiple: 2 });
    // ETH stops out
    const ethId = open.find((t) => t.symbol === 'ETH/USDT')!.signalId;
    signals.set(ethId, { ...signals.get(ethId)!, status: 'STOP_LOSS_HIT', realizedRMultiple: -1 });
    const r2 = await acc.run([]);
    assert.equal(r2.closed, 2);
    // pnl: +2R*3.6 - 0.18 = 7.02 ; -1R*3.6 - 0.18 = -3.78 ; balance 300 + 3.24
    assert.ok(Math.abs(acc.balance() - 303.24) < 1e-6, `balance ${acc.balance()}`);
    assert.ok(msgs.some((m) => m.includes('SANAL İŞLEM KAPANDI') && m.includes('+7.02 $')));
    assert.ok(msgs.some((m) => m.includes('-3.78 $')));

    // freed slots get used, sized from the new balance
    const n = sig('n', 'BNB/USDT');
    signals.set('n', n);
    assert.equal((await acc.run([n])).opened, 1);
    assert.ok(Math.abs(acc.open().find((t) => t.symbol === 'BNB/USDT')!.marginUsdt - 303.24 / 5) < 1e-9);

    // daily summary: not before 21:30 Istanbul (18:30Z), once after
    clock = Date.parse('2026-12-06T18:00:00Z'); // 21:00 local
    assert.equal(await acc.maybeDailySummary(), false);
    clock = Date.parse('2026-12-06T18:31:00Z'); // 21:31 local
    assert.equal(await acc.maybeDailySummary(), true);
    assert.equal(await acc.maybeDailySummary(), false, 'only once per day');
    const summary = msgs[msgs.length - 1];
    assert.ok(summary.includes('GÜN SONU ÖZETİ') && summary.includes('2 işlem (1 kazanç, 1 kayıp)') && summary.includes('+3.24 $'));
    clock = Date.parse('2026-12-07T18:45:00Z');
    assert.equal(await acc.maybeDailySummary(), true, 'next day again');
    store.close();
  });

  it('local time helper uses Istanbul time', () => {
    const p = localParts(Date.parse('2026-12-06T18:30:00Z'), 'Europe/Istanbul');
    assert.deepEqual(p, { date: '2026-12-06', hour: 21, minute: 30 });
  });
});
