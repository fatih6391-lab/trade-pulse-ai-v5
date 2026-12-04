import fs from 'node:fs';
import path from 'node:path';
import {
  BacktestReport,
  BacktestTrade,
  COMPONENT_KEYS,
  componentDiagnostics,
  runBacktest,
  scoreBuckets,
  summarize,
} from './backtest.js';
import { CcxtMarketDataClient } from './exchangeClient.js';
import { Candle, ExchangeId, higherTimeframeOf, Timeframe } from './types.js';

/**
 * Downloads real OKX spot history and runs the V5 walk-forward backtest.
 *
 * Env:
 *   BT_EXCHANGE=okx
 *   BT_SYMBOLS=BTC/USDT,ETH/USDT,...       (default: 10 liquid majors)
 *   BT_TIMEFRAMES=15m,1h,4h
 *   BT_DAYS_15m=120 BT_DAYS_1h=365 BT_DAYS_4h=730 BT_DAYS_5m=45
 *   BT_OUT=../reports
 *   TELEGRAM_BOT_TOKEN / TELEGRAM_CHAT_ID  (optional short summary)
 */

const DEFAULT_SYMBOLS = [
  'BTC/USDT',
  'ETH/USDT',
  'SOL/USDT',
  'XRP/USDT',
  'DOGE/USDT',
  'ADA/USDT',
  'LINK/USDT',
  'AVAX/USDT',
  'LTC/USDT',
  'BNB/USDT',
];

const DAY = 86_400_000;

function fmt(n: number | null | undefined, d = 2): string {
  if (n == null || !Number.isFinite(n)) return '—';
  return n.toFixed(d);
}

function statsRow(label: string, s: ReturnType<typeof summarize>): string {
  return `| ${label} | ${s.trades} | ${fmt(s.winRatePct, 1)}% | ${fmt(s.avgNetR, 3)} | ${fmt(s.totalNetR, 1)} | ${fmt(s.profitFactor, 2)} | ${fmt(s.maxDrawdownR, 1)} |`;
}

const STATS_HEADER =
  '| | İşlem | Kazanma | Ort. net R | Toplam R | Kâr faktörü | Maks. düşüş R |\n|---|---|---|---|---|---|---|';

const COMPONENT_TR: Record<string, string> = {
  trendAlignment: 'Trend (EMA dizilimi)',
  momentum: 'Momentum',
  volumeConfirmation: 'Hacim',
  rsiMacdConfirmation: 'RSI + MACD',
  supportResistance: 'Destek/Direnç',
  multiTimeframe: 'Üst periyot onayı',
};

async function main(): Promise<void> {
  const exchange = (process.env.BT_EXCHANGE || 'okx') as ExchangeId;
  const symbols = (process.env.BT_SYMBOLS || DEFAULT_SYMBOLS.join(','))
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
  const timeframes = (process.env.BT_TIMEFRAMES || '15m,1h,4h')
    .split(',')
    .map((s) => s.trim()) as Timeframe[];
  const daysFor = (tf: Timeframe): number =>
    Number(process.env[`BT_DAYS_${tf}`] || { '5m': 45, '15m': 120, '1h': 365, '4h': 730 }[tf]);
  const outDir = path.resolve(process.env.BT_OUT || '../reports');
  fs.mkdirSync(outDir, { recursive: true });

  const client = new CcxtMarketDataClient();
  const now = Date.now();
  const cache = new Map<string, Candle[]>();
  const load = async (symbol: string, tf: Timeframe, days: number): Promise<Candle[]> => {
    const key = `${symbol}|${tf}|${days}`;
    const hit = cache.get(key);
    if (hit) return hit;
    const candles = await client.fetchCandleHistory(exchange, symbol, tf, now - days * DAY, now);
    // drop the still-forming last bar
    const done = candles.filter((c) => c.closeTimeMs <= now - 2_000);
    cache.set(key, done);
    console.log(`  ${symbol} ${tf}: ${done.length} bars`);
    return done;
  };

  console.log(`Downloading BTC 4h regime data from ${exchange}...`);
  const maxDays = Math.max(...timeframes.map(daysFor));
  const regime = await load('BTC/USDT', '4h', Math.max(maxDays + 60, 120));

  const perTf: Record<
    string,
    { base: BacktestTrade[]; regime: BacktestTrade[]; reports: Record<string, BacktestReport> }
  > = {};
  const failures: string[] = [];

  for (const tf of timeframes) {
    const days = daysFor(tf);
    perTf[tf] = { base: [], regime: [], reports: {} };
    for (const symbol of symbols) {
      try {
        console.log(`[${tf}] ${symbol} (${days}d)`);
        const candles = await load(symbol, tf, days);
        const htf = higherTimeframeOf(tf);
        const htfCandles = htf ? await load(symbol, htf, days + 60) : null;
        if (candles.length < 400) {
          failures.push(`${symbol} ${tf}: only ${candles.length} bars`);
          continue;
        }
        const common = {
          candles,
          timeframe: tf,
          htfCandles,
          symbol,
          minScore: 70,
          trainFraction: 0.7,
          maxHoldBars: 48,
        };
        const base = runBacktest({ ...common });
        const withRegime = runBacktest({ ...common, regimeCandles: regime, regimeFilter: true });
        perTf[tf].reports[symbol] = withRegime;
        perTf[tf].base.push(...base.tradeLog);
        perTf[tf].regime.push(...withRegime.tradeLog);
      } catch (err) {
        failures.push(`${symbol} ${tf}: ${err instanceof Error ? err.message : String(err)}`);
      }
    }
  }
  await client.close();

  // ---------- Markdown report (Turkish) ----------
  const md: string[] = [];
  md.push('# Trade Pulse AI — Backtest Raporu');
  md.push('');
  md.push(`Tarih: ${new Date(now).toISOString().slice(0, 16).replace('T', ' ')} UTC · Borsa: ${exchange.toUpperCase()} · Coinler: ${symbols.length}`);
  md.push('');
  md.push('Kurallar: canlı tarayıcıyla birebir aynı puanlama ve sonuç motoru. Gelecek veri kullanılmaz. Her işlemde komisyon + spread + kayma düşülür (R cinsinden). Aynı coin/periyotta aynı anda tek pozisyon. Pozisyon en fazla 48 mum açık kalır, sonra kapanır. Verinin ilk %70\'i "eğitim", son %30\'u "test" (görülmemiş dönem).');
  md.push('');
  md.push('**Nasıl okunur:** "Ort. net R" > 0 ise sistem masraflar düşüldükten sonra kazandırıyor demektir. Asıl bakılacak satır **Test** satırıdır; eğitimde iyi testte kötüyse sistem geçmişe ezber yapıyordur.');
  md.push('');

  const summaryLines: string[] = [];
  for (const tf of timeframes) {
    const { base, regime: reg } = perTf[tf];
    md.push(`## ${tf} periyodu (${daysFor(tf)} gün)`);
    md.push('');
    const splitOf = (trades: BacktestTrade[]) => {
      const sorted = [...trades].sort((a, b) => a.entryTimeMs - b.entryTimeMs);
      const reportsForTf = Object.values(perTf[tf].reports);
      const split = reportsForTf.length
        ? reportsForTf.reduce((a, r) => a + r.splitTimeMs, 0) / reportsForTf.length
        : now;
      return {
        all: summarize(sorted),
        train: summarize(sorted.filter((t) => t.entryTimeMs < split)),
        test: summarize(sorted.filter((t) => t.entryTimeMs >= split)),
      };
    };
    const b = splitOf(base);
    const r = splitOf(reg);
    md.push('### BTC eğilim filtresi açık (canlıdaki ayar), eşik 70+');
    md.push('');
    md.push(STATS_HEADER);
    md.push(statsRow('Tümü', r.all));
    md.push(statsRow('Eğitim', r.train));
    md.push(statsRow('**Test**', r.test));
    md.push('');
    md.push('### Filtre kapalı (karşılaştırma)');
    md.push('');
    md.push(STATS_HEADER);
    md.push(statsRow('Tümü', b.all));
    md.push(statsRow('**Test**', b.test));
    md.push('');
    md.push('### Puan eşiğine göre (filtre açık)');
    md.push('');
    md.push('| Puan aralığı | İşlem | Kazanma | Ort. net R |\n|---|---|---|---|');
    for (const bk of scoreBuckets(reg)) {
      md.push(`| ${bk.range} | ${bk.trades} | ${fmt(bk.winRatePct, 1)}% | ${fmt(bk.avgNetR, 3)} |`);
    }
    md.push('');
    md.push('### Puan bileşenleri işe yarıyor mu? (filtre açık)');
    md.push('');
    md.push('Bileşen puanı yüksek olan işlemlerin ortalama R\'si, düşük olanlarınkiyle karşılaştırılır. **Fark** pozitifse bileşen işe yarıyor, sıfıra yakın veya negatifse yaramıyor.');
    md.push('');
    md.push('| Bileşen | Eşik | Yüksek (adet / ort R) | Düşük (adet / ort R) | Fark |\n|---|---|---|---|---|');
    for (const c of componentDiagnostics(reg)) {
      md.push(
        `| ${COMPONENT_TR[c.component]} | ≥${c.threshold}/${c.maxPoints} | ${c.highCount} / ${fmt(c.highAvgNetR, 3)} | ${c.lowCount} / ${fmt(c.lowAvgNetR, 3)} | ${fmt(c.edgeR, 3)} |`
      );
    }
    md.push('');
    md.push('### Coin bazında (filtre açık)');
    md.push('');
    md.push('| Coin | İşlem | Kazanma | Ort. net R | Test ort. R |\n|---|---|---|---|---|');
    for (const [sym, rep] of Object.entries(perTf[tf].reports)) {
      md.push(
        `| ${sym} | ${rep.all.trades} | ${fmt(rep.all.winRatePct, 1)}% | ${fmt(rep.all.avgNetR, 3)} | ${fmt(rep.test.avgNetR, 3)} |`
      );
    }
    md.push('');
    summaryLines.push(
      `${tf}: ${r.all.trades} işlem, test ort. ${fmt(r.test.avgNetR, 3)}R (kazanma %${fmt(r.test.winRatePct, 0)})`
    );
  }
  if (failures.length) {
    md.push('## Uyarılar');
    md.push('');
    for (const f of failures) md.push(`- ${f}`);
    md.push('');
  }

  fs.writeFileSync(path.join(outDir, 'backtest-latest.md'), md.join('\n'));
  const json = Object.fromEntries(
    timeframes.map((tf) => [
      tf,
      {
        regimeOn: summarize(perTf[tf].regime),
        regimeOff: summarize(perTf[tf].base),
        components: componentDiagnostics(perTf[tf].regime),
        buckets: scoreBuckets(perTf[tf].regime),
        perSymbol: Object.fromEntries(
          Object.entries(perTf[tf].reports).map(([s, rep]) => [
            s,
            { all: rep.all, train: rep.train, test: rep.test },
          ])
        ),
      },
    ])
  );
  fs.writeFileSync(
    path.join(outDir, 'backtest-latest.json'),
    JSON.stringify({ generatedAt: new Date(now).toISOString(), exchange, symbols, components: COMPONENT_KEYS, results: json, failures }, null, 2)
  );
  console.log(md.join('\n'));

  const token = process.env.TELEGRAM_BOT_TOKEN;
  const chat = process.env.TELEGRAM_CHAT_ID;
  if (token && chat) {
    const text = ['📊 Trade Pulse AI — Backtest tamamlandı', ...summaryLines, 'Ayrıntılı rapor: reports/backtest-latest.md'].join('\n');
    try {
      await fetch(`https://api.telegram.org/bot${token}/sendMessage`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ chat_id: chat, text }),
      });
    } catch {
      /* summary is optional */
    }
  }
}

main().catch((err) => {
  console.error(err);
  process.exitCode = 1;
});
