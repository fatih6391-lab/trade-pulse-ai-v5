import { loadConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { OkxFutures } from './okxFutures.js';
import { TelegramNotifier } from './telegram.js';
import { AutoTrader, loadTradingConfig } from './trader.js';

/** Usage: node dist/tradeCli.js durum|acil|test */
async function main() {
  const cmd = (process.argv[2] || 'durum').toLowerCase();
  const config = loadConfig();
  const store = new TradePulseStore(config.sqlitePath);
  const telegram = new TelegramNotifier(store, config.telegramBotToken, config.telegramChatId);
  const tcfg = loadTradingConfig();
  const ex = new OkxFutures({
    apiKey: (process.env.OKX_API_KEY || '').trim(),
    secret: (process.env.OKX_API_SECRET || '').trim(),
    passphrase: (process.env.OKX_API_PASSPHRASE || '').trim(),
    demo: tcfg.mode === 'demo',
  });
  const trader = new AutoTrader(store.rawDb(), ex, tcfg, (t) => telegram.sendPlain(t));
  try {
    if (cmd === 'test') {
      const eq = await ex.fetchEquityUsdt();
      const m = await ex.loadMarket('BTC');
      console.log(`OKX baglantisi TAMAM (${tcfg.mode === 'demo' ? 'DENEME' : 'GERCEK'} hesap). Bakiye: ${eq.toFixed(2)} USDT`);
      console.log(`BTC kontrat: ${m ? `${m.symbol}, 1 kontrat = ${m.contractSize} BTC, min ${m.minAmount}` : 'bulunamadi'}`);
    } else if (cmd === 'acil') {
      const n = await trader.panicCloseAll();
      console.log(`${n} pozisyon kapatildi.`);
    } else {
      console.log(
        `Mod: ${tcfg.mode === 'demo' ? 'DENEME' : 'GERCEK'} | Yeni islem: ${tcfg.enabled ? 'ACIK' : 'KAPALI'} | Risk %${tcfg.riskPerTradePct} | Kaldirac ${tcfg.leverage}x | Maks ${tcfg.maxOpenPositions} pozisyon | Periyot ${tcfg.timeframes.join(',')}`
      );
      try {
        console.log(`Bakiye: ${(await ex.fetchEquityUsdt()).toFixed(2)} USDT`);
      } catch (e) {
        console.log(`Bakiye okunamadi: ${e instanceof Error ? e.message : e}`);
      }
      const rows = trader.journal.recent(15);
      if (!rows.length) console.log('Henuz islem yok.');
      for (const t of rows) {
        console.log(
          `${new Date(t.openedAtMs).toLocaleString('tr-TR')} ${t.symbol} ${t.direction} ${t.timeframe} ${t.status}` +
            (t.pnlUsdt != null ? ` ${t.pnlUsdt >= 0 ? '+' : ''}${t.pnlUsdt.toFixed(2)} USDT (${t.note})` : '')
        );
      }
    }
  } finally {
    store.close();
  }
}

main().catch((e) => {
  console.error(e instanceof Error ? e.message : e);
  process.exitCode = 1;
});
