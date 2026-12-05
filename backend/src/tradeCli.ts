import { loadConfig } from './config.js';
import { TradePulseStore } from './db.js';
import { OkxFutures } from './okxFutures.js';
import { TelegramNotifier } from './telegram.js';
import { AutoTrader, loadTradingConfig } from './trader.js';
import { loadPaperConfig, PaperAccount } from './paper.js';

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
    if (cmd === 'sanal' || cmd === 'sanal-sifirla' || cmd === 'ozet') {
      const pc = loadPaperConfig();
      const paper = new PaperAccount(store.rawDb(), pc, (t) => telegram.sendPlain(t), (id) => store.getSignalById(id));
      if (cmd === 'sanal-sifirla') {
        paper.reset();
        console.log(`Sanal hesap sifirlandi: ${pc.startBalance} $`);
      } else if (cmd === 'ozet') {
        await paper.maybeDailySummary(true);
        console.log('Ozet Telegram a gonderildi.');
      } else {
        const b = paper.balance();
        console.log(`SANAL HESAP | Bakiye: ${b.toFixed(2)} $ (baslangic ${pc.startBalance} $, toplam ${(b - pc.startBalance >= 0 ? '+' : '')}${(b - pc.startBalance).toFixed(2)} $)`);
        console.log(`Ayar: en fazla ${pc.maxOpen} islem, ${pc.leverage}x, periyot ${pc.timeframes.join(',')}, puan ${pc.minScore}+, ozet saati ${String(pc.summaryHour).padStart(2, '0')}:${String(pc.summaryMinute).padStart(2, '0')}`);
        const rows = paper.recent(15);
        if (!rows.length) console.log('Henuz sanal islem yok.');
        for (const t of rows) {
          console.log(
            `${new Date(t.openedAtMs).toLocaleString('tr-TR', { timeZone: pc.timeZone })} ${t.symbol} ${t.direction} ${t.timeframe} ${t.status}` +
              (t.pnlUsdt != null ? ` ${t.pnlUsdt >= 0 ? '+' : ''}${t.pnlUsdt.toFixed(2)} $ (${t.result})` : '')
          );
        }
      }
      return;
    }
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
