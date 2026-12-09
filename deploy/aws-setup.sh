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
ENABLED_EXCHANGES=okx
ENABLED_TIMEFRAMES=1h,4h
MIN_QUOTE_VOLUME_USDT=5000000
MIN_SIGNAL_SCORE=80
MAX_PAIRS_PER_EXCHANGE=20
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
[ "$(id -u)" = 0 ] || { echo "sudo tradepulse-setup seklinde calistirin"; exit 1; }
clean() { printf '%s' "$1" | tr -d '\r\n\t "'"'"; }

# 1) Bot token (Telegram'a sorularak dogrulanir)
while true; do
  echo ""
  echo "1/3  Telegram bot token'ini yapistirin ve ENTER'a basin:"
  read -r RAW
  TOKEN=$(clean "$RAW")
  ME=$(curl -s "https://api.telegram.org/bot${TOKEN}/getMe")
  if echo "$ME" | grep -q '"ok":true'; then
    BOTNAME=$(echo "$ME" | grep -o '"username":"[^"]*"' | cut -d'"' -f4)
    echo "   DOGRU. Bot: @${BOTNAME}"
    break
  fi
  echo "   HATALI token (Telegram kabul etmedi). BotFather > /mybots > botunuz > API Token'dan tekrar kopyalayin."
done

# 2) Chat id (otomatik bulunur)
echo ""
echo "2/3  Simdi Telegram'da sinyallerin gelecegi sohbete (@${BOTNAME} botuna ya da gruba) 'merhaba' yazin."
echo "     Yazdiktan sonra burada ENTER'a basin. (Chat id'yi biliyorsaniz direkt yazip ENTER'a basin.)"
read -r RAWCHAT
CHAT=$(clean "$RAWCHAT")
if [ -z "$CHAT" ]; then
  for i in 1 2 3; do
    UPD=$(curl -s "https://api.telegram.org/bot${TOKEN}/getUpdates")
    CHAT=$(echo "$UPD" | grep -o '"chat":{"id":-\?[0-9]*' | tail -1 | grep -o -- '-\?[0-9]*$')
    [ -n "$CHAT" ] && break
    echo "   Mesaj bulunamadi, 5 sn sonra tekrar bakiliyor..."
    sleep 5
  done
fi
if [ -z "$CHAT" ]; then
  echo "   Chat id bulunamadi. Bota bir mesaj yazip 'sudo tradepulse-setup' komutunu tekrar calistirin."
  exit 1
fi
TEST=$(curl -s "https://api.telegram.org/bot${TOKEN}/sendMessage" -d chat_id="${CHAT}" --data-urlencode text="Trade Pulse AI sunucusu baglandi. Sinyaller buraya gelecek.")
if echo "$TEST" | grep -q '"ok":true'; then
  echo "   DOGRU. Chat id: ${CHAT} (Telegram'a test mesaji gonderildi)"
else
  echo "   Bu chat id'ye mesaj gonderilemedi: $TEST"
  exit 1
fi

# 3) GitHub token (istege bagli)
echo ""
echo "3/3  GitHub token (istege bagli). Bilmiyorsaniz HICBIR SEY YAZMADAN ENTER'a basin:"
read -r RAWGH
GHT=$(clean "$RAWGH")

sed -i "s|^TELEGRAM_BOT_TOKEN=.*|TELEGRAM_BOT_TOKEN=${TOKEN}|" /etc/tradepulse.env
sed -i "s|^TELEGRAM_CHAT_ID=.*|TELEGRAM_CHAT_ID=${CHAT}|" /etc/tradepulse.env
sed -i "s|^GITHUB_FEED_TOKEN=.*|GITHUB_FEED_TOKEN=${GHT}|" /etc/tradepulse.env
systemctl daemon-reload
systemctl enable --now tradepulse-scan.timer
echo ""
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
install -m 755 /opt/tradepulse/app/deploy/tradepulse-trade.sh /usr/local/bin/tradepulse-trade
echo "Guncellendi."
UP
install -m 755 /opt/tradepulse/app/deploy/tradepulse-trade.sh /usr/local/bin/tradepulse-trade
chmod +x /usr/local/bin/tradepulse-setup /usr/local/bin/tradepulse-status /usr/local/bin/tradepulse-update

systemctl daemon-reload
if grep -q '^TELEGRAM_BOT_TOKEN=.\+' /etc/tradepulse.env; then
  systemctl enable --now tradepulse-scan.timer
fi
echo "== KURULUM TAMAM =="
echo "Simdi su komutu calistirin:  sudo tradepulse-setup"
