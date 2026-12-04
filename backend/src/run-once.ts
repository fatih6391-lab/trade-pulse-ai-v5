import { loadConfig } from './config.js';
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
