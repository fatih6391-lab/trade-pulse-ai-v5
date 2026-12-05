#!/bin/bash
# Trade Pulse AI — server installer (Ubuntu 22.04/24.04, AWS EC2 / any VPS). Run as root.
set -euo pipefail
exec > >(tee -a /var/log/tradepulse-install.log) 2>&1
echo "== Trade Pulse AI kurulum basliyor =="

export DEBIAN_FRONTEND=noninteractive

# 1 GB swap (small 1 GB RAM machines need it for npm install / tsc)
if ! swapon --show | grep -q /swapfile; then
  fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

apt-get update -y
apt-get install -y ca-certificates curl git
if ! command -v node >/dev/null || [ "$(node -p 'process.versions.node.split(".")[0]')" -lt 22 ]; then
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
  apt-get install -y nodejs
fi
timedatectl set-timezone Europe/Istanbul || true

id tradepulse >/dev/null 2>&1 || useradd --system --create-home --home-dir /opt/tradepulse --shell /usr/sbin/nologin tradepulse
mkdir -p /var/lib/tradepulse
chown tradepulse:tradepulse /var/lib/tradepulse

if [ -d /opt/tradepulse/app/.git ]; then
  sudo -u tradepulse git -C /opt/tradepulse/app pull --ff-only
else
  sudo -u tradepulse git clone --depth 1 https://github.com/fatih6391-lab/trade-pulse-ai-v5 /opt/tradepulse/app
fi
cd /opt/tradepulse/app/backend
sudo -u tradepulse npm ci --no-audit --no-fund
sudo -u tradepulse npm run build

# Settings file (secrets are filled in by `sudo tradepulse-setup`)
if [ ! -f /etc/tradepulse.env ]; then
  cat > /etc/tradepulse.env <<'ENV'
NODE_ENV=development
REQUIRE_HTTPS=false
AUTO_START_SCANNER=false
SQLITE_PATH=/var/lib/tradepulse/tradepulse.sqlite
PUBLIC_FEED_PATH=/var/lib/tradepulse/signals.json
TELEGRAM_BOT_TOKEN=
TELEGRAM_CHAT_ID=
GITHUB_FEED_TOKEN=
GITHUB_FEED_REPO=fatih6391-lab/trade-pulse-ai-v5
ENABLED_EXCHANGES=okx,binance,bybit,mexc,gateio,bingx
ENABLED_TIMEFRAMES=5m,15m,1h,4h
MIN_QUOTE_VOLUME_USDT=5000000
MIN_SIGNAL_SCORE=80
MAX_PAIRS_PER_EXCHANGE=5
CONCURRENCY_LIMIT=3
ENV
  chmod 600 /etc/tradepulse.env
fi

cat > /etc/systemd/system/tradepulse-scan.service <<'UNIT'
[Unit]
Description=Trade Pulse AI scan pass
After=network-online.target
Wants=network-online.target

[Service]
Type=oneshot
User=tradepulse
EnvironmentFile=/etc/tradepulse.env
WorkingDirectory=/opt/tradepulse/app/backend
ExecCondition=/bin/sh -c 'test -n "$TELEGRAM_BOT_TOKEN" && test -n "$TELEGRAM_CHAT_ID"'
ExecStart=/usr/bin/node dist/run-once.js
TimeoutStartSec=12min
UNIT

cat > /etc/systemd/system/tradepulse-scan.timer <<'UNIT'
[Unit]
Description=Trade Pulse AI scan every 15 minutes

[Timer]
OnCalendar=*:0/15
Persistent=true
RandomizedDelaySec=20

[Install]
WantedBy=timers.target
UNIT

cat > /usr/local/bin/tradepulse-setup <<'SETUP'
#!/bin/bash
set -e
[ "$(id -u)" = 0 ] || { echo "sudo tradepulse-setup seklinde calistirin"; exit 1; }
read -r -p "Telegram bot token: " TOKEN
read -r -p "Telegram chat id: " CHAT
read -r -p "GitHub token (uygulamadaki sinyal akisi icin, istege bagli - bos birakabilirsiniz): " GHT
sed -i "s|^TELEGRAM_BOT_TOKEN=.*|TELEGRAM_BOT_TOKEN=${TOKEN}|" /etc/tradepulse.env
sed -i "s|^TELEGRAM_CHAT_ID=.*|TELEGRAM_CHAT_ID=${CHAT}|" /etc/tradepulse.env
sed -i "s|^GITHUB_FEED_TOKEN=.*|GITHUB_FEED_TOKEN=${GHT}|" /etc/tradepulse.env
systemctl daemon-reload
systemctl enable --now tradepulse-scan.timer
echo "Ilk tarama baslatiliyor (1-3 dakika surebilir)..."
systemctl start tradepulse-scan.service || true
journalctl -u tradepulse-scan.service -n 25 --no-pager
echo ""
echo "TAMAM. Tarayici artik her 15 dakikada bir calisacak."
SETUP

cat > /usr/local/bin/tradepulse-status <<'ST'
#!/bin/bash
systemctl list-timers tradepulse-scan.timer --no-pager
journalctl -u tradepulse-scan.service -n 30 --no-pager
ST

cat > /usr/local/bin/tradepulse-update <<'UP'
#!/bin/bash
set -e
cd /opt/tradepulse/app && sudo -u tradepulse git pull --ff-only
cd backend && sudo -u tradepulse npm ci --no-audit --no-fund && sudo -u tradepulse npm run build
echo "Guncellendi."
UP
chmod +x /usr/local/bin/tradepulse-setup /usr/local/bin/tradepulse-status /usr/local/bin/tradepulse-update

systemctl daemon-reload
if grep -q '^TELEGRAM_BOT_TOKEN=.\+' /etc/tradepulse.env; then
  systemctl enable --now tradepulse-scan.timer
fi
echo "== KURULUM TAMAM =="
echo "Simdi su komutu calistirin:  sudo tradepulse-setup"
