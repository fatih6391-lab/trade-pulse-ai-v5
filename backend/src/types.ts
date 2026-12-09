export const ALL_EXCHANGES = ['okx', 'binance', 'bybit', 'mexc', 'gateio', 'bingx'] as const;
export type ExchangeId = (typeof ALL_EXCHANGES)[number];

export const ALL_TIMEFRAMES = ['5m', '15m', '1h', '4h'] as const;
export type Timeframe = (typeof ALL_TIMEFRAMES)[number];

export const TIMEFRAME_DURATION_MS: Record<Timeframe, number> = {
  '5m': 5 * 60_000,
  '15m': 15 * 60_000,
  '1h': 60 * 60_000,
  '4h': 4 * 60 * 60_000,
};

export function higherTimeframeOf(tf: Timeframe): Timeframe | null {
  switch (tf) {
    case '5m':
      return '15m';
    case '15m':
      return '1h';
    case '1h':
      return '4h';
    case '4h':
      return null;
  }
}

export type SignalDirection = 'LONG' | 'SHORT';

export type SignalStatus =
  | 'ACTIVE'
  | 'TP1_HIT'
  | 'TP2_HIT'
  | 'TP3_HIT'
  | 'STOP_LOSS_HIT'
  | 'EXPIRED';

export function isTerminalStatus(status: SignalStatus): boolean {
  return status === 'TP3_HIT' || status === 'STOP_LOSS_HIT' || status === 'EXPIRED';
}

export type ConnectionState = 'CONNECTED' | 'DEGRADED' | 'DISCONNECTED' | 'CHECKING';

export type TelegramEventType =
  | 'NEW_SIGNAL'
  | 'TP1_HIT'
  | 'TP2_HIT'
  | 'TP3_HIT'
  | 'STOP_LOSS_HIT'
  | 'EXPIRED';

export type UserRole = 'USER' | 'ADMIN';

export interface UserAccount {
  id: string;
  email: string;
  displayName: string;
  role: UserRole;
  createdAtMs: number;
  lastLoginAtMs: number | null;
}

export interface AuthenticatedPrincipal {
  userId: string;
  email: string;
  role: UserRole;
  authMethod: 'USER_JWT' | 'ADMIN_API_TOKEN';
}

export interface Candle {
  openTimeMs: number;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
  closeTimeMs: number;
}

export interface MarketTicker {
  exchange: ExchangeId;
  symbol: string;
  rawSymbol: string;
  baseAsset: string;
  quoteAsset: 'USDT';
  lastPrice: number;
  priceChangePercent24h: number;
  high24h: number;
  low24h: number;
  quoteVolume24h: number;
  timestampMs: number;
}

export interface IndicatorSnapshot {
  ema9: number;
  ema21: number;
  ema50: number;
  ema200: number;
  rsi14: number;
  macdLine: number;
  macdSignal: number;
  macdHistogram: number;
  bollingerUpper: number;
  bollingerMiddle: number;
  bollingerLower: number;
  atr14: number;
  vwap: number;
  volume: number;
  volumeSma20: number;
  adx14: number;
  plusDi14: number;
  minusDi14: number;
  nearestSupport: number;
  nearestResistance: number;
}

export interface ScoreBreakdown {
  trendAlignment: number;
  momentum: number;
  volumeConfirmation: number;
  rsiMacdConfirmation: number;
  supportResistance: number;
  multiTimeframe: number;
  total: number;
  /** V5: points deducted by market-context filters (BTC regime, funding, open interest). */
  contextPenalty?: number;
}

export interface HigherTimeframeConfirmation {
  higherTimeframe: Timeframe | null;
  agreed: boolean;
  htfTrend: 'BULLISH' | 'BEARISH' | 'NEUTRAL' | 'UNAVAILABLE' | 'HIGHEST_TIMEFRAME';
  isHighestTimeframe: boolean;
  confirmationNote?: string;
  htfEma50?: number;
  htfEma200?: number;
  htfRsi14?: number;
  /** V5: market context captured at signal time (stored inside the HTF JSON column, no schema change). */
  marketContext?: SignalMarketContext;
}

export type MarketRegime = 'BULLISH' | 'BEARISH' | 'NEUTRAL' | 'UNKNOWN';

export interface SignalMarketContext {
  btcRegime: MarketRegime;
  fundingRate: number | null;
  openInterestChangePct: number | null;
  priceChangePctSameWindow: number | null;
  entryDriftR: number | null;
  stopMethod: 'ATR' | 'STRUCTURE';
  penalty: number;
  notes: string[];
  /** 'V6' for trend-breakout signals managed by the trailing-stop tracker; absent = V5. */
  strategy?: 'V5' | 'V6';
}

export interface RiskConfig {
  stopLossAtrMultiplier: number;
  tp1RMultiple: number;
  tp2RMultiple: number;
  tp3RMultiple: number;
}

export interface TradingSignal {
  id: string;
  exchange: ExchangeId;
  symbol: string;
  rawSymbol: string;
  direction: SignalDirection;
  timeframe: Timeframe;
  score: number;
  scoreBreakdown: ScoreBreakdown;
  entryPrice: number;
  stopLoss: number;
  takeProfit1: number;
  takeProfit2: number;
  takeProfit3: number;
  riskRewardRatio: number;
  status: SignalStatus;
  realizedRMultiple: number | null;
  createdAtMs: number;
  candleCloseTimeMs: number;
  updatedAtMs: number;
  indicators: IndicatorSnapshot;
  htfConfirmation: HigherTimeframeConfirmation;
  quoteVolume24h: number;
}

export interface OutcomeTransition {
  previousStatus: SignalStatus;
  newStatus: SignalStatus;
  triggerPrice: number;
  realizedRMultiple: number;
  timestampMs: number;
}

export interface SignalStatusUpdateRecord {
  id?: number;
  signalId: string;
  previousStatus: SignalStatus;
  newStatus: SignalStatus;
  triggerPrice: number;
  realizedRMultiple: number | null;
  timestampMs: number;
}

export interface PerformanceCostConfig {
  feePercentPerSide: number;
  spreadPercent: number;
  slippagePercent: number;
}

export interface GroupPerformanceMetrics {
  total: number;
  closed: number;
  incomplete: number;
  wins: number;
  losses: number;
  winRatePercent: number;
  averageNetR: number;
  averageGrossR: number;
}

export interface PerformanceAnalyticsReport {
  totalSignals: number;
  closedSignals: number;
  incompleteSignals: number;
  activeSignals: number;
  partialTargetOpenSignals: number;
  expiredSignals: number;
  winningSignals: number;
  losingSignals: number;
  winRatePercent: number;
  averageNetRMultiple: number;
  averageGrossRMultiple: number;
  averageCostRMultiple: number;
  maxDrawdownNetR: number;
  costConfig: PerformanceCostConfig;
  byExchange: Record<ExchangeId, GroupPerformanceMetrics>;
  byTimeframe: Record<Timeframe, GroupPerformanceMetrics>;
}

export interface ExchangeHealthRecord {
  exchange: ExchangeId;
  state: ConnectionState;
  latencyMs: number | null;
  discoveredUsdtPairs: number;
  liquidUsdtPairs: number;
  lastCheckedMs: number;
  errorMessage: string | null;
}

export interface ScanRunRecord {
  id?: number;
  startedAtMs: number;
  completedAtMs: number;
  tasksEvaluated: number;
  signalsGenerated: number;
  duplicatesSkipped: number;
  outcomesUpdated: number;
  errorsCount: number;
  status: 'SUCCESS' | 'PARTIAL' | 'FAILED';
  errorSummary: string | null;
  /** V5 diagnostics (not persisted). */
  filteredByRegime?: number;
  filteredByEntryDrift?: number;
  filteredByContextScore?: number;
  btcRegime?: string;
}

export interface NotificationHistoryRecord {
  id?: number;
  signalId: string;
  eventType: string;
  dedupKey: string;
  channel: string;
  success: boolean;
  messagePreview: string;
  errorMessage: string | null;
  sentAtMs: number;
}
