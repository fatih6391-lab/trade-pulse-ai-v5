import crypto from 'node:crypto';
import type { DatabaseSync } from 'node:sqlite';
import { SignalDirection, Timeframe, TradingSignal } from './types.js';

/**
 * V5 automatic futures trading (OKX USDT perpetual swaps).
 *
 * Safety model:
 * - Every entry is immediately protected by an exchange-side stop-loss (reduce-only). If the stop cannot be
 *   placed, the position is closed at market right away.
 * - Take-profits are reduce-only limit orders resting on the exchange (1/3 at TP1, TP2, TP3).
 * - After TP1 fills, the stop is moved to the entry price (breakeven) for the remaining size.
 * - Risk per trade is a fixed % of equity; position margin per trade is capped; max open positions and a
 *   daily loss limit stop new entries. Demo (simulated) mode is the default.
 */

export type TradeMode = 'demo' | 'live';

export interface TradingConfig {
  enabled: boolean;
  mode: TradeMode;
  riskPerTradePct: number; // e.g. 1 = 1% of equity lost if stop is hit
  leverage: number; // isolated leverage (capped at 10)
  maxOpenPositions: number;
  dailyLossLimitPct: number; // stop opening new trades after this daily loss
  maxMarginPerTradePct: number; // margin used per trade, % of equity
  timeframes: Timeframe[];
  minScore: number;
  allowShort: boolean;
}

export function loadTradingConfig(env: NodeJS.ProcessEnv = process.env): TradingConfig {
  const num = (v: string | undefined, d: number, lo: number, hi: number) => {
    const n = Number(v);
    return Number.isFinite(n) && n >= lo && n <= hi ? n : d;
  };
  const tfs = (env.TRADE_TIMEFRAMES || '1h,4h')
    .split(',')
    .map((s) => s.trim())
    .filter((s): s is Timeframe => ['5m', '15m', '1h', '4h'].includes(s));
  return {
    enabled: (env.TRADING_ENABLED || 'false').trim().toLowerCase() === 'true',
    mode: (env.TRADING_MODE || 'demo').trim().toLowerCase() === 'live' ? 'live' : 'demo',
    riskPerTradePct: num(env.RISK_PER_TRADE_PCT, 1, 0.1, 5),
    leverage: Math.round(num(env.LEVERAGE, 3, 1, 10)),
    maxOpenPositions: Math.round(num(env.MAX_OPEN_POSITIONS, 3, 1, 10)),
    dailyLossLimitPct: num(env.DAILY_LOSS_LIMIT_PCT, 3, 0.5, 20),
    maxMarginPerTradePct: num(env.MAX_MARGIN_PER_TRADE_PCT, 25, 5, 100),
    timeframes: tfs.length ? tfs : ['1h', '4h'],
    minScore: Math.round(num(env.TRADE_MIN_SCORE, 80, 50, 100)),
    allowShort: (env.TRADE_ALLOW_SHORT || 'true').trim().toLowerCase() === 'true',
  };
}

// ---------------------------------------------------------------------------------------------
// Exchange adapter (implemented with ccxt in okxFutures.ts; faked in tests)
// ---------------------------------------------------------------------------------------------

export interface SwapMarket {
  symbol: string; // e.g. BTC/USDT:USDT
  contractSize: number; // base units per contract
  amountStep: number; // contract step
  minAmount: number; // min contracts
}

export type OrderState = 'open' | 'closed' | 'canceled' | 'unknown';

export interface FuturesExchange {
  loadMarket(baseAsset: string): Promise<SwapMarket | null>;
  fetchEquityUsdt(): Promise<number>;
  prepare(symbol: string, leverage: number): Promise<void>;
  marketOrder(symbol: string, side: 'buy' | 'sell', contracts: number, reduceOnly?: boolean): Promise<{ id: string; avgPrice: number | null }>;
  takeProfitOrder(symbol: string, side: 'buy' | 'sell', contracts: number, price: number): Promise<string>;
  stopLossOrder(symbol: string, side: 'buy' | 'sell', contracts: number, triggerPrice: number): Promise<string>;
  cancel(symbol: string, id: string, isStop: boolean): Promise<void>;
  orderState(symbol: string, id: string): Promise<OrderState>;
  /** Signed open contracts (+ long, - short, 0 none). */
  positionContracts(symbol: string): Promise<number>;
  close?(): Promise<void>;
}

// ---------------------------------------------------------------------------------------------
// Pure sizing helpers
// ---------------------------------------------------------------------------------------------

export function floorToStep(value: number, step: number): number {
  if (!(step > 0)) return value;
  const n = Math.floor(value / step + 1e-9);
  return Number((n * step).toFixed(10));
}

export interface SizingResult {
  contracts: number;
  riskUsdt: number;
  notionalUsdt: number;
  marginUsdt: number;
  reason?: string;
}

export function computePositionSize(params: {
  equity: number;
  entry: number;
  stop: number;
  market: SwapMarket;
  cfg: Pick<TradingConfig, 'riskPerTradePct' | 'leverage' | 'maxMarginPerTradePct'>;
}): SizingResult {
  const { equity, entry, stop, market, cfg } = params;
  const stopDist = Math.abs(entry - stop);
  if (!(equity > 0) || !(entry > 0) || !(stopDist > 0) || !(market.contractSize > 0)) {
    return { contracts: 0, riskUsdt: 0, notionalUsdt: 0, marginUsdt: 0, reason: 'invalid inputs' };
  }
  const riskBudget = (equity * cfg.riskPerTradePct) / 100;
  let contracts = riskBudget / (stopDist * market.contractSize);
  // margin cap
  const maxNotional = ((equity * cfg.maxMarginPerTradePct) / 100) * cfg.leverage;
  const maxByMargin = maxNotional / (entry * market.contractSize);
  if (contracts > maxByMargin) contracts = maxByMargin;
  contracts = floorToStep(contracts, market.amountStep);
  if (contracts < market.minAmount) {
    return { contracts: 0, riskUsdt: 0, notionalUsdt: 0, marginUsdt: 0, reason: 'position below exchange minimum' };
  }
  const notional = contracts * market.contractSize * entry;
  return {
    contracts,
    riskUsdt: contracts * market.contractSize * stopDist,
    notionalUsdt: notional,
    marginUsdt: notional / cfg.leverage,
  };
}

/** Splits contracts into 3 take-profit tranches respecting the step; returns [] parts that are 0 removed. */
export function splitTranches(contracts: number, step: number, minAmount: number): number[] {
  const third = floorToStep(contracts / 3, step);
  if (third >= minAmount) {
    const last = Number((contracts - third * 2).toFixed(10));
    return [third, third, last];
  }
  const half = floorToStep(contracts / 2, step);
  if (half >= minAmount) {
    return [half, 0, Number((contracts - half).toFixed(10))];
  }
  return [0, contracts, 0];
}

// ---------------------------------------------------------------------------------------------
// Journal
// ---------------------------------------------------------------------------------------------

export interface TpLeg {
  price: number;
  contracts: number;
  orderId: string | null;
  filled: boolean;
}

export interface TradeRow {
  id: string;
  signalId: string;
  mode: TradeMode;
  symbol: string;
  swapSymbol: string;
  direction: SignalDirection;
  timeframe: string;
  status: 'OPEN' | 'CLOSED';
  entryPrice: number;
  stopPrice: number;
  contracts: number;
  contractSize: number;
  leverage: number;
  tps: TpLeg[];
  slOrderId: string | null;
  breakeven: boolean;
  openedAtMs: number;
  closedAtMs: number | null;
  pnlUsdt: number | null;
  note: string | null;
}

export class TradeJournal {
  constructor(private readonly db: DatabaseSync) {}

  insert(t: TradeRow): void {
    this.db
      .prepare(
        `INSERT INTO trades (id, signal_id, mode, symbol, swap_symbol, direction, timeframe, status, entry_price,
          stop_price, contracts, contract_size, leverage, tp_json, sl_order_id, breakeven, opened_at_ms, closed_at_ms,
          pnl_usdt, note) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`
      )
      .run(
        t.id, t.signalId, t.mode, t.symbol, t.swapSymbol, t.direction, t.timeframe, t.status, t.entryPrice,
        t.stopPrice, t.contracts, t.contractSize, t.leverage, JSON.stringify(t.tps), t.slOrderId,
        t.breakeven ? 1 : 0, t.openedAtMs, t.closedAtMs, t.pnlUsdt, t.note
      );
  }

  update(t: TradeRow): void {
    this.db
      .prepare(
        `UPDATE trades SET status=?, stop_price=?, tp_json=?, sl_order_id=?, breakeven=?, closed_at_ms=?, pnl_usdt=?, note=?
         WHERE id=?`
      )
      .run(
        t.status, t.stopPrice, JSON.stringify(t.tps), t.slOrderId, t.breakeven ? 1 : 0, t.closedAtMs, t.pnlUsdt,
        t.note, t.id
      );
  }

  hasSignal(signalId: string): boolean {
    const r = this.db.prepare('SELECT 1 AS x FROM trades WHERE signal_id = ?').get(signalId);
    return !!r;
  }

  open(): TradeRow[] {
    return (this.db.prepare(`SELECT * FROM trades WHERE status = 'OPEN' ORDER BY opened_at_ms`).all() as Row[]).map(map);
  }

  recent(limit = 20): TradeRow[] {
    return (this.db.prepare('SELECT * FROM trades ORDER BY opened_at_ms DESC LIMIT ?').all(limit) as Row[]).map(map);
  }

  closedPnlSince(sinceMs: number, mode: TradeMode): number {
    const r = this.db
      .prepare(`SELECT COALESCE(SUM(pnl_usdt),0) AS s FROM trades WHERE status='CLOSED' AND closed_at_ms >= ? AND mode = ?`)
      .get(sinceMs, mode) as { s: number };
    return Number(r?.s ?? 0);
  }

  getKv(k: string): string | null {
    const r = this.db.prepare('SELECT v FROM kv_store WHERE k = ?').get(k) as { v: string } | undefined;
    return r?.v ?? null;
  }

  setKv(k: string, v: string): void {
    this.db.prepare('INSERT INTO kv_store (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v').run(k, v);
  }
}

type Row = Record<string, unknown>;
function map(r: Row): TradeRow {
  return {
    id: String(r.id),
    signalId: String(r.signal_id),
    mode: r.mode as TradeMode,
    symbol: String(r.symbol),
    swapSymbol: String(r.swap_symbol),
    direction: r.direction as SignalDirection,
    timeframe: String(r.timeframe),
    status: r.status as 'OPEN' | 'CLOSED',
    entryPrice: Number(r.entry_price),
    stopPrice: Number(r.stop_price),
    contracts: Number(r.contracts),
    contractSize: Number(r.contract_size),
    leverage: Number(r.leverage),
    tps: JSON.parse(String(r.tp_json)) as TpLeg[],
    slOrderId: (r.sl_order_id as string | null) ?? null,
    breakeven: Number(r.breakeven) === 1,
    openedAtMs: Number(r.opened_at_ms),
    closedAtMs: r.closed_at_ms == null ? null : Number(r.closed_at_ms),
    pnlUsdt: r.pnl_usdt == null ? null : Number(r.pnl_usdt),
    note: (r.note as string | null) ?? null,
  };
}

// ---------------------------------------------------------------------------------------------
// Trader
// ---------------------------------------------------------------------------------------------

export interface TraderRunResult {
  opened: number;
  managed: number;
  closed: number;
  skipped: string[];
  errors: string[];
  equity: number | null;
  halted: string | null;
}

const fmt = (n: number, d = 2) => (Number.isFinite(n) ? n.toFixed(d) : '—');

export class AutoTrader {
  readonly journal: TradeJournal;

  constructor(
    db: DatabaseSync,
    private readonly ex: FuturesExchange,
    private readonly cfg: TradingConfig,
    private readonly notify: (text: string) => Promise<unknown>,
    private readonly now: () => number = Date.now
  ) {
    this.journal = new TradeJournal(db);
  }

  private modeTag(): string {
    return this.cfg.mode === 'demo' ? '🧪 DENEME' : '💰 GERÇEK';
  }

  /** Called once per scan pass with the signals generated in that pass. */
  async run(newSignals: TradingSignal[]): Promise<TraderRunResult> {
    const res: TraderRunResult = { opened: 0, managed: 0, closed: 0, skipped: [], errors: [], equity: null, halted: null };

    // 1) Manage open positions (always, even when trading is disabled)
    for (const t of this.journal.open()) {
      try {
        const closed = await this.manage(t);
        res.managed++;
        if (closed) res.closed++;
      } catch (e) {
        res.errors.push(`${t.symbol}: ${errMsg(e)}`);
      }
    }

    if (!this.cfg.enabled) {
      res.halted = 'trading disabled';
      return res;
    }

    // 2) Daily loss limit
    let equity: number;
    try {
      equity = await this.ex.fetchEquityUsdt();
      res.equity = equity;
    } catch (e) {
      res.errors.push(`balance: ${errMsg(e)}`);
      return res;
    }
    const dayKey = `day_start_equity:${this.cfg.mode}:${new Date(this.now()).toISOString().slice(0, 10)}`;
    let dayStart = Number(this.journal.getKv(dayKey));
    if (!(dayStart > 0)) {
      dayStart = equity;
      this.journal.setKv(dayKey, String(equity));
    }
    const dayLossPct = ((dayStart - equity) / dayStart) * 100;
    if (dayLossPct >= this.cfg.dailyLossLimitPct) {
      res.halted = `daily loss limit (${fmt(dayLossPct)}%)`;
      const warnKey = `halt_notified:${dayKey}`;
      if (!this.journal.getKv(warnKey)) {
        this.journal.setKv(warnKey, '1');
        await this.notify(
          `${this.modeTag()} ⛔ Günlük kayıp sınırı aşıldı (-%${fmt(dayLossPct)}). Bugün yeni işlem açılmayacak.`
        );
      }
      return res;
    }

    // 3) Open new trades
    const candidates = newSignals
      .filter((s) => s.status === 'ACTIVE')
      .filter((s) => this.cfg.timeframes.includes(s.timeframe))
      .filter((s) => s.score >= this.cfg.minScore)
      .filter((s) => this.cfg.allowShort || s.direction === 'LONG')
      // V6 signals need a trailing-stop order manager; the real-exchange trader only handles V5 fixed targets.
      .filter((s) => s.htfConfirmation?.marketContext?.strategy !== 'V6')
      .sort((a, b) => b.score - a.score);

    for (const s of candidates) {
      const open = this.journal.open();
      if (open.length >= this.cfg.maxOpenPositions) {
        res.skipped.push(`${s.symbol}: max open positions`);
        continue;
      }
      if (this.journal.hasSignal(s.id)) continue;
      if (open.some((t) => t.symbol.toUpperCase() === s.symbol.toUpperCase())) {
        res.skipped.push(`${s.symbol}: already in a position`);
        continue;
      }
      try {
        const ok = await this.openTrade(s, equity);
        if (ok) res.opened++;
        else res.skipped.push(`${s.symbol}: not tradable / too small`);
      } catch (e) {
        res.errors.push(`${s.symbol}: ${errMsg(e)}`);
      }
    }
    return res;
  }

  private async openTrade(s: TradingSignal, equity: number): Promise<boolean> {
    const base = s.symbol.split('/')[0];
    const market = await this.ex.loadMarket(base);
    if (!market) return false;
    const size = computePositionSize({ equity, entry: s.entryPrice, stop: s.stopLoss, market, cfg: this.cfg });
    if (size.contracts <= 0) return false;

    const side: 'buy' | 'sell' = s.direction === 'LONG' ? 'buy' : 'sell';
    const closeSide: 'buy' | 'sell' = side === 'buy' ? 'sell' : 'buy';

    await this.ex.prepare(market.symbol, this.cfg.leverage);
    const entryOrder = await this.ex.marketOrder(market.symbol, side, size.contracts);
    const entryPrice = entryOrder.avgPrice && entryOrder.avgPrice > 0 ? entryOrder.avgPrice : s.entryPrice;

    // Stop-loss first. If it fails, flatten immediately.
    let slId: string;
    try {
      slId = await this.ex.stopLossOrder(market.symbol, closeSide, size.contracts, s.stopLoss);
    } catch (e) {
      try {
        await this.ex.marketOrder(market.symbol, closeSide, size.contracts, true);
      } catch {
        /* reported below */
      }
      await this.notify(
        `${this.modeTag()} ⚠️ ${s.symbol}: stop emri konulamadı, pozisyon güvenlik için hemen kapatıldı. (${errMsg(e)})`
      );
      return false;
    }

    const legs = splitTranches(size.contracts, market.amountStep, market.minAmount);
    const tpPrices = [s.takeProfit1, s.takeProfit2, s.takeProfit3];
    const tps: TpLeg[] = [];
    for (let i = 0; i < 3; i++) {
      if (legs[i] <= 0) {
        tps.push({ price: tpPrices[i], contracts: 0, orderId: null, filled: false });
        continue;
      }
      let id: string | null = null;
      try {
        id = await this.ex.takeProfitOrder(market.symbol, closeSide, legs[i], tpPrices[i]);
      } catch {
        id = null; // stop still protects the position; TP can be missing
      }
      tps.push({ price: tpPrices[i], contracts: legs[i], orderId: id, filled: false });
    }

    const trade: TradeRow = {
      id: crypto.randomUUID(),
      signalId: s.id,
      mode: this.cfg.mode,
      symbol: s.symbol,
      swapSymbol: market.symbol,
      direction: s.direction,
      timeframe: s.timeframe,
      status: 'OPEN',
      entryPrice,
      stopPrice: s.stopLoss,
      contracts: size.contracts,
      contractSize: market.contractSize,
      leverage: this.cfg.leverage,
      tps,
      slOrderId: slId,
      breakeven: false,
      openedAtMs: this.now(),
      closedAtMs: null,
      pnlUsdt: null,
      note: null,
    };
    this.journal.insert(trade);

    await this.notify(
      [
        `${this.modeTag()} ✅ İŞLEM AÇILDI`,
        `${s.symbol} ${s.direction} · ${s.timeframe} · Puan ${s.score}`,
        `Giriş: ${entryPrice} · Kaldıraç ${this.cfg.leverage}x (izole)`,
        `Büyüklük: ${size.contracts} kontrat ≈ ${fmt(size.notionalUsdt)} USDT (teminat ${fmt(size.marginUsdt)})`,
        `Stop: ${s.stopLoss} → risk ≈ ${fmt(size.riskUsdt)} USDT (%${fmt(this.cfg.riskPerTradePct, 1)})`,
        `TP1/TP2/TP3: ${s.takeProfit1} / ${s.takeProfit2} / ${s.takeProfit3}`,
      ].join('\n')
    );
    return true;
  }

  /** Returns true when the trade got closed in this call. */
  async manage(t: TradeRow): Promise<boolean> {
    const pos = await this.ex.positionContracts(t.swapSymbol);
    const closeSide: 'buy' | 'sell' = t.direction === 'LONG' ? 'sell' : 'buy';

    // update TP fills
    for (const leg of t.tps) {
      if (leg.orderId && !leg.filled) {
        const st = await this.ex.orderState(t.swapSymbol, leg.orderId);
        if (st === 'closed') leg.filled = true;
      }
    }

    if (Math.abs(pos) < 1e-12) {
      // position gone: cancel leftovers, estimate PnL
      for (const leg of t.tps) {
        if (leg.orderId && !leg.filled) await this.ex.cancel(t.swapSymbol, leg.orderId, false).catch(() => undefined);
      }
      if (t.slOrderId) await this.ex.cancel(t.swapSymbol, t.slOrderId, true).catch(() => undefined);
      const dir = t.direction === 'LONG' ? 1 : -1;
      let pnl = 0;
      let remaining = t.contracts;
      for (const leg of t.tps) {
        if (leg.filled) {
          pnl += (leg.price - t.entryPrice) * dir * leg.contracts * t.contractSize;
          remaining -= leg.contracts;
        }
      }
      if (remaining > 1e-12) pnl += (t.stopPrice - t.entryPrice) * dir * remaining * t.contractSize;
      // fees ~0.05% taker on entry+exit notional
      pnl -= t.entryPrice * t.contracts * t.contractSize * 0.001;
      t.status = 'CLOSED';
      t.closedAtMs = this.now();
      t.pnlUsdt = Number(pnl.toFixed(4));
      const filledCount = t.tps.filter((l) => l.filled).length;
      t.note = filledCount === 3 ? 'TP3' : remaining > 1e-12 ? (t.breakeven ? 'BREAKEVEN_STOP' : 'STOP') : `TP${filledCount}`;
      this.journal.update(t);
      await this.notify(
        [
          `${this.modeTag()} ${t.pnlUsdt >= 0 ? '🟢' : '🔴'} İŞLEM KAPANDI`,
          `${t.symbol} ${t.direction} · ${t.timeframe}`,
          `Sonuç: ${t.note} · yaklaşık ${t.pnlUsdt >= 0 ? '+' : ''}${fmt(t.pnlUsdt)} USDT`,
        ].join('\n')
      );
      return true;
    }

    // TP1 filled -> move stop to breakeven for the remaining size
    if (!t.breakeven && t.tps[0]?.filled) {
      const remaining = Math.abs(pos);
      try {
        const newSl = await this.ex.stopLossOrder(t.swapSymbol, closeSide, remaining, t.entryPrice);
        if (t.slOrderId) await this.ex.cancel(t.swapSymbol, t.slOrderId, true).catch(() => undefined);
        t.slOrderId = newSl;
        t.stopPrice = t.entryPrice;
        t.breakeven = true;
        this.journal.update(t);
        await this.notify(`${this.modeTag()} 🔒 ${t.symbol}: TP1 geldi, stop girişe (${t.entryPrice}) çekildi.`);
      } catch (e) {
        await this.notify(`${this.modeTag()} ⚠️ ${t.symbol}: stop girişe çekilemedi, eski stop duruyor. (${errMsg(e)})`);
      }
    } else {
      this.journal.update(t);
    }
    return false;
  }

  /** Emergency: close every open trade at market and cancel its orders. */
  async panicCloseAll(): Promise<number> {
    let n = 0;
    for (const t of this.journal.open()) {
      const closeSide: 'buy' | 'sell' = t.direction === 'LONG' ? 'sell' : 'buy';
      for (const leg of t.tps) {
        if (leg.orderId && !leg.filled) await this.ex.cancel(t.swapSymbol, leg.orderId, false).catch(() => undefined);
      }
      if (t.slOrderId) await this.ex.cancel(t.swapSymbol, t.slOrderId, true).catch(() => undefined);
      const pos = await this.ex.positionContracts(t.swapSymbol).catch(() => 0);
      if (Math.abs(pos) > 0) await this.ex.marketOrder(t.swapSymbol, closeSide, Math.abs(pos), true);
      t.status = 'CLOSED';
      t.closedAtMs = this.now();
      t.note = 'PANIC_CLOSE';
      this.journal.update(t);
      n++;
    }
    await this.notify(`${this.modeTag()} 🛑 ACİL KAPATMA: ${n} pozisyon kapatıldı.`);
    return n;
  }
}

function errMsg(e: unknown): string {
  return (e instanceof Error ? e.message : String(e)).slice(0, 200);
}
