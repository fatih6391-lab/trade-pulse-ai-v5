import crypto from 'node:crypto';
import type { DatabaseSync } from 'node:sqlite';
import { SignalStatus, Timeframe, TradingSignal } from './types.js';

/**
 * V5 virtual (paper) trading account — no exchange account needed.
 *
 * - Starts with a virtual balance (default 300 USDT).
 * - Opens a virtual position for every strong new signal (timeframe / score filter), max N at once,
 *   never two on the same coin.
 * - Each position uses (balance / maxOpen) as margin with the configured leverage.
 * - The result follows the signal's own outcome engine on real market candles (TP1/TP2/TP3 thirds, stop,
 *   expiry), so paper PnL = realized R x risk in USDT, minus a round-trip fee.
 * - Telegram: message on open, message on close with PnL and new balance, daily summary at a set time.
 */

export interface PaperConfig {
  enabled: boolean;
  startBalance: number;
  maxOpen: number;
  leverage: number;
  timeframes: Timeframe[];
  minScore: number;
  feePct: number; // round trip, % of notional
  summaryHour: number; // local time (Europe/Istanbul)
  summaryMinute: number;
  timeZone: string;
}

export function loadPaperConfig(env: NodeJS.ProcessEnv = process.env): PaperConfig {
  const num = (v: string | undefined, d: number, lo: number, hi: number) => {
    const n = Number(v);
    return v !== undefined && v.trim() !== '' && Number.isFinite(n) && n >= lo && n <= hi ? n : d;
  };
  const tfs = (env.PAPER_TIMEFRAMES || '1h,4h')
    .split(',')
    .map((s) => s.trim())
    .filter((s): s is Timeframe => ['5m', '15m', '1h', '4h'].includes(s));
  const [hh, mm] = (env.PAPER_SUMMARY_TIME || '21:30').split(':').map((x) => Number(x));
  return {
    enabled: (env.PAPER_TRADING || 'true').trim().toLowerCase() === 'true',
    startBalance: num(env.PAPER_START_BALANCE, 300, 10, 10_000_000),
    maxOpen: Math.round(num(env.PAPER_MAX_OPEN, 5, 1, 20)),
    leverage: Math.round(num(env.PAPER_LEVERAGE, 3, 1, 20)),
    timeframes: tfs.length ? tfs : ['1h', '4h'],
    minScore: Math.round(num(env.PAPER_MIN_SCORE, 80, 50, 100)),
    feePct: num(env.PAPER_FEE_PCT, 0.1, 0, 2),
    summaryHour: Number.isInteger(hh) && hh >= 0 && hh < 24 ? hh : 21,
    summaryMinute: Number.isInteger(mm) && mm >= 0 && mm < 60 ? mm : 30,
    timeZone: env.PAPER_TIMEZONE || 'Europe/Istanbul',
  };
}

export interface PaperTrade {
  id: string;
  signalId: string;
  symbol: string;
  direction: 'LONG' | 'SHORT';
  timeframe: string;
  score: number;
  status: 'OPEN' | 'CLOSED';
  entryPrice: number;
  stopPrice: number;
  tp3Price: number;
  marginUsdt: number;
  notionalUsdt: number;
  riskUsdt: number;
  leverage: number;
  lastSignalStatus: SignalStatus;
  openedAtMs: number;
  closedAtMs: number | null;
  result: string | null;
  realizedR: number | null;
  pnlUsdt: number | null;
}

const TERMINAL: SignalStatus[] = ['TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED'];

const RESULT_TR: Record<string, string> = {
  TP3_HIT: 'TP3 (tam hedef)',
  STOP_LOSS_HIT: 'Stop',
  EXPIRED: 'Süre doldu',
  TRAIL_PROFIT: 'İz süren stop (kârda)',
  TRAIL_STOP: 'İz süren stop',
};

const isV6 = (s: TradingSignal) => s.htfConfirmation?.marketContext?.strategy === 'V6';

const money = (n: number) => `${n >= 0 ? '+' : ''}${n.toFixed(2)} $`;

export function localParts(ms: number, timeZone: string): { date: string; hour: number; minute: number } {
  const f = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  });
  const p = Object.fromEntries(f.formatToParts(new Date(ms)).map((x) => [x.type, x.value]));
  return { date: `${p.year}-${p.month}-${p.day}`, hour: Number(p.hour), minute: Number(p.minute) };
}

export class PaperAccount {
  constructor(
    private readonly db: DatabaseSync,
    private readonly cfg: PaperConfig,
    private readonly notify: (text: string) => Promise<unknown>,
    private readonly getSignal: (id: string) => TradingSignal | null,
    private readonly now: () => number = Date.now
  ) {}

  // ---------- storage ----------
  private kvGet(k: string): string | null {
    const r = this.db.prepare('SELECT v FROM kv_store WHERE k = ?').get(k) as { v: string } | undefined;
    return r?.v ?? null;
  }
  private kvSet(k: string, v: string): void {
    this.db.prepare('INSERT INTO kv_store (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v').run(k, v);
  }

  balance(): number {
    const v = this.kvGet('paper_balance');
    if (v === null) {
      this.kvSet('paper_balance', String(this.cfg.startBalance));
      return this.cfg.startBalance;
    }
    return Number(v);
  }
  private setBalance(b: number): void {
    this.kvSet('paper_balance', b.toFixed(6));
  }

  reset(): void {
    this.db.prepare('DELETE FROM paper_trades').run();
    this.setBalance(this.cfg.startBalance);
  }

  open(): PaperTrade[] {
    return (this.db.prepare(`SELECT * FROM paper_trades WHERE status='OPEN' ORDER BY opened_at_ms`).all() as Row[]).map(mapRow);
  }
  recent(limit = 20): PaperTrade[] {
    return (this.db.prepare('SELECT * FROM paper_trades ORDER BY opened_at_ms DESC LIMIT ?').all(limit) as Row[]).map(mapRow);
  }
  closedBetween(fromMs: number, toMs: number): PaperTrade[] {
    return (
      this.db
        .prepare(`SELECT * FROM paper_trades WHERE status='CLOSED' AND closed_at_ms >= ? AND closed_at_ms < ? ORDER BY closed_at_ms`)
        .all(fromMs, toMs) as Row[]
    ).map(mapRow);
  }
  allClosed(): PaperTrade[] {
    return (this.db.prepare(`SELECT * FROM paper_trades WHERE status='CLOSED'`).all() as Row[]).map(mapRow);
  }
  private has(signalId: string): boolean {
    return !!this.db.prepare('SELECT 1 AS x FROM paper_trades WHERE signal_id = ?').get(signalId);
  }

  /** Margin currently locked in open positions. */
  lockedMargin(): number {
    return this.open().reduce((a, t) => a + t.marginUsdt, 0);
  }

  // ---------- main loop ----------
  async run(newSignals: TradingSignal[]): Promise<{ opened: number; closed: number; summarySent: boolean }> {
    let closed = 0;
    let opened = 0;
    if (!this.cfg.enabled) return { opened, closed, summarySent: false };

    // 1) settle open positions from the signal outcome engine
    for (const t of this.open()) {
      const s = this.getSignal(t.signalId);
      if (!s) continue;
      if (s.status !== t.lastSignalStatus) {
        if (TERMINAL.includes(s.status)) {
          await this.close(t, s);
          closed++;
        } else {
          this.db.prepare('UPDATE paper_trades SET last_signal_status = ? WHERE id = ?').run(s.status, t.id);
          if ((s.status === 'TP1_HIT' || s.status === 'TP2_HIT') && isV6(s)) {
            const locked = (s.realizedRMultiple ?? 0) * t.riskUsdt;
            await this.notify(
              `🧾 SANAL · ${t.symbol} ${t.direction} ${t.timeframe}: kâr ${s.status === 'TP1_HIT' ? '+2R' : '+4R'} seviyesini gördü, stop takipte (şu an en az ${money(locked)} güvende).`
            );
          } else if (s.status === 'TP1_HIT' || s.status === 'TP2_HIT') {
            await this.notify(
              `🧾 SANAL · ${t.symbol} ${t.direction} ${t.timeframe}: ${s.status === 'TP1_HIT' ? 'TP1' : 'TP2'} geldi, pozisyonun ${s.status === 'TP1_HIT' ? '1/3' : '2/3'}'ü kârla kapandı.`
            );
          }
        }
      }
    }

    // 2) open new virtual positions
    const candidates = newSignals
      .filter((s) => s.status === 'ACTIVE')
      .filter((s) => this.cfg.timeframes.includes(s.timeframe))
      .filter((s) => s.score >= this.cfg.minScore)
      .sort((a, b) => b.score - a.score);
    for (const s of candidates) {
      const openNow = this.open();
      if (openNow.length >= this.cfg.maxOpen) break;
      if (this.has(s.id)) continue;
      if (openNow.some((t) => t.symbol.toUpperCase() === s.symbol.toUpperCase())) continue;
      const balance = this.balance();
      const free = balance - this.lockedMargin();
      const margin = Math.min(balance / this.cfg.maxOpen, free);
      if (!(margin > 1)) continue;
      const notional = margin * this.cfg.leverage;
      const stopPct = Math.abs(s.entryPrice - s.stopLoss) / s.entryPrice;
      const risk = notional * stopPct;
      const t: PaperTrade = {
        id: crypto.randomUUID(),
        signalId: s.id,
        symbol: s.symbol,
        direction: s.direction,
        timeframe: s.timeframe,
        score: s.score,
        status: 'OPEN',
        entryPrice: s.entryPrice,
        stopPrice: s.stopLoss,
        tp3Price: s.takeProfit3,
        marginUsdt: margin,
        notionalUsdt: notional,
        riskUsdt: risk,
        leverage: this.cfg.leverage,
        lastSignalStatus: 'ACTIVE',
        openedAtMs: this.now(),
        closedAtMs: null,
        result: null,
        realizedR: null,
        pnlUsdt: null,
      };
      this.db
        .prepare(
          `INSERT INTO paper_trades (id, signal_id, symbol, direction, timeframe, score, status, entry_price, stop_price,
            tp3_price, margin_usdt, notional_usdt, risk_usdt, leverage, last_signal_status, opened_at_ms)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`
        )
        .run(t.id, t.signalId, t.symbol, t.direction, t.timeframe, t.score, t.status, t.entryPrice, t.stopPrice,
          t.tp3Price, t.marginUsdt, t.notionalUsdt, t.riskUsdt, t.leverage, t.lastSignalStatus, t.openedAtMs);
      opened++;
      await this.notify(
        [
          `🧾 SANAL İŞLEM AÇILDI (${this.open().length}/${this.cfg.maxOpen})`,
          `${s.symbol} ${s.direction} · ${s.timeframe} · Puan ${s.score}`,
          `Giriş: ${s.entryPrice} · Stop: ${s.stopLoss}`,
          isV6(s)
            ? 'Sabit hedef yok: stop kâr yönünde takip eder (V6)'
            : `TP1/TP2/TP3: ${s.takeProfit1} / ${s.takeProfit2} / ${s.takeProfit3}`,
          `Teminat: ${margin.toFixed(2)} $ · ${this.cfg.leverage}x → pozisyon ${notional.toFixed(2)} $`,
          `Stop olursa kayıp ≈ ${risk.toFixed(2)} $`,
        ].join('\n')
      );
    }

    // 3) daily summary
    const summarySent = await this.maybeDailySummary();
    return { opened, closed, summarySent };
  }

  private async close(t: PaperTrade, s: TradingSignal): Promise<void> {
    const r = s.realizedRMultiple ?? 0;
    const result = isV6(s) && s.status === 'TP3_HIT' ? 'TRAIL_PROFIT' : s.status;
    const fee = (t.notionalUsdt * this.cfg.feePct) / 100;
    const pnl = r * t.riskUsdt - fee;
    const newBalance = this.balance() + pnl;
    this.setBalance(newBalance);
    const closedAt = this.now();
    this.db
      .prepare(
        `UPDATE paper_trades SET status='CLOSED', last_signal_status=?, closed_at_ms=?, result=?, realized_r=?, pnl_usdt=? WHERE id=?`
      )
      .run(s.status, closedAt, result, r, pnl, t.id);
    const totalPnl = newBalance - this.cfg.startBalance;
    await this.notify(
      [
        `🧾 SANAL İŞLEM KAPANDI ${pnl >= 0 ? '🟢' : '🔴'}`,
        `${t.symbol} ${t.direction} · ${t.timeframe}`,
        `Sonuç: ${RESULT_TR[result] ?? result} (${r >= 0 ? '+' : ''}${r.toFixed(2)}R)`,
        `Kâr/Zarar: ${money(pnl)}`,
        `Bakiye: ${newBalance.toFixed(2)} $ (başlangıçtan ${money(totalPnl)})`,
      ].join('\n')
    );
  }

  /** Sends the day summary once per local day, at/after the configured time. */
  async maybeDailySummary(force = false): Promise<boolean> {
    const nowMs = this.now();
    const lp = localParts(nowMs, this.cfg.timeZone);
    const due = lp.hour > this.cfg.summaryHour || (lp.hour === this.cfg.summaryHour && lp.minute >= this.cfg.summaryMinute);
    const key = `paper_summary_sent:${lp.date}`;
    if (!force && (!due || this.kvGet(key))) return false;

    // trades closed during the local day (last 24h window ending now is close enough and timezone-safe)
    const dayStart = nowMs - 24 * 3600_000;
    const today = this.closedBetween(dayStart, nowMs + 1);
    const wins = today.filter((t) => (t.pnlUsdt ?? 0) > 0);
    const losses = today.filter((t) => (t.pnlUsdt ?? 0) <= 0);
    const dayPnl = today.reduce((a, t) => a + (t.pnlUsdt ?? 0), 0);
    const balance = this.balance();
    const all = this.allClosed();
    const allWins = all.filter((t) => (t.pnlUsdt ?? 0) > 0).length;
    const openNow = this.open();
    const lines = [
      `📊 GÜN SONU ÖZETİ · ${lp.date}`,
      `Son 24 saatte kapanan: ${today.length} işlem (${wins.length} kazanç, ${losses.length} kayıp)`,
      `Son 24 saat kâr/zarar: ${money(dayPnl)}`,
      `Bakiye: ${balance.toFixed(2)} $ (başlangıç ${this.cfg.startBalance.toFixed(0)} $, toplam ${money(balance - this.cfg.startBalance)})`,
      `Tüm zamanlar: ${all.length} işlem, kazanma %${all.length ? Math.round((allWins / all.length) * 100) : 0}`,
      `Açık pozisyon: ${openNow.length}/${this.cfg.maxOpen}${openNow.length ? ' — ' + openNow.map((t) => `${t.symbol.replace('/USDT', '')} ${t.direction}`).join(', ') : ''}`,
    ];
    for (const t of today) {
      lines.push(`• ${t.symbol.replace('/USDT', '')} ${t.direction} ${t.timeframe}: ${money(t.pnlUsdt ?? 0)} (${RESULT_TR[t.result ?? ''] ?? t.result})`);
    }
    lines.push('Not: Sanal hesap, gerçek para değildir.');
    await this.notify(lines.join('\n'));
    this.kvSet(key, '1');
    return true;
  }
}

type Row = Record<string, unknown>;
function mapRow(r: Row): PaperTrade {
  return {
    id: String(r.id),
    signalId: String(r.signal_id),
    symbol: String(r.symbol),
    direction: r.direction as 'LONG' | 'SHORT',
    timeframe: String(r.timeframe),
    score: Number(r.score),
    status: r.status as 'OPEN' | 'CLOSED',
    entryPrice: Number(r.entry_price),
    stopPrice: Number(r.stop_price),
    tp3Price: Number(r.tp3_price),
    marginUsdt: Number(r.margin_usdt),
    notionalUsdt: Number(r.notional_usdt),
    riskUsdt: Number(r.risk_usdt),
    leverage: Number(r.leverage),
    lastSignalStatus: r.last_signal_status as SignalStatus,
    openedAtMs: Number(r.opened_at_ms),
    closedAtMs: r.closed_at_ms == null ? null : Number(r.closed_at_ms),
    result: (r.result as string | null) ?? null,
    realizedR: r.realized_r == null ? null : Number(r.realized_r),
    pnlUsdt: r.pnl_usdt == null ? null : Number(r.pnl_usdt),
  };
}
