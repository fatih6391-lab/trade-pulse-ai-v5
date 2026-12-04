import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { CcxtMarketDataClient } from '../src/exchangeClient.js';
import { extractCompletedCandles, isDataFresh } from '../src/scoring.js';
import { ALL_EXCHANGES, ALL_TIMEFRAMES } from '../src/types.js';

const runLive = process.env.RUN_LIVE_EXCHANGE_TESTS === '1';

describe('CCXT Live 6-Exchange Integration Suite', { skip: !runLive }, () => {
  it('connects to all 6 exchanges and retrieves tickers + 5m/15m/1h/4h OHLCV via CCXT', async () => {
    const client = new CcxtMarketDataClient();
    const lines: string[] = ['\n=== CCXT LIVE 6-EXCHANGE INTEGRATION AUDIT ==='];
    try {
      for (const exchange of ALL_EXCHANGES) {
        const { tickers, health } = await client.fetchSpotTickers(exchange, 1_000_000);
        const btc = tickers.find((t) => t.symbol === 'BTC/USDT');
        lines.push(
          `${exchange.toUpperCase()}: state=${health.state} latency=${health.latencyMs}ms ` +
            `discovered=${health.discoveredUsdtPairs} liquid=${health.liquidUsdtPairs} ` +
            `BTC=${btc?.lastPrice} vol24h=${btc?.quoteVolume24h} err=${health.errorMessage}`
        );
        assert.equal(health.state, 'CONNECTED', `${exchange} must connect cleanly: ${health.errorMessage}`);
        assert.ok(health.discoveredUsdtPairs > 0, `${exchange} must discover USDT pairs`);
        assert.ok((btc?.lastPrice ?? 0) > 0, `${exchange} must return positive BTC/USDT price`);

        for (const tf of ALL_TIMEFRAMES) {
          const candles = await client.fetchCandles(exchange, 'BTC/USDT', tf, 220);
          const completed = extractCompletedCandles(candles, tf);
          const ascending = candles.every((c, idx) => idx === 0 || c.openTimeMs > candles[idx - 1].openTimeMs);
          const fresh = isDataFresh(completed, tf);
          lines.push(
            `  -> ${tf}: raw=${candles.length} completed=${completed.length} asc=${ascending} fresh=${fresh}`
          );
          assert.ok(completed.length >= 205, `${exchange} ${tf} returned only ${completed.length} completed candles`);
          assert.equal(ascending, true, `${exchange} ${tf} candles must be strictly ascending`);
          assert.equal(fresh, true, `${exchange} ${tf} candles must be fresh`);
        }
      }
      console.log(lines.join('\n'));
    } finally {
      await client.close();
    }
  });
});
