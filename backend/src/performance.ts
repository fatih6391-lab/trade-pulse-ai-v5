import {
  ALL_EXCHANGES,
  ALL_TIMEFRAMES,
  ExchangeId,
  GroupPerformanceMetrics,
  PerformanceAnalyticsReport,
  PerformanceCostConfig,
  Timeframe,
  TradingSignal,
} from './types.js';

export const DEFAULT_PERFORMANCE_COST_CONFIG: PerformanceCostConfig = {
  feePercentPerSide: 0.1,
  spreadPercent: 0.04,
  slippagePercent: 0.05,
};

function round4(v: number): number {
  return Math.round(v * 10_000) / 10_000;
}

/**
 * Computes round-trip transaction cost (2x taker fee + spread + 2x slippage) expressed in R-multiples.
 */
export function computeRoundTripCostInR(
  signal: TradingSignal,
  costConfig: PerformanceCostConfig = DEFAULT_PERFORMANCE_COST_CONFIG
): number {
  const riskDist = Math.max(Math.abs(signal.entryPrice - signal.stopLoss), 1e-12);
  const roundTripPct =
    (costConfig.feePercentPerSide * 2 +
      costConfig.spreadPercent +
      costConfig.slippagePercent * 2) /
    100;
  return (signal.entryPrice * roundTripPct) / riskDist;
}

function resolveGrossR(signal: TradingSignal): number | null {
  if (signal.realizedRMultiple !== null && Number.isFinite(signal.realizedRMultiple)) {
    return signal.realizedRMultiple;
  }
  if (signal.status === 'TP3_HIT') return 2.0; // (1R + 2R + 3R) / 3 default
  if (signal.status === 'STOP_LOSS_HIT') return -1.0;
  return null;
}

function isClosedOutcome(signal: TradingSignal): boolean {
  // Incomplete signals (ACTIVE, TP1_HIT, TP2_HIT) and EXPIRED signals are strictly excluded
  // from win/loss closed-trade statistics.
  return signal.status === 'TP3_HIT' || signal.status === 'STOP_LOSS_HIT';
}

function summarizeGroup(
  signals: TradingSignal[],
  costConfig: PerformanceCostConfig
): GroupPerformanceMetrics {
  const closed = signals.filter(isClosedOutcome);
  const incomplete = signals.filter(
    (s) => s.status === 'ACTIVE' || s.status === 'TP1_HIT' || s.status === 'TP2_HIT'
  ).length;

  let wins = 0;
  let losses = 0;
  let grossSum = 0;
  let netSum = 0;

  for (const sig of closed) {
    const grossR = resolveGrossR(sig) ?? 0;
    const costR = computeRoundTripCostInR(sig, costConfig);
    const netR = grossR - costR;
    grossSum += grossR;
    netSum += netR;
    if (netR > 0) wins++;
    else losses++;
  }

  const count = closed.length;
  return {
    total: signals.length,
    closed: count,
    incomplete,
    wins,
    losses,
    winRatePercent: count > 0 ? round4((wins / count) * 100) : 0,
    averageNetR: count > 0 ? round4(netSum / count) : 0,
    averageGrossR: count > 0 ? round4(grossSum / count) : 0,
  };
}

/**
 * Honest institutional performance calculator:
 * - Strictly excludes incomplete signals (ACTIVE, TP1_HIT, TP2_HIT) from wins, losses, and win rate.
 * - Tracks EXPIRED signals separately and excludes them from TP/SL win-rate denominator.
 * - Deducts trading fees, spread, and slippage in R-multiples from every resolved signal.
 */
export function calculatePerformanceAnalytics(
  signals: TradingSignal[],
  costConfig: PerformanceCostConfig = DEFAULT_PERFORMANCE_COST_CONFIG
): PerformanceAnalyticsReport {
  const sorted = [...signals].sort((a, b) => a.createdAtMs - b.createdAtMs);

  const activeSignals = sorted.filter((s) => s.status === 'ACTIVE').length;
  const partialTargetOpenSignals = sorted.filter(
    (s) => s.status === 'TP1_HIT' || s.status === 'TP2_HIT'
  ).length;
  const incompleteSignals = activeSignals + partialTargetOpenSignals;
  const expiredSignals = sorted.filter((s) => s.status === 'EXPIRED').length;
  const closed = sorted.filter(isClosedOutcome);

  let wins = 0;
  let losses = 0;
  let grossSum = 0;
  let netSum = 0;
  let costSum = 0;
  let equity = 0;
  let peak = 0;
  let maxDd = 0;

  for (const sig of closed) {
    const grossR = resolveGrossR(sig) ?? 0;
    const costR = computeRoundTripCostInR(sig, costConfig);
    const netR = grossR - costR;

    grossSum += grossR;
    costSum += costR;
    netSum += netR;

    if (netR > 0) wins++;
    else losses++;

    equity += netR;
    if (equity > peak) peak = equity;
    const dd = peak - equity;
    if (dd > maxDd) maxDd = dd;
  }

  const closedCount = closed.length;

  const byExchange = {} as Record<ExchangeId, GroupPerformanceMetrics>;
  for (const ex of ALL_EXCHANGES) {
    byExchange[ex] = summarizeGroup(
      sorted.filter((s) => s.exchange === ex),
      costConfig
    );
  }

  const byTimeframe = {} as Record<Timeframe, GroupPerformanceMetrics>;
  for (const tf of ALL_TIMEFRAMES) {
    byTimeframe[tf] = summarizeGroup(
      sorted.filter((s) => s.timeframe === tf),
      costConfig
    );
  }

  return {
    totalSignals: sorted.length,
    closedSignals: closedCount,
    incompleteSignals,
    activeSignals,
    partialTargetOpenSignals,
    expiredSignals,
    winningSignals: wins,
    losingSignals: losses,
    winRatePercent: closedCount > 0 ? round4((wins / closedCount) * 100) : 0,
    averageNetRMultiple: closedCount > 0 ? round4(netSum / closedCount) : 0,
    averageGrossRMultiple: closedCount > 0 ? round4(grossSum / closedCount) : 0,
    averageCostRMultiple: closedCount > 0 ? round4(costSum / closedCount) : 0,
    maxDrawdownNetR: round4(maxDd),
    costConfig,
    byExchange,
    byTimeframe,
  };
}
