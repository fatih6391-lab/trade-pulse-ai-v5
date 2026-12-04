package com.example.data.remote

import android.util.Log
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeHealth
import com.example.domain.model.ExchangeId
import com.example.domain.model.HigherTimeframeConfirmation
import com.example.domain.model.IndicatorSnapshot
import com.example.domain.model.ScoreBreakdown
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.example.domain.model.TradingSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "BackendApiClient"

data class UserAuthSession(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresInSec: Int
) {
    override fun toString(): String =
        "UserAuthSession(userId=$userId, role=$role, expiresInSec=$expiresInSec, hasTokens=${accessToken.isNotBlank() && refreshToken.isNotBlank()})"
}

class BackendHttpException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

data class BackendHealthStatus(
    val connected: Boolean,
    val scannerRunning: Boolean = false,
    val scannerInFlight: Boolean = false,
    val telegramConfigured: Boolean = false,
    val totalSignalsOnServer: Int = 0,
    val lastScanAtMs: Long = 0L,
    val scanIntervalMs: Long = 180_000L,
    val isStale: Boolean = false,
    val authError: Boolean = false,
    val authMode: String = "",
    val userRole: String = "",
    val hasAdminConfigured: Boolean = false,
    val latencyMs: Long? = null,
    val exchangeHealth: List<ExchangeHealth> = emptyList(),
    val message: String = "Backend not configured"
)

/**
 * Real REST client connecting the Trade Pulse AI Android app to the V4 Node.js/CCXT/SQLite
 * backend service using per-user JWT authentication (no shared production bearer token in APK),
 * rotating refresh tokens, RBAC enforcement, 24/7 server-side scanning, and server-side Telegram proxy.
 */
class BackendApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun normalizeBaseUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/')

    private fun Request.Builder.withBearerAuth(token: String): Request.Builder {
        if (token.isNotBlank()) {
            header("Authorization", "Bearer ${token.trim()}")
        }
        return this
    }

    // ==================== PER-USER AUTHENTICATION ====================

    suspend fun registerUser(
        baseUrl: String,
        email: String,
        password: String,
        displayName: String = ""
    ): Result<UserAuthSession> = postAuthCredentials(
        baseUrl = baseUrl,
        path = "/api/auth/register",
        email = email,
        password = password,
        displayName = displayName
    )

    suspend fun bootstrapAdmin(
        baseUrl: String,
        email: String,
        password: String,
        displayName: String = ""
    ): Result<UserAuthSession> = postAuthCredentials(
        baseUrl = baseUrl,
        path = "/api/auth/bootstrap-admin",
        email = email,
        password = password,
        displayName = displayName
    )

    suspend fun loginUser(
        baseUrl: String,
        email: String,
        password: String
    ): Result<UserAuthSession> = postAuthCredentials(
        baseUrl = baseUrl,
        path = "/api/auth/login",
        email = email,
        password = password,
        displayName = ""
    )

    private suspend fun postAuthCredentials(
        baseUrl: String,
        path: String,
        email: String,
        password: String,
        displayName: String
    ): Result<UserAuthSession> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) return Result.failure(IllegalStateException("Enter your Backend Server URL first."))
        return try {
            withContext(Dispatchers.IO) {
                val payload = JSONObject().apply {
                    put("email", email.trim())
                    put("password", password)
                    if (displayName.isNotBlank()) {
                        put("displayName", displayName.trim())
                    }
                }.toString()
                val request = Request.Builder()
                    .url("$base$path")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST $path", resp.code, body))
                        )
                    }
                    parseAuthSession(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshSession(baseUrl: String, refreshToken: String): Result<UserAuthSession> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank() || refreshToken.isBlank()) {
            return Result.failure(IllegalStateException("Missing backend URL or refresh token"))
        }
        return try {
            withContext(Dispatchers.IO) {
                val payload = JSONObject().apply {
                    put("refreshToken", refreshToken.trim())
                }.toString()
                val request = Request.Builder()
                    .url("$base/api/auth/refresh")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST /api/auth/refresh", resp.code, body))
                        )
                    }
                    parseAuthSession(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logoutUser(baseUrl: String, refreshToken: String): Result<Unit> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank() || refreshToken.isBlank()) return Result.success(Unit)
        return try {
            withContext(Dispatchers.IO) {
                val payload = JSONObject().apply {
                    put("refreshToken", refreshToken.trim())
                }.toString()
                val request = Request.Builder()
                    .url("$base/api/auth/logout")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use {
                    Result.success(Unit)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseAuthSession(body: String): Result<UserAuthSession> {
        return runCatching {
            val root = JSONObject(body)
            val userObj = root.getJSONObject("user")
            UserAuthSession(
                userId = userObj.getString("id"),
                email = userObj.getString("email"),
                displayName = userObj.optString("displayName", userObj.getString("email")),
                role = userObj.optString("role", "USER").uppercase(),
                accessToken = root.getString("accessToken"),
                refreshToken = root.getString("refreshToken"),
                expiresInSec = root.optInt("expiresInSec", 900)
            )
        }
    }

    // ==================== HEALTH & SIGNALS ====================

    suspend fun checkHealth(
        baseUrl: String,
        accessToken: String,
        nowMs: Long = System.currentTimeMillis()
    ): BackendHealthStatus {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) {
            return BackendHealthStatus(
                connected = false,
                message = "No backend URL configured — running direct public exchange mode + OS JobScheduler."
            )
        }
        val startMs = System.currentTimeMillis()
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$base/api/health")
                    .withBearerAuth(accessToken)
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    if (!resp.isSuccessful) {
                        val errMsg = when (resp.code) {
                            401 -> "Sign in required (HTTP 401): log in or register an account in Settings."
                            403 -> "Administrator privileges required (HTTP 403)."
                            426 -> "HTTPS required (HTTP 426): use an https:// backend URL in production."
                            429 -> "Rate limited (HTTP 429): retry shortly."
                            else -> "Backend HTTP ${resp.code}"
                        }
                        return@withContext BackendHealthStatus(
                            connected = false,
                            authError = resp.code == 401 || resp.code == 403,
                            latencyMs = latency,
                            message = errMsg
                        )
                    }
                    val json = JSONObject(body)
                    val scannerRunning = json.optBoolean("scannerRunning", false)
                    val scannerInFlight = json.optBoolean("scannerInFlight", false)
                    val telegramConfigured = json.optBoolean("telegramConfigured", false)
                    val signalCount = json.optInt("signalCount", 0)
                    val lastScanAtMs = json.optLong("lastScanAtMs", 0L)
                    val scanIntervalMs = json.optLong("scanIntervalMs", 180_000L).coerceAtLeast(10_000L)
                    val staleThresholdMs = maxOf(scanIntervalMs * 2L, 15 * 60_000L)
                    val isStale = lastScanAtMs > 0L && (nowMs - lastScanAtMs) > staleThresholdMs
                    val exchanges = parseExchangeHealthArray(json.optJSONArray("exchangeHealth"))
                    val authMode = json.optString("authMode", "USER_JWT_RBAC")
                    val userRole = json.optString("userRole", "USER")
                    val hasAdminConfigured = json.optBoolean("hasAdminConfigured", false)

                    val stateLabel = when {
                        scannerInFlight -> "SCANNING"
                        scannerRunning && isStale -> "STALE"
                        scannerRunning -> "ACTIVE"
                        else -> "IDLE"
                    }
                    BackendHealthStatus(
                        connected = true,
                        scannerRunning = scannerRunning,
                        scannerInFlight = scannerInFlight,
                        telegramConfigured = telegramConfigured,
                        totalSignalsOnServer = signalCount,
                        lastScanAtMs = lastScanAtMs,
                        scanIntervalMs = scanIntervalMs,
                        isStale = isStale,
                        authError = false,
                        authMode = authMode,
                        userRole = userRole,
                        hasAdminConfigured = hasAdminConfigured,
                        latencyMs = latency,
                        exchangeHealth = exchanges,
                        message = "Connected (${latency}ms) • $userRole • Scanner $stateLabel • $signalCount signal(s)"
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Backend health check failed: ${e.message}")
            BackendHealthStatus(
                connected = false,
                message = "Backend disconnected: ${e.message?.take(90) ?: "connection error"}"
            )
        }
    }

    /**
     * V5: reads the public read-only feed written by the 24/7 GitHub Actions scanner
     * (raw.githubusercontent.com/.../public/signals.json). No authentication, no secrets.
     */
    suspend fun fetchPublicFeed(feedUrl: String): Result<Pair<List<TradingSignal>, Long>> {
        val url = feedUrl.trim()
        if (!url.startsWith("https://")) return Result.failure(IllegalStateException("Feed URL must start with https://"))
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IOException("HTTP ${resp.code} (feed)"))
                    }
                    val root = JSONObject(body)
                    val arr = root.optJSONArray("signals") ?: JSONArray()
                    val parsed = ArrayList<TradingSignal>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        parseBackendSignal(obj)?.let { parsed.add(it) }
                    }
                    Result.success(parsed to root.optLong("lastScanAtMs", 0L))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchSignals(baseUrl: String, accessToken: String): Result<List<TradingSignal>> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) return Result.failure(IllegalStateException("Backend URL not configured"))
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$base/api/signals")
                    .withBearerAuth(accessToken)
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(
                            BackendHttpException(resp.code, formatHttpError("GET /api/signals", resp.code, body))
                        )
                    }
                    val root = JSONObject(body)
                    val arr = root.optJSONArray("signals") ?: JSONArray()
                    val parsed = ArrayList<TradingSignal>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        parseBackendSignal(obj)?.let { parsed.add(it) }
                    }
                    Result.success(parsed)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setRemoteScannerRunning(baseUrl: String, accessToken: String, start: Boolean): Result<String> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) return Result.failure(IllegalStateException("Backend URL not configured"))
        val path = if (start) "/api/scanner/start" else "/api/scanner/stop"
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$base$path")
                    .withBearerAuth(accessToken)
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        Result.success(if (start) "Remote 24/7 backend scanner started" else "Remote backend scanner stopped")
                    } else {
                        Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST $path", resp.code, body))
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun triggerRemoteScanOnce(baseUrl: String, accessToken: String): Result<String> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) return Result.failure(IllegalStateException("Backend URL not configured"))
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$base/api/scanner/run-once")
                    .withBearerAuth(accessToken)
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val run = runCatching { JSONObject(body).optJSONObject("run") }.getOrNull()
                        val gen = run?.optInt("signalsGenerated", 0) ?: 0
                        val upd = run?.optInt("outcomesUpdated", 0) ?: 0
                        Result.success("Server scan complete: $gen new signal(s), $upd outcome update(s)")
                    } else {
                        Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST /api/scanner/run-once", resp.code, body))
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun dispatchTelegramViaBackend(
        baseUrl: String,
        accessToken: String,
        signalId: String,
        eventType: String,
        formattedMessage: String
    ): Result<String> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) {
            return Result.failure(
                IllegalStateException("Configure your Trade Pulse Backend URL in Settings so Telegram bot tokens stay server-side.")
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                val payload = JSONObject().apply {
                    put("signalId", signalId)
                    put("eventType", eventType)
                    put("message", formattedMessage)
                }.toString()
                val request = Request.Builder()
                    .url("$base/api/telegram/notify")
                    .withBearerAuth(accessToken)
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val dedup = runCatching { JSONObject(body).optBoolean("deduplicated", false) }.getOrDefault(false)
                        Result.success(if (dedup) "Already delivered (deduplicated by backend)" else "Delivered securely via backend Telegram proxy")
                    } else {
                        Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST /api/telegram/notify", resp.code, body))
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendTelegramTestViaBackend(baseUrl: String, accessToken: String): Result<String> {
        val base = normalizeBaseUrl(baseUrl)
        if (base.isBlank()) {
            return Result.failure(
                IllegalStateException("Enter your Trade Pulse Backend URL in Settings first. Bot tokens are kept strictly on the backend server.")
            )
        }
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("$base/api/telegram/test")
                    .withBearerAuth(accessToken)
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        Result.success("Backend delivered test alert to Telegram!")
                    } else {
                        Result.failure(
                            BackendHttpException(resp.code, formatHttpError("POST /api/telegram/test", resp.code, body))
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun formatHttpError(endpoint: String, code: Int, body: String): String {
        val serverErr = runCatching { JSONObject(body).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
        if (serverErr != null) return serverErr
        return when (code) {
            401 -> "Sign in required (HTTP 401)"
            403 -> "Administrator privileges required (HTTP 403)"
            else -> "$endpoint HTTP $code"
        }
    }

    private fun parseExchangeHealthArray(arr: JSONArray?): List<ExchangeHealth> {
        if (arr == null) return emptyList()
        val list = ArrayList<ExchangeHealth>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val exId = obj.optString("exchange").takeIf { it.isNotBlank() } ?: continue
            val state = when (obj.optString("state", "OFFLINE").uppercase()) {
                "CONNECTED" -> ConnectionState.CONNECTED
                "DEGRADED" -> ConnectionState.DEGRADED
                "CHECKING" -> ConnectionState.CHECKING
                else -> ConnectionState.OFFLINE
            }
            val latency = if (obj.has("latencyMs") && !obj.isNull("latencyMs")) obj.optLong("latencyMs") else null
            val errMsg = if (obj.has("errorMessage") && !obj.isNull("errorMessage")) {
                obj.optString("errorMessage").takeIf { it.isNotBlank() }
            } else null
            list.add(
                ExchangeHealth(
                    exchange = ExchangeId.fromId(exId),
                    state = state,
                    latencyMs = latency,
                    discoveredUsdtPairs = obj.optInt("discoveredUsdtPairs", 0),
                    liquidUsdtPairs = obj.optInt("liquidUsdtPairs", 0),
                    lastCheckedMs = obj.optLong("lastCheckedMs", System.currentTimeMillis()),
                    errorMessage = errMsg
                )
            )
        }
        return list
    }

    private fun parseBackendSignal(obj: JSONObject): TradingSignal? {
        return runCatching {
            val indObj = obj.getJSONObject("indicators")
            val scoreObj = obj.getJSONObject("scoreBreakdown")
            val htfObj = obj.optJSONObject("htfConfirmation")
            val tf = Timeframe.fromCode(obj.getString("timeframe"))
            val htfTrend = htfObj?.optString("htfTrend", "UNAVAILABLE") ?: "UNAVAILABLE"
            val isHighestTf = htfObj?.optBoolean("isHighestTimeframe", tf == Timeframe.H4) ?: (tf == Timeframe.H4)
            val note = htfObj?.optString("confirmationNote")?.takeIf { it.isNotBlank() } ?: when {
                isHighestTf -> "4h is the highest available timeframe; macro EMA50/EMA200 alignment used directly."
                htfTrend == "UNAVAILABLE" -> "Higher timeframe data unavailable or stale — not treated as confirmed."
                else -> "Higher timeframe trend evaluated as $htfTrend."
            }
            TradingSignal(
                id = obj.getString("id"),
                exchange = ExchangeId.fromId(obj.getString("exchange")),
                symbol = obj.getString("symbol"),
                rawSymbol = obj.optString("rawSymbol", obj.getString("symbol")),
                direction = SignalDirection.valueOf(obj.getString("direction")),
                timeframe = tf,
                score = obj.getInt("score"),
                scoreBreakdown = ScoreBreakdown(
                    trendAlignment = scoreObj.optInt("trendAlignment"),
                    momentum = scoreObj.optInt("momentum"),
                    volumeConfirmation = scoreObj.optInt("volumeConfirmation"),
                    rsiMacdConfirmation = scoreObj.optInt("rsiMacdConfirmation"),
                    supportResistance = scoreObj.optInt("supportResistance"),
                    multiTimeframe = scoreObj.optInt("multiTimeframe")
                ),
                entryPrice = obj.getDouble("entryPrice"),
                stopLoss = obj.getDouble("stopLoss"),
                takeProfit1 = obj.getDouble("takeProfit1"),
                takeProfit2 = obj.getDouble("takeProfit2"),
                takeProfit3 = obj.getDouble("takeProfit3"),
                riskRewardRatio = obj.optDouble("riskRewardRatio", 3.0),
                status = runCatching { SignalStatus.valueOf(obj.optString("status", "ACTIVE")) }
                    .getOrDefault(SignalStatus.ACTIVE),
                realizedRMultiple = if (obj.has("realizedRMultiple") && !obj.isNull("realizedRMultiple")) {
                    obj.getDouble("realizedRMultiple")
                } else null,
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                candleCloseTimeMs = obj.optLong("candleCloseTimeMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
                indicators = IndicatorSnapshot(
                    ema9 = indObj.optDouble("ema9"),
                    ema21 = indObj.optDouble("ema21"),
                    ema50 = indObj.optDouble("ema50"),
                    ema200 = indObj.optDouble("ema200"),
                    rsi14 = indObj.optDouble("rsi14"),
                    macdLine = indObj.optDouble("macdLine"),
                    macdSignal = indObj.optDouble("macdSignal"),
                    macdHistogram = indObj.optDouble("macdHistogram"),
                    bollingerUpper = indObj.optDouble("bollingerUpper"),
                    bollingerMiddle = indObj.optDouble("bollingerMiddle"),
                    bollingerLower = indObj.optDouble("bollingerLower"),
                    atr14 = indObj.optDouble("atr14"),
                    vwap = indObj.optDouble("vwap"),
                    volume = indObj.optDouble("volume"),
                    volumeSma20 = indObj.optDouble("volumeSma20"),
                    adx14 = indObj.optDouble("adx14"),
                    plusDi14 = indObj.optDouble("plusDi14"),
                    minusDi14 = indObj.optDouble("minusDi14"),
                    nearestSupport = indObj.optDouble("nearestSupport"),
                    nearestResistance = indObj.optDouble("nearestResistance")
                ),
                htfConfirmation = HigherTimeframeConfirmation(
                    higherTimeframe = htfObj?.optString("higherTimeframe")?.takeIf { it.isNotBlank() }?.let { Timeframe.fromCode(it) },
                    agreed = htfObj?.optBoolean("agreed", false) ?: false,
                    htfTrend = htfTrend,
                    htfEma50 = if (htfObj != null && htfObj.has("htfEma50") && !htfObj.isNull("htfEma50")) htfObj.optDouble("htfEma50") else null,
                    htfEma200 = if (htfObj != null && htfObj.has("htfEma200") && !htfObj.isNull("htfEma200")) htfObj.optDouble("htfEma200") else null,
                    htfRsi14 = if (htfObj != null && htfObj.has("htfRsi14") && !htfObj.isNull("htfRsi14")) htfObj.optDouble("htfRsi14") else null,
                    isHighestTimeframe = isHighestTf,
                    confirmationNote = note
                ),
                aiExplanation = null,
                quoteVolume24h = obj.optDouble("quoteVolume24h", 0.0),
                contextNote = htfObj?.optJSONObject("marketContext")?.let { mc ->
                    buildList {
                        mc.optString("btcRegime").takeIf { it.isNotBlank() }?.let { add("BTC: $it") }
                        if (mc.has("fundingRate") && !mc.isNull("fundingRate")) {
                            add("Funding: " + String.format(java.util.Locale.US, "%.3f%%", mc.optDouble("fundingRate") * 100))
                        }
                        mc.optString("stopMethod").takeIf { it.isNotBlank() }?.let { add("Stop: $it") }
                        val pen = mc.optInt("penalty", 0)
                        if (pen > 0) add("Ceza: -$pen")
                    }.joinToString(" • ").ifBlank { null }
                }
            )
        }.getOrNull()
    }
}
