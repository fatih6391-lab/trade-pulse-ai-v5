import { loadConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { classifyRegime, conflictsWithRegime, derivativesPenalty, isBtcBase } from './context.js';
import { evaluateCompletedCandles, extractCompletedCandles } from './scoring.js';
import { higherTimeframeOf, Timeframe } from './types.js';
import { computeLabSeries, trendState } from './strategyLab.js';
import { evaluateV6, v6BtcTrend } from './v6Live.js';

/**
 * Teshis: why does the bot send (or not send) LONG / SHORT signals right now?
 * Prints, for every scanned pair and timeframe, the raw LONG and SHORT score and which filter would stop it.
 * Read-only: writes nothing, sends nothing.
 */
async function main() {
  const config = loadConfig();
  const ctx = config.contextConfig;
  const md = new CcxtMarketDataClient();
  const nowMs = Date.now();
  const min = config.minSignalScore;

  const store = new TradePulseStore(config.sqlitePath);
  const db = store.rawDb();
  const since = nowMs - 30 * 24 * 3600e3;
  const rows = db
    .prepare(
      `SELECT direction, timeframe, COUNT(*) AS n FROM signals WHERE created_at_ms >= ? GROUP BY direction, timeframe ORDER BY timeframe, direction`
    )
    .all(since) as Array<{ direction: string; timeframe: string; n: number }>;
  console.log('=== Son 30 gun gelen sinyaller ===');
  if (!rows.length) console.log('Hic sinyal yok.');
  for (const r of rows) console.log(`${r.timeframe} ${r.direction}: ${r.n}`);

  const runs = db
    .prepare(`SELECT COUNT(*) AS n FROM scan_runs WHERE started_at_ms >= ?`)
    .get(nowMs - 24 * 3600e3) as { n: number };
  console.log(`Son 24 saatte tarama sayisi: ${runs?.n ?? 0}`);

  if (config.strategy === 'v6') {
    await diagnoseV6(config, md, nowMs);
    await md.close();
    return;
  }

  const btcRaw = await md.fetchCandles(ctx.regimeExchange, 'BTC/USDT', '4h', 260);
  const btc4h = extractCompletedCandles(btcRaw, '4h', nowMs);
  const regime = classifyRegime(btc4h);
  const btcLast = btc4h[btc4h.length - 1]?.close;
  console.log(`\n=== BTC 4s rejimi: ${regime} (fiyat ${btcLast?.toFixed(0)}) | filtre: ${ctx.regimeFilter} ===`);

  const counts = { long80: 0, short80: 0, longBlocked: 0 };
  for (const exchange of config.enabledExchanges) {
    const { tickers } = await md.fetchSpotTickers(exchange, config.minQuoteVolumeUsdt);
    const list = tickers.slice(0, config.maxPairsPerExchange);
    console.log(`\n=== ${exchange.toUpperCase()} | ${list.length} coin | esik ${min} ===`);
    console.log('COIN     PER  LONG SHORT  SONUC');
    for (const t of list) {
      for (const tf of config.enabledTimeframes as Timeframe[]) {
        let L = 0;
        let S = 0;
        let verdict = '';
        try {
          const raw = await md.fetchCandles(exchange, t.symbol, tf, 260);
          const htf = higherTimeframeOf(tf);
          const htfRaw = htf ? await md.fetchCandles(exchange, t.symbol, htf, 260).catch(() => null) : null;
          const cand = evaluateCompletedCandles({
            completedCandles: extractCompletedCandles(raw, tf, nowMs),
            timeframe: tf,
            htfCandles: htfRaw,
            riskConfig: config.riskConfig,
            minScore: 0,
            nowMs,
            enforceFreshness: true,
            structureStops: ctx.structureStops,
            onScores: (l, s) => {
              L = l;
              S = s;
            },
          });
          if (!cand) verdict = 'veri yok';
          else if (cand.score < min) verdict = `puan dusuk`;
          else {
            const dir = cand.direction;
            if (conflictsWithRegime(t.symbol, dir, regime) && ctx.regimeFilter === 'block') {
              verdict = `${dir} -> BTC rejimi engelliyor`;
              if (dir === 'LONG') counts.longBlocked++;
            } else {
              const deriv = ctx.derivativesFilter
                ? await md.fetchDerivativesSnapshot(t.baseAsset).catch(() => null)
                : null;
              const dp = derivativesPenalty(dir, deriv);
              const adj = cand.score - dp.penalty;
              if (adj < min) verdict = `${dir} -> funding/OI cezasi -${dp.penalty}`;
              else verdict = `${dir} GECER (${adj})`;
            }
            if (dir === 'LONG') counts.long80++;
            else counts.short80++;
          }
        } catch (e) {
          verdict = 'hata: ' + (e instanceof Error ? e.message : String(e)).slice(0, 40);
        }
        const name = t.baseAsset.padEnd(8);
        console.log(`${name} ${tf.padEnd(3)} ${String(L).padStart(4)} ${String(S).padStart(5)}  ${verdict}${isBtcBase(t.symbol) ? ' (BTC)' : ''}`);
      }
    }
  }
  console.log(
    `\nOZET: ${min}+ LONG aday ${counts.long80} (rejim engeli ${counts.longBlocked}), ${min}+ SHORT aday ${counts.short80}`
  );
  await md.close();
}

async function diagnoseV6(config: ReturnType<typeof loadConfig>, md: CcxtMarketDataClient, nowMs: number) {
  const btc = extractCompletedCandles(await md.fetchCandles('okx', 'BTC/USDT', '4h', 400), '4h', nowMs);
  const bt = v6BtcTrend(btc, nowMs);
  const tr = (x: number) => (x > 0 ? 'YUKARI' : x < 0 ? 'ASAGI' : 'YOK');
  console.log(`\n=== STRATEJI V6 (trend + 20 mum kirilimi, iz suren stop) | BTC trendi: ${tr(bt)} ===`);
  console.log('Kural: trend YUKARI ise 20 mumun zirvesi kirilinca LONG, ASAGI ise dibi kirilinca SHORT.');
  for (const exchange of config.enabledExchanges) {
    const { tickers } = await md.fetchSpotTickers(exchange, config.minQuoteVolumeUsdt);
    const list = tickers.slice(0, config.maxPairsPerExchange);
    for (const tf of config.enabledTimeframes as Timeframe[]) {
      console.log(`\n--- ${exchange.toUpperCase()} ${tf} | ${list.length} coin ---`);
      console.log('COIN     TREND   KIRILIMA UZAKLIK  DURUM');
      for (const t of list) {
        try {
          const c = extractCompletedCandles(await md.fetchCandles(exchange, t.symbol, tf, 400), tf, nowMs);
          if (c.length < 260) {
            console.log(`${t.baseAsset.padEnd(8)} veri az`);
            continue;
          }
          const s = computeLabSeries(c);
          const i = c.length - 1;
          const st = trendState(c, s, i);
          let hh = -Infinity;
          let ll = Infinity;
          for (let k = i - 20; k < i; k++) {
            hh = Math.max(hh, c[k].high);
            ll = Math.min(ll, c[k].low);
          }
          const px = c[i].close;
          const dist = st > 0 ? ((hh - px) / px) * 100 : st < 0 ? ((px - ll) / px) * 100 : NaN;
          const isBtc = /^BTC\//.test(t.symbol);
          const blocked = !isBtc && bt !== 0 && st !== 0 && bt !== st;
          const sig = evaluateV6({ completed: c, symbol: t.symbol, btcTrend: isBtc ? null : bt });
          const durum = sig
            ? `SINYAL ${sig.direction}`
            : st === 0
              ? 'trend yok, beklenir'
              : blocked
                ? 'BTC ters yonde, beklenir'
                : 'kirilim bekleniyor';
          console.log(
            `${t.baseAsset.padEnd(8)} ${tr(st).padEnd(7)} ${Number.isFinite(dist) ? (dist <= 0 ? 'kirildi' : '%' + dist.toFixed(1)).padEnd(17) : '-'.padEnd(17)} ${durum}`
          );
        } catch (e) {
          console.log(`${t.baseAsset.padEnd(8)} hata: ${(e instanceof Error ? e.message : String(e)).slice(0, 40)}`);
        }
      }
    }
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
