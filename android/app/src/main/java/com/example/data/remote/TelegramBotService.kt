package com.example.data.remote

import com.example.data.local.NotificationHistoryDao
import com.example.data.local.NotificationHistoryEntity
import com.example.data.local.UserSettings
import com.example.domain.model.SignalStatus
import com.example.domain.model.TradingSignal
import com.example.domain.util.Formatters
import java.util.Locale

enum class TelegramEventType(val label: String) {
    NEW_SIGNAL("New Signal"),
    TP1_HIT("TP1 Reached"),
    TP2_HIT("TP2 Reached"),
    TP3_HIT("TP3 Reached"),
    STOP_LOSS_HIT("Stop Loss Reached"),
    EXPIRED("Signal Expired");

    companion object {
        fun fromStatus(status: SignalStatus): TelegramEventType? = when (status) {
            SignalStatus.TP1_HIT -> TP1_HIT
            SignalStatus.TP2_HIT -> TP2_HIT
            SignalStatus.TP3_HIT -> TP3_HIT
            SignalStatus.STOP_LOSS_HIT -> STOP_LOSS_HIT
            SignalStatus.EXPIRED -> EXPIRED
            SignalStatus.ACTIVE -> null
        }
    }
}

/**
 * Secure Telegram notification coordinator.
 *
 * Security rule: Telegram Bot API tokens are NEVER stored in the APK or client preferences.
 * All Telegram deliveries are proxied through the user's configured Trade Pulse AI backend
 * (`POST /api/telegram/notify` and `POST /api/telegram/test`), with local duplicate prevention
 * recorded in Room [NotificationHistoryDao].
 */
class TelegramBotService(
    private val notificationHistoryDao: NotificationHistoryDao,
    private val backendApiClient: BackendApiClient = BackendApiClient()
) {
    fun formatNewSignalMessage(signal: TradingSignal): String {
        val analysis = signal.aiExplanation?.summary
            ?: "EMA, RSI, MACD ve hacimde teknik uyum (${signal.score}/100)."
        return buildString {
            appendLine("TRADE PULSE AI")
            appendLine("${signal.symbol} — ${signal.direction.name}")
            appendLine("Borsa: ${signal.exchange.displayName}")
            appendLine("Periyot: ${signal.timeframe.code}")
            appendLine("Puan: ${signal.score}/100 (${signal.strengthBand.label})")
            appendLine("Giriş: ${Formatters.formatPrice(signal.entryPrice)}")
            appendLine("Stop: ${Formatters.formatPrice(signal.stopLoss)}")
            appendLine("TP1: ${Formatters.formatPrice(signal.takeProfit1)}")
            appendLine("TP2: ${Formatters.formatPrice(signal.takeProfit2)}")
            appendLine("TP3: ${Formatters.formatPrice(signal.takeProfit3)}")
            appendLine("Risk/Ödül: 1:${String.format(Locale.US, "%.1f", signal.riskRewardRatio)}")
            signal.contextNote?.let { appendLine(it) }
            appendLine()
            appendLine("Yapay zekâ yorumu:")
            append(analysis)
        }
    }

    fun formatStatusUpdateMessage(
        signal: TradingSignal,
        eventType: TelegramEventType,
        triggerPrice: Double,
        realizedR: Double?
    ): String {
        return buildString {
            appendLine("TRADE PULSE AI — ${eventType.label.uppercase(Locale.US)}")
            appendLine("${signal.symbol} — ${signal.direction.name}")
            appendLine("Borsa: ${signal.exchange.displayName} | Periyot: ${signal.timeframe.code}")
            appendLine("Giriş: ${Formatters.formatPrice(signal.entryPrice)}")
            appendLine("Tetik fiyatı: ${Formatters.formatPrice(triggerPrice)}")
            if (realizedR != null) {
                appendLine("Sonuç: ${Formatters.formatRMultiple(realizedR)}")
            }
        }
    }

    suspend fun notifyIfEnabled(
        signal: TradingSignal,
        eventType: TelegramEventType,
        settings: UserSettings,
        triggerPrice: Double = signal.entryPrice,
        realizedR: Double? = signal.realizedRMultiple,
        forceManual: Boolean = false
    ): Result<String> {
        if (!forceManual && !settings.telegramEnabled) {
            return Result.failure(IllegalStateException("Telegram notifications disabled"))
        }
        if (!settings.isBackendConfigured) {
            return Result.failure(
                IllegalStateException("Configure your Backend Server URL in Settings — bot tokens remain strictly server-side.")
            )
        }
        if (!forceManual && !isEventEnabled(eventType, settings)) {
            return Result.failure(IllegalStateException("Event ${eventType.label} is muted in Settings"))
        }

        val dedupKey = "${signal.id}:${eventType.name}"
        if (!forceManual && notificationHistoryDao.hasSuccessfulDelivery(dedupKey) > 0) {
            return Result.success("Duplicate notification suppressed ($dedupKey)")
        }

        val text = if (eventType == TelegramEventType.NEW_SIGNAL) {
            formatNewSignalMessage(signal)
        } else {
            formatStatusUpdateMessage(signal, eventType, triggerPrice, realizedR)
        }

        val result = backendApiClient.dispatchTelegramViaBackend(
            baseUrl = settings.backendBaseUrl,
            accessToken = settings.userAccessToken,
            signalId = signal.id,
            eventType = eventType.name,
            formattedMessage = text
        )

        notificationHistoryDao.insert(
            NotificationHistoryEntity(
                signalId = signal.id,
                eventType = eventType.name,
                dedupKey = if (forceManual) "$dedupKey:manual:${System.currentTimeMillis()}" else dedupKey,
                channel = "TELEGRAM_BACKEND_PROXY",
                success = result.isSuccess,
                messagePreview = text.lines().take(3).joinToString(" | "),
                errorMessage = result.exceptionOrNull()?.message?.take(140),
                sentAtMs = System.currentTimeMillis()
            )
        )
        return result
    }

    suspend fun sendTestAlert(backendBaseUrl: String, accessToken: String): Result<String> {
        return backendApiClient.sendTelegramTestViaBackend(backendBaseUrl, accessToken)
    }

    private fun isEventEnabled(eventType: TelegramEventType, settings: UserSettings): Boolean = when (eventType) {
        TelegramEventType.NEW_SIGNAL -> settings.notifyNewSignal
        TelegramEventType.TP1_HIT -> settings.notifyTp1
        TelegramEventType.TP2_HIT -> settings.notifyTp2
        TelegramEventType.TP3_HIT -> settings.notifyTp3
        TelegramEventType.STOP_LOSS_HIT -> settings.notifyStopLoss
        TelegramEventType.EXPIRED -> settings.notifyExpired
    }
}
