import ccxt, { type Exchange } from 'ccxt';
import type { FuturesExchange, OrderState, SwapMarket } from './trader.js';

/**
 * OKX USDT-margined perpetual swaps via ccxt.
 * Demo mode uses OKX "Demo Trading" (simulated money) — requires API keys created inside OKX Demo Trading.
 * Orders use isolated margin in net position mode.
 */
export class OkxFutures implements FuturesExchange {
  private readonly ex: Exchange;
  private marketsLoaded = false;
  private positionModeSet = false;

  constructor(opts: { apiKey: string; secret: string; passphrase: string; demo: boolean }) {
    this.ex = new ccxt.okx({
      apiKey: opts.apiKey,
      secret: opts.secret,
      password: opts.passphrase,
      enableRateLimit: true,
      timeout: 20_000,
      options: { defaultType: 'swap' },
    });
    if (opts.demo) this.ex.setSandboxMode(true);
  }

  private async markets(): Promise<void> {
    if (!this.marketsLoaded) {
      await this.ex.loadMarkets();
      this.marketsLoaded = true;
    }
  }

  async loadMarket(baseAsset: string): Promise<SwapMarket | null> {
    await this.markets();
    const symbol = `${baseAsset.toUpperCase()}/USDT:USDT`;
    const m = this.ex.markets?.[symbol];
    if (!m || m.active === false || !m.swap || !m.linear) return null;
    const step = Number(m.precision?.amount ?? 1);
    return {
      symbol,
      contractSize: Number(m.contractSize ?? 1),
      amountStep: step > 0 ? step : 1,
      minAmount: Number(m.limits?.amount?.min ?? step ?? 1),
    };
  }

  async fetchEquityUsdt(): Promise<number> {
    const bal = await this.ex.fetchBalance({ type: 'swap' });
    const usdt = (bal as unknown as Record<string, { total?: number }>).USDT;
    const total = Number(usdt?.total ?? 0);
    return Number.isFinite(total) ? total : 0;
  }

  async prepare(symbol: string, leverage: number): Promise<void> {
    if (!this.positionModeSet) {
      try {
        await this.ex.setPositionMode(false); // net mode (one position per symbol)
      } catch {
        /* already in net mode or positions open — fine */
      }
      this.positionModeSet = true;
    }
    await this.ex.setLeverage(leverage, symbol, { mgnMode: 'isolated' });
  }

  async marketOrder(
    symbol: string,
    side: 'buy' | 'sell',
    contracts: number,
    reduceOnly = false
  ): Promise<{ id: string; avgPrice: number | null }> {
    const o = await this.ex.createOrder(symbol, 'market', side, contracts, undefined, {
      tdMode: 'isolated',
      ...(reduceOnly ? { reduceOnly: true } : {}),
    });
    let avg = Number(o.average ?? 0);
    if (!(avg > 0)) {
      try {
        const f = await this.ex.fetchOrder(String(o.id), symbol);
        avg = Number(f.average ?? f.price ?? 0);
      } catch {
        avg = 0;
      }
    }
    return { id: String(o.id), avgPrice: avg > 0 ? avg : null };
  }

  async takeProfitOrder(symbol: string, side: 'buy' | 'sell', contracts: number, price: number): Promise<string> {
    const p = Number(this.ex.priceToPrecision(symbol, price));
    const o = await this.ex.createOrder(symbol, 'limit', side, contracts, p, {
      tdMode: 'isolated',
      reduceOnly: true,
    });
    return String(o.id);
  }

  async stopLossOrder(symbol: string, side: 'buy' | 'sell', contracts: number, triggerPrice: number): Promise<string> {
    const p = Number(this.ex.priceToPrecision(symbol, triggerPrice));
    const o = await this.ex.createOrder(symbol, 'market', side, contracts, undefined, {
      tdMode: 'isolated',
      reduceOnly: true,
      stopLossPrice: p,
    });
    return String(o.id);
  }

  async cancel(symbol: string, id: string, isStop: boolean): Promise<void> {
    await this.ex.cancelOrder(id, symbol, isStop ? { trigger: true } : {});
  }

  async orderState(symbol: string, id: string): Promise<OrderState> {
    try {
      const o = await this.ex.fetchOrder(id, symbol);
      const s = String(o.status ?? '');
      return s === 'open' || s === 'closed' || s === 'canceled' ? s : 'unknown';
    } catch {
      return 'unknown';
    }
  }

  async positionContracts(symbol: string): Promise<number> {
    const list = await this.ex.fetchPositions([symbol]);
    let net = 0;
    for (const p of list) {
      if (p.symbol !== symbol) continue;
      const c = Number(p.contracts ?? 0);
      if (!(c > 0)) continue;
      net += p.side === 'short' ? -c : c;
    }
    return net;
  }

  async close(): Promise<void> {
    /* ccxt REST client needs no explicit close */
  }
}
