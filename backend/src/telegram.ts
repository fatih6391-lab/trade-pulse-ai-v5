import { TradePulseStore } from './db.js';
import { SignalStatus, TelegramEventType, TradingSignal } from './types.js';

export type TelegramTransport = (url: string, body: Record<string, unknown>) => Promise<{
  ok: boolean;
  status: number;
  description?: string;
}>;

const defaultTransport: TelegramTransport = async (url, body) => {
  const resp = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const parsed = (await resp.json().catch(() => ({}))) as { ok?: boolean; description?: string };
  return {
    ok: resp.ok && parsed.ok === true,
    status: resp.status,
    description: parsed.description,
  };
};

function formatPrice(v: number): string {
  if (!Number.isFinite(v)) return '0';
  if (v >= 1000) return v.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  if (v >= 1) return v.toFixed(4);
  return v.toFixed(6);
}

export function eventTypeFromStatus(
  status: SignalStatus
): Exclude<TelegramEventType, 'NEW_SIGNAL'> | null {
  switch (status) {
    case 'TP1_HIT':
      return 'TP1_HIT';
    case 'TP2_HIT':
      return 'TP2_HIT';
    case 'TP3_HIT':
      return 'TP3_HIT';
    case 'STOP_LOSS_HIT':
      return 'STOP_LOSS_HIT';
    case 'EXPIRED':
      return 'EXPIRED';
    case 'ACTIVE':
      return null;
  }
}

export interface TelegramSendResult {
  ok: boolean;
  deduplicated: boolean;
  skipped?: boolean;
  error?: string;
}

/**
 * Strictly server-side Telegram Bot API notifier backed by persistent SQLite deduplication.
 * Credentials are read only from server config and never exposed in responses or logs.
 */
export class TelegramNotifier {
  constructor(
    private readonly store: TradePulseStore,
    private readonly botToken: string,
    private readonly chatId: string,
    private readonly transport: TelegramTransport = defaultTransport
  ) {}

  get isConfigured(): boolean {
    return Boolean(this.botToken && this.chatId);
  }

  formatNewSignal(signal: TradingSignal): string {
    if (signal.htfConfirmation.marketContext?.strategy === 'V6') return this.formatV6New(signal);
    const dirTr = signal.direction === 'LONG' ? '🟢 LONG (Al)' : '🔴 SHORT (Sat)';
    const ctx = signal.htfConfirmation.marketContext;
    const regimeTr: Record<string, string> = {
      BULLISH: 'Yükseliş',
      BEARISH: 'Düşüş',
      NEUTRAL: 'Yatay',
      UNKNOWN: 'Bilinmiyor',
    };
    const lines = [
      '📡 TRADE PULSE AI — YENİ SİNYAL',
      `${signal.symbol} — ${dirTr}`,
      `Borsa: ${signal.exchange.toUpperCase()} | Periyot: ${signal.timeframe}`,
      `Puan: ${signal.score}/100 (Üst periyot: ${signal.htfConfirmation.htfTrend})`,
      `Giriş: ${formatPrice(signal.entryPrice)}`,
      `Stop: ${formatPrice(signal.stopLoss)}${ctx?.stopMethod === 'STRUCTURE' ? ' (destek/direnç)' : ' (ATR)'}`,
      `TP1: ${formatPrice(signal.takeProfit1)}`,
      `TP2: ${formatPrice(signal.takeProfit2)}`,
      `TP3: ${formatPrice(signal.takeProfit3)}`,
      `Risk/Ödül (TP3): 1:${signal.riskRewardRatio.toFixed(1)}`,
    ];
    if (ctx) {
      lines.push(`BTC eğilimi (4s): ${regimeTr[ctx.btcRegime] ?? ctx.btcRegime}`);
      if (ctx.fundingRate != null) lines.push(`Funding: ${(ctx.fundingRate * 100).toFixed(3)}%`);
      if (ctx.penalty > 0) lines.push(`Bağlam cezası: -${ctx.penalty} puan`);
    }
    lines.push('⚠️ Yatırım tavsiyesi değildir.');
    return lines.join('\n');
  }

  formatV6New(signal: TradingSignal): string {
    const dirTr = signal.direction === 'LONG' ? '🟢 LONG (Al)' : '🔴 SHORT (Sat)';
    const ctx = signal.htfConfirmation.marketContext;
    const btcTr: Record<string, string> = { BULLISH: 'Yükseliş', BEARISH: 'Düşüş', NEUTRAL: 'Yatay', UNKNOWN: 'Bilinmiyor' };
    const stopPct = (Math.abs(signal.entryPrice - signal.stopLoss) / signal.entryPrice) * 100;
    return [
      '📡 TRADE PULSE AI V6 — YENİ SİNYAL',
      `${signal.symbol} — ${dirTr}`,
      `Strateji: trend yönünde 20 mum kırılımı · ${signal.timeframe}`,
      `Giriş: ${formatPrice(signal.entryPrice)}`,
      `İlk stop: ${formatPrice(signal.stopLoss)} (-%${stopPct.toFixed(1)}, 2 ATR)`,
      'Sabit hedef yok: stop, en iyi kapanışın 3 ATR gerisinden takip eder.',
      `Ara seviyeler (bilgi): 2R ${formatPrice(signal.takeProfit1)} · 4R ${formatPrice(signal.takeProfit2)} · 6R ${formatPrice(signal.takeProfit3)}`,
      `BTC eğilimi: ${btcTr[ctx?.btcRegime ?? 'UNKNOWN'] ?? ctx?.btcRegime}`,
      '⚠️ Yatırım tavsiyesi değildir.',
    ].join('\n');
  }

  formatV6Update(
    signal: TradingSignal,
    newStatus: string,
    triggerPrice: number,
    track: { realizedR: number; currentStop: number; bestR: number; reason: string | null }
  ): string {
    const r = (x: number) => `${x >= 0 ? '+' : ''}${x.toFixed(2)}R`;
    const head =
      newStatus === 'TP1_HIT'
        ? '📈 +2R GÖRÜLDÜ — stop takipte'
        : newStatus === 'TP2_HIT'
          ? '🚀 +4R GÖRÜLDÜ — stop takipte'
          : newStatus === 'EXPIRED'
            ? '⌛ SÜRE DOLDU (50 gün) — kapandı'
            : track.realizedR > 0
              ? '🏁 KÂRLA KAPANDI (iz süren stop)'
              : track.reason === 'TRAIL'
                ? '⛔ İZ SÜREN STOP — kapandı'
                : '⛔ STOP OLDU';
    const lines = [
      `TRADE PULSE AI V6 — ${head}`,
      `${signal.symbol} — ${signal.direction} · ${signal.timeframe}`,
      `Giriş: ${formatPrice(signal.entryPrice)}`,
    ];
    if (newStatus === 'TP1_HIT' || newStatus === 'TP2_HIT') {
      lines.push(`Yeni stop: ${formatPrice(track.currentStop)} (en az ${r(track.realizedR)} garanti)`);
    } else {
      lines.push(`Çıkış fiyatı: ${formatPrice(triggerPrice)}`);
      lines.push(`Sonuç: ${r(track.realizedR)} (en iyi seviye ${r(track.bestR)})`);
    }
    return lines.join('\n');
  }

  formatStatusUpdate(
    signal: TradingSignal,
    eventType: Exclude<TelegramEventType, 'NEW_SIGNAL'>,
    triggerPrice: number,
    realizedR: number | null
  ): string {
    const labelMap: Record<Exclude<TelegramEventType, 'NEW_SIGNAL'>, string> = {
      TP1_HIT: '✅ TP1 GELDİ',
      TP2_HIT: '✅ TP2 GELDİ',
      TP3_HIT: '🏁 TP3 GELDİ',
      STOP_LOSS_HIT: '⛔ STOP OLDU',
      EXPIRED: '⌛ SİNYAL SÜRESİ DOLDU',
    };
    const lines = [
      `TRADE PULSE AI — ${labelMap[eventType]}`,
      `${signal.symbol} — ${signal.direction}`,
      `Borsa: ${signal.exchange.toUpperCase()} | Periyot: ${signal.timeframe}`,
      `Giriş: ${formatPrice(signal.entryPrice)}`,
      `Tetik fiyatı: ${formatPrice(triggerPrice)}`,
    ];
    if (realizedR !== null) {
      const sign = realizedR >= 0 ? '+' : '';
      lines.push(`Sonuç: ${sign}${realizedR.toFixed(2)}R`);
    }
    return lines.join('\n');
  }

  async dispatch(params: {
    signalId: string;
    eventType: TelegramEventType;
    message: string;
  }): Promise<TelegramSendResult> {
    const dedupKey = `${params.signalId}:${params.eventType}`;
    if (this.store.hasSuccessfulNotification(dedupKey)) {
      return { ok: true, deduplicated: true };
    }

    if (!this.isConfigured) {
      return {
        ok: false,
        deduplicated: false,
        skipped: true,
        error: 'TELEGRAM_BOT_TOKEN and TELEGRAM_CHAT_ID are not configured on the backend server.',
      };
    }

    try {
      const result = await this.transport(
        `https://api.telegram.org/bot${this.botToken}/sendMessage`,
        {
          chat_id: this.chatId,
          text: params.message,
          disable_web_page_preview: true,
        }
      );

      const errorMsg = result.ok ? null : result.description || `Telegram API HTTP ${result.status}`;
      this.store.recordNotification({
        signalId: params.signalId,
        eventType: params.eventType,
        dedupKey,
        channel: 'TELEGRAM',
        success: result.ok,
        messagePreview: params.message.split('\n').slice(0, 3).join(' | ').slice(0, 200),
        errorMessage: errorMsg ? errorMsg.slice(0, 180) : null,
        sentAtMs: Date.now(),
      });

      return result.ok
        ? { ok: true, deduplicated: false }
        : { ok: false, deduplicated: false, error: errorMsg ?? 'Telegram delivery failed' };
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      this.store.recordNotification({
        signalId: params.signalId,
        eventType: params.eventType,
        dedupKey,
        channel: 'TELEGRAM',
        success: false,
        messagePreview: params.message.split('\n').slice(0, 3).join(' | ').slice(0, 200),
        errorMessage: msg.slice(0, 180),
        sentAtMs: Date.now(),
      });
      return { ok: false, deduplicated: false, error: msg };
    }
  }

  /** V5: plain message (trading notifications). Never throws. */
  async sendPlain(text: string): Promise<boolean> {
    if (!this.isConfigured) return false;
    try {
      const r = await this.transport(`https://api.telegram.org/bot${this.botToken}/sendMessage`, {
        chat_id: this.chatId,
        text,
        disable_web_page_preview: true,
      });
      return r.ok;
    } catch {
      return false;
    }
  }

  async sendTest(): Promise<{ ok: boolean; error?: string }> {
    if (!this.isConfigured) {
      return {
        ok: false,
        error: 'TELEGRAM_BOT_TOKEN and TELEGRAM_CHAT_ID must be configured on the backend server.',
      };
    }
    try {
      const text = `TRADE PULSE AI\nServer-side Telegram Test Successful\nTimestamp: ${new Date().toISOString()}`;
      const result = await this.transport(
        `https://api.telegram.org/bot${this.botToken}/sendMessage`,
        {
          chat_id: this.chatId,
          text,
          disable_web_page_preview: true,
        }
      );
      if (!result.ok) {
        return { ok: false, error: result.description || `Telegram API HTTP ${result.status}` };
      }
      return { ok: true };
    } catch (err) {
      return { ok: false, error: err instanceof Error ? err.message : String(err) };
    }
  }
}
