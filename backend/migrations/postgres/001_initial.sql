-- TRADE PULSE AI — PostgreSQL Initial Schema (Migration 001)
-- Direct migration target matching migrations/sqlite/001_initial.sql

CREATE TABLE IF NOT EXISTS signals (
    id TEXT PRIMARY KEY,
    exchange TEXT NOT NULL,
    symbol TEXT NOT NULL,
    raw_symbol TEXT NOT NULL,
    direction TEXT NOT NULL CHECK (direction IN ('LONG', 'SHORT')),
    timeframe TEXT NOT NULL CHECK (timeframe IN ('5m', '15m', '1h', '4h')),
    score INTEGER NOT NULL CHECK (score >= 0 AND score <= 100),
    score_breakdown_json JSONB NOT NULL,
    entry_price DOUBLE PRECISION NOT NULL,
    stop_loss DOUBLE PRECISION NOT NULL,
    take_profit_1 DOUBLE PRECISION NOT NULL,
    take_profit_2 DOUBLE PRECISION NOT NULL,
    take_profit_3 DOUBLE PRECISION NOT NULL,
    risk_reward_ratio DOUBLE PRECISION NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('ACTIVE', 'TP1_HIT', 'TP2_HIT', 'TP3_HIT', 'STOP_LOSS_HIT', 'EXPIRED')),
    realized_r_multiple DOUBLE PRECISION,
    created_at_ms BIGINT NOT NULL,
    candle_close_time_ms BIGINT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    indicators_json JSONB NOT NULL,
    htf_confirmation_json JSONB NOT NULL,
    quote_volume_24h DOUBLE PRECISION NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_signals_created_at ON signals (created_at_ms DESC);
CREATE INDEX IF NOT EXISTS idx_signals_status ON signals (status);
CREATE INDEX IF NOT EXISTS idx_signals_dedup ON signals (exchange, symbol, timeframe, direction, status, created_at_ms);

CREATE TABLE IF NOT EXISTS signal_status_updates (
    id BIGSERIAL PRIMARY KEY,
    signal_id TEXT NOT NULL REFERENCES signals(id) ON DELETE CASCADE,
    previous_status TEXT NOT NULL,
    new_status TEXT NOT NULL,
    trigger_price DOUBLE PRECISION NOT NULL,
    realized_r_multiple DOUBLE PRECISION,
    timestamp_ms BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_status_updates_signal ON signal_status_updates (signal_id, timestamp_ms DESC);

CREATE TABLE IF NOT EXISTS exchange_health (
    exchange TEXT PRIMARY KEY,
    state TEXT NOT NULL CHECK (state IN ('CONNECTED', 'DEGRADED', 'DISCONNECTED', 'CHECKING')),
    latency_ms INTEGER,
    discovered_usdt_pairs INTEGER NOT NULL DEFAULT 0,
    liquid_usdt_pairs INTEGER NOT NULL DEFAULT 0,
    last_checked_ms BIGINT NOT NULL,
    error_message TEXT
);

CREATE TABLE IF NOT EXISTS scan_runs (
    id BIGSERIAL PRIMARY KEY,
    started_at_ms BIGINT NOT NULL,
    completed_at_ms BIGINT NOT NULL,
    tasks_evaluated INTEGER NOT NULL DEFAULT 0,
    signals_generated INTEGER NOT NULL DEFAULT 0,
    duplicates_skipped INTEGER NOT NULL DEFAULT 0,
    outcomes_updated INTEGER NOT NULL DEFAULT 0,
    errors_count INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL CHECK (status IN ('SUCCESS', 'PARTIAL', 'FAILED')),
    error_summary TEXT
);

CREATE INDEX IF NOT EXISTS idx_scan_runs_started ON scan_runs (started_at_ms DESC);

CREATE TABLE IF NOT EXISTS notification_history (
    id BIGSERIAL PRIMARY KEY,
    signal_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    dedup_key TEXT NOT NULL UNIQUE,
    channel TEXT NOT NULL DEFAULT 'TELEGRAM',
    success BOOLEAN NOT NULL DEFAULT FALSE,
    message_preview TEXT NOT NULL,
    error_message TEXT,
    sent_at_ms BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_notification_sent_at ON notification_history (sent_at_ms DESC);

CREATE TABLE IF NOT EXISTS scanner_state (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    desired_running BOOLEAN NOT NULL DEFAULT FALSE,
    last_scan_at_ms BIGINT NOT NULL DEFAULT 0,
    updated_at_ms BIGINT NOT NULL DEFAULT 0
);

INSERT INTO scanner_state (id, desired_running, last_scan_at_ms, updated_at_ms)
VALUES (1, FALSE, 0, 0)
ON CONFLICT (id) DO NOTHING;
