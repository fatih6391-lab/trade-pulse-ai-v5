package com.example.domain.engine

import com.example.domain.model.Candle
import com.example.domain.model.SignalDirection
import kotlin.math.abs
import kotlin.math.round

/** BTC 4h market regime. */
enum class MarketRegime { BULLISH, BEARISH, NEUTRAL, UNKNOWN }

data class DerivativesSnapshot(
    val fundingRate: Double?,
    val openInterestChangePct: Double?,
    val priceChangePct: Double?
)

data class ContextPenalty(val penalty: Int, val notes: List<String>)

enum class EntryDriftVerdict { OK, MISSED, INVALIDATED }

/**
 * V5 market-context rules. Mirrors backend/src/context.ts one-to-one so the phone and the 24/7
 * GitHub scanner make identical decisions.
 */
object MarketContextEngine {

    fun classifyRegime(completed4h: List<Candle>?): MarketRegime {
        if (completed4h == null || completed4h.size < TechnicalIndicatorEngine.MIN_CANDLES_REQUIRED) {
            return MarketRegime.UNKNOWN
        }
        val snap = TechnicalIndicatorEngine.computeLatestSnapshot(completed4h) ?: return MarketRegime.UNKNOWN
        val close = completed4h.last().close
        return when {
            close > snap.ema200 && snap.ema21 >= snap.ema50 -> MarketRegime.BULLISH
            close < snap.ema200 && snap.ema21 <= snap.ema50 -> MarketRegime.BEARISH
            else -> MarketRegime.NEUTRAL
        }
    }

    fun isBtcBase(symbol: String): Boolean {
        val base = symbol.substringBefore("/").uppercase()
        return base == "BTC" || base == "WBTC"
    }

    fun conflictsWithRegime(symbol: String, direction: SignalDirection, regime: MarketRegime): Boolean {
        if (isBtcBase(symbol)) return false
        if (regime == MarketRegime.BEARISH && direction == SignalDirection.LONG) return true
        if (regime == MarketRegime.BULLISH && direction == SignalDirection.SHORT) return true
        return false
    }

    /** Positive = price already moved toward TP, negative = toward SL, in R units. */
    fun computeEntryDriftR(direction: SignalDirection, entry: Double, stopLoss: Double, livePrice: Double?): Double? {
        if (livePrice == null || !livePrice.isFinite() || livePrice <= 0.0) return null
        val risk = abs(entry - stopLoss)
        if (risk <= 0.0) return null
        val move = if (direction == SignalDirection.LONG) livePrice - entry else entry - livePrice
        return round(move / risk * 1000.0) / 1000.0
    }

    fun judgeEntryDrift(driftR: Double?, maxFavorableDriftR: Double, maxAdverseDriftR: Double): EntryDriftVerdict {
        if (driftR == null) return EntryDriftVerdict.OK
        if (maxFavorableDriftR > 0 && driftR > maxFavorableDriftR) return EntryDriftVerdict.MISSED
        if (maxAdverseDriftR > 0 && driftR < -maxAdverseDriftR) return EntryDriftVerdict.INVALIDATED
        return EntryDriftVerdict.OK
    }

    fun derivativesPenalty(direction: SignalDirection, snap: DerivativesSnapshot?): ContextPenalty {
        if (snap == null) return ContextPenalty(0, emptyList())
        var penalty = 0
        val notes = mutableListOf<String>()
        snap.fundingRate?.takeIf { it.isFinite() }?.let { f ->
            val crowd = if (direction == SignalDirection.LONG) f else -f
            val pct = String.format(java.util.Locale.US, "%.3f", f * 100)
            if (crowd >= 0.001) {
                penalty += 10
                notes.add("Funding %$pct — çok kalabalık")
            } else if (crowd >= 0.0005) {
                penalty += 5
                notes.add("Funding %$pct — kalabalık")
            }
        }
        val oi = snap.openInterestChangePct
        val pc = snap.priceChangePct
        if (oi != null && pc != null && oi.isFinite() && pc.isFinite()) {
            val withTrade = if (direction == SignalDirection.LONG) pc > 0 else pc < 0
            if (withTrade && oi <= -3.0) {
                penalty += 3
                notes.add("Açık pozisyon düşüyor (${String.format(java.util.Locale.US, "%.1f", oi)}%)")
            }
        }
        return ContextPenalty(penalty, notes)
    }

    fun regimeLabelTr(regime: MarketRegime): String = when (regime) {
        MarketRegime.BULLISH -> "Yükseliş"
        MarketRegime.BEARISH -> "Düşüş"
        MarketRegime.NEUTRAL -> "Yatay"
        MarketRegime.UNKNOWN -> "Bilinmiyor"
    }
}
