package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ExchangeId
import com.example.domain.model.RiskConfig
import com.example.domain.model.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach

private val Context.tradePulseDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "trade_pulse_settings"
)

/**
 * User preferences persisted locally in DataStore combined with Keystore-encrypted JWT credentials
 * from [SecureTokenStorage].
 *
 * Security invariants:
 * - Telegram Bot Tokens, Gemini API Keys, and shared production admin bearer tokens are NEVER stored in the APK.
 * - Per-user `userAccessToken` and `userRefreshToken` are encrypted with Android Keystore AES-256-GCM
 *   and are NEVER written to plain DataStore preferences or logs.
 */
data class UserSettings(
    val enabledExchanges: Set<ExchangeId> = ExchangeId.entries.toSet(),
    val enabledTimeframes: Set<Timeframe> = setOf(Timeframe.M15, Timeframe.H1, Timeframe.H4),
    val minSignalScore: Int = 80,
    val minQuoteVolumeUsdt: Double = 5_000_000.0,
    val maxPairsPerExchangeScan: Int = 12,
    val stopLossAtrMultiplier: Double = 1.5,
    val tp1RMultiple: Double = 1.0,
    val tp2RMultiple: Double = 2.0,
    val tp3RMultiple: Double = 3.0,
    val backgroundJobEnabled: Boolean = true,
    val backgroundScanIntervalMin: Int = 15,
    val backendBaseUrl: String = "",
    val userEmail: String = "",
    val userDisplayName: String = "",
    val userRole: String = "",
    val userAccessToken: String = "",
    val userRefreshToken: String = "",
    val telegramEnabled: Boolean = false,
    val notifyNewSignal: Boolean = true,
    val notifyTp1: Boolean = true,
    val notifyTp2: Boolean = true,
    val notifyTp3: Boolean = true,
    val notifyStopLoss: Boolean = true,
    val notifyExpired: Boolean = false,
    val compactTerminalDensity: Boolean = false,
    val geminiPrimaryModel: String = "gemini-4-hydrogen",
    val geminiFallbackModel: String = "gemini-3.5-flash-lite",
    // V5 market-context filters (same defaults as the 24/7 backend)
    val regimeFilterEnabled: Boolean = true,
    val derivativesFilterEnabled: Boolean = true,
    val structureStopsEnabled: Boolean = true,
    val maxFavorableDriftR: Double = 0.35,
    val maxAdverseDriftR: Double = 0.5,
    /** V5: public feed of the 24/7 GitHub Actions scanner. */
    val githubFeedUrl: String = DEFAULT_GITHUB_FEED_URL,
    val lastFeedScanAtMs: Long = 0L
) {
    companion object {
        const val DEFAULT_GITHUB_FEED_URL =
            "https://raw.githubusercontent.com/fatih6391-lab/trade-pulse-ai-v5/main/public/signals.json"
    }

    val riskConfig: RiskConfig
        get() = RiskConfig(
            stopLossAtrMultiplier = stopLossAtrMultiplier,
            tp1RMultiple = tp1RMultiple,
            tp2RMultiple = tp2RMultiple,
            tp3RMultiple = tp3RMultiple
        )

    val isBackendConfigured: Boolean
        get() = backendBaseUrl.trim().startsWith("http://") || backendBaseUrl.trim().startsWith("https://")

    val isSignedInToBackend: Boolean
        get() = userAccessToken.isNotBlank() && userEmail.isNotBlank()

    val isBackendAdmin: Boolean
        get() = isSignedInToBackend && userRole.equals("ADMIN", ignoreCase = true)

    override fun toString(): String =
        "UserSettings(backendConfigured=$isBackendConfigured, signedIn=$isSignedInToBackend, role=$userRole, minScore=$minSignalScore)"
}

class PreferencesRepository(
    private val context: Context,
    private val secureTokenStorage: SecureTokenStorage = SecureTokenStorage.getInstance(context)
) {

    internal object Keys {
        val ENABLED_EXCHANGES = stringSetPreferencesKey("enabled_exchanges")
        val ENABLED_TIMEFRAMES = stringSetPreferencesKey("enabled_timeframes")
        val MIN_SIGNAL_SCORE = intPreferencesKey("min_signal_score")
        val MIN_QUOTE_VOLUME = doublePreferencesKey("min_quote_volume_usdt")
        val MAX_PAIRS_PER_EXCHANGE = intPreferencesKey("max_pairs_per_exchange")
        val SL_ATR_MULT = doublePreferencesKey("sl_atr_multiplier")
        val TP1_R = doublePreferencesKey("tp1_r_multiple")
        val TP2_R = doublePreferencesKey("tp2_r_multiple")
        val TP3_R = doublePreferencesKey("tp3_r_multiple")
        val BG_JOB_ENABLED = booleanPreferencesKey("bg_job_enabled")
        val BG_SCAN_INTERVAL_MIN = intPreferencesKey("bg_scan_interval_min")
        val BACKEND_BASE_URL = stringPreferencesKey("backend_base_url")
        val USER_EMAIL = stringPreferencesKey("user_email")
        val USER_DISPLAY_NAME = stringPreferencesKey("user_display_name")
        val USER_ROLE = stringPreferencesKey("user_role")

        // Legacy plaintext keys from V4 — automatically migrated to Android Keystore and scrubbed
        val LEGACY_USER_ACCESS_TOKEN = stringPreferencesKey("user_access_token")
        val LEGACY_USER_REFRESH_TOKEN = stringPreferencesKey("user_refresh_token")

        val TELEGRAM_ENABLED = booleanPreferencesKey("telegram_enabled")
        val NOTIFY_NEW_SIGNAL = booleanPreferencesKey("notify_new_signal")
        val NOTIFY_TP1 = booleanPreferencesKey("notify_tp1")
        val NOTIFY_TP2 = booleanPreferencesKey("notify_tp2")
        val NOTIFY_TP3 = booleanPreferencesKey("notify_tp3")
        val NOTIFY_SL = booleanPreferencesKey("notify_sl")
        val NOTIFY_EXPIRED = booleanPreferencesKey("notify_expired")
        val COMPACT_DENSITY = booleanPreferencesKey("compact_density")
        val GEMINI_PRIMARY_MODEL = stringPreferencesKey("gemini_primary_model")
        val GEMINI_FALLBACK_MODEL = stringPreferencesKey("gemini_fallback_model")
        val REGIME_FILTER = booleanPreferencesKey("regime_filter")
        val DERIVATIVES_FILTER = booleanPreferencesKey("derivatives_filter")
        val STRUCTURE_STOPS = booleanPreferencesKey("structure_stops")
        val GITHUB_FEED_URL = stringPreferencesKey("github_feed_url")
        val LAST_FEED_SCAN_AT = longPreferencesKey("last_feed_scan_at")
    }

    private val migratedPrefsFlow: Flow<Preferences> = context.tradePulseDataStore.data.onEach { prefs ->
        val legacyAccess = prefs[Keys.LEGACY_USER_ACCESS_TOKEN]
        val legacyRefresh = prefs[Keys.LEGACY_USER_REFRESH_TOKEN]
        if (!legacyAccess.isNullOrBlank() || !legacyRefresh.isNullOrBlank()) {
            val currentEncrypted = secureTokenStorage.readTokens()
            if (currentEncrypted.isEmpty) {
                secureTokenStorage.saveTokens(
                    accessToken = legacyAccess.orEmpty(),
                    refreshToken = legacyRefresh.orEmpty()
                )
            }
            context.tradePulseDataStore.edit { mutablePrefs ->
                mutablePrefs.remove(Keys.LEGACY_USER_ACCESS_TOKEN)
                mutablePrefs.remove(Keys.LEGACY_USER_REFRESH_TOKEN)
            }
        }
    }

    val settingsFlow: Flow<UserSettings> = combine(
        migratedPrefsFlow,
        secureTokenStorage.tokensFlow
    ) { prefs, tokens ->
        fromPrefs(prefs, tokens)
    }

    private fun fromPrefs(prefs: Preferences, tokens: StoredAuthTokens): UserSettings {
        val exchangeIds = prefs[Keys.ENABLED_EXCHANGES]
            ?.map { ExchangeId.fromId(it) }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: ExchangeId.entries.toSet()

        val timeframes = prefs[Keys.ENABLED_TIMEFRAMES]
            ?.map { Timeframe.fromCode(it) }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: setOf(Timeframe.M15, Timeframe.H1, Timeframe.H4)

        return UserSettings(
            enabledExchanges = exchangeIds,
            enabledTimeframes = timeframes,
            minSignalScore = (prefs[Keys.MIN_SIGNAL_SCORE] ?: 80).coerceIn(70, 95),
            minQuoteVolumeUsdt = (prefs[Keys.MIN_QUOTE_VOLUME] ?: 5_000_000.0).coerceAtLeast(100_000.0),
            maxPairsPerExchangeScan = (prefs[Keys.MAX_PAIRS_PER_EXCHANGE] ?: 12).coerceIn(4, 30),
            stopLossAtrMultiplier = (prefs[Keys.SL_ATR_MULT] ?: 1.5).coerceIn(0.5, 4.0),
            tp1RMultiple = (prefs[Keys.TP1_R] ?: 1.0).coerceIn(0.5, 3.0),
            tp2RMultiple = (prefs[Keys.TP2_R] ?: 2.0).coerceIn(1.0, 5.0),
            tp3RMultiple = (prefs[Keys.TP3_R] ?: 3.0).coerceIn(1.5, 8.0),
            backgroundJobEnabled = prefs[Keys.BG_JOB_ENABLED] ?: true,
            backgroundScanIntervalMin = (prefs[Keys.BG_SCAN_INTERVAL_MIN] ?: 15).coerceIn(15, 240),
            backendBaseUrl = prefs[Keys.BACKEND_BASE_URL] ?: "",
            userEmail = prefs[Keys.USER_EMAIL] ?: "",
            userDisplayName = prefs[Keys.USER_DISPLAY_NAME] ?: "",
            userRole = prefs[Keys.USER_ROLE] ?: "",
            userAccessToken = tokens.accessToken,
            userRefreshToken = tokens.refreshToken,
            telegramEnabled = prefs[Keys.TELEGRAM_ENABLED] ?: false,
            notifyNewSignal = prefs[Keys.NOTIFY_NEW_SIGNAL] ?: true,
            notifyTp1 = prefs[Keys.NOTIFY_TP1] ?: true,
            notifyTp2 = prefs[Keys.NOTIFY_TP2] ?: true,
            notifyTp3 = prefs[Keys.NOTIFY_TP3] ?: true,
            notifyStopLoss = prefs[Keys.NOTIFY_SL] ?: true,
            notifyExpired = prefs[Keys.NOTIFY_EXPIRED] ?: false,
            compactTerminalDensity = prefs[Keys.COMPACT_DENSITY] ?: false,
            geminiPrimaryModel = prefs[Keys.GEMINI_PRIMARY_MODEL] ?: "gemini-4-hydrogen",
            geminiFallbackModel = prefs[Keys.GEMINI_FALLBACK_MODEL] ?: "gemini-3.5-flash-lite",
            regimeFilterEnabled = prefs[Keys.REGIME_FILTER] ?: true,
            derivativesFilterEnabled = prefs[Keys.DERIVATIVES_FILTER] ?: true,
            structureStopsEnabled = prefs[Keys.STRUCTURE_STOPS] ?: true,
            githubFeedUrl = prefs[Keys.GITHUB_FEED_URL] ?: UserSettings.DEFAULT_GITHUB_FEED_URL,
            lastFeedScanAtMs = prefs[Keys.LAST_FEED_SCAN_AT] ?: 0L
        )
    }

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        val currentTokens = secureTokenStorage.readTokens()
        var nextAccessToken = currentTokens.accessToken
        var nextRefreshToken = currentTokens.refreshToken

        context.tradePulseDataStore.edit { prefs ->
            val current = fromPrefs(prefs, currentTokens)
            val updated = transform(current)
            nextAccessToken = updated.userAccessToken.trim()
            nextRefreshToken = updated.userRefreshToken.trim()

            prefs[Keys.ENABLED_EXCHANGES] = updated.enabledExchanges.map { it.id }.toSet()
            prefs[Keys.ENABLED_TIMEFRAMES] = updated.enabledTimeframes.map { it.code }.toSet()
            prefs[Keys.MIN_SIGNAL_SCORE] = updated.minSignalScore
            prefs[Keys.MIN_QUOTE_VOLUME] = updated.minQuoteVolumeUsdt
            prefs[Keys.MAX_PAIRS_PER_EXCHANGE] = updated.maxPairsPerExchangeScan
            prefs[Keys.SL_ATR_MULT] = updated.stopLossAtrMultiplier
            prefs[Keys.TP1_R] = updated.tp1RMultiple
            prefs[Keys.TP2_R] = updated.tp2RMultiple
            prefs[Keys.TP3_R] = updated.tp3RMultiple
            prefs[Keys.BG_JOB_ENABLED] = updated.backgroundJobEnabled
            prefs[Keys.BG_SCAN_INTERVAL_MIN] = updated.backgroundScanIntervalMin
            prefs[Keys.BACKEND_BASE_URL] = updated.backendBaseUrl.trim()
            prefs[Keys.USER_EMAIL] = updated.userEmail.trim()
            prefs[Keys.USER_DISPLAY_NAME] = updated.userDisplayName.trim()
            prefs[Keys.USER_ROLE] = updated.userRole.trim().uppercase()

            // Strictly guarantee plaintext tokens never exist in DataStore
            prefs.remove(Keys.LEGACY_USER_ACCESS_TOKEN)
            prefs.remove(Keys.LEGACY_USER_REFRESH_TOKEN)

            prefs[Keys.TELEGRAM_ENABLED] = updated.telegramEnabled
            prefs[Keys.NOTIFY_NEW_SIGNAL] = updated.notifyNewSignal
            prefs[Keys.NOTIFY_TP1] = updated.notifyTp1
            prefs[Keys.NOTIFY_TP2] = updated.notifyTp2
            prefs[Keys.NOTIFY_TP3] = updated.notifyTp3
            prefs[Keys.NOTIFY_SL] = updated.notifyStopLoss
            prefs[Keys.NOTIFY_EXPIRED] = updated.notifyExpired
            prefs[Keys.COMPACT_DENSITY] = updated.compactTerminalDensity
            prefs[Keys.GEMINI_PRIMARY_MODEL] = updated.geminiPrimaryModel
            prefs[Keys.GEMINI_FALLBACK_MODEL] = updated.geminiFallbackModel
            prefs[Keys.REGIME_FILTER] = updated.regimeFilterEnabled
            prefs[Keys.DERIVATIVES_FILTER] = updated.derivativesFilterEnabled
            prefs[Keys.STRUCTURE_STOPS] = updated.structureStopsEnabled
            prefs[Keys.GITHUB_FEED_URL] = updated.githubFeedUrl.trim()
            prefs[Keys.LAST_FEED_SCAN_AT] = updated.lastFeedScanAtMs
        }

        if (nextAccessToken.isEmpty() && nextRefreshToken.isEmpty()) {
            secureTokenStorage.clearTokens()
        } else if (nextAccessToken != currentTokens.accessToken || nextRefreshToken != currentTokens.refreshToken) {
            secureTokenStorage.saveTokens(nextAccessToken, nextRefreshToken)
        }
    }

    /**
     * Explicitly wipes encrypted Keystore credentials and non-secret user identity metadata on logout,
     * while preserving all user preferences and backend URL.
     */
    suspend fun clearAuthSession() {
        secureTokenStorage.clearTokens()
        context.tradePulseDataStore.edit { prefs ->
            prefs[Keys.USER_EMAIL] = ""
            prefs[Keys.USER_DISPLAY_NAME] = ""
            prefs[Keys.USER_ROLE] = ""
            prefs.remove(Keys.LEGACY_USER_ACCESS_TOKEN)
            prefs.remove(Keys.LEGACY_USER_REFRESH_TOKEN)
        }
    }
}
