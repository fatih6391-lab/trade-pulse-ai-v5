import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from './config.js';
import { calculatePerformanceAnalytics } from './performance.js';
import { TradePulseStore } from './db.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { MarketScannerService } from './scanner.js';
import { TelegramNotifier } from './telegram.js';

async function main() {
  const config = loadConfig();
  if (!config.telegramBotToken || !config.telegramChatId) {
    throw new Error('Telegram credentials are missing.');
  }

  const store = new TradePulseStore(config.sqlitePath);
  const market = new CcxtMarketDataClient();
  const telegram = new TelegramNotifier(store, config.telegramBotToken, config.telegramChatId);
  const scanner = new MarketScannerService(config, store, market, telegram);

  try {
    const result = await scanner.runScanPass();
    console.log(JSON.stringify(result, null, 2));

    // V5: public read-only feed for the Android app (no secrets: signals + scan summary only)
    const feedPath = process.env.PUBLIC_FEED_PATH;
    if (feedPath) {
      const signals = store.querySignals({ limit: 300 });
      const feed = {
        signals,
        count: signals.length,
        lastScanAtMs: result.completedAtMs,
        timestampMs: Date.now(),
        run: result,
        performance: calculatePerformanceAnalytics(signals, config.costConfig),
      };
      fs.mkdirSync(path.dirname(path.resolve(feedPath)), { recursive: true });
      fs.writeFileSync(feedPath, JSON.stringify(feed));
      console.log(`Public feed written: ${feedPath} (${signals.length} signals)`);
    }
    if (result.status === 'FAILED') {
      throw new Error(result.errorSummary || 'Scan failed');
    }
  } finally {
    await scanner.shutdown();
    store.close();
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
