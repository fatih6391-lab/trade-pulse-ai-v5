package com.example.domain.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Formatters {

    fun formatPrice(price: Double): String {
        val absP = abs(price)
        return when {
            absP == 0.0 -> "0.00"
            absP >= 1000.0 -> String.format(Locale.US, "%,.2f", price)
            absP >= 10.0 -> String.format(Locale.US, "%.3f", price)
            absP >= 1.0 -> String.format(Locale.US, "%.4f", price)
            absP >= 0.01 -> String.format(Locale.US, "%.5f", price)
            absP >= 0.0001 -> String.format(Locale.US, "%.6f", price)
            else -> String.format(Locale.US, "%.8f", price)
        }
    }

    fun formatPercent(pct: Double, includeSign: Boolean = true): String {
        val sign = if (includeSign && pct > 0.0) "+" else ""
        return "$sign${String.format(Locale.US, "%.2f", pct)}%"
    }

    fun formatCompactUsd(amount: Double): String {
        val absA = abs(amount)
        return when {
            absA >= 1_000_000_000.0 -> "$${String.format(Locale.US, "%.2fB", amount / 1_000_000_000.0)}"
            absA >= 1_000_000.0 -> "$${String.format(Locale.US, "%.2fM", amount / 1_000_000.0)}"
            absA >= 1_000.0 -> "$${String.format(Locale.US, "%.1fK", amount / 1_000.0)}"
            else -> "$${String.format(Locale.US, "%.0f", amount)}"
        }
    }

    fun formatRMultiple(r: Double): String {
        val sign = if (r > 0.0) "+" else ""
        return "$sign${String.format(Locale.US, "%.2fR", r)}"
    }

    fun formatTimestampShort(ms: Long): String {
        if (ms <= 0L) return "--"
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("tr-TR"))
        return fmt.format(Date(ms))
    }

    fun formatTimeOnly(ms: Long): String {
        if (ms <= 0L) return "--:--:--"
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        return fmt.format(Date(ms))
    }

    fun formatRelativeAge(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (ms <= 0L) return "hiç"
        val diffSec = ((nowMs - ms) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "az önce"
            diffSec < 3600L -> "${diffSec / 60L} dk önce"
            diffSec < 86_400L -> "${diffSec / 3600L} sa önce"
            else -> "${diffSec / 86_400L} gün önce"
        }
    }
}
