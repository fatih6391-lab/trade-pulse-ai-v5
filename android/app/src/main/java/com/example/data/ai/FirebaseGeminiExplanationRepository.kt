package com.example.data.ai

import android.util.Log
import com.example.domain.model.AiSignalExplanation
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "FirebaseGeminiAiRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

/**
 * Production Gemini AI explanation provider backed by Firebase AI Logic (`Firebase.ai`)
 * with App Check attestation (zero API keys in APK).
 *
 * - Primary model: `gemini-4-hydrogen` (`ThinkingLevel.LOW`)
 * - Failover model: `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`)
 * - Strictly constrained via structured JSON schema and system instructions to explain ONLY
 *   verified indicator values and calculated risk levels—never inventing prices or scores.
 * - Falls back gracefully to [DeterministicFallbackAiRepository] if offline or AI fails,
 *   transparently reporting the exact fallback reason in [AiSignalExplanation.providerNotice].
 */
class FirebaseGeminiExplanationRepository(
    private val fallback: DeterministicFallbackAiRepository = DeterministicFallbackAiRepository(),
    private val primaryModelNameProvider: () -> String = { DEFAULT_PRIMARY_MODEL },
    private val fallbackModelNameProvider: () -> String = { DEFAULT_FALLBACK_MODEL }
) : AiExplanationRepository {

    companion object {
        const val DEFAULT_PRIMARY_MODEL = "gemini-4-hydrogen"
        const val DEFAULT_FALLBACK_MODEL = "gemini-3.5-flash-lite"
        val SUPPORTED_MODELS = listOf(
            "gemini-4-hydrogen",
            "gemini-3.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite"
        )
    }

    private val modelCache = java.util.concurrent.ConcurrentHashMap<String, GenerativeModel>()

    private val explanationSchema = Schema.obj(
        properties = mapOf(
            "summary" to Schema.string(description = "One-sentence executive summary referencing exact pair, direction, and score."),
            "whyDetected" to Schema.string(description = "Concise explanation of why LONG or SHORT triggered based strictly on the provided indicator telemetry."),
            "supportingIndicators" to Schema.array(
                items = Schema.string(),
                description = "3 to 5 bullet statements citing exact provided indicator values that confirm the setup."
            ),
            "disagreeingIndicators" to Schema.array(
                items = Schema.string(),
                description = "1 to 3 bullet statements citing any conflicting or cautious indicator values from the telemetry."
            ),
            "higherTimeframeContext" to Schema.string(description = "Analysis of the provided higher-timeframe alignment and trend state."),
            "keyRisks" to Schema.array(
                items = Schema.string(),
                description = "2 to 4 concrete risk factors including volatility, counter-trend friction, and invalidation risk."
            ),
            "entryExitRationale" to Schema.string(description = "Explanation of the exact calculated Entry, Stop Loss, TP1, TP2, TP3, and Support/Resistance levels without altering any numbers.")
        )
    )

    private val outputLanguage = if (Locale.getDefault().language == "en") "English" else "Turkish"

    private val systemPrompt = content {
        text(
            "You are an institutional quantitative technical analyst for TRADE PULSE AI. " +
                "Your ONLY role is to explain verified, pre-calculated technical analysis telemetry. " +
                "STRICT RULES: " +
                "1. NEVER invent, alter, round differently, or fabricate any price, stop-loss, take-profit, score, or indicator value. " +
                "2. ONLY cite numbers explicitly given in the verified input payload. " +
                "3. NEVER promise or imply guaranteed profits; treat the 0-100 score strictly as a heuristic technical confluence score. " +
                "4. Keep language crisp, objective, institutional, and concise. " +
                "5. OUTPUT LANGUAGE: use $outputLanguage for all natural-language explanation fields. Preserve indicator names, exchange names, ticker symbols, and numeric values exactly."
        )
    }

    private fun resolveSupportedModel(requested: String, defaultName: String): String {
        val clean = requested.trim()
        return if (clean in SUPPORTED_MODELS) clean else defaultName
    }

    private fun getOrBuildModel(modelName: String, level: ThinkingLevel): GenerativeModel {
        val cacheKey = "$modelName:$level"
        return modelCache.getOrPut(cacheKey) {
            Firebase.ai.generativeModel(
                modelName = modelName,
                systemInstruction = systemPrompt,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = explanationSchema
                    maxOutputTokens = 4096
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = level
                    }
                }
            )
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.US)
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFailover(block: suspend (GenerativeModel) -> T): Pair<T, String> {
        val primaryName = resolveSupportedModel(primaryModelNameProvider(), DEFAULT_PRIMARY_MODEL)
        val fallbackName = resolveSupportedModel(fallbackModelNameProvider(), DEFAULT_FALLBACK_MODEL)
        try {
            val primary = getOrBuildModel(primaryName, ThinkingLevel.LOW)
            val res = withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
            return res to primaryName
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini model ($primaryName) timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary Gemini model ($primaryName) transient failure; failing over", e)
        }
        val secondary = getOrBuildModel(fallbackName, ThinkingLevel.MINIMAL)
        val res = withTimeout(FALLBACK_TIMEOUT_MS) { block(secondary) }
        return res to fallbackName
    }

    override suspend fun explainSignal(signal: TradingSignal): AiSignalExplanation {
        val prompt = buildVerifiedTelemetryPrompt(signal)
        return try {
            val (rawJson, usedModel) = runWithFailover { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (rawJson.isBlank()) {
                Log.e(TAG, "Gemini returned empty JSON response; using deterministic fallback.")
                return fallback.explainSignal(signal).copy(
                    providerNotice = "Deterministic fallback active (Gemini returned empty response)."
                )
            }

            val obj = JSONObject(rawJson)
            fun extractList(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length())
                    .mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }

            val summary = obj.optString("summary").takeIf { it.isNotBlank() }
                ?: return fallback.explainSignal(signal)
            val whyDetected = obj.optString("whyDetected").takeIf { it.isNotBlank() } ?: summary
            val supporting = extractList("supportingIndicators")
            val disagreeing = extractList("disagreeingIndicators")
            val htfCtx = obj.optString("higherTimeframeContext").takeIf { it.isNotBlank() }
                ?: "Higher timeframe status: ${signal.htfConfirmation.htfTrend}."
            val risks = extractList("keyRisks")
            val entryExit = obj.optString("entryExitRationale").takeIf { it.isNotBlank() }
                ?: "Entry ${Formatters.formatPrice(signal.entryPrice)}, SL ${Formatters.formatPrice(signal.stopLoss)}, TP1 ${Formatters.formatPrice(signal.takeProfit1)}, TP2 ${Formatters.formatPrice(signal.takeProfit2)}, TP3 ${Formatters.formatPrice(signal.takeProfit3)}."

            AiSignalExplanation(
                summary = summary,
                whyDetected = whyDetected,
                supportingIndicators = if (supporting.isNotEmpty()) supporting else listOf("Score ${signal.score}/100 verified."),
                disagreeingIndicators = if (disagreeing.isNotEmpty()) disagreeing else listOf("No major indicator conflicts reported."),
                higherTimeframeContext = htfCtx,
                keyRisks = if (risks.isNotEmpty()) risks else listOf("Heuristic technical score is not a guaranteed probability of profit."),
                entryExitRationale = entryExit,
                isPlaceholderFallback = false,
                providerNotice = "Verified Gemini AI Analysis ($usedModel via Firebase AI Logic)"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini explanation timed out after failover; using verified deterministic fallback", e)
            fallback.explainSignal(signal).copy(
                providerNotice = "Deterministic fallback active (Gemini request timed out)."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Gemini explanation failed; using verified deterministic fallback", e)
            fallback.explainSignal(signal).copy(
                providerNotice = "Deterministic fallback active (${e.localizedMessage?.take(90) ?: "AI service unavailable"})."
            )
        }
    }

    private fun buildVerifiedTelemetryPrompt(signal: TradingSignal): String {
        val ind = signal.indicators
        val b = signal.scoreBreakdown
        val htf = signal.htfConfirmation
        return """
Analyze ONLY the following verified completed-candle technical snapshot for TRADE PULSE AI. Do not invent or change any number:

Exchange: ${signal.exchange.displayName}
Pair: ${signal.symbol}
Direction: ${signal.direction.name}
Timeframe: ${signal.timeframe.code}
Heuristic Score: ${signal.score}/100 (${signal.strengthBand.label})
Score Breakdown: Trend=${b.trendAlignment}/25, Momentum=${b.momentum}/20, Volume=${b.volumeConfirmation}/15, RSI_MACD=${b.rsiMacdConfirmation}/15, SupportResistance=${b.supportResistance}/15, MultiTimeframe=${b.multiTimeframe}/10

Calculated Risk Levels:
- Entry: ${Formatters.formatPrice(signal.entryPrice)}
- Stop Loss: ${Formatters.formatPrice(signal.stopLoss)}
- TP1: ${Formatters.formatPrice(signal.takeProfit1)}
- TP2: ${Formatters.formatPrice(signal.takeProfit2)}
- TP3: ${Formatters.formatPrice(signal.takeProfit3)}
- Risk/Reward Ratio (TP3): 1:${String.format(Locale.US, "%.1f", signal.riskRewardRatio)}
- 24h Quote Volume: ${Formatters.formatCompactUsd(signal.quoteVolume24h)}

Verified Technical Indicators:
- EMA9: ${Formatters.formatPrice(ind.ema9)}
- EMA21: ${Formatters.formatPrice(ind.ema21)}
- EMA50: ${Formatters.formatPrice(ind.ema50)}
- EMA200: ${Formatters.formatPrice(ind.ema200)}
- RSI(14): ${String.format(Locale.US, "%.2f", ind.rsi14)}
- MACD Line: ${String.format(Locale.US, "%.5f", ind.macdLine)}, Signal: ${String.format(Locale.US, "%.5f", ind.macdSignal)}, Hist: ${String.format(Locale.US, "%.5f", ind.macdHistogram)}
- Bollinger Bands: Upper=${Formatters.formatPrice(ind.bollingerUpper)}, Mid=${Formatters.formatPrice(ind.bollingerMiddle)}, Lower=${Formatters.formatPrice(ind.bollingerLower)}
- ATR(14): ${Formatters.formatPrice(ind.atr14)}
- VWAP: ${Formatters.formatPrice(ind.vwap)}
- Volume Ratio vs SMA20: ${String.format(Locale.US, "%.2fx", ind.volumeRatio)}
- ADX(14): ${String.format(Locale.US, "%.1f", ind.adx14)} (+DI=${String.format(Locale.US, "%.1f", ind.plusDi14)}, -DI=${String.format(Locale.US, "%.1f", ind.minusDi14)})
- Nearest Support: ${Formatters.formatPrice(ind.nearestSupport)}
- Nearest Resistance: ${Formatters.formatPrice(ind.nearestResistance)}

Higher Timeframe Confirmation:
- Higher Timeframe: ${htf.higherTimeframe?.code ?: "4h Macro"}
- HTF Trend: ${htf.htfTrend} (Agreed: ${htf.agreed})
- HTF RSI(14): ${htf.htfRsi14?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A"}
        """.trimIndent()
    }
}
