import { BackendConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { MarketDataProvider } from './exchangeClient.js';
import {
  buildTradingSignal,
  evaluateCompletedCandles,
  evaluateSubsequentOutcomes,
  extractCompletedCandles,
} from './scoring.js';
import { eventTypeFromStatus, TelegramNotifier } from './telegram.js';
import {
  Candle,
  ExchangeId,
  higherTimeframeOf,
  MarketTicker,
  ScanRunRecord,
  Timeframe,
  TIMEFRAME_DURATION_MS,
  TradingSignal,
} from './types.js';

async function runWithConcurrency<T>(
  items: T[],
  limit: number,
  worker: (item: T) => Promise<void>
): Promise<void> {
  const concurrency = Math.max(1, Math.min(limit, items.length || 1));
  let idx = 0;
  const runners = Array.from({ length: concurrency }, async () => {
    while (idx < items.length) {
      const current = items[idx++];
      await worker(current);
    }
  });
  await Promise.all(runners);
}

export interface ScannerRuntimeStatus {
  running: boolean;
  inFlight: boolean;
  intervalMs: number;
  lastScanAtMs: number;
  signalCount: number;
  latestRun: ScanRunRecord | null;
}

/**
 * Autonomous 24/7 multi-exchange background scanner.
 *
 * - Runs completely independently of Android client lifecycle.
 * - Performs real ticker discovery, quote-volume filtering, primary + HTF candle retrieval,
 *   technical indicator scoring (min 80), duplicate suppression, SQLite persistence,
 *   conservative SL-before-TP outcome reconciliation, and server-side Telegram alerting.
 * - Persists running state in SQLite so restarts resume scanning automatically.
 */
export class MarketScannerService {
  private timer: NodeJS.Timeout | null = null;
  private inFlightPromise: Promise<ScanRunRecord> | null = null;

  constructor(
    private readonly config: BackendConfig,
    private readonly store: TradePulseStore,
    private readonly marketData: MarketDataProvider,
    private readonly telegram: TelegramNotifier
  ) {}

  get isScheduled(): boolean {
    return this.timer !== null;
  }

  get isInFlight(): boolean {
    return this.inFlightPromise !== null;
  }

  getStatus(): ScannerRuntimeStatus {
    const persisted = this.store.getScannerState();
    const recent = this.store.getRecentScanRuns(1);
    return {
      running: this.isScheduled,
      inFlight: this.isInFlight,
      intervalMs: this.config.scanIntervalMs,
      lastScanAtMs: persisted.lastScanAtMs,
      signalCount: this.store.countSignals(),
      latestRun: recent[0] ?? null,
    };
  }

  /**
   * Restores scheduled scanning safely after a server restart if either:
   * - Persisted scanner_state.desiredRunning is true, OR
   * - First boot with AUTO_START_SCANNER=true and no previous state update.
   */
  resumeIfDesired(): boolean {
    const persisted = this.store.getScannerState();
    const shouldResume =
      persisted.desiredRunning || (persisted.updatedAtMs === 0 && this.config.autoStartScanner);
    if (shouldResume) {
      this.start(false);
      return true;
    }
    return false;
  }

  start(runImmediately = true): void {
    this.store.saveScannerState({ desiredRunning: true });
    if (!this.timer) {
      this.timer = setInterval(() => {
        void this.runScanPass().catch((err) => {
          console.error('[MarketScannerService] Scheduled scan pass error:', err);
        });
      }, this.config.scanIntervalMs);
      this.timer.unref?.();
    }
    if (runImmediately) {
      void this.runScanPass().catch((err) => {
        console.error('[MarketScannerService] Immediate scan pass error:', err);
      });
    }
  }

  stop(): void {
    this.store.saveScannerState({ desiredRunning: false });
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  async shutdown(): Promise<void> {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
    if (this.inFlightPromise) {
      await this.inFlightPromise.catch(() => {});
    }
    if (this.marketData.close) {
      await this.marketData.close();
    }
  }

  /**
   * Executes one full scan & reconciliation cycle. Overlapping calls await the active pass.
   */
  async runScanPass(nowMs = Date.now()): Promise<ScanRunRecord> {
    if (this.inFlightPromise) {
      return this.inFlightPromise;
    }
    this.inFlightPromise = this.executeScanPass(nowMs).finally(() => {
      this.inFlightPromise = null;
    });
    return this.inFlightPromise;
  }

  private async executeScanPass(nowMs: number): Promise<ScanRunRecord> {
    const startedAtMs = nowMs;
    const tickersByExchange = new Map<ExchangeId, MarketTicker[]>();
    const errorMessages: string[] = [];
    let errorsCount = 0;
    let tasksEvaluated = 0;
    let signalsGenerated = 0;
    let duplicatesSkipped = 0;
    let outcomesUpdated = 0;

    // 1. Discover real USDT spot markets across configured exchanges concurrently
    await runWithConcurrency(this.config.enabledExchanges, 3, async (exchange) => {
      try {
        const { tickers, health } = await this.marketData.fetchSpotTickers(
          exchange,
          this.config.minQuoteVolumeUsdt
        );
        this.store.upsertExchangeHealth(health);
        tickersByExchange.set(exchange, tickers);
        if (health.state === 'DISCONNECTED') {
          errorsCount++;
          if (health.errorMessage) errorMessages.push(`${exchange}: ${health.errorMessage}`);
        }
      } catch (err) {
        errorsCount++;
        const msg = err instanceof Error ? err.message : String(err);
        errorMessages.push(`${exchange}: ${msg}`);
        this.store.upsertExchangeHealth({
          exchange,
          state: 'DISCONNECTED',
          latencyMs: null,
          discoveredUsdtPairs: 0,
          liquidUsdtPairs: 0,
          lastCheckedMs: Date.now(),
          errorMessage: msg.slice(0, 180),
        });
      }
    });

    // 2. Build bounded scan task list
    interface ScanTask {
      exchange: ExchangeId;
      ticker: MarketTicker;
      timeframe: Timeframe;
    }
    const tasks: ScanTask[] = [];
    for (const exchange of this.config.enabledExchanges) {
      const liquid = (tickersByExchange.get(exchange) ?? []).slice(
        0,
        this.config.maxPairsPerExchange
      );
      for (const ticker of liquid) {
        for (const timeframe of this.config.enabledTimeframes) {
          tasks.push({ exchange, ticker, timeframe });
        }
      }
    }

    const candleCache = new Map<string, Candle[]>();
    const fetchCachedCandles = async (
      exchange: ExchangeId,
      symbol: string,
      timeframe: Timeframe
    ): Promise<Candle[]> => {
      const key = `${exchange}:${symbol}:${timeframe}`;
      const cached = candleCache.get(key);
      if (cached) return cached;
      const fetched = await this.marketData.fetchCandles(exchange, symbol, timeframe, 260);
      candleCache.set(key, fetched);
      return fetched;
    };

    // 3. Evaluate all market/timeframe tasks with bounded concurrency
    await runWithConcurrency(tasks, this.config.concurrencyLimit, async (task) => {
      tasksEvaluated++;
      try {
        const rawPrimary = await fetchCachedCandles(task.exchange, task.ticker.symbol, task.timeframe);
        const completed = extractCompletedCandles(rawPrimary, task.timeframe, nowMs);

        const htf = higherTimeframeOf(task.timeframe);
        let htfCandles: Candle[] | null = null;
        if (htf) {
          htfCandles = await fetchCachedCandles(task.exchange, task.ticker.symbol, htf).catch(
            () => null
          );
        }

        const candidate = evaluateCompletedCandles({
          completedCandles: completed,
          timeframe: task.timeframe,
          htfCandles,
          riskConfig: this.config.riskConfig,
          minScore: this.config.minSignalScore,
          nowMs,
          enforceFreshness: true,
        });

        if (!candidate) return;

        const cooldownMs = TIMEFRAME_DURATION_MS[task.timeframe] * 4;
        const dupCount = this.store.countRecentOrOpenDuplicate({
          exchange: task.exchange,
          symbol: task.ticker.symbol,
          timeframe: task.timeframe,
          direction: candidate.direction,
          sinceMs: nowMs - cooldownMs,
        });

        if (dupCount > 0) {
          duplicatesSkipped++;
          return;
        }

        const signal: TradingSignal = buildTradingSignal({
          candidate,
          exchange: task.exchange,
          symbol: task.ticker.symbol,
          rawSymbol: task.ticker.rawSymbol,
          timeframe: task.timeframe,
          quoteVolume24h: task.ticker.quoteVolume24h,
          createdAtMs: nowMs,
        });

        const inserted = this.store.insertSignalImmutable(signal);
        if (inserted) {
          signalsGenerated++;
          await this.telegram.dispatch({
            signalId: signal.id,
            eventType: 'NEW_SIGNAL',
            message: this.telegram.formatNewSignal(signal),
          });
        }
      } catch (err) {
        errorsCount++;
        const msg = err instanceof Error ? err.message : String(err);
        if (errorMessages.length < 10) {
          errorMessages.push(`${task.exchange}/${task.ticker.symbol}/${task.timeframe}: ${msg}`);
        }
      }
    });

    // 4. Reconcile open signals (ACTIVE, TP1_HIT, TP2_HIT) using subsequent candles & live tickers
    const openSignals = this.store.getOpenSignals();
    for (const signal of openSignals) {
      try {
        const ticker = (tickersByExchange.get(signal.exchange) ?? []).find(
          (t) => t.symbol.toUpperCase() === signal.symbol.toUpperCase()
        );
        const livePrice = ticker?.lastPrice ?? null;
        const candles = await fetchCachedCandles(
          signal.exchange,
          signal.symbol,
          signal.timeframe
        ).catch(() => []);

        const transitions = evaluateSubsequentOutcomes({
          signal,
          subsequentCandles: candles,
          livePrice,
          riskConfig: this.config.riskConfig,
          nowMs,
        });

        if (transitions.length === 0) continue;

        for (const transition of transitions) {
          this.store.updateSignalStatus({
            signalId: signal.id,
            previousStatus: transition.previousStatus,
            newStatus: transition.newStatus,
            triggerPrice: transition.triggerPrice,
            realizedRMultiple: transition.realizedRMultiple,
            updatedAtMs: transition.timestampMs,
          });
          outcomesUpdated++;

          const eventType = eventTypeFromStatus(transition.newStatus);
          if (eventType) {
            await this.telegram.dispatch({
              signalId: signal.id,
              eventType,
              message: this.telegram.formatStatusUpdate(
                signal,
                eventType,
                transition.triggerPrice,
                transition.realizedRMultiple
              ),
            });
          }
        }
      } catch (err) {
        errorsCount++;
        const msg = err instanceof Error ? err.message : String(err);
        if (errorMessages.length < 10) {
          errorMessages.push(`reconcile/${signal.id}: ${msg}`);
        }
      }
    }

    const completedAtMs = Date.now();
    const status: ScanRunRecord['status'] =
      errorsCount === 0 ? 'SUCCESS' : tasksEvaluated > 0 || outcomesUpdated > 0 ? 'PARTIAL' : 'FAILED';

    const record: ScanRunRecord = {
      startedAtMs,
      completedAtMs,
      tasksEvaluated,
      signalsGenerated,
      duplicatesSkipped,
      outcomesUpdated,
      errorsCount,
      status,
      errorSummary: errorMessages.length > 0 ? errorMessages.join(' | ').slice(0, 500) : null,
    };

    record.id = this.store.recordScanRun(record);
    this.store.saveScannerState({ lastScanAtMs: completedAtMs });
    return record;
  }
}
