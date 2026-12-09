import { computeAtr, computeEma, computeLatestSnapshot } from './indicators.js';
import { SignalCandidate } from './scoring.js';
import { btcTrendAt, computeLabSeries, findSetup } from './strategyLab.js';
import {
  Candle,
  ScoreBreakdown,
  SignalDirection,
  SignalStatus,
  TradingSignal,
} from './types.js';

/**
 * V6 live strategy — "Trend Breakout + Chandelier trail" (chosen in the strategy lab, reports/strategy-lab.md).
 *
 * Entry (4h, on a closed candle):
 *  - established trend: EMA50 vs EMA200 on the right side, price beyond EMA200, EMA50 sloping (10 bars)
 *  - close breaks the prior 20-candle high (LONG) / low (SHORT)
 *  - altcoins never against a clear BTC 4h trend (close vs EMA50 and EMA50 slope)
 * Risk: initial stop 2 x ATR(14).
 * Exit: no fixed target. The stop trails 3 x ATR behind the best close and only moves in the trade's favour.
 *       Hard time limit 300 candles (50 days on 4h).
 * TP1/TP2/TP3 on the signal are informational milestones (2R / 4R / 6R) so the app and messages keep working.
 */

export const V6_STRATEGY = 'V6';
export const V6_TRAIL_ATR = 3;
export const V6_MAX_BARS = 300;
export const V6_MILESTONES_R = [2, 4, 6] as const;

export function isV6Signal(s: Pick<TradingSignal, 'htfConfirmation'>): boolean {
  return s.htfConfirmation?.marketContext?.strategy === V6_STRATEGY;
}

/** BTC 4h trend as used by V6 (+1 up, -1 down, 0 none) for the moment `closeTimeMs`. */
export function v6BtcTrend(btc4hCompleted: Candle[], closeTimeMs: number): number {
  if (btc4hCompleted.length < 60) return 0;
  const ema50 = computeEma(btc4hCompleted.map((c) => c.close), 50);
  return btcTrendAt(btc4hCompleted, ema50, closeTimeMs);
}

/** Evaluates the last closed candle. Returns a candidate shaped like the V5 one, or null. */
export function evaluateV6(params: {
  completed: Candle[];
  symbol: string;
  btcTrend: number | null;
}): SignalCandidate | null {
  const c = params.completed;
  if (c.length < 260) return null;
  const s = computeLabSeries(c);
  const i = c.length - 1;
  const isBtc = /^BTC\//i.test(params.symbol);
  const setup = findSetup('BREAKOUT', c, s, i, isBtc ? null : params.btcTrend);
  if (!setup) return null;
  const R = Math.abs(setup.entry - setup.stop);
  if (!(R > 0)) return null;
  const dir = setup.direction;
  const m = (k: number) => (dir === 'LONG' ? setup.entry + k * R : setup.entry - k * R);
  const snap = computeLatestSnapshot(c);
  if (!snap) return null;

  // Informational quality score (rules decide, not the score): trend strength + breakout size.
  const trendGapPct = Math.abs(s.ema50[i] - s.ema200[i]) / s.ema200[i];
  let score = 80;
  if (trendGapPct >= 0.03) score += 5;
  if (trendGapPct >= 0.08) score += 5;
  if (snap.volumeSma20 > 0 && snap.volume / snap.volumeSma20 >= 1.3) score += 5;
  if (params.btcTrend != null && ((dir === 'LONG' && params.btcTrend > 0) || (dir === 'SHORT' && params.btcTrend < 0))) score += 5;
  score = Math.min(100, score);

  const breakdown: ScoreBreakdown = {
    trendAlignment: 25,
    momentum: 20,
    volumeConfirmation: Math.min(15, score - 80),
    rsiMacdConfirmation: 15,
    supportResistance: 15,
    multiTimeframe: 10,
    total: score,
  } as ScoreBreakdown;

  return {
    direction: dir,
    score,
    breakdown,
    entryPrice: setup.entry,
    stopLoss: setup.stop,
    takeProfit1: m(V6_MILESTONES_R[0]),
    takeProfit2: m(V6_MILESTONES_R[1]),
    takeProfit3: m(V6_MILESTONES_R[2]),
    riskRewardRatio: V6_MILESTONES_R[2],
    indicators: snap,
    htfConfirmation: {
      higherTimeframe: null,
      agreed: true,
      htfTrend: dir === 'LONG' ? 'BULLISH' : 'BEARISH',
      isHighestTimeframe: true,
      confirmationNote: 'V6: trend + 20-mum kırılımı',
      htfEma50: s.ema50[i],
      htfEma200: s.ema200[i],
      htfRsi14: snap.rsi14,
    },
    candleCloseTimeMs: c[i].closeTimeMs,
    stopMethod: 'ATR',
  };
}

export interface V6TrackResult {
  closed: boolean;
  reason: 'STOP' | 'TRAIL' | 'TIME' | null;
  exitPrice: number | null;
  exitTimeMs: number | null;
  /** Realized R of the whole position when closed, otherwise R locked in by the current stop. */
  realizedR: number;
  currentStop: number;
  bestR: number;
  barsHeld: number;
}

/**
 * Stateless replay of a V6 position from its entry candle over the completed candles (same rules as the
 * strategy lab's TRAIL exit: stop checked first, gap through the stop fills at the open, trail on close).
 * `candles` must include enough history before the entry for ATR(14).
 */
export function trackV6(params: {
  direction: SignalDirection;
  entry: number;
  initialStop: number;
  entryCandleCloseMs: number;
  candles: Candle[];
  livePrice?: number | null;
  nowMs?: number;
}): V6TrackResult {
  const { direction, entry, initialStop } = params;
  const isLong = direction === 'LONG';
  const R = Math.abs(entry - initialStop);
  const toR = (p: number) => (isLong ? p - entry : entry - p) / R;
  const c = [...params.candles].sort((a, b) => a.openTimeMs - b.openTimeMs);
  const atr = computeAtr(c, 14);
  let stop = initialStop;
  let best = entry;
  let held = 0;

  const startK = c.findIndex((x) => x.openTimeMs >= params.entryCandleCloseMs - 1);
  if (startK >= 0) {
    for (let k = startK; k < c.length; k++) {
      const b = c[k];
      held++;
      const hit = isLong ? b.low <= stop : b.high >= stop;
      if (hit) {
        const gap = isLong ? b.open < stop : b.open > stop;
        const fill = gap ? b.open : stop;
        const moved = isLong ? stop > initialStop : stop < initialStop;
        return {
          closed: true,
          reason: moved ? 'TRAIL' : 'STOP',
          exitPrice: fill,
          exitTimeMs: b.closeTimeMs,
          realizedR: toR(fill),
          currentStop: stop,
          bestR: toR(best),
          barsHeld: held,
        };
      }
      best = isLong ? Math.max(best, b.close) : Math.min(best, b.close);
      const a = atr[k];
      if (Number.isFinite(a) && a > 0) {
        const trail = isLong ? best - V6_TRAIL_ATR * a : best + V6_TRAIL_ATR * a;
        stop = isLong ? Math.max(stop, trail) : Math.min(stop, trail);
      }
      if (held >= V6_MAX_BARS) {
        return {
          closed: true,
          reason: 'TIME',
          exitPrice: b.close,
          exitTimeMs: b.closeTimeMs,
          realizedR: toR(b.close),
          currentStop: stop,
          bestR: toR(best),
          barsHeld: held,
        };
      }
    }
  }
  const lp = params.livePrice;
  if (lp != null && lp > 0 && (isLong ? lp <= stop : lp >= stop)) {
    const moved = isLong ? stop > initialStop : stop < initialStop;
    return {
      closed: true,
      reason: moved ? 'TRAIL' : 'STOP',
      exitPrice: stop,
      exitTimeMs: params.nowMs ?? Date.now(),
      realizedR: toR(stop),
      currentStop: stop,
      bestR: toR(best),
      barsHeld: held,
    };
  }
  return {
    closed: false,
    reason: null,
    exitPrice: null,
    exitTimeMs: null,
    realizedR: toR(stop),
    currentStop: stop,
    bestR: toR(best),
    barsHeld: held,
  };
}

const ORDER: SignalStatus[] = ['ACTIVE', 'TP1_HIT', 'TP2_HIT'];

export interface V6Transition {
  previousStatus: SignalStatus;
  newStatus: SignalStatus;
  triggerPrice: number;
  realizedRMultiple: number;
  timestampMs: number;
  track: V6TrackResult;
}

/**
 * Turns a replay into status transitions for the stored signal.
 * Milestones: best close reaching 2R -> TP1_HIT, 4R -> TP2_HIT (informational, the stop keeps trailing).
 * Close: profit -> TP3_HIT ("closed in profit by the trailing stop"), otherwise STOP_LOSS_HIT; time limit -> EXPIRED.
 */
export function v6Transitions(signal: TradingSignal, track: V6TrackResult, nowMs: number): V6Transition[] {
  const out: V6Transition[] = [];
  let cur = signal.status;
  if (!ORDER.includes(cur)) return out;
  const push = (next: SignalStatus, price: number, r: number, ts: number) => {
    out.push({ previousStatus: cur, newStatus: next, triggerPrice: price, realizedRMultiple: round(r), timestampMs: ts, track });
    cur = next;
  };
  const R = Math.abs(signal.entryPrice - signal.stopLoss);
  const priceAt = (r: number) => (signal.direction === 'LONG' ? signal.entryPrice + r * R : signal.entryPrice - r * R);
  if (track.bestR >= V6_MILESTONES_R[0] && cur === 'ACTIVE') push('TP1_HIT', priceAt(V6_MILESTONES_R[0]), track.realizedR, nowMs);
  if (track.bestR >= V6_MILESTONES_R[1] && cur === 'TP1_HIT') push('TP2_HIT', priceAt(V6_MILESTONES_R[1]), track.realizedR, nowMs);
  if (track.closed && track.exitPrice != null) {
    const status: SignalStatus = track.reason === 'TIME' ? 'EXPIRED' : track.realizedR > 0 ? 'TP3_HIT' : 'STOP_LOSS_HIT';
    push(status, track.exitPrice, track.realizedR, track.exitTimeMs ?? nowMs);
  }
  return out;
}

function round(v: number): number {
  return Math.round(v * 10000) / 10000;
}
