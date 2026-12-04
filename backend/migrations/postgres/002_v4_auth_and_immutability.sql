-- TRADE PULSE AI — PostgreSQL Migration 002 (V4)
-- Direct migration parity with migrations/sqlite/002_v4_auth_and_immutability.sql

CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    email TEXT NOT NULL UNIQUE,
    display_name TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    created_at_ms BIGINT NOT NULL,
    last_login_at_ms BIGINT
);

CREATE INDEX IF NOT EXISTS idx_users_email ON users (email);
CREATE INDEX IF NOT EXISTS idx_users_role ON users (role);

CREATE TABLE IF NOT EXISTS user_sessions (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    refresh_token_hash TEXT NOT NULL UNIQUE,
    expires_at_ms BIGINT NOT NULL,
    created_at_ms BIGINT NOT NULL,
    revoked_at_ms BIGINT,
    user_agent TEXT
);

CREATE INDEX IF NOT EXISTS idx_sessions_user ON user_sessions (user_id, revoked_at_ms);
CREATE INDEX IF NOT EXISTS idx_sessions_token ON user_sessions (refresh_token_hash);

CREATE UNIQUE INDEX IF NOT EXISTS idx_signals_unique_candle
ON signals (exchange, symbol, timeframe, direction, candle_close_time_ms);

CREATE OR REPLACE FUNCTION enforce_signals_immutability()
RETURNS TRIGGER AS $$
BEGIN
    IF OLD.status IN ('TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED') THEN
        RAISE EXCEPTION 'Terminal historical signal is immutable';
    END IF;
    IF NEW.exchange IS DISTINCT FROM OLD.exchange
       OR NEW.symbol IS DISTINCT FROM OLD.symbol
       OR NEW.raw_symbol IS DISTINCT FROM OLD.raw_symbol
       OR NEW.direction IS DISTINCT FROM OLD.direction
       OR NEW.timeframe IS DISTINCT FROM OLD.timeframe
       OR NEW.score IS DISTINCT FROM OLD.score
       OR NEW.score_breakdown_json IS DISTINCT FROM OLD.score_breakdown_json
       OR NEW.entry_price IS DISTINCT FROM OLD.entry_price
       OR NEW.stop_loss IS DISTINCT FROM OLD.stop_loss
       OR NEW.take_profit_1 IS DISTINCT FROM OLD.take_profit_1
       OR NEW.take_profit_2 IS DISTINCT FROM OLD.take_profit_2
       OR NEW.take_profit_3 IS DISTINCT FROM OLD.take_profit_3
       OR NEW.risk_reward_ratio IS DISTINCT FROM OLD.risk_reward_ratio
       OR NEW.created_at_ms IS DISTINCT FROM OLD.created_at_ms
       OR NEW.candle_close_time_ms IS DISTINCT FROM OLD.candle_close_time_ms
       OR NEW.indicators_json IS DISTINCT FROM OLD.indicators_json
       OR NEW.htf_confirmation_json IS DISTINCT FROM OLD.htf_confirmation_json
       OR NEW.quote_volume_24h IS DISTINCT FROM OLD.quote_volume_24h THEN
        RAISE EXCEPTION 'Signal creation snapshot is immutable';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_signals_immutable_snapshot ON signals;
CREATE TRIGGER trg_signals_immutable_snapshot
BEFORE UPDATE ON signals
FOR EACH ROW
EXECUTE FUNCTION enforce_signals_immutability();
