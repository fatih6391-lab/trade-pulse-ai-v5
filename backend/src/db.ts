import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import {
  ExchangeHealthRecord,
  ExchangeId,
  HigherTimeframeConfirmation,
  IndicatorSnapshot,
  NotificationHistoryRecord,
  ScanRunRecord,
  ScoreBreakdown,
  SignalDirection,
  SignalStatus,
  SignalStatusUpdateRecord,
  Timeframe,
  TradingSignal,
  UserAccount,
  UserRole,
} from './types.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export interface SignalQueryFilters {
  exchange?: ExchangeId;
  direction?: SignalDirection;
  timeframe?: Timeframe;
  minScore?: number;
  limit?: number;
}

export interface ScannerPersistedState {
  desiredRunning: boolean;
  lastScanAtMs: number;
  updatedAtMs: number;
}

export interface StoredUserRecord extends UserAccount {
  passwordHash: string;
}

export interface StoredSessionRecord {
  id: string;
  userId: string;
  refreshTokenHash: string;
  expiresAtMs: number;
  createdAtMs: number;
  revokedAtMs: number | null;
  userAgent: string | null;
}

interface SignalRow {
  id: string;
  exchange: string;
  symbol: string;
  raw_symbol: string;
  direction: string;
  timeframe: string;
  score: number;
  score_breakdown_json: string;
  entry_price: number;
  stop_loss: number;
  take_profit_1: number;
  take_profit_2: number;
  take_profit_3: number;
  risk_reward_ratio: number;
  status: string;
  realized_r_multiple: number | null;
  created_at_ms: number;
  candle_close_time_ms: number;
  updated_at_ms: number;
  indicators_json: string;
  htf_confirmation_json: string;
  quote_volume_24h: number;
}

/**
 * Parameterized SQLite persistence repository (PostgreSQL schema-compatible via migrations/postgres/).
 * All queries strictly use bound parameters — zero string interpolation of untrusted values.
 * Enforces database-level signal snapshot immutability and per-user session storage.
 */
export class TradePulseStore {
  private readonly db: DatabaseSync;

  constructor(dbPath: string) {
    if (dbPath !== ':memory:') {
      const dir = path.dirname(path.resolve(dbPath));
      fs.mkdirSync(dir, { recursive: true });
    }
    this.db = new DatabaseSync(dbPath);
    this.runMigrations();
  }

  private runMigrations(): void {
    const migrationsDir = path.resolve(__dirname, '../migrations/sqlite');
    const files = fs
      .readdirSync(migrationsDir)
      .filter((f) => f.endsWith('.sql'))
      .sort();
    for (const file of files) {
      const sql = fs.readFileSync(path.join(migrationsDir, file), 'utf8');
      this.db.exec(sql);
    }
  }

  close(): void {
    this.db.close();
  }

  /** V5: direct handle for the trading module (same file, same migrations). */
  rawDb(): DatabaseSync {
    return this.db;
  }

  // ==================== USERS & SESSIONS ====================

  createUser(params: {
    id: string;
    email: string;
    displayName: string;
    passwordHash: string;
    role: UserRole;
    createdAtMs?: number;
  }): UserAccount {
    const createdAtMs = params.createdAtMs ?? Date.now();
    const normalizedEmail = params.email.trim().toLowerCase();
    this.db
      .prepare(`
        INSERT INTO users (id, email, display_name, password_hash, role, created_at_ms, last_login_at_ms)
        VALUES (?, ?, ?, ?, ?, ?, NULL)
      `)
      .run(
        params.id,
        normalizedEmail,
        params.displayName.trim(),
        params.passwordHash,
        params.role,
        createdAtMs
      );
    return {
      id: params.id,
      email: normalizedEmail,
      displayName: params.displayName.trim(),
      role: params.role,
      createdAtMs,
      lastLoginAtMs: null,
    };
  }

  findUserByEmail(email: string): StoredUserRecord | null {
    const row = this.db
      .prepare(`SELECT * FROM users WHERE email = ? LIMIT 1`)
      .get(email.trim().toLowerCase()) as
      | {
          id: string;
          email: string;
          display_name: string;
          password_hash: string;
          role: string;
          created_at_ms: number;
          last_login_at_ms: number | null;
        }
      | undefined;
    if (!row) return null;
    return {
      id: row.id,
      email: row.email,
      displayName: row.display_name,
      passwordHash: row.password_hash,
      role: row.role as UserRole,
      createdAtMs: row.created_at_ms,
      lastLoginAtMs: row.last_login_at_ms,
    };
  }

  findUserById(id: string): UserAccount | null {
    const row = this.db
      .prepare(
        `SELECT id, email, display_name, role, created_at_ms, last_login_at_ms FROM users WHERE id = ? LIMIT 1`
      )
      .get(id) as
      | {
          id: string;
          email: string;
          display_name: string;
          role: string;
          created_at_ms: number;
          last_login_at_ms: number | null;
        }
      | undefined;
    if (!row) return null;
    return {
      id: row.id,
      email: row.email,
      displayName: row.display_name,
      role: row.role as UserRole,
      createdAtMs: row.created_at_ms,
      lastLoginAtMs: row.last_login_at_ms,
    };
  }

  countAdmins(): number {
    const row = this.db
      .prepare(`SELECT COUNT(*) as cnt FROM users WHERE role = 'ADMIN'`)
      .get() as { cnt: number };
    return Number(row?.cnt ?? 0);
  }

  listUsers(limit = 100): UserAccount[] {
    const rows = this.db
      .prepare(
        `SELECT id, email, display_name, role, created_at_ms, last_login_at_ms FROM users ORDER BY created_at_ms DESC LIMIT ?`
      )
      .all(limit) as Array<{
      id: string;
      email: string;
      display_name: string;
      role: string;
      created_at_ms: number;
      last_login_at_ms: number | null;
    }>;
    return rows.map((r) => ({
      id: r.id,
      email: r.email,
      displayName: r.display_name,
      role: r.role as UserRole,
      createdAtMs: r.created_at_ms,
      lastLoginAtMs: r.last_login_at_ms,
    }));
  }

  updateUserLastLogin(userId: string, nowMs = Date.now()): void {
    this.db.prepare(`UPDATE users SET last_login_at_ms = ? WHERE id = ?`).run(nowMs, userId);
  }

  createSession(session: {
    id: string;
    userId: string;
    refreshTokenHash: string;
    expiresAtMs: number;
    createdAtMs?: number;
    userAgent?: string | null;
  }): void {
    this.db
      .prepare(`
        INSERT INTO user_sessions (
          id, user_id, refresh_token_hash, expires_at_ms, created_at_ms, revoked_at_ms, user_agent
        ) VALUES (?, ?, ?, ?, ?, NULL, ?)
      `)
      .run(
        session.id,
        session.userId,
        session.refreshTokenHash,
        session.expiresAtMs,
        session.createdAtMs ?? Date.now(),
        session.userAgent ?? null
      );
  }

  findActiveSessionByHash(
    refreshTokenHash: string,
    nowMs = Date.now()
  ): StoredSessionRecord | null {
    const row = this.db
      .prepare(`
        SELECT * FROM user_sessions
        WHERE refresh_token_hash = ? AND revoked_at_ms IS NULL AND expires_at_ms > ?
        LIMIT 1
      `)
      .get(refreshTokenHash, nowMs) as
      | {
          id: string;
          user_id: string;
          refresh_token_hash: string;
          expires_at_ms: number;
          created_at_ms: number;
          revoked_at_ms: number | null;
          user_agent: string | null;
        }
      | undefined;
    if (!row) return null;
    return {
      id: row.id,
      userId: row.user_id,
      refreshTokenHash: row.refresh_token_hash,
      expiresAtMs: row.expires_at_ms,
      createdAtMs: row.created_at_ms,
      revokedAtMs: row.revoked_at_ms,
      userAgent: row.user_agent,
    };
  }

  revokeSessionByHash(refreshTokenHash: string, nowMs = Date.now()): boolean {
    const res = this.db
      .prepare(
        `UPDATE user_sessions SET revoked_at_ms = ? WHERE refresh_token_hash = ? AND revoked_at_ms IS NULL`
      )
      .run(nowMs, refreshTokenHash);
    return Number(res.changes) > 0;
  }

  // ==================== SIGNALS (IMMUTABLE SNAPSHOTS) ====================

  insertSignalImmutable(signal: TradingSignal): boolean {
    const stmt = this.db.prepare(`
      INSERT OR IGNORE INTO signals (
        id, exchange, symbol, raw_symbol, direction, timeframe, score,
        score_breakdown_json, entry_price, stop_loss, take_profit_1, take_profit_2, take_profit_3,
        risk_reward_ratio, status, realized_r_multiple, created_at_ms, candle_close_time_ms,
        updated_at_ms, indicators_json, htf_confirmation_json, quote_volume_24h
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `);
    const result = stmt.run(
      signal.id,
      signal.exchange,
      signal.symbol,
      signal.rawSymbol,
      signal.direction,
      signal.timeframe,
      signal.score,
      JSON.stringify(signal.scoreBreakdown),
      signal.entryPrice,
      signal.stopLoss,
      signal.takeProfit1,
      signal.takeProfit2,
      signal.takeProfit3,
      signal.riskRewardRatio,
      signal.status,
      signal.realizedRMultiple,
      signal.createdAtMs,
      signal.candleCloseTimeMs,
      signal.updatedAtMs,
      JSON.stringify(signal.indicators),
      JSON.stringify(signal.htfConfirmation),
      signal.quoteVolume24h
    );
    return Number(result.changes) > 0;
  }

  /**
   * Exposed strictly for immutability verification tests; SQLite trigger rejects snapshot mutation.
   */
  attemptUnsafePriceMutationForTest(signalId: string, forgedEntryPrice: number): void {
    this.db.prepare(`UPDATE signals SET entry_price = ? WHERE id = ?`).run(forgedEntryPrice, signalId);
  }

  /**
   * V5: duplicates are matched across ALL exchanges by default (same symbol + timeframe + direction),
   * so one market move produces one signal instead of one per exchange. Pass `exchange` to scope it.
   */
  countRecentOrOpenDuplicate(params: {
    exchange?: ExchangeId;
    symbol: string;
    timeframe: Timeframe;
    direction: SignalDirection;
    sinceMs: number;
  }): number {
    const exchangeClause = params.exchange ? 'exchange = ? AND ' : '';
    const stmt = this.db.prepare(`
      SELECT COUNT(*) as cnt FROM signals
      WHERE ${exchangeClause}UPPER(symbol) = UPPER(?) AND timeframe = ? AND direction = ?
        AND (status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT') OR created_at_ms >= ?)
    `);
    const args: Array<string | number> = [];
    if (params.exchange) args.push(params.exchange);
    args.push(params.symbol, params.timeframe, params.direction, params.sinceMs);
    const row = stmt.get(...args) as { cnt: number };
    return Number(row?.cnt ?? 0);
  }

  getOpenSignals(): TradingSignal[] {
    const stmt = this.db.prepare(`
      SELECT * FROM signals
      WHERE status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT')
      ORDER BY created_at_ms DESC
    `);
    const rows = stmt.all() as unknown as SignalRow[];
    return rows.map((r) => this.mapSignalRow(r));
  }

  getSignalById(id: string): TradingSignal | null {
    const stmt = this.db.prepare(`SELECT * FROM signals WHERE id = ? LIMIT 1`);
    const row = stmt.get(id) as unknown as SignalRow | undefined;
    return row ? this.mapSignalRow(row) : null;
  }

  querySignals(filters: SignalQueryFilters = {}): TradingSignal[] {
    const clauses: string[] = [];
    const args: Array<string | number> = [];

    if (filters.exchange) {
      clauses.push('exchange = ?');
      args.push(filters.exchange);
    }
    if (filters.direction) {
      clauses.push('direction = ?');
      args.push(filters.direction);
    }
    if (filters.timeframe) {
      clauses.push('timeframe = ?');
      args.push(filters.timeframe);
    }
    if (typeof filters.minScore === 'number') {
      clauses.push('score >= ?');
      args.push(filters.minScore);
    }

    const where = clauses.length > 0 ? `WHERE ${clauses.join(' AND ')}` : '';
    const limit = Math.min(Math.max(filters.limit ?? 200, 1), 500);
    args.push(limit);

    const stmt = this.db.prepare(
      `SELECT * FROM signals ${where} ORDER BY created_at_ms DESC LIMIT ?`
    );
    const rows = stmt.all(...args) as unknown as SignalRow[];
    return rows.map((r) => this.mapSignalRow(r));
  }

  countSignals(): number {
    const row = this.db.prepare(`SELECT COUNT(*) as cnt FROM signals`).get() as { cnt: number };
    return Number(row?.cnt ?? 0);
  }

  updateSignalStatus(params: {
    signalId: string;
    previousStatus: SignalStatus;
    newStatus: SignalStatus;
    triggerPrice: number;
    realizedRMultiple: number | null;
    updatedAtMs: number;
  }): boolean {
    const res = this.db
      .prepare(`
        UPDATE signals
        SET status = ?, realized_r_multiple = ?, updated_at_ms = ?
        WHERE id = ? AND status NOT IN ('TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED')
      `)
      .run(params.newStatus, params.realizedRMultiple, params.updatedAtMs, params.signalId);

    if (Number(res.changes) === 0) return false;

    this.db
      .prepare(`
        INSERT INTO signal_status_updates (
          signal_id, previous_status, new_status, trigger_price, realized_r_multiple, timestamp_ms
        ) VALUES (?, ?, ?, ?, ?, ?)
      `)
      .run(
        params.signalId,
        params.previousStatus,
        params.newStatus,
        params.triggerPrice,
        params.realizedRMultiple,
        params.updatedAtMs
      );
    return true;
  }

  getSignalStatusUpdates(signalId: string): SignalStatusUpdateRecord[] {
    const rows = this.db
      .prepare(
        `SELECT * FROM signal_status_updates WHERE signal_id = ? ORDER BY id ASC`
      )
      .all(signalId) as Array<{
      id: number;
      signal_id: string;
      previous_status: string;
      new_status: string;
      trigger_price: number;
      realized_r_multiple: number | null;
      timestamp_ms: number;
    }>;
    return rows.map((r) => ({
      id: r.id,
      signalId: r.signal_id,
      previousStatus: r.previous_status as SignalStatus,
      newStatus: r.new_status as SignalStatus,
      triggerPrice: r.trigger_price,
      realizedRMultiple: r.realized_r_multiple,
      timestampMs: r.timestamp_ms,
    }));
  }

  // ==================== EXCHANGES, RUNS, NOTIFICATIONS, STATE ====================

  upsertExchangeHealth(record: ExchangeHealthRecord): void {
    this.db
      .prepare(`
        INSERT INTO exchange_health (
          exchange, state, latency_ms, discovered_usdt_pairs, liquid_usdt_pairs, last_checked_ms, error_message
        ) VALUES (?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(exchange) DO UPDATE SET
          state = excluded.state,
          latency_ms = excluded.latency_ms,
          discovered_usdt_pairs = excluded.discovered_usdt_pairs,
          liquid_usdt_pairs = excluded.liquid_usdt_pairs,
          last_checked_ms = excluded.last_checked_ms,
          error_message = excluded.error_message
      `)
      .run(
        record.exchange,
        record.state,
        record.latencyMs,
        record.discoveredUsdtPairs,
        record.liquidUsdtPairs,
        record.lastCheckedMs,
        record.errorMessage
      );
  }

  getExchangeHealth(): ExchangeHealthRecord[] {
    const rows = this.db
      .prepare(`SELECT * FROM exchange_health ORDER BY exchange ASC`)
      .all() as Array<{
      exchange: string;
      state: string;
      latency_ms: number | null;
      discovered_usdt_pairs: number;
      liquid_usdt_pairs: number;
      last_checked_ms: number;
      error_message: string | null;
    }>;
    return rows.map((r) => ({
      exchange: r.exchange as ExchangeId,
      state: r.state as ExchangeHealthRecord['state'],
      latencyMs: r.latency_ms,
      discoveredUsdtPairs: r.discovered_usdt_pairs,
      liquidUsdtPairs: r.liquid_usdt_pairs,
      lastCheckedMs: r.last_checked_ms,
      errorMessage: r.error_message,
    }));
  }

  recordScanRun(run: ScanRunRecord): number {
    const res = this.db
      .prepare(`
        INSERT INTO scan_runs (
          started_at_ms, completed_at_ms, tasks_evaluated, signals_generated,
          duplicates_skipped, outcomes_updated, errors_count, status, error_summary
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
      `)
      .run(
        run.startedAtMs,
        run.completedAtMs,
        run.tasksEvaluated,
        run.signalsGenerated,
        run.duplicatesSkipped,
        run.outcomesUpdated,
        run.errorsCount,
        run.status,
        run.errorSummary
      );
    return Number(res.lastInsertRowid);
  }

  getRecentScanRuns(limit = 10): ScanRunRecord[] {
    const rows = this.db
      .prepare(`SELECT * FROM scan_runs ORDER BY started_at_ms DESC LIMIT ?`)
      .all(limit) as Array<{
      id: number;
      started_at_ms: number;
      completed_at_ms: number;
      tasks_evaluated: number;
      signals_generated: number;
      duplicates_skipped: number;
      outcomes_updated: number;
      errors_count: number;
      status: string;
      error_summary: string | null;
    }>;
    return rows.map((r) => ({
      id: r.id,
      startedAtMs: r.started_at_ms,
      completedAtMs: r.completed_at_ms,
      tasksEvaluated: r.tasks_evaluated,
      signalsGenerated: r.signals_generated,
      duplicatesSkipped: r.duplicates_skipped,
      outcomesUpdated: r.outcomes_updated,
      errorsCount: r.errors_count,
      status: r.status as ScanRunRecord['status'],
      errorSummary: r.error_summary,
    }));
  }

  hasSuccessfulNotification(dedupKey: string): boolean {
    const row = this.db
      .prepare(`SELECT COUNT(*) as cnt FROM notification_history WHERE dedup_key = ? AND success = 1`)
      .get(dedupKey) as { cnt: number };
    return Number(row?.cnt ?? 0) > 0;
  }

  recordNotification(entry: NotificationHistoryRecord): void {
    this.db
      .prepare(`
        INSERT INTO notification_history (
          signal_id, event_type, dedup_key, channel, success, message_preview, error_message, sent_at_ms
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(dedup_key) DO UPDATE SET
          success = excluded.success,
          error_message = excluded.error_message,
          sent_at_ms = excluded.sent_at_ms
      `)
      .run(
        entry.signalId,
        entry.eventType,
        entry.dedupKey,
        entry.channel,
        entry.success ? 1 : 0,
        entry.messagePreview,
        entry.errorMessage,
        entry.sentAtMs
      );
  }

  getNotificationHistory(limit = 50): NotificationHistoryRecord[] {
    const rows = this.db
      .prepare(`SELECT * FROM notification_history ORDER BY sent_at_ms DESC LIMIT ?`)
      .all(limit) as Array<{
      id: number;
      signal_id: string;
      event_type: string;
      dedup_key: string;
      channel: string;
      success: number;
      message_preview: string;
      error_message: string | null;
      sent_at_ms: number;
    }>;
    return rows.map((r) => ({
      id: r.id,
      signalId: r.signal_id,
      eventType: r.event_type,
      dedupKey: r.dedup_key,
      channel: r.channel,
      success: r.success === 1,
      messagePreview: r.message_preview,
      errorMessage: r.error_message,
      sentAtMs: r.sent_at_ms,
    }));
  }

  getScannerState(): ScannerPersistedState {
    const row = this.db
      .prepare(`SELECT desired_running, last_scan_at_ms, updated_at_ms FROM scanner_state WHERE id = 1`)
      .get() as { desired_running: number; last_scan_at_ms: number; updated_at_ms: number } | undefined;
    return {
      desiredRunning: row?.desired_running === 1,
      lastScanAtMs: Number(row?.last_scan_at_ms ?? 0),
      updatedAtMs: Number(row?.updated_at_ms ?? 0),
    };
  }

  saveScannerState(patch: { desiredRunning?: boolean; lastScanAtMs?: number }): void {
    const current = this.getScannerState();
    const desired = patch.desiredRunning ?? current.desiredRunning;
    const lastScan = patch.lastScanAtMs ?? current.lastScanAtMs;
    const now = Date.now();
    this.db
      .prepare(`
        UPDATE scanner_state
        SET desired_running = ?, last_scan_at_ms = ?, updated_at_ms = ?
        WHERE id = 1
      `)
      .run(desired ? 1 : 0, lastScan, now);
  }

  private mapSignalRow(r: SignalRow): TradingSignal {
    const htfParsed = JSON.parse(r.htf_confirmation_json) as Partial<HigherTimeframeConfirmation>;
    return {
      id: r.id,
      exchange: r.exchange as ExchangeId,
      symbol: r.symbol,
      rawSymbol: r.raw_symbol,
      direction: r.direction as SignalDirection,
      timeframe: r.timeframe as Timeframe,
      score: r.score,
      scoreBreakdown: JSON.parse(r.score_breakdown_json) as ScoreBreakdown,
      entryPrice: r.entry_price,
      stopLoss: r.stop_loss,
      takeProfit1: r.take_profit_1,
      takeProfit2: r.take_profit_2,
      takeProfit3: r.take_profit_3,
      riskRewardRatio: r.risk_reward_ratio,
      status: r.status as SignalStatus,
      realizedRMultiple: r.realized_r_multiple,
      createdAtMs: r.created_at_ms,
      candleCloseTimeMs: r.candle_close_time_ms,
      updatedAtMs: r.updated_at_ms,
      indicators: JSON.parse(r.indicators_json) as IndicatorSnapshot,
      htfConfirmation: {
        higherTimeframe: (htfParsed.higherTimeframe ?? null) as Timeframe | null,
        agreed: Boolean(htfParsed.agreed),
        htfTrend: htfParsed.htfTrend ?? 'UNAVAILABLE',
        isHighestTimeframe:
          htfParsed.isHighestTimeframe ??
          (htfParsed.higherTimeframe === null && r.timeframe === '4h'),
        confirmationNote: htfParsed.confirmationNote,
        htfEma50: htfParsed.htfEma50,
        htfEma200: htfParsed.htfEma200,
        htfRsi14: htfParsed.htfRsi14,
        marketContext: htfParsed.marketContext,
      },
      quoteVolume24h: r.quote_volume_24h,
    };
  }
}
