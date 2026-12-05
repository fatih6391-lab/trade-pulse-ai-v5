-- V5: virtual (paper) trading account (idempotent)
CREATE TABLE IF NOT EXISTS paper_trades (
  id TEXT PRIMARY KEY,
  signal_id TEXT NOT NULL UNIQUE,
  symbol TEXT NOT NULL,
  direction TEXT NOT NULL,
  timeframe TEXT NOT NULL,
  score INTEGER NOT NULL,
  status TEXT NOT NULL,
  entry_price REAL NOT NULL,
  stop_price REAL NOT NULL,
  tp3_price REAL NOT NULL,
  margin_usdt REAL NOT NULL,
  notional_usdt REAL NOT NULL,
  risk_usdt REAL NOT NULL,
  leverage INTEGER NOT NULL,
  last_signal_status TEXT NOT NULL,
  opened_at_ms INTEGER NOT NULL,
  closed_at_ms INTEGER,
  result TEXT,
  realized_r REAL,
  pnl_usdt REAL
);
CREATE INDEX IF NOT EXISTS idx_paper_status ON paper_trades(status);
CREATE TABLE IF NOT EXISTS kv_store (
  k TEXT PRIMARY KEY,
  v TEXT NOT NULL
);
