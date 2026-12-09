import crypto from 'node:crypto';
import {
  computeIndicatorSeries,
  computeLatestSnapshot,
  MIN_CANDLES_REQUIRED,
} from './indicators.js';
import {
  Candle,
  ExchangeId,
  HigherTimeframeConfirmation,
  higherTimeframeOf,
  IndicatorSnapshot,
  isTerminalStatus,
  OutcomeTransition,
  RiskConfig,
  ScoreBreakdown,
  SignalDirection,
  SignalStatus,
  Timeframe,
  TIMEFRAME_DURATION_MS,
  TradingSignal,
} from './types.js';

export interface SignalCandidate {
  direction: SignalDirection;
  score: number;
  breakdown: ScoreBreakdown;
  entryPrice: number;
  stopLoss: number;
  takeProfit1: number;
  takeProfit2: number;
  takeProfit3: number;
  riskRewardRatio: number;
  indicators: IndicatorSnapshot;
  htfConfirmation: HigherTimeframeConfirmation;
  candleCloseTimeMs: number;
  stopMethod: 'ATR' | 'STRUCTURE';
}

export interface RiskLevels {
  entry: number;
  stopLoss: number;
  tp1: number;
  tp2: number;
  tp3: number;
  rrRatio: number;
  stopMethod: 'ATR' | 'STRUCTURE';
}

export interface OutcomeResolution {
  status: SignalStatus;
  triggerPrice: number;
  realizedRMultiple: number;
}

const DEFAULT_RISK_CONFIG: RiskConfig = {
  stopLossAtrMultiplier: 1.5,
  tp1RMultiple: 1.0,
  tp2RMultiple: 2.0,
  tp3RMultiple: 3.0,
};

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

function roundR(v: number): number {
  return Math.round(v * 10_000) / 10_000;
}

/**
 * Filters strictly completed candles (excluding any still-forming or exchange-unconfirmed bars),
 * deduplicates by openTimeMs, and returns them sorted ascending.
 */
export function extractCompletedCandles(
  rawCandles: Candle[],
  timeframe: Timeframe,
  nowMs = Date.now()
): Candle[] {
  if (rawCandles.length === 0) return [];
  const duration = TIMEFRAME_DURATION_MS[timeframe];
  const dedup = new Map<number, Candle>();
  for (const c of rawCandles) {
    const expectedClose = Math.max(c.closeTimeMs, c.openTimeMs + duration);
    if (expectedClose <= nowMs - 2_000) {
      dedup.set(c.openTimeMs, c);
    }
  }
  return Array.from(dedup.values()).sort((a, b) => a.openTimeMs - b.openTimeMs);
}

/**
 * Verifies the latest completed candle is neither stale (> 3 bars old) nor clock-skewed into the future.
 */
export function isDataFresh(
  completedCandles: Candle[],
  timeframe: Timeframe,
  nowMs = Date.now()
): boolean {
  const last = completedCandles[completedCandles.length - 1];
  if (!last) return false;
  const ageMs = nowMs - last.closeTimeMs;
  return ageMs >= -60_000 && ageMs <= TIMEFRAME_DURATION_MS[timeframe] * 3;
}

/**
 * Risk levels. V5: when a swing support (LONG) / resistance (SHORT) level is supplied and the stop placed
 * 0.25 ATR beyond it lies between 0.75 and 3.0 ATR from entry, the stop is anchored to that structure
 * instead of a fixed ATR distance. Otherwise the classic ATR stop is used.
 */
export function calculateRiskLevels(
  entryPrice: number,
  atr14: number,
  direction: SignalDirection,
  riskConfig: RiskConfig = DEFAULT_RISK_CONFIG,
  structureLevel?: number | null
): RiskLevels | null {
  if (entryPrice <= 0 || atr14 <= 0 || !Number.isFinite(entryPrice) || !Number.isFinite(atr14)) {
    return null;
  }
  let riskDistance = Math.max(atr14 * riskConfig.stopLossAtrMultiplier, entryPrice * 0.0025);
  let stopMethod: 'ATR' | 'STRUCTURE' = 'ATR';

  if (structureLevel != null && Number.isFinite(structureLevel) && structureLevel > 0) {
    const structural =
      direction === 'LONG'
        ? entryPrice - (structureLevel - atr14 * 0.25)
        : structureLevel + atr14 * 0.25 - entryPrice;
    if (structural >= atr14 * 0.75 && structural <= atr14 * 3.0) {
      riskDistance = Math.max(structural, entryPrice * 0.0025);
      stopMethod = 'STRUCTURE';
    }
  }

  if (direction === 'LONG') {
    const stopLoss = Math.max(entryPrice - riskDistance, entryPrice * 0.05);
    const actualRisk = Math.max(entryPrice - stopLoss, 1e-12);
    return {
      entry: entryPrice,
      stopLoss,
      tp1: entryPrice + actualRisk * riskConfig.tp1RMultiple,
      tp2: entryPrice + actualRisk * riskConfig.tp2RMultiple,
      tp3: entryPrice + actualRisk * riskConfig.tp3RMultiple,
      rrRatio: riskConfig.tp3RMultiple,
      stopMethod,
    };
  }

  const stopLoss = entryPrice + riskDistance;
  const actualRisk = Math.max(stopLoss - entryPrice, 1e-12);
  return {
    entry: entryPrice,
    stopLoss,
    tp1: Math.max(entryPrice - actualRisk * riskConfig.tp1RMultiple, entryPrice * 0.01),
    tp2: Math.max(entryPrice - actualRisk * riskConfig.tp2RMultiple, entryPrice * 0.005),
    tp3: Math.max(entryPrice - actualRisk * riskConfig.tp3RMultiple, entryPrice * 0.001),
    rrRatio: riskConfig.tp3RMultiple,
    stopMethod,
  };
}

/**
 * Evaluates higher-timeframe confirmation strictly:
 * - Missing, insufficient (<205), or stale HTF candles return UNAVAILABLE with agreed=false (0 MTF pts).
 * - Never treats missing higher-timeframe data as confirmed.
 */
export function evaluateHigherTimeframe(
  htfCandles: Candle[] | null | undefined,
  htf: Timeframe | null,
  direction: SignalDirection,
  nowMs = Date.now(),
  enforceFreshness = true
): HigherTimeframeConfirmation {
  if (!htf) {
    return {
      higherTimeframe: null,
      agreed: false,
      htfTrend: 'HIGHEST_TIMEFRAME',
      isHighestTimeframe: true,
      confirmationNote: '4h is the highest available timeframe',
    };
  }
  if (!htfCandles || htfCandles.length === 0) {
    return {
      higherTimeframe: htf,
      agreed: false,
      htfTrend: 'UNAVAILABLE',
      isHighestTimeframe: false,
      confirmationNote: `Higher timeframe (${htf}) data missing — not confirmed`,
    };
  }

  const completed = enforceFreshness
    ? extractCompletedCandles(htfCandles, htf, nowMs)
    : [...htfCandles].sort((a, b) => a.openTimeMs - b.openTimeMs);

  if (completed.length < MIN_CANDLES_REQUIRED) {
    return {
      higherTimeframe: htf,
      agreed: false,
      htfTrend: 'UNAVAILABLE',
      isHighestTimeframe: false,
      confirmationNote: `Higher timeframe (${htf}) has insufficient completed candles (${completed.length}/${MIN_CANDLES_REQUIRED}) — not confirmed`,
    };
  }

  if (enforceFreshness && !isDataFresh(completed, htf, nowMs)) {
    return {
      higherTimeframe: htf,
      agreed: false,
      htfTrend: 'UNAVAILABLE',
      isHighestTimeframe: false,
      confirmationNote: `Higher timeframe (${htf}) data is stale — not confirmed`,
    };
  }

  const snap = computeLatestSnapshot(completed);
  if (!snap) {
    return {
      higherTimeframe: htf,
      agreed: false,
      htfTrend: 'UNAVAILABLE',
      isHighestTimeframe: false,
      confirmationNote: `Higher timeframe (${htf}) indicator calculation unavailable — not confirmed`,
    };
  }

  const lastClose = completed[completed.length - 1].close;
  const bullish = lastClose > snap.ema200 && snap.ema21 >= snap.ema50 && snap.macdHistogram >= 0;
  const bearish = lastClose < snap.ema200 && snap.ema21 <= snap.ema50 && snap.macdHistogram <= 0;

  let trendLabel: 'BULLISH' | 'BEARISH' | 'NEUTRAL' = 'NEUTRAL';
  if (bullish) trendLabel = 'BULLISH';
  else if (bearish) trendLabel = 'BEARISH';
  else if (lastClose > snap.ema50 && snap.ema9 > snap.ema21) trendLabel = 'BULLISH';
  else if (lastClose < snap.ema50 && snap.ema9 < snap.ema21) trendLabel = 'BEARISH';

  const agreed = direction === 'LONG' ? trendLabel === 'BULLISH' : trendLabel === 'BEARISH';
  return {
    higherTimeframe: htf,
    agreed,
    htfTrend: trendLabel,
    isHighestTimeframe: false,
    confirmationNote: agreed
      ? `${htf} higher timeframe confirms ${direction} (${trendLabel})`
      : `${htf} higher timeframe is ${trendLabel} (does not confirm ${direction})`,
    htfEma50: snap.ema50,
    htfEma200: snap.ema200,
    htfRsi14: snap.rsi14,
  };
}

function buildBreakdown(
  trend: number,
  momentum: number,
  volume: number,
  rsiMacd: number,
  sr: number,
  mtf: number
): ScoreBreakdown {
  const t = clamp(trend, 0, 25);
  const m = clamp(momentum, 0, 20);
  const v = clamp(volume, 0, 15);
  const r = clamp(rsiMacd, 0, 15);
  const s = clamp(sr, 0, 15);
  const h = clamp(mtf, 0, 10);
  return {
    trendAlignment: t,
    momentum: m,
    volumeConfirmation: v,
    rsiMacdConfirmation: r,
    supportResistance: s,
    multiTimeframe: h,
    total: t + m + v + r + s + h,
  };
}

function computeMtfPoints(
  htf: HigherTimeframeConfirmation,
  price: number,
  ema200: number,
  direction: SignalDirection
): number {
  if (htf.htfTrend === 'UNAVAILABLE') {
    // Missing/stale HTF data is NEVER treated as confirmed and receives 0 points.
    return 0;
  }
  if (htf.isHighestTimeframe) {
    if (htf.agreed) return 10;
    const partialMacro = direction === 'LONG' ? price > ema200 : price < ema200;
    return partialMacro ? 5 : 0;
  }
  if (htf.agreed) return 10;
  if (htf.htfTrend === 'NEUTRAL') return 5;
  return 0;
}

function scoreLong(
  candle: Candle,
  s: IndicatorSnapshot,
  prevMacdHist: number,
  prevEma21: number,
  htf: HigherTimeframeConfirmation
): ScoreBreakdown {
  const price = candle.close;
  let trend = 0;
  if (s.ema9 > s.ema21) trend += 6;
  if (s.ema21 > s.ema50) trend += 6;
  if (price > s.ema200) trend += 7;
  if (s.ema50 > s.ema200) trend += 3;
  if (s.adx14 >= 20 && s.plusDi14 > s.minusDi14) trend += 3;

  let momentum = 0;
  if (price > s.vwap) momentum += 5;
  if (s.ema21 > prevEma21) momentum += 5;
  if (candle.close >= candle.open) momentum += 4;
  if (price > s.bollingerMiddle && price < s.bollingerUpper * 1.005) momentum += 4;
  if (s.adx14 >= 25 && s.plusDi14 > s.minusDi14) momentum += 2;

  const volRatio = s.volumeSma20 > 0 ? s.volume / s.volumeSma20 : 1;
  const volScore =
    volRatio >= 1.6 ? 15 : volRatio >= 1.3 ? 13 : volRatio >= 1.1 ? 10 : volRatio >= 0.9 ? 6 : 2;

  let rsiMacd = 0;
  if (s.rsi14 >= 52 && s.rsi14 <= 68) rsiMacd += 8;
  else if (s.rsi14 >= 45 && s.rsi14 <= 73) rsiMacd += 5;
  else if (s.rsi14 < 45) rsiMacd += 2;
  else rsiMacd += 1;

  if (s.macdLine > s.macdSignal && s.macdHistogram > 0) {
    rsiMacd += s.macdHistogram >= prevMacdHist ? 7 : 5;
  } else if (s.macdHistogram > prevMacdHist) {
    rsiMacd += 3;
  }

  let sr = 0;
  const distSupport = (price - s.nearestSupport) / s.atr14;
  const distResistance = (s.nearestResistance - price) / s.atr14;
  if (distSupport >= 0.1 && distSupport <= 2.5) sr += 8;
  else if (distSupport >= 0 && distSupport <= 4.0) sr += 5;
  else sr += 2;

  if (distResistance >= 1.8) sr += 7;
  else if (distResistance >= 1.0) sr += 4;
  else sr += 1;

  const mtf = computeMtfPoints(htf, price, s.ema200, 'LONG');
  return buildBreakdown(trend, momentum, volScore, rsiMacd, sr, mtf);
}

function scoreShort(
  candle: Candle,
  s: IndicatorSnapshot,
  prevMacdHist: number,
  prevEma21: number,
  htf: HigherTimeframeConfirmation
): ScoreBreakdown {
  const price = candle.close;
  let trend = 0;
  if (s.ema9 < s.ema21) trend += 6;
  if (s.ema21 < s.ema50) trend += 6;
  if (price < s.ema200) trend += 7;
  if (s.ema50 < s.ema200) trend += 3;
  if (s.adx14 >= 20 && s.minusDi14 > s.plusDi14) trend += 3;

  let momentum = 0;
  if (price < s.vwap) momentum += 5;
  if (s.ema21 < prevEma21) momentum += 5;
  if (candle.close < candle.open) momentum += 4;
  if (price < s.bollingerMiddle && price > s.bollingerLower * 0.995) momentum += 4;
  if (s.adx14 >= 25 && s.minusDi14 > s.plusDi14) momentum += 2;

  const volRatio = s.volumeSma20 > 0 ? s.volume / s.volumeSma20 : 1;
  const volScore =
    volRatio >= 1.6 ? 15 : volRatio >= 1.3 ? 13 : volRatio >= 1.1 ? 10 : volRatio >= 0.9 ? 6 : 2;

  let rsiMacd = 0;
  if (s.rsi14 >= 32 && s.rsi14 <= 48) rsiMacd += 8;
  else if (s.rsi14 >= 27 && s.rsi14 <= 55) rsiMacd += 5;
  else if (s.rsi14 > 55) rsiMacd += 2;
  else rsiMacd += 1;

  if (s.macdLine < s.macdSignal && s.macdHistogram < 0) {
    rsiMacd += s.macdHistogram <= prevMacdHist ? 7 : 5;
  } else if (s.macdHistogram < prevMacdHist) {
    rsiMacd += 3;
  }

  let sr = 0;
  const distResistance = (s.nearestResistance - price) / s.atr14;
  const distSupport = (price - s.nearestSupport) / s.atr14;
  if (distResistance >= 0.1 && distResistance <= 2.5) sr += 8;
  else if (distResistance >= 0 && distResistance <= 4.0) sr += 5;
  else sr += 2;

  if (distSupport >= 1.8) sr += 7;
  else if (distSupport >= 1.0) sr += 4;
  else sr += 1;

  const mtf = computeMtfPoints(htf, price, s.ema200, 'SHORT');
  return buildBreakdown(trend, momentum, volScore, rsiMacd, sr, mtf);
}

export function evaluateCompletedCandles(params: {
  completedCandles: Candle[];
  timeframe: Timeframe;
  htfCandles?: Candle[] | null;
  riskConfig?: RiskConfig;
  minScore?: number;
  nowMs?: number;
  enforceFreshness?: boolean;
  structureStops?: boolean;
  /** Diagnostics only: receives both raw direction totals before the minScore check. */
  onScores?: (longTotal: number, shortTotal: number) => void;
}): SignalCandidate | null {
  const {
    completedCandles,
    timeframe,
    htfCandles = null,
    riskConfig = DEFAULT_RISK_CONFIG,
    minScore = 80,
    nowMs = Date.now(),
    enforceFreshness = true,
    structureStops = true,
  } = params;

  if (completedCandles.length < MIN_CANDLES_REQUIRED) return null;
  if (enforceFreshness && !isDataFresh(completedCandles, timeframe, nowMs)) return null;

  const series = computeIndicatorSeries(completedCandles);
  const snap = computeLatestSnapshot(completedCandles);
  if (!snap) return null;

  const prevIdx = completedCandles.length - 2;
  if (prevIdx < 0) return null;
  const prevHist = series.macdHistogram[prevIdx];
  const prevEma21 = series.ema21[prevIdx];
  if (!Number.isFinite(prevHist) || !Number.isFinite(prevEma21)) return null;

  const lastCandle = completedCandles[completedCandles.length - 1];
  const htf = higherTimeframeOf(timeframe);

  const longHtf: HigherTimeframeConfirmation = htf
    ? evaluateHigherTimeframe(htfCandles, htf, 'LONG', nowMs, enforceFreshness)
    : (() => {
        const macroBull = lastCandle.close > snap.ema200 && snap.ema50 > snap.ema200;
        return {
          higherTimeframe: null,
          agreed: macroBull,
          htfTrend: 'HIGHEST_TIMEFRAME' as const,
          isHighestTimeframe: true,
          confirmationNote: macroBull
            ? '4h is the highest available timeframe; macro EMA50/EMA200 aligns LONG'
            : '4h is the highest available timeframe; macro EMA50/EMA200 not aligned LONG',
          htfEma50: snap.ema50,
          htfEma200: snap.ema200,
          htfRsi14: snap.rsi14,
        };
      })();

  const shortHtf: HigherTimeframeConfirmation = htf
    ? evaluateHigherTimeframe(htfCandles, htf, 'SHORT', nowMs, enforceFreshness)
    : (() => {
        const macroBear = lastCandle.close < snap.ema200 && snap.ema50 < snap.ema200;
        return {
          higherTimeframe: null,
          agreed: macroBear,
          htfTrend: 'HIGHEST_TIMEFRAME' as const,
          isHighestTimeframe: true,
          confirmationNote: macroBear
            ? '4h is the highest available timeframe; macro EMA50/EMA200 aligns SHORT'
            : '4h is the highest available timeframe; macro EMA50/EMA200 not aligned SHORT',
          htfEma50: snap.ema50,
          htfEma200: snap.ema200,
          htfRsi14: snap.rsi14,
        };
      })();

  const longBreakdown = scoreLong(lastCandle, snap, prevHist, prevEma21, longHtf);
  const shortBreakdown = scoreShort(lastCandle, snap, prevHist, prevEma21, shortHtf);

  params.onScores?.(longBreakdown.total, shortBreakdown.total);
  const isLong = longBreakdown.total >= shortBreakdown.total;
  const direction: SignalDirection = isLong ? 'LONG' : 'SHORT';
  const breakdown = isLong ? longBreakdown : shortBreakdown;
  const htfConfirmation = isLong ? longHtf : shortHtf;

  if (breakdown.total < minScore) return null;

  const structureLevel = structureStops
    ? direction === 'LONG'
      ? snap.nearestSupport
      : snap.nearestResistance
    : null;
  const levels = calculateRiskLevels(lastCandle.close, snap.atr14, direction, riskConfig, structureLevel);
  if (!levels) return null;

  return {
    direction,
    score: breakdown.total,
    breakdown,
    entryPrice: levels.entry,
    stopLoss: levels.stopLoss,
    takeProfit1: levels.tp1,
    takeProfit2: levels.tp2,
    takeProfit3: levels.tp3,
    riskRewardRatio: levels.rrRatio,
    indicators: snap,
    htfConfirmation,
    candleCloseTimeMs: lastCandle.closeTimeMs,
    stopMethod: levels.stopMethod,
  };
}

export function buildTradingSignal(params: {
  candidate: SignalCandidate;
  exchange: ExchangeId;
  symbol: string;
  rawSymbol: string;
  timeframe: Timeframe;
  quoteVolume24h: number;
  createdAtMs?: number;
}): TradingSignal {
  const createdAtMs = params.createdAtMs ?? Date.now();
  return {
    id: crypto.randomUUID(),
    exchange: params.exchange,
    symbol: params.symbol,
    rawSymbol: params.rawSymbol,
    direction: params.candidate.direction,
    timeframe: params.timeframe,
    score: params.candidate.score,
    scoreBreakdown: params.candidate.breakdown,
    entryPrice: params.candidate.entryPrice,
    stopLoss: params.candidate.stopLoss,
    takeProfit1: params.candidate.takeProfit1,
    takeProfit2: params.candidate.takeProfit2,
    takeProfit3: params.candidate.takeProfit3,
    riskRewardRatio: params.candidate.riskRewardRatio,
    status: 'ACTIVE',
    realizedRMultiple: null,
    createdAtMs,
    candleCloseTimeMs: params.candidate.candleCloseTimeMs,
    updatedAtMs: createdAtMs,
    indicators: params.candidate.indicators,
    htfConfirmation: params.candidate.htfConfirmation,
    quoteVolume24h: params.quoteVolume24h,
  };
}

/**
 * Consistent 3-tranche position realized R calculation (1/3 TP1, 1/3 TP2, 1/3 TP3):
 * - TP1_HIT (open):  +tp1R / 3
 * - TP2_HIT (open):  +(tp1R + tp2R) / 3
 * - TP3_HIT (closed): +(tp1R + tp2R + tp3R) / 3
 * - STOP_LOSS_HIT from ACTIVE:  -1.0R
 * - STOP_LOSS_HIT from TP1_HIT: (tp1R + 2 * -1.0) / 3
 * - STOP_LOSS_HIT from TP2_HIT: (tp1R + tp2R + -1.0) / 3
 * - EXPIRED: booked tranches + remaining tranches marked-to-market at expiry price
 */
export function computeRealizedRForTransition(params: {
  previousStatus: SignalStatus;
  newStatus: SignalStatus;
  riskConfig: RiskConfig;
  marketR?: number;
}): number {
  const { previousStatus, newStatus, riskConfig, marketR = 0 } = params;
  const { tp1RMultiple: r1, tp2RMultiple: r2, tp3RMultiple: r3 } = riskConfig;

  switch (newStatus) {
    case 'TP1_HIT':
      return roundR(r1 / 3);
    case 'TP2_HIT':
      return roundR((r1 + r2) / 3);
    case 'TP3_HIT':
      return roundR((r1 + r2 + r3) / 3);
    case 'STOP_LOSS_HIT':
      if (previousStatus === 'TP2_HIT') return roundR((r1 + r2 - 1.0) / 3);
      if (previousStatus === 'TP1_HIT') return roundR((r1 - 2.0) / 3);
      return -1.0;
    case 'EXPIRED':
      if (previousStatus === 'TP2_HIT') return roundR((r1 + r2 + marketR) / 3);
      if (previousStatus === 'TP1_HIT') return roundR((r1 + 2 * marketR) / 3);
      return roundR(marketR);
    case 'ACTIVE':
      return 0;
  }
}

/**
 * Evaluates subsequent completed/subsequent candles and optional live spot price for open signals,
 * returning EVERY confirmed sequential transition in chronological order so TP1, TP2, TP3,
 * STOP_LOSS_HIT (including after partial TP1/TP2 progression), and EXPIRED transitions are never skipped.
 *
 * Conservative intrabar rule:
 * - On ANY candle where both Stop Loss and a higher Take Profit level are touched simultaneously,
 *   Stop Loss is resolved FIRST (no higher target on that candle is credited), and the signal terminates.
 */
export function evaluateSubsequentOutcomes(params: {
  signal: TradingSignal;
  subsequentCandles: Candle[];
  livePrice: number | null;
  riskConfig: RiskConfig;
  nowMs?: number;
}): OutcomeTransition[] {
  const { signal, subsequentCandles, livePrice, riskConfig, nowMs = Date.now() } = params;
  if (isTerminalStatus(signal.status)) {
    return [];
  }

  const transitions: OutcomeTransition[] = [];
  let workingStatus: SignalStatus = signal.status;
  const isLong = signal.direction === 'LONG';
  const riskDist = Math.max(Math.abs(signal.entryPrice - signal.stopLoss), 1e-12);

  const pushTransition = (
    nextStatus: SignalStatus,
    triggerPrice: number,
    timestampMs: number,
    marketR?: number
  ): void => {
    const realizedRMultiple = computeRealizedRForTransition({
      previousStatus: workingStatus,
      newStatus: nextStatus,
      riskConfig,
      marketR,
    });
    transitions.push({
      previousStatus: workingStatus,
      newStatus: nextStatus,
      triggerPrice,
      realizedRMultiple,
      timestampMs,
    });
    workingStatus = nextStatus;
  };

  const ordered = subsequentCandles
    .filter((c) => c.openTimeMs >= signal.candleCloseTimeMs)
    .sort((a, b) => a.openTimeMs - b.openTimeMs);

  for (const bar of ordered) {
    if (isTerminalStatus(workingStatus)) break;

    const hitSl = isLong ? bar.low <= signal.stopLoss : bar.high >= signal.stopLoss;
    const hitTp1 = isLong ? bar.high >= signal.takeProfit1 : bar.low <= signal.takeProfit1;
    const hitTp2 = isLong ? bar.high >= signal.takeProfit2 : bar.low <= signal.takeProfit2;
    const hitTp3 = isLong ? bar.high >= signal.takeProfit3 : bar.low <= signal.takeProfit3;

    // Conservative priority: if SL is touched on this candle, resolve SL BEFORE any new TP on this candle
    // (applies to ACTIVE, TP1_HIT, and TP2_HIT alike).
    if (hitSl) {
      pushTransition('STOP_LOSS_HIT', signal.stopLoss, bar.closeTimeMs);
      break;
    }

    // Sequential target progression: emit every newly crossed TP in strict order (TP1 -> TP2 -> TP3)
    if (workingStatus === 'ACTIVE' && hitTp1) {
      pushTransition('TP1_HIT', signal.takeProfit1, bar.closeTimeMs);
    }
    if (workingStatus === 'TP1_HIT' && hitTp2) {
      pushTransition('TP2_HIT', signal.takeProfit2, bar.closeTimeMs);
    }
    if (workingStatus === 'TP2_HIT' && hitTp3) {
      pushTransition('TP3_HIT', signal.takeProfit3, bar.closeTimeMs);
      break;
    }
  }

  // Evaluate latest live ticker price if still open
  if (!isTerminalStatus(workingStatus) && livePrice !== null && livePrice > 0) {
    const hitSl = isLong ? livePrice <= signal.stopLoss : livePrice >= signal.stopLoss;
    const hitTp1 = isLong ? livePrice >= signal.takeProfit1 : livePrice <= signal.takeProfit1;
    const hitTp2 = isLong ? livePrice >= signal.takeProfit2 : livePrice <= signal.takeProfit2;
    const hitTp3 = isLong ? livePrice >= signal.takeProfit3 : livePrice <= signal.takeProfit3;

    if (hitSl) {
      pushTransition('STOP_LOSS_HIT', livePrice, nowMs);
    } else {
      if (workingStatus === 'ACTIVE' && hitTp1) {
        pushTransition('TP1_HIT', signal.takeProfit1, nowMs);
      }
      if (workingStatus === 'TP1_HIT' && hitTp2) {
        pushTransition('TP2_HIT', signal.takeProfit2, nowMs);
      }
      if (workingStatus === 'TP2_HIT' && hitTp3) {
        pushTransition('TP3_HIT', signal.takeProfit3, nowMs);
      }
    }
  }

  // Expiry applies to any non-terminal open signal (ACTIVE, TP1_HIT, TP2_HIT) after 48 bars
  const expiryAgeMs = TIMEFRAME_DURATION_MS[signal.timeframe] * 48;
  if (!isTerminalStatus(workingStatus) && nowMs - signal.createdAtMs >= expiryAgeMs) {
    const fallbackPrice = livePrice ?? ordered[ordered.length - 1]?.close ?? signal.entryPrice;
    const marketR = isLong
      ? (fallbackPrice - signal.entryPrice) / riskDist
      : (signal.entryPrice - fallbackPrice) / riskDist;
    pushTransition('EXPIRED', fallbackPrice, nowMs, marketR);
  }

  return transitions;
}

/**
 * Convenience helper returning the final outcome from evaluateSubsequentOutcomes (or null if unchanged).
 */
export function evaluateSubsequentOutcome(params: {
  signal: TradingSignal;
  subsequentCandles: Candle[];
  livePrice: number | null;
  riskConfig: RiskConfig;
  nowMs?: number;
}): OutcomeResolution | null {
  const transitions = evaluateSubsequentOutcomes(params);
  if (transitions.length === 0) return null;
  const last = transitions[transitions.length - 1];
  return {
    status: last.newStatus,
    triggerPrice: last.triggerPrice,
    realizedRMultiple: last.realizedRMultiple,
  };
}
