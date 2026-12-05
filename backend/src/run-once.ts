import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from './config.js';
import { calculatePerformanceAnalytics } from './performance.js';
import { OkxFutures } from './okxFutures.js';
import { AutoTrader, loadTradingConfig, TradeJournal } from './trader.js';
import { loadPaperConfig, PaperAccount } from './paper.js';
import { TradePulseStore } from './db.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { MarketScannerService } from './scanner.js';
import { TelegramNotifier } from './telegram.js';

/**
 * Optional (server mode): publishes the feed to GitHub so the Android app keeps reading it from
 * raw.githubusercontent.com. Needs GITHUB_FEED_TOKEN (fine-grained, Contents: read/write on the repo)
 * and GITHUB_FEED_REPO (owner/repo). Failures are logged and never stop the scanner.
 */
async function uploadFeedToGithub(content: string): Promise<void> {
  const token = (process.env.GITHUB_FEED_TOKEN || '').trim();
  const repo = (process.env.GITHUB_FEED_REPO || '').trim();
  if (!token || !repo) return;
  const filePath = process.env.GITHUB_FEED_FILE || 'public/signals.json';
  const url = `https://api.github.com/repos/${repo}/contents/${filePath}`;
  const headers = {
    authorization: `Bearer ${token}`,
    accept: 'application/vnd.github+json',
    'user-agent': 'trade-pulse-server',
  };
  try {
    let sha: string | undefined;
    const head = await fetch(url, { headers });
    if (head.ok) sha = ((await head.json()) as { sha?: string }).sha;
    const res = await fetch(url, {
      method: 'PUT',
      headers: { ...headers, 'content-type': 'application/json' },
      body: JSON.stringify({
        message: 'Update public signal feed (server)',
        content: Buffer.from(content).toString('base64'),
        sha,
      }),
    });
    console.log(`GitHub feed upload: HTTP ${res.status}`);
  } catch (err) {
    console.error('GitHub feed upload failed:', err instanceof Error ? err.message : err);
  }
}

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

    // V5: virtual (paper) account — no exchange needed
    const paperCfg = loadPaperConfig();
    const paper = new PaperAccount(store.rawDb(), paperCfg, (t) => telegram.sendPlain(t), (id) => store.getSignalById(id));
    try {
      const fresh = store.querySignals({ limit: 100 }).filter((s) => s.createdAtMs >= result.startedAtMs);
      const pr = await paper.run(fresh);
      console.log('Paper:', JSON.stringify({ ...pr, balance: paper.balance() }));
    } catch (err) {
      console.error('Paper account failed:', err instanceof Error ? err.message : err);
    }

    // V5: automatic futures trading (only when OKX API keys are configured)
    const okxKey = (process.env.OKX_API_KEY || '').trim();
    if (okxKey) {
      const tcfg = loadTradingConfig();
      const ex = new OkxFutures({
        apiKey: okxKey,
        secret: (process.env.OKX_API_SECRET || '').trim(),
        passphrase: (process.env.OKX_API_PASSPHRASE || '').trim(),
        demo: tcfg.mode === 'demo',
      });
      const trader = new AutoTrader(store.rawDb(), ex, tcfg, (t) => telegram.sendPlain(t));
      const fresh = store.querySignals({ limit: 100 }).filter((s) => s.createdAtMs >= result.startedAtMs);
      try {
        const tr = await trader.run(fresh);
        console.log('Trader:', JSON.stringify(tr));
      } catch (err) {
        console.error('Trader failed:', err instanceof Error ? err.message : err);
      }
    }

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
        paper: {
          startBalance: paperCfg.startBalance,
          balance: paper.balance(),
          maxOpen: paperCfg.maxOpen,
          trades: paper.recent(50).map((t) => ({
            symbol: t.symbol,
            direction: t.direction,
            timeframe: t.timeframe,
            status: t.status,
            entryPrice: t.entryPrice,
            marginUsdt: t.marginUsdt,
            openedAtMs: t.openedAtMs,
            closedAtMs: t.closedAtMs,
            result: t.result,
            pnlUsdt: t.pnlUsdt,
          })),
        },
        trades: new TradeJournal(store.rawDb()).recent(50).map((t) => ({
          symbol: t.symbol,
          direction: t.direction,
          timeframe: t.timeframe,
          mode: t.mode,
          status: t.status,
          entryPrice: t.entryPrice,
          stopPrice: t.stopPrice,
          leverage: t.leverage,
          openedAtMs: t.openedAtMs,
          closedAtMs: t.closedAtMs,
          pnlUsdt: t.pnlUsdt,
          result: t.note,
        })),
      };
      fs.mkdirSync(path.dirname(path.resolve(feedPath)), { recursive: true });
      fs.writeFileSync(feedPath, JSON.stringify(feed));
      console.log(`Public feed written: ${feedPath} (${signals.length} signals)`);
      await uploadFeedToGithub(JSON.stringify(feed));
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
