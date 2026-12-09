import fs from 'node:fs';
import path from 'node:path';
import { runBacktest } from './backtest.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { computeEma } from './indicators.js';
import { LabTrade, LabVariant, labStats, runLab } from './strategyLab.js';
import { Candle, higherTimeframeOf, Timeframe } from './types.js';

/**
 * Strategy research: compares the V5 live engine with V6 trend-following candidates on real OKX history.
 * Pre-declared variants only (no parameter search) and a chronological 70/30 train/test split,
 * so the "Test" columns are out-of-sample.
 */

const DAY = 86_400_000;
const SYMBOLS = (
  process.env.LAB_SYMBOLS ||
  'BTC/USDT,ETH/USDT,SOL/USDT,XRP/USDT,DOGE/USDT,ADA/USDT,LINK/USDT,AVAX/USDT,LTC/USDT,BNB/USDT,DOT/USDT,TRX/USDT,BCH/USDT,UNI/USDT,NEAR/USDT,ATOM/USDT,AAVE/USDT,FIL/USDT'
)
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean);
const TFS = (process.env.LAB_TIMEFRAMES || '1h,4h').split(',').map((s) => s.trim()) as Timeframe[];
const DAYS: Record<string, number> = { '1h': Number(process.env.LAB_DAYS_1h || 540), '4h': Number(process.env.LAB_DAYS_4h || 1100) };
const COST_PCT = Number(process.env.LAB_COST_PCT || 0.34); // fee 0.1%x2 + spread 0.04% + slippage 0.05%x2

const VARIANTS: Array<LabVariant & { name: string }> = [];
for (const entry of ['PULLBACK', 'BREAKOUT'] as const) {
  for (const exit of ['FIXED', 'PARTIAL_TRAIL', 'TRAIL'] as const) {
    for (const regime of ['none', 'btc'] as const) {
      VARIANTS.push({ name: `${entry}/${exit}/${regime === 'btc' ? 'BTC-uyum' : 'filtresiz'}`, entry, exit, regime });
    }
  }
  VARIANTS.push({ name: `${entry}/TRAIL/BTC-uyum/sadece-LONG`, entry, exit: 'TRAIL', regime: 'btc', longOnly: true });
  VARIANTS.push({ name: `${entry}/PARTIAL_TRAIL/BTC-uyum/sadece-LONG`, entry, exit: 'PARTIAL_TRAIL', regime: 'btc', longOnly: true });
}

const f = (n: number, d = 2) => (Number.isFinite(n) ? n.toFixed(d) : '—');

async function main() {
  const client = new CcxtMarketDataClient();
  const now = Date.now();
  const outDir = path.resolve(process.env.BT_OUT || '../reports');
  fs.mkdirSync(outDir, { recursive: true });
  const cache = new Map<string, Candle[]>();
  const load = async (sym: string, tf: Timeframe, days: number) => {
    const key = `${sym}|${tf}|${days}`;
    if (cache.has(key)) return cache.get(key)!;
    const c = (await client.fetchCandleHistory('okx', sym, tf, now - days * DAY, now)).filter(
      (x) => x.closeTimeMs <= now - 2000
    );
    cache.set(key, c);
    console.log(`  ${sym} ${tf}: ${c.length}`);
    return c;
  };

  const btc4h = await load('BTC/USDT', '4h', Math.max(...TFS.map((t) => DAYS[t])) + 60);
  const btcEma50 = computeEma(btc4h.map((c) => c.close), 50);

  const md: string[] = [];
  md.push('# Strateji Laboratuvarı — V5 vs V6 adayları');
  md.push('');
  md.push(
    `Tarih: ${new Date(now).toISOString().slice(0, 16).replace('T', ' ')} UTC · OKX · ${SYMBOLS.length} coin · işlem başı maliyet %${COST_PCT} (komisyon+spread+kayma)`
  );
  md.push('');
  md.push('Test = verinin son %30\'u (strateji kurulurken görülmedi). Kararı **Test ort. R** ve **Test kâr faktörü** verir. Ort. R > 0 ve kâr faktörü > 1.2 iyi sayılır.');
  const json: Record<string, unknown> = { generatedAt: now, costPct: COST_PCT, symbols: SYMBOLS, tf: {} };

  for (const tf of TFS) {
    const days = DAYS[tf] || 365;
    const data: Record<string, Candle[]> = {};
    for (const s of SYMBOLS) {
      try {
        const c = await load(s, tf, days);
        if (c.length >= 600) data[s] = c;
      } catch (e) {
        console.log(`skip ${s} ${tf}: ${e instanceof Error ? e.message : e}`);
      }
    }
    const starts = Object.values(data).map((c) => c[0].openTimeMs);
    const ends = Object.values(data).map((c) => c[c.length - 1].closeTimeMs);
    const t0 = Math.min(...starts);
    const t1 = Math.max(...ends);
    const split = t0 + 0.7 * (t1 - t0);

    const rows: string[] = [];
    const tfJson: Record<string, unknown> = { splitMs: split };
    const evalRow = (name: string, trades: LabTrade[]) => {
      const all = labStats(trades);
      const test = labStats(trades.filter((t) => t.entryTimeMs >= split));
      const coinsPos = Object.keys(data).filter((s) => {
        const xs = trades.filter((t) => t.symbol === s && t.entryTimeMs >= split);
        return xs.length > 0 && xs.reduce((a, t) => a + t.netR, 0) > 0;
      }).length;
      rows.push(
        `| ${name} | ${all.trades} | ${f(all.winRatePct, 0)}% | ${f(all.avgNetR, 3)} | **${f(test.avgNetR, 3)}** | ${f(test.totalNetR, 0)} | **${f(test.profitFactor)}** | ${f(all.maxDrawdownR, 0)} | ${f(all.avgCostR)} | ${f(all.longAvgR, 3)} (${all.longN}) / ${f(all.shortAvgR, 3)} (${all.shortN}) | ${coinsPos}/${Object.keys(data).length} | ${f(all.avgBars, 0)} |`
      );
      tfJson[name] = { all, test, coinsPositiveTest: coinsPos };
    };

    // V5 live engine baseline (score 80, regime filter on)
    const v5: LabTrade[] = [];
    const htfTf = higherTimeframeOf(tf);
    for (const [s, c] of Object.entries(data)) {
      const htf = htfTf ? await load(s, htfTf, days + 60) : null;
      const rep = runBacktest({
        candles: c,
        timeframe: tf,
        htfCandles: htf,
        regimeCandles: btc4h,
        regimeFilter: true,
        symbol: s,
        minScore: 80,
        costConfig: { feePercentPerSide: 0.1, spreadPercent: 0.04, slippagePercent: 0.05 },
      });
      for (const t of rep.tradeLog) {
        const R = 1;
        v5.push({
          symbol: s,
          direction: t.direction,
          entryTimeMs: t.entryTimeMs,
          exitTimeMs: t.exitTimeMs,
          bars: t.exitIndex - t.entryIndex,
          grossR: t.grossR,
          netR: t.netR,
          costR: (t.grossR - t.netR) * R,
          stopPct: 0,
        });
      }
    }
    evalRow('V5 (şu anki bot)', v5);

    for (const v of VARIANTS) {
      const trades: LabTrade[] = [];
      for (const [s, c] of Object.entries(data)) {
        trades.push(...runLab({ symbol: s, candles: c, variant: v, btc4h, btcEma50, roundTripCostPct: COST_PCT }));
      }
      evalRow(v.name, trades);
    }

    md.push('');
    md.push(`## ${tf} (${days} gün, test başlangıcı ${new Date(split).toISOString().slice(0, 10)})`);
    md.push('');
    md.push(
      '| Strateji | İşlem | Kazanma | Ort. R | Test ort. R | Test toplam R | Test kâr f. | Maks. düşüş R | Maliyet R | LONG / SHORT ort. R (adet) | Testte kârlı coin | Ort. süre (mum) |'
    );
    md.push('|---|---|---|---|---|---|---|---|---|---|---|---|');
    md.push(...rows);
    (json.tf as Record<string, unknown>)[tf] = tfJson;
  }
  await client.close();

  fs.writeFileSync(path.join(outDir, 'strategy-lab.md'), md.join('\n') + '\n');
  fs.writeFileSync(path.join(outDir, 'strategy-lab.json'), JSON.stringify(json, null, 2));
  console.log(md.join('\n'));
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
