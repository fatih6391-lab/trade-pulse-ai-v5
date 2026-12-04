import { createApp } from './app.js';
import { loadConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { MarketScannerService } from './scanner.js';
import { TelegramNotifier } from './telegram.js';

const config = loadConfig();
const store = new TradePulseStore(config.sqlitePath);
const marketData = new CcxtMarketDataClient();
const telegram = new TelegramNotifier(store, config.telegramBotToken, config.telegramChatId);
const scanner = new MarketScannerService(config, store, marketData, telegram);
const app = createApp({ config, store, scanner, telegram });

const resumed = scanner.resumeIfDesired();

const server = app.listen(config.port, () => {
  console.log(
    `[TRADE PULSE AI] V4 Backend listening on port ${config.port} ` +
      `(env=${config.nodeEnv}, httpsRequired=${config.requireHttps}, ` +
      `scannerResumed=${resumed}, telegramConfigured=${telegram.isConfigured})`
  );
});

async function gracefulShutdown(signalName: string): Promise<void> {
  console.log(`[TRADE PULSE AI] Received ${signalName}, shutting down gracefully...`);
  server.close(async () => {
    await scanner.shutdown();
    store.close();
    process.exit(0);
  });
}

process.on('SIGINT', () => void gracefulShutdown('SIGINT'));
process.on('SIGTERM', () => void gracefulShutdown('SIGTERM'));
