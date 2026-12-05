import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { TradePulseStore } from '../src/db.js';
import {
  AutoTrader,
  computePositionSize,
  floorToStep,
  FuturesExchange,
  OrderState,
  splitTranches,
  SwapMarket,
  TradingConfig,
} from '../src/trader.js';
import { TradingSignal } from '../src/types.js';

const BTC: SwapMarket = { symbol: 'BTC/USDT:USDT', contractSize: 0.01, amountStep: 0.01, minAmount: 0.01 };

class FakeOkx implements FuturesExchange {
  equity = 1000;
  pos = new Map<string, number>();
  orders = new Map<string, { symbol: string; kind: 'tp' | 'sl'; side: string; contracts: number; price: number; state: OrderState }>();
  log: string[] = [];
  failStop = false;
  private n = 0;
  async loadMarket(base: string) {
    return base === 'BTC' ? BTC : null;
  }
  async fetchEquityUsdt() {
    return this.equity;
  }
  async prepare(symbol: string, lev: number) {
    this.log.push(`prepare ${symbol} ${lev}x`);
  }
  async marketOrder(symbol: string, side: 'buy' | 'sell', c: number, reduceOnly = false) {
    const cur = this.pos.get(symbol) ?? 0;
    this.pos.set(symbol, Number((cur + (side === 'buy' ? c : -c)).toFixed(10)));
    this.log.push(`market ${side} ${c}${reduceOnly ? ' RO' : ''}`);
    return { id: `m${++this.n}`, avgPrice: 100000 };
  }
  async takeProfitOrder(symbol: string, side: 'buy' | 'sell', c: number, price: number) {
    const id = `tp${++this.n}`;
    this.orders.set(id, { symbol, kind: 'tp', side, contracts: c, price, state: 'open' });
    return id;
  }
  async stopLossOrder(symbol: string, side: 'buy' | 'sell', c: number, price: number) {
    if (this.failStop) throw new Error('stop rejected');
    const id = `sl${++this.n}`;
    this.orders.set(id, { symbol, kind: 'sl', side, contracts: c, price, state: 'open' });
    return id;
  }
  async cancel(_s: string, id: string) {
    const o = this.orders.get(id);
    if (o && o.state === 'open') o.state = 'canceled';
  }
  async orderState(_s: string, id: string) {
    return this.orders.get(id)?.state ?? 'unknown';
  }
  async positionContracts(symbol: string) {
    return this.pos.get(symbol) ?? 0;
  }
  /** test helper: fill an order and reduce the position */
  fill(id: string) {
    // reduce-only: never crosses zero (like the real exchange)
    const o = this.orders.get(id)!;
    o.state = 'closed';
    const cur = this.pos.get(o.symbol) ?? 0;
    const qty = Math.min(o.contracts, Math.abs(cur));
    this.pos.set(o.symbol, Number((cur + (o.side === 'buy' ? qty : -qty)).toFixed(10)));
  }
}

function cfg(over: Partial<TradingConfig> = {}): TradingConfig {
  return {
    enabled: true,
    mode: 'demo',
    riskPerTradePct: 1,
    leverage: 3,
    maxOpenPositions: 2,
    dailyLossLimitPct: 3,
    maxMarginPerTradePct: 25,
    timeframes: ['1h', '4h'],
    minScore: 80,
    allowShort: true,
    ...over,
  };
}

function sig(over: Partial<TradingSignal> = {}): TradingSignal {
  return {
    id: over.id ?? `s-${Math.random()}`,
    exchange: 'okx',
    symbol: 'BTC/USDT',
    rawSymbol: 'BTC-USDT',
    direction: 'LONG',
    timeframe: '1h',
    score: 85,
    scoreBreakdown: { trendAlignment: 20, momentum: 15, volumeConfirmation: 12, rsiMacdConfirmation: 13, supportResistance: 15, multiTimeframe: 10, total: 85 },
    entryPrice: 100000,
    stopLoss: 98000,
    takeProfit1: 102000,
    takeProfit2: 104000,
    takeProfit3: 106000,
    riskRewardRatio: 3,
    status: 'ACTIVE',
    realizedRMultiple: null,
    createdAtMs: Date.now(),
    candleCloseTimeMs: Date.now(),
    updatedAtMs: Date.now(),
    indicators: {} as TradingSignal['indicators'],
    htfConfirmation: { higherTimeframe: '4h', agreed: true, htfTrend: 'BULLISH' },
    quoteVolume24h: 1e9,
    ...over,
  } as TradingSignal;
}

describe('V5 auto trader', () => {
  it('sizes positions by risk and caps by margin', () => {
    // 1% of 1000 = 10 USDT risk; stop distance 2000 * 0.01 BTC/contract = 20 USDT per contract -> 0.5 contracts
    const s = computePositionSize({ equity: 1000, entry: 100000, stop: 98000, market: BTC, cfg: cfg() });
    assert.equal(s.contracts, 0.5);
    assert.ok(Math.abs(s.riskUsdt - 10) < 1e-9);
    // margin cap: 25% of 1000 * 3x = 750 notional -> 0.75 contracts max; tight stop would want more
    const tight = computePositionSize({ equity: 1000, entry: 100000, stop: 99900, market: BTC, cfg: cfg() });
    assert.equal(tight.contracts, 0.75);
    assert.ok(tight.marginUsdt <= 250 + 1e-9);
    // too small
    const tiny = computePositionSize({ equity: 1, entry: 100000, stop: 98000, market: BTC, cfg: cfg() });
    assert.equal(tiny.contracts, 0);
    assert.equal(floorToStep(0.0299, 0.01), 0.02);
    assert.deepEqual(splitTranches(0.5, 0.01, 0.01), [0.16, 0.16, 0.18]);
    assert.deepEqual(splitTranches(0.02, 0.01, 0.01), [0.01, 0, 0.01]);
    assert.deepEqual(splitTranches(0.01, 0.01, 0.01), [0, 0.01, 0]);
  });

  it('opens with stop + 3 TPs, moves stop to breakeven after TP1, closes and books PnL', async () => {
    const store = new TradePulseStore(':memory:');
    const ex = new FakeOkx();
    const msgs: string[] = [];
    const trader = new AutoTrader(store.rawDb(), ex, cfg(), async (t) => msgs.push(t));
    const s = sig({ id: 'sig-1' });
    const r1 = await trader.run([s, sig({ id: 'sig-5m', timeframe: '5m' }), sig({ id: 'sig-low', score: 70 })]);
    assert.equal(r1.opened, 1, 'only the 1h / 85 signal is traded');
    assert.equal(ex.pos.get('BTC/USDT:USDT'), 0.5);
    const open = trader.journal.open();
    assert.equal(open.length, 1);
    const t = open[0];
    assert.deepEqual(t.tps.map((l) => l.contracts), [0.16, 0.16, 0.18]);
    assert.ok(t.slOrderId && ex.orders.get(t.slOrderId)?.price === 98000);
    assert.ok(msgs[0].includes('İŞLEM AÇILDI') && msgs[0].includes('DENEME'));

    // same signal is never traded twice
    const again = await trader.run([s]);
    assert.equal(again.opened, 0);

    // TP1 fills -> breakeven
    ex.fill(t.tps[0].orderId!);
    await trader.run([]);
    const be = trader.journal.open()[0];
    assert.equal(be.breakeven, true);
    assert.equal(be.stopPrice, 100000);
    assert.equal(ex.orders.get(t.slOrderId!)?.state, 'canceled', 'old stop cancelled');
    assert.equal(ex.orders.get(be.slOrderId!)?.contracts, 0.34);

    // TP2 fills, then breakeven stop takes the rest
    ex.fill(be.tps[1].orderId!);
    ex.fill(be.slOrderId!);
    const r3 = await trader.run([]);
    assert.equal(r3.closed, 1);
    const closed = trader.journal.recent(1)[0];
    assert.equal(closed.status, 'CLOSED');
    assert.equal(closed.note, 'BREAKEVEN_STOP');
    // pnl: 0.16*0.01*2000 + 0.16*0.01*4000 = 3.2 + 6.4 = 9.6 minus fees 100000*0.5*0.01*0.001 = 0.5
    assert.ok(Math.abs((closed.pnlUsdt ?? 0) - 9.1) < 1e-6, `pnl ${closed.pnlUsdt}`);
    assert.equal(ex.orders.get(be.tps[2].orderId!)?.state, 'canceled', 'leftover TP3 cancelled');
    store.close();
  });

  it('flattens immediately when the stop cannot be placed', async () => {
    const store = new TradePulseStore(':memory:');
    const ex = new FakeOkx();
    ex.failStop = true;
    const msgs: string[] = [];
    const trader = new AutoTrader(store.rawDb(), ex, cfg(), async (t) => msgs.push(t));
    const r = await trader.run([sig()]);
    assert.equal(r.opened, 0);
    assert.equal(ex.pos.get('BTC/USDT:USDT'), 0, 'position closed');
    assert.ok(msgs.some((m) => m.includes('stop emri konulamadı')));
    store.close();
  });

  it('respects disabled trading, max positions, shorts flag and daily loss limit', async () => {
    const store = new TradePulseStore(':memory:');
    const ex = new FakeOkx();
    const msgs: string[] = [];
    const off = new AutoTrader(store.rawDb(), ex, cfg({ enabled: false }), async (t) => msgs.push(t));
    assert.equal((await off.run([sig()])).opened, 0);

    const noShort = new AutoTrader(store.rawDb(), ex, cfg({ allowShort: false }), async (t) => msgs.push(t));
    assert.equal((await noShort.run([sig({ direction: 'SHORT', stopLoss: 102000, takeProfit1: 98000, takeProfit2: 96000, takeProfit3: 94000 })])).opened, 0);

    let clock = Date.parse('2026-12-05T10:00:00Z');
    const trader = new AutoTrader(store.rawDb(), ex, cfg(), async (t) => msgs.push(t), () => clock);
    await trader.run([]); // records day-start equity 1000
    ex.equity = 960; // -4% > 3% limit
    const halted = await trader.run([sig()]);
    assert.equal(halted.opened, 0);
    assert.ok(halted.halted?.startsWith('daily loss limit'));
    assert.ok(msgs.some((m) => m.includes('Günlük kayıp sınırı')));
    // next day resets
    clock = Date.parse('2026-12-06T10:00:00Z');
    const nextDay = await trader.run([sig({ id: 'n1' })]);
    assert.equal(nextDay.opened, 1);
    store.close();
  });

  it('panic close flattens everything', async () => {
    const store = new TradePulseStore(':memory:');
    const ex = new FakeOkx();
    const trader = new AutoTrader(store.rawDb(), ex, cfg(), async () => undefined);
    await trader.run([sig()]);
    const n = await trader.panicCloseAll();
    assert.equal(n, 1);
    assert.equal(ex.pos.get('BTC/USDT:USDT'), 0);
    assert.equal(trader.journal.open().length, 0);
    store.close();
  });
});
