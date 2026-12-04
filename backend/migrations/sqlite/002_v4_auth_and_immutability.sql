-- TRADE PULSE AI — SQLite Migration 002 (V4)
-- Per-user authentication, revocable refresh sessions, candle-level duplicate prevention,
-- and database-level historical signal immutability.

CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    email TEXT NOT NULL UNIQUE,
    display_name TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    created_at_ms INTEGER NOT NULL,
    last_login_at_ms INTEGER
);

CREATE INDEX IF NOT EXISTS idx_users_email ON users (email);
CREATE INDEX IF NOT EXISTS idx_users_role ON users (role);

CREATE TABLE IF NOT EXISTS user_sessions (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    refresh_token_hash TEXT NOT NULL UNIQUE,
    expires_at_ms INTEGER NOT NULL,
    created_at_ms INTEGER NOT NULL,
    revoked_at_ms INTEGER,
    user_agent TEXT,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_sessions_user ON user_sessions (user_id, revoked_at_ms);
CREATE INDEX IF NOT EXISTS idx_sessions_token ON user_sessions (refresh_token_hash);

-- Prevents race-condition duplicate signals for the exact same closed candle
CREATE UNIQUE INDEX IF NOT EXISTS idx_signals_unique_candle
ON signals (exchange, symbol, timeframe, direction, candle_close_time_ms);

-- Database-level immutability: creation snapshot columns and terminal statuses cannot be mutated
CREATE TRIGGER IF NOT EXISTS trg_signals_immutable_snapshot
BEFORE UPDATE ON signals
BEGIN
    SELECT CASE
        WHEN OLD.status IN ('TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED') THEN
            RAISE(ABORT, 'Terminal historical signal is immutable')
        WHEN NEW.exchange != OLD.exchange
          OR NEW.symbol != OLD.symbol
          OR NEW.raw_symbol != OLD.raw_symbol
          OR NEW.direction != OLD.direction
          OR NEW.timeframe != OLD.timeframe
          OR NEW.score != OLD.score
          OR NEW.score_breakdown_json != OLD.score_breakdown_json
          OR NEW.entry_price != OLD.entry_price
          OR NEW.stop_loss != OLD.stop_loss
          OR NEW.take_profit_1 != OLD.take_profit_1
          OR NEW.take_profit_2 != OLD.take_profit_2
          OR NEW.take_profit_3 != OLD.take_profit_3
          OR NEW.risk_reward_ratio != OLD.risk_reward_ratio
          OR NEW.created_at_ms != OLD.created_at_ms
          OR NEW.candle_close_time_ms != OLD.candle_close_time_ms
          OR NEW.indicators_json != OLD.indicators_json
          OR NEW.htf_confirmation_json != OLD.htf_confirmation_json
          OR NEW.quote_volume_24h != OLD.quote_volume_24h THEN
            RAISE(ABORT, 'Signal creation snapshot is immutable')
    END;
END;
