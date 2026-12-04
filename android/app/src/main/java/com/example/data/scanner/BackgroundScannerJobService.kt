package com.example.data.scanner

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.example.data.ai.DeterministicFallbackAiRepository
import com.example.data.local.PreferencesRepository
import com.example.data.local.TradePulseDatabase
import com.example.data.local.toEntity
import com.example.data.remote.BackendApiClient
import com.example.data.remote.ExchangeApiClient
import com.example.data.remote.TelegramBotService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "BgScannerJobService"

/**
 * Android OS-managed periodic background scanner independent of ViewModel / Activity lifecycle.
 *
 * - Runs on Android's JobScheduler with NETWORK_TYPE_ANY and exponential retry backoff.
 * - When a Trade Pulse AI remote backend is configured, syncs authoritative signals from the
 *   24/7 backend server into Room SQLite without duplicates.
 * - When operating standalone without a remote backend URL, executes a bounded multi-exchange
 *   scan pass and reconciles open signal TP/SL outcomes cleanly in the background.
 */
class BackgroundScannerJobService : JobService() {

    private val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        Log.i(TAG, "BackgroundScannerJobService started (jobId=${params.jobId})")
        jobScope.launch {
            var needsReschedule = false
            try {
                val appCtx = applicationContext
                val db = TradePulseDatabase.getInstance(appCtx)
                val prefsRepo = PreferencesRepository(appCtx)
                val settings = prefsRepo.settingsFlow.first()
                val backendClient = BackendApiClient()

                if (settings.isBackendConfigured) {
                    var activeToken = settings.userAccessToken
                    var health = backendClient.checkHealth(settings.backendBaseUrl, activeToken)
                    if (health.authError && settings.userRefreshToken.isNotBlank()) {
                        val refreshed = backendClient.refreshSession(settings.backendBaseUrl, settings.userRefreshToken)
                        refreshed.onSuccess { session ->
                            activeToken = session.accessToken
                            prefsRepo.updateSettings {
                                it.copy(
                                    userEmail = session.email,
                                    userDisplayName = session.displayName,
                                    userRole = session.role,
                                    userAccessToken = session.accessToken,
                                    userRefreshToken = session.refreshToken
                                )
                            }
                            health = backendClient.checkHealth(settings.backendBaseUrl, activeToken)
                        }
                    }
                    if (health.connected && health.exchangeHealth.isNotEmpty()) {
                        db.exchangeDao().upsertAll(health.exchangeHealth.map { it.toEntity() })
                    }
                    val remoteResult = backendClient.fetchSignals(
                        baseUrl = settings.backendBaseUrl,
                        accessToken = activeToken
                    )
                    remoteResult.fold(
                        onSuccess = { remoteSignals ->
                            val aiFallback = DeterministicFallbackAiRepository()
                            remoteSignals.forEach { sig ->
                                val existing = db.signalDao().getSignalById(sig.id)
                                if (existing == null) {
                                    val enriched = if (sig.aiExplanation == null) {
                                        sig.copy(aiExplanation = aiFallback.explainSignal(sig))
                                    } else sig
                                    db.signalDao().insertImmutable(enriched.toEntity())
                                } else if (existing.status != sig.status.name) {
                                    db.signalDao().updateSignalStatus(
                                        signalId = sig.id,
                                        status = sig.status.name,
                                        realizedR = sig.realizedRMultiple,
                                        updatedAtMs = sig.updatedAtMs
                                    )
                                }
                            }
                            Log.i(TAG, "Synced ${remoteSignals.size} signal(s) from backend server.")
                        },
                        onFailure = { err ->
                            Log.w(TAG, "Remote backend sync failed; requesting exponential backoff retry: ${err.message}")
                            needsReschedule = true
                        }
                    )
                } else {
                    // Standalone OS background pass (uses verified deterministic AI in background;
                    // live Gemini AI runs in foreground with App Check launch intent token).
                    val engine = MarketScannerEngine(
                        exchangeClient = ExchangeApiClient(),
                        exchangeDao = db.exchangeDao(),
                        marketDao = db.marketDao(),
                        candleDao = db.candleDao(),
                        signalDao = db.signalDao(),
                        aiRepository = DeterministicFallbackAiRepository(),
                        telegramBotService = TelegramBotService(db.notificationHistoryDao(), backendClient)
                    )
                    val detected = engine.runScanPass(settings, isContinuous = false)
                    Log.i(TAG, "Standalone background scan complete: ${detected.size} new signal(s).")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Background scan job failed; will reschedule with backoff", e)
                needsReschedule = true
            } finally {
                jobFinished(params, needsReschedule)
            }
        }
        return true // Work continues asynchronously on jobScope
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Log.w(TAG, "BackgroundScannerJobService interrupted by OS; rescheduling.")
        jobScope.cancel()
        return true
    }
}

object BackgroundScannerScheduler {
    private const val PERIODIC_JOB_ID = 4108

    fun schedulePeriodic(context: Context, intervalMinutes: Int = 15): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return false
        val clampedMinutes = intervalMinutes.coerceAtLeast(15)
        val periodMs = clampedMinutes * 60_000L
        val component = ComponentName(context, BackgroundScannerJobService::class.java)
        val jobInfo = JobInfo.Builder(PERIODIC_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(periodMs)
            .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        val result = scheduler.schedule(jobInfo)
        return result == JobScheduler.RESULT_SUCCESS
    }

    fun cancelPeriodic(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        scheduler.cancel(PERIODIC_JOB_ID)
    }

    fun isScheduled(context: Context): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
        return scheduler.allPendingJobs.any { it.id == PERIODIC_JOB_ID }
    }
}
