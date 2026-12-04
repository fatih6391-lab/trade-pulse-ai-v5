import { classifyRegime, conflictsWithRegime } from './context.js';
import { MIN_CANDLES_REQUIRED } from './indicators.js';
import { computeRoundTripCostInR } from './performance.js';
import {
  buildTradingSignal,
  evaluateCompletedCandles,
  evaluateSubsequentOutcomes,
} from './scoring.js';
import {
  Candle,
  higherTimeframeOf,
  PerformanceCostConfig,
  RiskConfig,
  ScoreBreakdown,
  SignalDirection,
  SignalStatus,
  Timeframe,
  TIMEFRAME_DURATION_MS,
} from './types.js';

/**
 * V5 walk-forward backtester.
 *
 * - Uses the exact live scoring (`evaluateCompletedCandles`) and outcome engine (`evaluateSubsequentOutcomes`).
 * - No look-ahead: at bar i only candles[0..i] (and HTF candles closed by bar i's close) are visible;
 *   the trade is resolved on bars i+1 .. i+maxHoldBars.
 * - One open position per symbol/timeframe at a time (mirrors live duplicate suppression).
 * - Costs (fees + spread + slippage) are deducted in R per trade.
 * - Splits results chronologically into a train and an out-of-sample test window.
 */

export const COMPONENT_KEYS = [
  'trendAlignment',
  'momentum',
  'volumeConfirmation',
  'rsiMacdConfirmation',
  'supportResistance',
  'multiTimeframe',
] as const;
export type ComponentKey = (typeof COMPONENT_KEYS)[number];

export interface BacktestTrade {
  entryIndex: number;
  exitIndex: number;
  entryTimeMs: number;
  exitTimeMs: number;
  direction: SignalDirection;
  score: number;
  breakdown: ScoreBreakdown;
  finalStatus: SignalStatus;
  grossR: number;
  netR: number;
  stopMethod: 'ATR' | 'STRUCTURE';
}

export interface BacktestStats {
  trades: number;
  wins: number;
  losses: number;
  winRatePct: number;
  totalNetR: number;
  avgNetR: number;
  profitFactor: number | null;
  maxDrawdownR: number;
  longTrades: number;
  shortTrades: number;
  longAvgNetR: number;
  shortAvgNetR: number;
}

export interface ComponentDiagnostic {
  component: ComponentKey;
  maxPoints: number;
  threshold: number;
  highCount: number;
  lowCount: number;
  highAvgNetR: number;
  lowAvgNetR: number;
  /** highAvgNetR - lowAvgNetR. Positive = component helps; ~0 or negative = component adds nothing. */
  edgeR: number;
}

export interface ScoreBucket {
  range: string;
  trades: number;
  winRatePct: number;
  avgNetR: number;
}

export interface BacktestReport {
  timeframe: Timeframe;
  bars: number;
  firstBarMs: number;
  lastBarMs: number;
  splitTimeMs: number;
  all: BacktestStats;
  train: BacktestStats;
  test: BacktestStats;
  components: ComponentDiagnostic[];
  scoreBuckets: ScoreBucket[];
  tradeLog: BacktestTrade[];
}

const COMPONENT_MAX: Record<ComponentKey, number> = {
  trendAlignment: 25,
  momentum: 20,
  volumeConfirmation: 15,
  rsiMacdConfirmation: 15,
  supportResistance: 15,
  multiTimeframe: 10,
};

const DEFAULT_RISK: RiskConfig = {
  stopLossAtrMultiplier: 1.5,
  tp1RMultiple: 1,
  tp2RMultiple: 2,
  tp3RMultiple: 3,
};

function round(v: number, d = 4): number {
  const f = 10 ** d;
  return Math.round(v * f) / f;
}

export function summarize(trades: BacktestTrade[]): BacktestStats {
  const n = trades.length;
  const wins = trades.filter((t) => t.netR > 0).length;
  const total = trades.reduce((a, t) => a + t.netR, 0);
  const gp = trades.filter((t) => t.netR > 0).reduce((a, t) => a + t.netR, 0);
  const gl = Math.abs(trades.filter((t) => t.netR < 0).reduce((a, t) => a + t.netR, 0));
  let peak = 0;
  let eq = 0;
  let mdd = 0;
  for (const t of trades) {
    eq += t.netR;
    peak = Math.max(peak, eq);
    mdd = Math.max(mdd, peak - eq);
  }
  const longs = trades.filter((t) => t.direction === 'LONG');
  const shorts = trades.filter((t) => t.direction === 'SHORT');
  const avg = (xs: BacktestTrade[]) => (xs.length ? xs.reduce((a, t) => a + t.netR, 0) / xs.length : 0);
  return {
    trades: n,
    wins,
    losses: n - wins,
    winRatePct: n ? round((wins / n) * 100, 2) : 0,
    totalNetR: round(total),
    avgNetR: n ? round(total / n) : 0,
    profitFactor: gl > 0 ? round(gp / gl, 3) : gp > 0 ? null : 0,
    maxDrawdownR: round(mdd),
    longTrades: longs.length,
    shortTrades: shorts.length,
    longAvgNetR: round(avg(longs)),
    shortAvgNetR: round(avg(shorts)),
  };
}

export function componentDiagnostics(trades: BacktestTrade[]): ComponentDiagnostic[] {
  return COMPONENT_KEYS.map((key) => {
    const values = trades.map((t) => t.breakdown[key]).sort((a, b) => a - b);
    const median = values.length ? values[Math.floor(values.length / 2)] : 0;
    const high = trades.filter((t) => t.breakdown[key] >= median);
    let low = trades.filter((t) => t.breakdown[key] < median);
    let threshold = median;
    // If the component is constant (e.g. always max), split at "max" vs "below max" instead
    if (low.length === 0) {
      threshold = COMPONENT_MAX[key];
      low = trades.filter((t) => t.breakdown[key] < threshold);
    }
    const hi = low.length === 0 ? trades : trades.filter((t) => t.breakdown[key] >= threshold);
    const avg = (xs: BacktestTrade[]) => (xs.length ? xs.reduce((a, t) => a + t.netR, 0) / xs.length : 0);
    return {
      component: key,
      maxPoints: COMPONENT_MAX[key],
      threshold,
      highCount: hi.length,
      lowCount: low.length,
      highAvgNetR: round(avg(hi)),
      lowAvgNetR: round(avg(low)),
      edgeR: low.length && hi.length ? round(avg(hi) - avg(low)) : 0,
    };
  });
}

export function scoreBuckets(trades: BacktestTrade[]): ScoreBucket[] {
  const edges = [0, 70, 75, 80, 85, 90, 101];
  const out: ScoreBucket[] = [];
  for (let i = 0; i < edges.length - 1; i++) {
    const xs = trades.filter((t) => t.score >= edges[i] && t.score < edges[i + 1]);
    if (!xs.length) continue;
    const s = summarize(xs);
    out.push({
      range: `${edges[i]}-${Math.min(edges[i + 1] - 1, 100)}`,
      trades: xs.length,
      winRatePct: s.winRatePct,
      avgNetR: s.avgNetR,
    });
  }
  return out;
}

export function runBacktest(params: {
  candles: Candle[];
  timeframe: Timeframe;
  htfCandles?: Candle[] | null;
  /** BTC 4h candles for the regime filter (optional). */
  regimeCandles?: Candle[] | null;
  symbol?: string;
  regimeFilter?: boolean;
  minScore?: number;
  trainFraction?: number;
  maxHoldBars?: number;
  riskConfig?: RiskConfig;
  costConfig?: PerformanceCostConfig;
  /** Fixed cost per trade in R (overrides costConfig). */
  costR?: number;
  structureStops?: boolean;
  window?: number;
}): BacktestReport {
  const {
    candles,
    timeframe,
    htfCandles = null,
    regimeCandles = null,
    symbol = 'BTC/USDT',
    regimeFilter = false,
    minScore = 80,
    trainFraction = 0.7,
    maxHoldBars = 48,
    riskConfig = DEFAULT_RISK,
    costConfig,
    costR,
    structureStops = true,
    window = 260,
  } = params;

  const sorted = [...candles].sort((a, b) => a.openTimeMs - b.openTimeMs);
  const htfSorted = htfCandles ? [...htfCandles].sort((a, b) => a.openTimeMs - b.openTimeMs) : null;
  const regSorted = regimeCandles ? [...regimeCandles].sort((a, b) => a.openTimeMs - b.openTimeMs) : null;
  const htf = higherTimeframeOf(timeframe);
  const dur = TIMEFRAME_DURATION_MS[timeframe];
  const trades: BacktestTrade[] = [];

  const visibleUpTo = (list: Candle[] | null, closeMs: number, n: number): Candle[] | null => {
    if (!list) return null;
    // binary search last candle with closeTimeMs <= closeMs
    let lo = 0;
    let hi = list.length - 1;
    let idx = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (list[mid].closeTimeMs <= closeMs) {
        idx = mid;
        lo = mid + 1;
      } else hi = mid - 1;
    }
    if (idx < 0) return [];
    return list.slice(Math.max(0, idx - n + 1), idx + 1);
  };

  let i = MIN_CANDLES_REQUIRED;
  while (i < sorted.length - 1) {
    const bar = sorted[i];
    const windowCandles = sorted.slice(Math.max(0, i - window + 1), i + 1);
    const candidate = evaluateCompletedCandles({
      completedCandles: windowCandles,
      timeframe,
      htfCandles: htf ? visibleUpTo(htfSorted, bar.closeTimeMs, window) : null,
      riskConfig,
      minScore,
      nowMs: bar.closeTimeMs,
      enforceFreshness: false,
      structureStops,
    });
    if (!candidate) {
      i++;
      continue;
    }
    if (regimeFilter && regSorted) {
      const regime = classifyRegime(visibleUpTo(regSorted, bar.closeTimeMs, window));
      if (conflictsWithRegime(symbol, candidate.direction, regime)) {
        i++;
        continue;
      }
    }

    const signal = buildTradingSignal({
      candidate,
      exchange: 'okx',
      symbol,
      rawSymbol: symbol,
      timeframe,
      quoteVolume24h: 0,
      createdAtMs: bar.closeTimeMs,
    });
    const future = sorted.slice(i + 1, i + 1 + maxHoldBars);
    if (future.length === 0) break;
    const lastFuture = future[future.length - 1];
    const fullWindow = future.length >= maxHoldBars;
    const transitions = evaluateSubsequentOutcomes({
      signal,
      subsequentCandles: future,
      livePrice: null,
      riskConfig,
      // Only allow EXPIRED when the full holding window is available
      nowMs: fullWindow ? signal.createdAtMs + maxHoldBars * dur : lastFuture.closeTimeMs,
    });
    const last = transitions[transitions.length - 1];
    const terminal =
      last && (last.newStatus === 'TP3_HIT' || last.newStatus === 'STOP_LOSS_HIT' || last.newStatus === 'EXPIRED');
    if (!terminal) break; // not resolved by the end of the data -> stop

    let exitIndex = i + future.length;
    if (last.newStatus !== 'EXPIRED') {
      const k = future.findIndex((c) => c.closeTimeMs === last.timestampMs);
      if (k >= 0) exitIndex = i + 1 + k;
    }
    const grossR = last.realizedRMultiple;
    const cost = costR ?? computeRoundTripCostInR(signal, costConfig);
    trades.push({
      entryIndex: i,
      exitIndex,
      entryTimeMs: bar.closeTimeMs,
      exitTimeMs: sorted[exitIndex].closeTimeMs,
      direction: candidate.direction,
      score: candidate.score,
      breakdown: candidate.breakdown,
      finalStatus: last.newStatus,
      grossR: round(grossR),
      netR: round(grossR - cost),
      stopMethod: candidate.stopMethod,
    });
    i = exitIndex + 1;
  }

  const firstBarMs = sorted[0]?.openTimeMs ?? 0;
  const lastBarMs = sorted[sorted.length - 1]?.closeTimeMs ?? 0;
  const splitIdx = Math.min(sorted.length - 1, Math.max(0, Math.floor(sorted.length * trainFraction)));
  const splitTimeMs = sorted[splitIdx]?.closeTimeMs ?? lastBarMs;
  const train = trades.filter((t) => t.entryTimeMs < splitTimeMs);
  const test = trades.filter((t) => t.entryTimeMs >= splitTimeMs);

  return {
    timeframe,
    bars: sorted.length,
    firstBarMs,
    lastBarMs,
    splitTimeMs,
    all: summarize(trades),
    train: summarize(train),
    test: summarize(test),
    components: componentDiagnostics(trades),
    scoreBuckets: scoreBuckets(trades),
    tradeLog: trades,
  };
}
