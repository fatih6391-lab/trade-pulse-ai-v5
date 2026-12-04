package com.example

import com.example.data.remote.BackendApiClient
import com.example.data.remote.BackendHttpException
import com.example.domain.model.ConnectionState
import com.example.domain.model.ExchangeId
import com.example.domain.model.SignalDirection
import com.example.domain.model.SignalStatus
import com.example.domain.model.Timeframe
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/**
 * Offline integration test verifying Android BackendApiClient against a local HTTP stub
 * matching the V4 Express backend contract (per-user JWT auth, refresh token rotation,
 * 401 vs 403 RBAC distinction, stale data, disconnection, exchangeHealth, and signal parsing).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackendApiClientTest {

    @Test
    fun `BackendApiClient handles per-user JWT login, refresh, RBAC 403, stale detection, signals, and disconnection`() = runBlocking {
        val userJwt = "user.jwt.access.token.v4"
        val refreshedJwt = "user.jwt.rotated.token.v4"
        val initialRefresh = "opaque-refresh-token-1111111111111111"
        val rotatedRefresh = "opaque-refresh-token-2222222222222222"
        val nowMs = 1_730_000_000_000L
        val staleScanMs = nowMs - (30 * 60_000L) // 30m old -> stale

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/api/auth/login") { ex ->
            val payload = """
                {
                  "user": {
                    "id": "usr-001",
                    "email": "trader@example.com",
                    "displayName": "Trader One",
                    "role": "USER"
                  },
                  "accessToken": "$userJwt",
                  "refreshToken": "$initialRefresh",
                  "expiresInSec": 900
                }
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }

        server.createContext("/api/auth/refresh") { ex ->
            val payload = """
                {
                  "user": {
                    "id": "usr-001",
                    "email": "trader@example.com",
                    "displayName": "Trader One",
                    "role": "USER"
                  },
                  "accessToken": "$refreshedJwt",
                  "refreshToken": "$rotatedRefresh",
                  "expiresInSec": 900
                }
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }

        server.createContext("/api/scanner/run-once") { ex ->
            val err = """{"error":"Forbidden: administrator privileges are required for this operation."}""".toByteArray()
            ex.sendResponseHeaders(403, err.size.toLong())
            ex.responseBody.use { it.write(err) }
        }

        server.createContext("/api/health") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != "Bearer $refreshedJwt") {
                val err = """{"error":"Unauthorized"}""".toByteArray()
                ex.sendResponseHeaders(401, err.size.toLong())
                ex.responseBody.use { it.write(err) }
                return@createContext
            }
            val payload = """
                {
                  "ok": true,
                  "authMode": "USER_JWT_RBAC",
                  "userRole": "USER",
                  "hasAdminConfigured": true,
                  "scannerRunning": true,
                  "scannerInFlight": false,
                  "scanIntervalMs": 180000,
                  "telegramConfigured": true,
                  "signalCount": 1,
                  "lastScanAtMs": $staleScanMs,
                  "exchangeHealth": [
                    {
                      "exchange": "okx",
                      "state": "CONNECTED",
                      "latencyMs": 120,
                      "discoveredUsdtPairs": 490,
                      "liquidUsdtPairs": 65,
                      "lastCheckedMs": $nowMs,
                      "errorMessage": null
                    }
                  ]
                }
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }

        server.createContext("/api/signals") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != "Bearer $refreshedJwt") {
                val err = """{"error":"Unauthorized"}""".toByteArray()
                ex.sendResponseHeaders(401, err.size.toLong())
                ex.responseBody.use { it.write(err) }
                return@createContext
            }
            val payload = """
                {
                  "signals": [
                    {
                      "id": "sig-backend-001",
                      "exchange": "okx",
                      "symbol": "BTC/USDT",
                      "rawSymbol": "BTC-USDT",
                      "direction": "LONG",
                      "timeframe": "4h",
                      "score": 87,
                      "scoreBreakdown": {
                        "trendAlignment": 22,
                        "momentum": 17,
                        "volumeConfirmation": 13,
                        "rsiMacdConfirmation": 13,
                        "supportResistance": 12,
                        "multiTimeframe": 10
                      },
                      "entryPrice": 60000.0,
                      "stopLoss": 59100.0,
                      "takeProfit1": 60900.0,
                      "takeProfit2": 61800.0,
                      "takeProfit3": 62700.0,
                      "riskRewardRatio": 3.0,
                      "status": "TP1_HIT",
                      "realizedRMultiple": 0.3333,
                      "createdAtMs": $staleScanMs,
                      "candleCloseTimeMs": $staleScanMs,
                      "updatedAtMs": $nowMs,
                      "indicators": {
                        "ema9": 59900.0, "ema21": 59700.0, "ema50": 59400.0, "ema200": 58200.0,
                        "rsi14": 60.2, "macdLine": 45.0, "macdSignal": 30.0, "macdHistogram": 15.0,
                        "bollingerUpper": 60500.0, "bollingerMiddle": 59750.0, "bollingerLower": 59000.0,
                        "atr14": 600.0, "vwap": 59800.0, "volume": 2400.0, "volumeSma20": 1500.0,
                        "adx14": 29.0, "plusDi14": 31.0, "minusDi14": 14.0,
                        "nearestSupport": 59200.0, "nearestResistance": 61500.0
                      },
                      "htfConfirmation": {
                        "higherTimeframe": null,
                        "agreed": true,
                        "htfTrend": "HIGHEST_TIMEFRAME",
                        "isHighestTimeframe": true,
                        "confirmationNote": "4h is the highest available timeframe; macro EMA50/EMA200 alignment used directly."
                      },
                      "quoteVolume24h": 420000000.0
                    }
                  ]
                }
            """.trimIndent().toByteArray()
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.start()

        val client = BackendApiClient()
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        try {
            // 1. Login returns per-user JWT + refresh token
            val loginRes = client.loginUser(baseUrl, "trader@example.com", "TraderPass123!")
            assertTrue(loginRes.isSuccess)
            val session = loginRes.getOrThrow()
            assertEquals("USER", session.role)
            assertEquals(userJwt, session.accessToken)

            // 2. Refresh rotates access & refresh tokens
            val refreshRes = client.refreshSession(baseUrl, session.refreshToken)
            assertTrue(refreshRes.isSuccess)
            val rotated = refreshRes.getOrThrow()
            assertEquals(refreshedJwt, rotated.accessToken)
            assertEquals(rotatedRefresh, rotated.refreshToken)

            // 3. Unauthorized token produces authError = true
            val badAuth = client.checkHealth(baseUrl, "wrong-token", nowMs)
            assertFalse(badAuth.connected)
            assertTrue(badAuth.authError)

            // 4. Valid JWT parses RBAC fields, scanner state, stale data flag, and exchangeHealth
            val okHealth = client.checkHealth(baseUrl, rotated.accessToken, nowMs)
            assertTrue(okHealth.connected)
            assertFalse(okHealth.authError)
            assertEquals("USER_JWT_RBAC", okHealth.authMode)
            assertEquals("USER", okHealth.userRole)
            assertTrue(okHealth.hasAdminConfigured)
            assertTrue(okHealth.scannerRunning)
            assertTrue(okHealth.telegramConfigured)
            assertTrue("30m-old lastScanAtMs must be flagged stale", okHealth.isStale)
            assertEquals(1, okHealth.exchangeHealth.size)
            assertEquals(ExchangeId.OKX, okHealth.exchangeHealth.first().exchange)
            assertEquals(ConnectionState.CONNECTED, okHealth.exchangeHealth.first().state)

            // 5. Admin-only endpoint returns BackendHttpException with statusCode 403 for USER
            val adminRes = client.triggerRemoteScanOnce(baseUrl, rotated.accessToken)
            assertTrue(adminRes.isFailure)
            val err = adminRes.exceptionOrNull()
            assertTrue(err is BackendHttpException && err.statusCode == 403)

            // 6. Signal parsing matches full V4 backend JSON payload including 4h isHighestTimeframe
            val signalsRes = client.fetchSignals(baseUrl, rotated.accessToken)
            assertTrue(signalsRes.isSuccess)
            val sig = signalsRes.getOrThrow().single()
            assertEquals("sig-backend-001", sig.id)
            assertEquals(SignalDirection.LONG, sig.direction)
            assertEquals(Timeframe.H4, sig.timeframe)
            assertEquals(87, sig.score)
            assertEquals(SignalStatus.TP1_HIT, sig.status)
            assertEquals(0.3333, sig.realizedRMultiple!!, 0.001)
            assertTrue(sig.htfConfirmation.agreed)
            assertTrue(sig.htfConfirmation.isHighestTimeframe)
            assertEquals("HIGHEST_TIMEFRAME", sig.htfConfirmation.htfTrend)
        } finally {
            server.stop(0)
        }

        // 7. Disconnected backend returns clean failure state (never crashes)
        val offline = client.checkHealth(baseUrl, refreshedJwt, nowMs)
        assertFalse(offline.connected)
        assertTrue(offline.message.contains("disconnected", ignoreCase = true))
    }
}
