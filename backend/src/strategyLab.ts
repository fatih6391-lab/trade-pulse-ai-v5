import { computeAtr, computeEma, computeRsi } from './indicators.js';
import { Candle, SignalDirection } from './types.js';

/**
 * V6 strategy lab: trend-following entries + exits that let winners run.
 *
 * Economic rationale
 * - Crypto shows documented time-series momentum: assets in an established trend tend to keep trending
 *   over days-to-weeks. The edge lives in the fat right tail, so exits must not cap winners at 1-3R.
 * - Costs are paid in % of price but risk is measured in R, so a tight 1h stop (≈1% of price) turns a
 *   0.3% round-trip cost into ≈0.3R per trade. Wider, structure-based stops keep cost per R small.
 * - Altcoins move with BTC; trading against the BTC trend is the weakest bucket.
 *
 * Everything here is pure and causal: decisions at bar i use only data up to bar i.
 */

export type EntryModel = 'PULLBACK' | 'BREAKOUT';
export type ExitModel = 'FIXED' | 'PARTIAL_TRAIL' | 'TRAIL';
export type RegimeMode = 'none' | 'btc';

export interface LabVariant {
  entry: EntryModel;
  exit: ExitModel;
  regime: RegimeMode;
  longOnly?: boolean;
}

export interface LabTrade {
  symbol: string;
  direction: SignalDirection;
  entryTimeMs: number;
  exitTimeMs: number;
  bars: number;
  grossR: number;
  netR: number;
  costR: number;
  stopPct: number;
}

export interface LabSeries {
  ema21: number[];
  ema50: number[];
  ema200: number[];
  atr: number[];
  rsi: number[];
}

export function computeLabSeries(c: Candle[]): LabSeries {
  const closes = c.map((x) => x.close);
  return {
    ema21: computeEma(closes, 21),
    ema50: computeEma(closes, 50),
    ema200: computeEma(closes, 200),
    atr: computeAtr(c, 14),
    rsi: computeRsi(closes, 14),
  };
}

/** BTC trend state per bar time: +1 up, -1 down, 0 flat. Uses BTC 4h: close vs EMA50 and EMA50 slope. */
export function btcTrendAt(btc4h: Candle[], btcEma50: number[], closeTimeMs: number): number {
  let lo = 0;
  let hi = btc4h.length - 1;
  let idx = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    if (btc4h[mid].closeTimeMs <= closeTimeMs) {
      idx = mid;
      lo = mid + 1;
    } else hi = mid - 1;
  }
  if (idx < 60) return 0;
  const e = btcEma50[idx];
  const ePrev = btcEma50[idx - 6]; // one day earlier
  if (!Number.isFinite(e) || !Number.isFinite(ePrev)) return 0;
  const close = btc4h[idx].close;
  if (close > e && e > ePrev) return 1;
  if (close < e && e < ePrev) return -1;
  return 0;
}

export interface EntrySetup {
  direction: SignalDirection;
  entry: number;
  stop: number;
}

const ok = (...xs: number[]) => xs.every((x) => Number.isFinite(x));

/**
 * Trend state of the instrument itself: established trend (EMA50 vs EMA200, price on the right side,
 * EMA50 sloping). +1 up, -1 down, 0 none.
 */
export function trendState(c: Candle[], s: LabSeries, i: number): number {
  if (i < 210) return 0;
  const { ema50, ema200 } = s;
  if (!ok(ema50[i], ema200[i], ema50[i - 10])) return 0;
  const close = c[i].close;
  if (ema50[i] > ema200[i] && close > ema200[i] && ema50[i] > ema50[i - 10]) return 1;
  if (ema50[i] < ema200[i] && close < ema200[i] && ema50[i] < ema50[i - 10]) return -1;
  return 0;
}

function clampStop(direction: SignalDirection, entry: number, rawStop: number, atr: number): number {
  const minD = 1.0 * atr;
  const maxD = 3.0 * atr;
  let d = direction === 'LONG' ? entry - rawStop : rawStop - entry;
  if (!Number.isFinite(d) || d < minD) d = minD;
  if (d > maxD) d = maxD;
  return direction === 'LONG' ? entry - d : entry + d;
}

/**
 * PULLBACK: in an established trend, wait for a pullback to the EMA21 zone with RSI cooling off
 * (long: RSI dipped below 45), then enter when momentum resumes (RSI back above 50, close above EMA21).
 * Stop beyond the pullback's swing extreme.
 */
function pullbackSetup(c: Candle[], s: LabSeries, i: number, trend: number): EntrySetup | null {
  const { ema21, atr, rsi } = s;
  if (!ok(ema21[i], atr[i], rsi[i], rsi[i - 1]) || atr[i] <= 0) return null;
  const close = c[i].close;
  const look = 6;
  if (trend > 0) {
    let touched = false;
    let cooled = false;
    let swing = Infinity;
    for (let k = i - look; k <= i; k++) {
      if (c[k].low <= ema21[k] + 0.25 * atr[k]) touched = true;
      if (rsi[k] < 45) cooled = true;
      swing = Math.min(swing, c[k].low);
    }
    const resumed = rsi[i] >= 50 && rsi[i - 1] < 50 && close > ema21[i];
    if (touched && cooled && resumed) {
      return { direction: 'LONG', entry: close, stop: clampStop('LONG', close, swing - 0.25 * atr[i], atr[i]) };
    }
  } else if (trend < 0) {
    let touched = false;
    let cooled = false;
    let swing = -Infinity;
    for (let k = i - look; k <= i; k++) {
      if (c[k].high >= ema21[k] - 0.25 * atr[k]) touched = true;
      if (rsi[k] > 55) cooled = true;
      swing = Math.max(swing, c[k].high);
    }
    const resumed = rsi[i] <= 50 && rsi[i - 1] > 50 && close < ema21[i];
    if (touched && cooled && resumed) {
      return { direction: 'SHORT', entry: close, stop: clampStop('SHORT', close, swing + 0.25 * atr[i], atr[i]) };
    }
  }
  return null;
}

/** BREAKOUT: close beyond the prior 20-bar extreme in the direction of an established trend. Stop 2 ATR. */
function breakoutSetup(c: Candle[], s: LabSeries, i: number, trend: number): EntrySetup | null {
  const { atr } = s;
  if (!ok(atr[i]) || atr[i] <= 0 || i < 21) return null;
  let hh = -Infinity;
  let ll = Infinity;
  for (let k = i - 20; k < i; k++) {
    hh = Math.max(hh, c[k].high);
    ll = Math.min(ll, c[k].low);
  }
  const close = c[i].close;
  if (trend > 0 && close > hh) return { direction: 'LONG', entry: close, stop: close - 2 * atr[i] };
  if (trend < 0 && close < ll) return { direction: 'SHORT', entry: close, stop: close + 2 * atr[i] };
  return null;
}

export function findSetup(
  entry: EntryModel,
  c: Candle[],
  s: LabSeries,
  i: number,
  btcTrend: number | null,
  longOnly = false
): EntrySetup | null {
  const trend = trendState(c, s, i);
  if (trend === 0) return null;
  if (longOnly && trend < 0) return null;
  // BTC alignment: never trade against a clear BTC trend
  if (btcTrend != null && btcTrend !== 0 && btcTrend !== trend) return null;
  return entry === 'PULLBACK' ? pullbackSetup(c, s, i, trend) : breakoutSetup(c, s, i, trend);
}

export interface ExitResult {
  exitIndex: number;
  grossR: number;
  exitTimeMs: number;
}

/**
 * Simulates a trade opened at the close of bar i.
 * Conservative intrabar order: stop is checked before targets. Gaps through the stop fill at the open.
 * FIXED: thirds at 1R/2R/3R, stop never moves (the V5 live model), 48-bar cap.
 * PARTIAL_TRAIL: half at 2R, then stop to breakeven and the rest trails 3 ATR behind the best close.
 * TRAIL: whole position trails 3 ATR behind the best close (Chandelier exit), no fixed target.
 */
export function simulateExit(
  model: ExitModel,
  c: Candle[],
  s: LabSeries,
  i: number,
  setup: EntrySetup
): ExitResult | null {
  const isLong = setup.direction === 'LONG';
  const R = Math.abs(setup.entry - setup.stop);
  if (R <= 0) return null;
  const toR = (price: number) => ((isLong ? price - setup.entry : setup.entry - price) / R);
  const cap = model === 'FIXED' ? 48 : 300;
  let stop = setup.stop;
  let remaining = 1;
  let realized = 0;
  let best = setup.entry;
  let tranche = 0; // FIXED: number of TPs hit
  let partialDone = false;

  for (let k = i + 1; k < c.length && k <= i + cap; k++) {
    const b = c[k];
    // stop first
    const stopHit = isLong ? b.low <= stop : b.high >= stop;
    if (stopHit) {
      const gap = isLong ? b.open < stop : b.open > stop;
      const fill = gap ? b.open : stop;
      realized += remaining * toR(fill);
      return { exitIndex: k, grossR: realized, exitTimeMs: b.closeTimeMs };
    }
    if (model === 'FIXED') {
      for (const t of [1, 2, 3]) {
        if (tranche < t) {
          const px = isLong ? setup.entry + t * R : setup.entry - t * R;
          const hit = isLong ? b.high >= px : b.low <= px;
          if (!hit) break;
          tranche = t;
          realized += (1 / 3) * t;
          remaining -= 1 / 3;
        }
      }
      if (tranche >= 3) return { exitIndex: k, grossR: realized, exitTimeMs: b.closeTimeMs };
      continue;
    }
    if (model === 'PARTIAL_TRAIL' && !partialDone) {
      const px = isLong ? setup.entry + 2 * R : setup.entry - 2 * R;
      if (isLong ? b.high >= px : b.low <= px) {
        partialDone = true;
        realized += 0.5 * 2;
        remaining = 0.5;
        stop = isLong ? Math.max(stop, setup.entry) : Math.min(stop, setup.entry);
      }
    }
    // trail on close
    best = isLong ? Math.max(best, b.close) : Math.min(best, b.close);
    const a = s.atr[k];
    if (Number.isFinite(a) && a > 0) {
      const trail = isLong ? best - 3 * a : best + 3 * a;
      if (model === 'TRAIL' || partialDone) {
        stop = isLong ? Math.max(stop, trail) : Math.min(stop, trail);
      }
    }
  }
  // time cap / end of data: close at last available close
  const lastK = Math.min(c.length - 1, i + cap);
  if (lastK <= i) return null;
  if (lastK === c.length - 1 && c.length - 1 < i + cap) return null; // unresolved at data end
  realized += remaining * toR(c[lastK].close);
  return { exitIndex: lastK, grossR: realized, exitTimeMs: c[lastK].closeTimeMs };
}

export function runLab(params: {
  symbol: string;
  candles: Candle[];
  variant: LabVariant;
  btc4h?: Candle[] | null;
  btcEma50?: number[] | null;
  roundTripCostPct: number;
}): LabTrade[] {
  const { symbol, candles: c, variant, btc4h, btcEma50, roundTripCostPct } = params;
  const s = computeLabSeries(c);
  const trades: LabTrade[] = [];
  let i = 210;
  while (i < c.length - 1) {
    const btc =
      variant.regime === 'btc' && btc4h && btcEma50 && !/^BTC\//i.test(symbol)
        ? btcTrendAt(btc4h, btcEma50, c[i].closeTimeMs)
        : null;
    const setup = findSetup(variant.entry, c, s, i, btc, variant.longOnly);
    if (!setup) {
      i++;
      continue;
    }
    const ex = simulateExit(variant.exit, c, s, i, setup);
    if (!ex) break;
    const R = Math.abs(setup.entry - setup.stop);
    const costR = (setup.entry * roundTripCostPct) / 100 / R;
    trades.push({
      symbol,
      direction: setup.direction,
      entryTimeMs: c[i].closeTimeMs,
      exitTimeMs: ex.exitTimeMs,
      bars: ex.exitIndex - i,
      grossR: ex.grossR,
      netR: ex.grossR - costR,
      costR,
      stopPct: (R / setup.entry) * 100,
    });
    i = ex.exitIndex + 1;
  }
  return trades;
}

export interface LabStats {
  trades: number;
  winRatePct: number;
  avgNetR: number;
  totalNetR: number;
  profitFactor: number;
  maxDrawdownR: number;
  avgCostR: number;
  avgBars: number;
  longAvgR: number;
  shortAvgR: number;
  longN: number;
  shortN: number;
}

export function labStats(trades: LabTrade[]): LabStats {
  const t = [...trades].sort((a, b) => a.exitTimeMs - b.exitTimeMs);
  const n = t.length;
  const sum = (xs: LabTrade[], f: (x: LabTrade) => number) => xs.reduce((a, x) => a + f(x), 0);
  const gp = sum(t.filter((x) => x.netR > 0), (x) => x.netR);
  const gl = -sum(t.filter((x) => x.netR < 0), (x) => x.netR);
  let eq = 0;
  let peak = 0;
  let mdd = 0;
  for (const x of t) {
    eq += x.netR;
    peak = Math.max(peak, eq);
    mdd = Math.max(mdd, peak - eq);
  }
  const L = t.filter((x) => x.direction === 'LONG');
  const S = t.filter((x) => x.direction === 'SHORT');
  const avg = (xs: LabTrade[], f: (x: LabTrade) => number) => (xs.length ? sum(xs, f) / xs.length : 0);
  return {
    trades: n,
    winRatePct: n ? (t.filter((x) => x.netR > 0).length / n) * 100 : 0,
    avgNetR: avg(t, (x) => x.netR),
    totalNetR: sum(t, (x) => x.netR),
    profitFactor: gl > 0 ? gp / gl : gp > 0 ? 99 : 0,
    maxDrawdownR: mdd,
    avgCostR: avg(t, (x) => x.costR),
    avgBars: avg(t, (x) => x.bars),
    longAvgR: avg(L, (x) => x.netR),
    shortAvgR: avg(S, (x) => x.netR),
    longN: L.length,
    shortN: S.length,
  };
}
