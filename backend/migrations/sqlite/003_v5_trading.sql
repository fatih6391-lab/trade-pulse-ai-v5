-- V5: automatic futures trading journal (idempotent)
CREATE TABLE IF NOT EXISTS trades (
  id TEXT PRIMARY KEY,
  signal_id TEXT NOT NULL UNIQUE,
  mode TEXT NOT NULL,
  symbol TEXT NOT NULL,
  swap_symbol TEXT NOT NULL,
  direction TEXT NOT NULL,
  timeframe TEXT NOT NULL,
  status TEXT NOT NULL,
  entry_price REAL NOT NULL,
  stop_price REAL NOT NULL,
  contracts REAL NOT NULL,
  contract_size REAL NOT NULL,
  leverage INTEGER NOT NULL,
  tp_json TEXT NOT NULL,
  sl_order_id TEXT,
  breakeven INTEGER NOT NULL DEFAULT 0,
  opened_at_ms INTEGER NOT NULL,
  closed_at_ms INTEGER,
  pnl_usdt REAL,
  note TEXT
);
CREATE INDEX IF NOT EXISTS idx_trades_status ON trades(status);
CREATE TABLE IF NOT EXISTS kv_store (
  k TEXT PRIMARY KEY,
  v TEXT NOT NULL
);
