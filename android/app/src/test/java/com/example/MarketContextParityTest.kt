package com.example

import com.example.domain.engine.DerivativesSnapshot
import com.example.domain.engine.EntryDriftVerdict
import com.example.domain.engine.MarketContextEngine
import com.example.domain.engine.MarketRegime
import com.example.domain.engine.SignalScoringEngine
import com.example.domain.model.RiskConfig
import com.example.domain.model.SignalDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Same expectations as backend/tests/v5.test.ts so the phone and the GitHub scanner stay in lockstep.
 */
class MarketContextParityTest {

    @Test
    fun regimeConflicts() {
        assertTrue(MarketContextEngine.conflictsWithRegime("ETH/USDT", SignalDirection.LONG, MarketRegime.BEARISH))
        assertTrue(MarketContextEngine.conflictsWithRegime("ETH/USDT", SignalDirection.SHORT, MarketRegime.BULLISH))
        assertFalse(MarketContextEngine.conflictsWithRegime("ETH/USDT", SignalDirection.LONG, MarketRegime.BULLISH))
        assertFalse(MarketContextEngine.conflictsWithRegime("BTC/USDT", SignalDirection.SHORT, MarketRegime.BULLISH))
        assertFalse(MarketContextEngine.conflictsWithRegime("ETH/USDT", SignalDirection.LONG, MarketRegime.UNKNOWN))
        assertEquals(MarketRegime.UNKNOWN, MarketContextEngine.classifyRegime(emptyList()))
    }

    @Test
    fun entryDrift() {
        assertEquals(0.5, MarketContextEngine.computeEntryDriftR(SignalDirection.LONG, 100.0, 98.0, 101.0)!!, 1e-9)
        assertEquals(-0.5, MarketContextEngine.computeEntryDriftR(SignalDirection.SHORT, 100.0, 102.0, 101.0)!!, 1e-9)
        assertNull(MarketContextEngine.computeEntryDriftR(SignalDirection.LONG, 100.0, 98.0, null))
        assertEquals(EntryDriftVerdict.MISSED, MarketContextEngine.judgeEntryDrift(0.5, 0.35, 0.5))
        assertEquals(EntryDriftVerdict.INVALIDATED, MarketContextEngine.judgeEntryDrift(-0.6, 0.35, 0.5))
        assertEquals(EntryDriftVerdict.OK, MarketContextEngine.judgeEntryDrift(0.1, 0.35, 0.5))
        assertEquals(EntryDriftVerdict.OK, MarketContextEngine.judgeEntryDrift(5.0, 0.0, 0.0))
    }

    @Test
    fun derivativesPenalty() {
        assertEquals(0, MarketContextEngine.derivativesPenalty(SignalDirection.LONG, null).penalty)
        assertEquals(5, MarketContextEngine.derivativesPenalty(SignalDirection.LONG, DerivativesSnapshot(0.0006, 2.0, 1.0)).penalty)
        assertEquals(13, MarketContextEngine.derivativesPenalty(SignalDirection.LONG, DerivativesSnapshot(0.0012, -4.0, 2.0)).penalty)
        assertEquals(10, MarketContextEngine.derivativesPenalty(SignalDirection.SHORT, DerivativesSnapshot(-0.0011, null, null)).penalty)
        assertEquals(0, MarketContextEngine.derivativesPenalty(SignalDirection.SHORT, DerivativesSnapshot(0.0012, 1.0, -1.0)).penalty)
    }

    @Test
    fun structureStops() {
        val cfg = RiskConfig()
        val s = SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.LONG, cfg, 97.0)!!
        assertEquals("STRUCTURE", s.stopMethod)
        assertEquals(96.5, s.stopLoss, 1e-9)
        assertEquals(103.5, s.tp1, 1e-9)
        val a = SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.LONG, cfg, 99.9)!!
        assertEquals("ATR", a.stopMethod)
        assertEquals(97.0, a.stopLoss, 1e-9)
        assertEquals("ATR", SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.SHORT, cfg, 110.0)!!.stopMethod)
        val near = SignalScoringEngine.calculateRiskLevels(100.0, 2.0, SignalDirection.SHORT, cfg, 102.0)!!
        assertEquals("STRUCTURE", near.stopMethod)
        assertEquals(102.5, near.stopLoss, 1e-9)
    }
}
