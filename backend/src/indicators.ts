import { Candle, IndicatorSnapshot } from './types.js';

export const MIN_CANDLES_REQUIRED = 205;

export interface IndicatorSeries {
  ema9: number[];
  ema21: number[];
  ema50: number[];
  ema200: number[];
  rsi14: number[];
  macdLine: number[];
  macdSignal: number[];
  macdHistogram: number[];
  bbUpper: number[];
  bbMiddle: number[];
  bbLower: number[];
  atr14: number[];
  vwap: number[];
  volumeSma20: number[];
}

export function computeEma(values: number[], period: number): number[] {
  const out = new Array<number>(values.length).fill(Number.NaN);
  if (values.length < period || period <= 0) return out;
  let sum = 0;
  for (let i = 0; i < period; i++) sum += values[i];
  let ema = sum / period;
  out[period - 1] = ema;
  const k = 2 / (period + 1);
  for (let i = period; i < values.length; i++) {
    ema = (values[i] - ema) * k + ema;
    out[i] = ema;
  }
  return out;
}

export function computeSma(values: number[], period: number): number[] {
  const out = new Array<number>(values.length).fill(Number.NaN);
  if (values.length < period || period <= 0) return out;
  let rolling = 0;
  for (let i = 0; i < values.length; i++) {
    rolling += values[i];
    if (i >= period) rolling -= values[i - period];
    if (i >= period - 1) out[i] = rolling / period;
  }
  return out;
}

export function computeRsi(closes: number[], period = 14): number[] {
  const out = new Array<number>(closes.length).fill(Number.NaN);
  if (closes.length <= period) return out;

  let avgGain = 0;
  let avgLoss = 0;
  for (let i = 1; i <= period; i++) {
    const diff = closes[i] - closes[i - 1];
    if (diff > 0) avgGain += diff;
    else avgLoss += Math.abs(diff);
  }
  avgGain /= period;
  avgLoss /= period;
  out[period] = avgLoss === 0 ? 100 : 100 - 100 / (1 + avgGain / avgLoss);

  for (let i = period + 1; i < closes.length; i++) {
    const diff = closes[i] - closes[i - 1];
    const gain = diff > 0 ? diff : 0;
    const loss = diff < 0 ? Math.abs(diff) : 0;
    avgGain = (avgGain * (period - 1) + gain) / period;
    avgLoss = (avgLoss * (period - 1) + loss) / period;
    out[i] = avgLoss === 0 ? 100 : 100 - 100 / (1 + avgGain / avgLoss);
  }
  return out;
}

export function computeMacd(
  closes: number[],
  fast = 12,
  slow = 26,
  signalPeriod = 9
): { line: number[]; signal: number[]; histogram: number[] } {
  const n = closes.length;
  const line = new Array<number>(n).fill(Number.NaN);
  const signal = new Array<number>(n).fill(Number.NaN);
  const histogram = new Array<number>(n).fill(Number.NaN);

  const emaFast = computeEma(closes, fast);
  const emaSlow = computeEma(closes, slow);

  const validMacd: number[] = [];
  const validIndices: number[] = [];
  for (let i = 0; i < n; i++) {
    if (!Number.isNaN(emaFast[i]) && !Number.isNaN(emaSlow[i])) {
      const m = emaFast[i] - emaSlow[i];
      line[i] = m;
      validMacd.push(m);
      validIndices.push(i);
    }
  }

  const sigEma = computeEma(validMacd, signalPeriod);
  for (let j = 0; j < sigEma.length; j++) {
    if (!Number.isNaN(sigEma[j])) {
      const idx = validIndices[j];
      signal[idx] = sigEma[j];
      histogram[idx] = line[idx] - sigEma[j];
    }
  }
  return { line, signal, histogram };
}

export function computeBollinger(
  closes: number[],
  period = 20,
  stdDevMult = 2.0
): { upper: number[]; middle: number[]; lower: number[] } {
  const n = closes.length;
  const upper = new Array<number>(n).fill(Number.NaN);
  const middle = computeSma(closes, period);
  const lower = new Array<number>(n).fill(Number.NaN);

  for (let i = period - 1; i < n; i++) {
    const mean = middle[i];
    let variance = 0;
    for (let j = i - period + 1; j <= i; j++) {
      const d = closes[j] - mean;
      variance += d * d;
    }
    const sd = Math.sqrt(variance / period);
    upper[i] = mean + stdDevMult * sd;
    lower[i] = mean - stdDevMult * sd;
  }
  return { upper, middle, lower };
}

export function computeAtr(candles: Candle[], period = 14): number[] {
  const n = candles.length;
  const out = new Array<number>(n).fill(Number.NaN);
  if (n <= period) return out;

  const tr = new Array<number>(n).fill(0);
  tr[0] = candles[0].high - candles[0].low;
  for (let i = 1; i < n; i++) {
    const prevClose = candles[i - 1].close;
    tr[i] = Math.max(
      candles[i].high - candles[i].low,
      Math.abs(candles[i].high - prevClose),
      Math.abs(candles[i].low - prevClose)
    );
  }

  let sum = 0;
  for (let i = 1; i <= period; i++) sum += tr[i];
  let atr = sum / period;
  out[period] = atr;
  for (let i = period + 1; i < n; i++) {
    atr = (atr * (period - 1) + tr[i]) / period;
    out[i] = atr;
  }
  return out;
}

export function computeRollingVwap(candles: Candle[], window = 24): number[] {
  const n = candles.length;
  const out = new Array<number>(n).fill(Number.NaN);
  for (let i = 0; i < n; i++) {
    const start = Math.max(0, i - window + 1);
    let pvSum = 0;
    let volSum = 0;
    for (let j = start; j <= i; j++) {
      const typical = (candles[j].high + candles[j].low + candles[j].close) / 3;
      pvSum += typical * candles[j].volume;
      volSum += candles[j].volume;
    }
    out[i] = volSum > 0 ? pvSum / volSum : candles[i].close;
  }
  return out;
}

export function computeAdxLatest(
  candles: Candle[],
  period = 14
): { adx: number; plusDi: number; minusDi: number } {
  const n = candles.length;
  if (n < period * 2 + 2) return { adx: 0, plusDi: 0, minusDi: 0 };

  const tr = new Array<number>(n).fill(0);
  const plusDm = new Array<number>(n).fill(0);
  const minusDm = new Array<number>(n).fill(0);

  for (let i = 1; i < n; i++) {
    const upMove = candles[i].high - candles[i - 1].high;
    const downMove = candles[i - 1].low - candles[i].low;
    plusDm[i] = upMove > downMove && upMove > 0 ? upMove : 0;
    minusDm[i] = downMove > upMove && downMove > 0 ? downMove : 0;
    const prevClose = candles[i - 1].close;
    tr[i] = Math.max(
      candles[i].high - candles[i].low,
      Math.abs(candles[i].high - prevClose),
      Math.abs(candles[i].low - prevClose)
    );
  }

  let smoothTr = 0;
  let smoothPlus = 0;
  let smoothMinus = 0;
  for (let i = 1; i <= period; i++) {
    smoothTr += tr[i];
    smoothPlus += plusDm[i];
    smoothMinus += minusDm[i];
  }

  const dxValues: number[] = [];
  let lastPlusDi = 0;
  let lastMinusDi = 0;

  for (let i = period; i < n; i++) {
    if (i > period) {
      smoothTr = smoothTr - smoothTr / period + tr[i];
      smoothPlus = smoothPlus - smoothPlus / period + plusDm[i];
      smoothMinus = smoothMinus - smoothMinus / period + minusDm[i];
    }
    lastPlusDi = smoothTr > 0 ? (smoothPlus / smoothTr) * 100 : 0;
    lastMinusDi = smoothTr > 0 ? (smoothMinus / smoothTr) * 100 : 0;
    const denom = lastPlusDi + lastMinusDi;
    const dx = denom > 0 ? (Math.abs(lastPlusDi - lastMinusDi) / denom) * 100 : 0;
    dxValues.push(dx);
  }

  if (dxValues.length < period) {
    const avg = dxValues.reduce((a, b) => a + b, 0) / Math.max(1, dxValues.length);
    return { adx: avg, plusDi: lastPlusDi, minusDi: lastMinusDi };
  }

  let adx = 0;
  for (let i = 0; i < period; i++) adx += dxValues[i];
  adx /= period;
  for (let i = period; i < dxValues.length; i++) {
    adx = (adx * (period - 1) + dxValues[i]) / period;
  }
  return { adx, plusDi: lastPlusDi, minusDi: lastMinusDi };
}

export function detectSupportResistance(
  candles: Candle[],
  lookback = 40
): { support: number; resistance: number } {
  const slice = candles.slice(-lookback);
  const price = slice[slice.length - 1].close;
  const swingLows: number[] = [];
  const swingHighs: number[] = [];

  for (let i = 2; i < slice.length - 2; i++) {
    const low = slice[i].low;
    if (
      low <= slice[i - 1].low &&
      low <= slice[i - 2].low &&
      low <= slice[i + 1].low &&
      low <= slice[i + 2].low
    ) {
      swingLows.push(low);
    }
    const high = slice[i].high;
    if (
      high >= slice[i - 1].high &&
      high >= slice[i - 2].high &&
      high >= slice[i + 1].high &&
      high >= slice[i + 2].high
    ) {
      swingHighs.push(high);
    }
  }

  const below = swingLows.filter((v) => v <= price);
  const above = swingHighs.filter((v) => v >= price);

  const support = below.length > 0 ? Math.max(...below) : Math.min(...slice.map((c) => c.low));
  const resistance = above.length > 0 ? Math.min(...above) : Math.max(...slice.map((c) => c.high));

  return { support, resistance };
}

export function computeIndicatorSeries(candles: Candle[]): IndicatorSeries {
  const closes = candles.map((c) => c.close);
  const volumes = candles.map((c) => c.volume);
  const macd = computeMacd(closes);
  const bb = computeBollinger(closes);
  return {
    ema9: computeEma(closes, 9),
    ema21: computeEma(closes, 21),
    ema50: computeEma(closes, 50),
    ema200: computeEma(closes, 200),
    rsi14: computeRsi(closes, 14),
    macdLine: macd.line,
    macdSignal: macd.signal,
    macdHistogram: macd.histogram,
    bbUpper: bb.upper,
    bbMiddle: bb.middle,
    bbLower: bb.lower,
    atr14: computeAtr(candles, 14),
    vwap: computeRollingVwap(candles, 24),
    volumeSma20: computeSma(volumes, 20),
  };
}

export function computeLatestSnapshot(candles: Candle[]): IndicatorSnapshot | null {
  if (candles.length < MIN_CANDLES_REQUIRED) return null;
  const s = computeIndicatorSeries(candles);
  const last = candles.length - 1;
  const required = [
    s.ema9[last],
    s.ema21[last],
    s.ema50[last],
    s.ema200[last],
    s.rsi14[last],
    s.macdLine[last],
    s.macdSignal[last],
    s.macdHistogram[last],
    s.bbUpper[last],
    s.bbMiddle[last],
    s.bbLower[last],
    s.atr14[last],
    s.vwap[last],
    s.volumeSma20[last],
  ];
  if (required.some((v) => !Number.isFinite(v))) return null;
  if (s.atr14[last] <= 0) return null;

  const { adx, plusDi, minusDi } = computeAdxLatest(candles, 14);
  const { support, resistance } = detectSupportResistance(candles, 40);

  return {
    ema9: s.ema9[last],
    ema21: s.ema21[last],
    ema50: s.ema50[last],
    ema200: s.ema200[last],
    rsi14: s.rsi14[last],
    macdLine: s.macdLine[last],
    macdSignal: s.macdSignal[last],
    macdHistogram: s.macdHistogram[last],
    bollingerUpper: s.bbUpper[last],
    bollingerMiddle: s.bbMiddle[last],
    bollingerLower: s.bbLower[last],
    atr14: s.atr14[last],
    vwap: s.vwap[last],
    volume: candles[last].volume,
    volumeSma20: s.volumeSma20[last],
    adx14: adx,
    plusDi14: plusDi,
    minusDi14: minusDi,
    nearestSupport: support,
    nearestResistance: resistance,
  };
}
