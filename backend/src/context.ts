import { computeLatestSnapshot, MIN_CANDLES_REQUIRED } from './indicators.js';
import { Candle, MarketRegime, SignalDirection } from './types.js';

/**
 * V5 market-context helpers. Pure functions so the scanner, the backtester and the tests share one rule set.
 */

export interface DerivativesSnapshot {
  /** Current funding rate per funding interval (e.g. 0.0001 = 0.01%). */
  fundingRate: number | null;
  /** Open interest change over the last ~4 hours, in percent. */
  openInterestChangePct: number | null;
  /** Perpetual price change over the same window, in percent. */
  priceChangePct: number | null;
}

/**
 * Classifies the BTC market regime from completed 4h candles.
 * BULLISH: close > EMA200 and EMA21 >= EMA50. BEARISH: mirror. Otherwise NEUTRAL.
 */
export function classifyRegime(completed4h: Candle[] | null | undefined): MarketRegime {
  if (!completed4h || completed4h.length < MIN_CANDLES_REQUIRED) return 'UNKNOWN';
  const snap = computeLatestSnapshot(completed4h);
  if (!snap) return 'UNKNOWN';
  const close = completed4h[completed4h.length - 1].close;
  if (close > snap.ema200 && snap.ema21 >= snap.ema50) return 'BULLISH';
  if (close < snap.ema200 && snap.ema21 <= snap.ema50) return 'BEARISH';
  return 'NEUTRAL';
}

export function isBtcBase(baseOrSymbol: string): boolean {
  const base = baseOrSymbol.split('/')[0].toUpperCase();
  return base === 'BTC' || base === 'WBTC';
}

/** True when an altcoin signal fights the BTC regime (LONG in a bearish market, SHORT in a bullish one). */
export function conflictsWithRegime(
  symbol: string,
  direction: SignalDirection,
  regime: MarketRegime
): boolean {
  if (isBtcBase(symbol)) return false;
  if (regime === 'BEARISH' && direction === 'LONG') return true;
  if (regime === 'BULLISH' && direction === 'SHORT') return true;
  return false;
}

/**
 * How far (in R) the live price has already moved from the planned entry.
 * Positive = toward take-profit, negative = toward stop-loss.
 */
export function computeEntryDriftR(
  direction: SignalDirection,
  entry: number,
  stopLoss: number,
  livePrice: number | null | undefined
): number | null {
  if (livePrice == null || !Number.isFinite(livePrice) || livePrice <= 0) return null;
  const risk = Math.abs(entry - stopLoss);
  if (risk <= 0) return null;
  const move = direction === 'LONG' ? livePrice - entry : entry - livePrice;
  return Math.round((move / risk) * 1000) / 1000;
}

export type EntryDriftVerdict = 'OK' | 'MISSED' | 'INVALIDATED';

export function judgeEntryDrift(
  driftR: number | null,
  maxFavorableDriftR: number,
  maxAdverseDriftR: number
): EntryDriftVerdict {
  if (driftR == null) return 'OK';
  if (maxFavorableDriftR > 0 && driftR > maxFavorableDriftR) return 'MISSED';
  if (maxAdverseDriftR > 0 && driftR < -maxAdverseDriftR) return 'INVALIDATED';
  return 'OK';
}

/**
 * Derivatives crowding penalty:
 * - Funding strongly in the trade's favour side means the trade is crowded:
 *   LONG with funding >= 0.05% -> -5, >= 0.10% -> -10. SHORT mirror with negative funding.
 * - Price moving in the trade's direction while open interest FALLS > 3% means the move is driven by
 *   position closing (short covering / long liquidation), not new money -> -3.
 */
export function derivativesPenalty(
  direction: SignalDirection,
  snap: DerivativesSnapshot | null
): { penalty: number; notes: string[] } {
  const notes: string[] = [];
  if (!snap) return { penalty: 0, notes };
  let penalty = 0;
  const f = snap.fundingRate;
  if (f != null && Number.isFinite(f)) {
    const crowd = direction === 'LONG' ? f : -f;
    if (crowd >= 0.001) {
      penalty += 10;
      notes.push(`Funding ${(f * 100).toFixed(3)}% — very crowded ${direction}`);
    } else if (crowd >= 0.0005) {
      penalty += 5;
      notes.push(`Funding ${(f * 100).toFixed(3)}% — crowded ${direction}`);
    }
  }
  const oi = snap.openInterestChangePct;
  const pc = snap.priceChangePct;
  if (oi != null && pc != null && Number.isFinite(oi) && Number.isFinite(pc)) {
    const withTrade = direction === 'LONG' ? pc > 0 : pc < 0;
    if (withTrade && oi <= -3) {
      penalty += 3;
      notes.push(`Open interest ${oi.toFixed(1)}% while price ${pc.toFixed(1)}% — move driven by closing positions`);
    }
  }
  return { penalty, notes };
}
