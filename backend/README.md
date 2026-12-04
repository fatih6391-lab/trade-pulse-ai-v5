# TRADE PULSE AI — V4 24/7 Backend Service

Autonomous Node.js + TypeScript + Express + CCXT + SQLite (PostgreSQL migration-ready) market scanner, performance analytics engine, and secure Telegram Bot API service.

## Features
- **Six real CCXT spot exchanges**: OKX, Binance (`data-api.binance.vision`), Bybit, MEXC, Gate.io, BingX.
- **Real market discovery & OHLCV**: Public USDT spot discovery, stablecoin/leveraged exclusion, quote-volume filtering, `5m`/`15m`/`1h`/`4h` candle retrieval, rate limiting, bounded concurrency, and retry backoff.
- **Verified Signal Engine (V4)**:
  - EMA(9/21/50/200), RSI(14), MACD(12/26/9), Bollinger(20,2), ATR(14), VWAP, ADX(14), Swing S/R, and independent LONG/SHORT scoring (minimum `80/100`).
  - Strict completed-candle & freshness filtering.
  - Multi-timeframe confirmation: missing or stale higher-timeframe data awards `0` MTF points and is never treated as confirmed; `4h` is explicitly identified as the highest available timeframe.
- **Outcome Engine (V4)**:
  - Tracks every confirmed target transition sequentially (`TP1_HIT -> TP2_HIT -> TP3_HIT`) with no skipped notifications or audit rows.
  - Conservative **SL-before-TP** intrabar resolution for `ACTIVE`, `TP1_HIT`, and `TP2_HIT`.
  - Consistent 3-tranche realized R calculations (`TP1 = r1/3`, `TP2 = (r1+r2)/3`, `TP3 = (r1+r2+r3)/3`, `ACTIVE->SL = -1R`, `TP1->SL = (r1-2)/3`, `TP2->SL = (r1+r2-1)/3`).
- **Immutability & Honest Performance Analytics**:
  - Database `BEFORE UPDATE` triggers prevent tampering with historical entry/SL/TP/score snapshots and lock terminal statuses (`TP3_HIT`, `STOP_LOSS_HIT`, `EXPIRED`).
  - `GET /api/performance` excludes incomplete signals (`ACTIVE`, `TP1_HIT`, `TP2_HIT`) and `EXPIRED` from win/loss counts and deducts round-trip fees, spread, and slippage in R-multiples.
- **Per-User Authentication & RBAC (V4)**:
  - Startup fails immediately in production if `JWT_SECRET` is missing or `< 32` chars.
  - Passwords hashed with `scrypt` + per-user random salt; short-lived HS256 JWT access tokens + rotating SHA-256-hashed refresh tokens.
  - Public registration (`POST /api/auth/register`) always assigns role `USER`; one-time `POST /api/auth/bootstrap-admin` (or `ADMIN_SEED_EMAIL`/`ADMIN_SEED_PASSWORD`) creates the initial `ADMIN` and locks permanently afterward.
  - Administrative scanner & Telegram endpoints require `ADMIN` role (`403 Forbidden` for `USER`).
  - Enforces HTTPS (`426 Upgrade Required`) in production (`REQUIRE_HTTPS=true`), `helmet`, non-wildcard CORS, global/auth/admin rate limiters, and `zod` input validation.

## Setup & Local Run (Node.js >= 22.5)
```bash
npm install
cp .env.example .env
# Generate a strong JWT signing secret:
# openssl rand -hex 32
# Edit .env: set JWT_SECRET, TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID
# For local HTTP development only, set NODE_ENV=development and REQUIRE_HTTPS=false
npm run build
npm start
```

## Automated Tests
```bash
# Offline backend unit tests (auth, RBAC, HTTPS, outcome transitions, HTF quality, 6x4 scanner, immutability, performance, restart recovery)
npm test

# Opt-in Live 6-Exchange CCXT Integration Test
npm run test:integration
```

## Database & PostgreSQL Migrations
- SQLite migrations (applied automatically on boot):
  - `migrations/sqlite/001_initial.sql`
  - `migrations/sqlite/002_v4_auth_and_immutability.sql`
- PostgreSQL migrations:
  - `migrations/postgres/001_initial.sql`
  - `migrations/postgres/002_v4_auth_and_immutability.sql`

## REST Endpoints
- **Auth (Public / Rate-Limited)**:
  - `POST /api/auth/register` — Register standard `USER` account.
  - `POST /api/auth/bootstrap-admin` — One-time first-run `ADMIN` creation (returns `409` once locked).
  - `POST /api/auth/login` — Email/password login returning JWT + refresh token.
  - `POST /api/auth/refresh` — Rotate refresh token and obtain fresh JWT.
  - `POST /api/auth/logout` — Revoke refresh token session.
  - `GET /api/auth/me` — Inspect authenticated principal (requires JWT).
- **Authenticated User Read Routes (`USER` or `ADMIN`)**:
  - `GET /api/health` — Backend status, auth mode, scanner state, and exchange health.
  - `GET /api/signals` — Query persisted signals (`?exchange=&direction=&timeframe=&minScore=&limit=`).
  - `GET /api/signals/:id/updates` — Full chronological outcome transition log for a signal.
  - `GET /api/performance` — Cost-adjusted performance analytics (fees, spread, slippage).
  - `GET /api/exchanges/health` — Per-exchange connectivity, latency, and liquid USDT counts.
  - `GET /api/scanner/status` — Detailed scanner status and recent `scan_runs` history.
- **Protected Administrative Routes (`ADMIN` Role Only)**:
  - `GET /api/admin/users` — List registered accounts (never returns password hashes).
  - `POST /api/scanner/start` — Start 24/7 interval scanner & persist `desired_running=true`.
  - `POST /api/scanner/stop` — Stop interval scanner & persist `desired_running=false`.
  - `POST /api/scanner/run-once` — Execute one immediate multi-exchange scan & reconciliation pass.
  - `POST /api/telegram/notify` — Send deduplicated signal/status alert via server-side Telegram Bot API.
  - `POST /api/telegram/test` — Send verified server-side Telegram test message.
