#!/bin/bash
# Trade Pulse AI - otomatik alim satim yonetimi
[ "$(id -u)" = 0 ] || { echo "sudo tradepulse-trade ... seklinde calistirin"; exit 1; }
ENVF=/etc/tradepulse.env
setenv() {
  python3 -c '
import sys, re
path, key, val = sys.argv[1], sys.argv[2], sys.argv[3]
val = val.replace("\\", "\\\\").replace("\"", "\\\"")
lines = open(path).read().splitlines()
out, done = [], False
for l in lines:
    if re.match("^" + re.escape(key) + "=", l):
        out.append(key + "=\"" + val + "\""); done = True
    else:
        out.append(l)
if not done:
    out.append(key + "=\"" + val + "\"")
open(path, "w").write("\n".join(out) + "\n")
' "$ENVF" "$1" "$2"
}
cli() {
  systemd-run --quiet --wait --pipe --collect -p EnvironmentFile=$ENVF -p User=tradepulse \
    -p WorkingDirectory=/opt/tradepulse/app/backend /usr/bin/node dist/tradeCli.js "$@"
}
clean() { printf '%s' "$1" | tr -d '\r\n\t '; }

case "${1:-durum}" in
  kur)
    echo "OKX DENEME (Demo Trading) API anahtari girilecek."
    echo "OKX > Demo Trading > API ile olusturulan anahtari kullanin (izin: Read + Trade, Withdraw KAPALI)."
    read -r -p "API Key: " K; read -rs -p "Secret Key (yazarken gorunmez): " S; echo; read -rs -p "Passphrase (yazarken gorunmez): " P; echo
    setenv OKX_API_KEY "$(clean "$K")"
    setenv OKX_API_SECRET "$(clean "$S")"
    setenv OKX_API_PASSPHRASE "$(printf '%s' "$P" | tr -d '\r\n')"
    setenv TRADING_MODE demo
    grep -q '^RISK_PER_TRADE_PCT=' $ENVF || setenv RISK_PER_TRADE_PCT 1
    grep -q '^LEVERAGE=' $ENVF || setenv LEVERAGE 3
    grep -q '^MAX_OPEN_POSITIONS=' $ENVF || setenv MAX_OPEN_POSITIONS 3
    grep -q '^DAILY_LOSS_LIMIT_PCT=' $ENVF || setenv DAILY_LOSS_LIMIT_PCT 3
    grep -q '^TRADE_TIMEFRAMES=' $ENVF || setenv TRADE_TIMEFRAMES 1h,4h
    grep -q '^TRADE_MIN_SCORE=' $ENVF || setenv TRADE_MIN_SCORE 80
    echo "Baglanti test ediliyor..."
    if cli test; then
      setenv TRADING_ENABLED true
      echo "TAMAM: Otomatik alim satim DENEME modunda ACIK. Yeni sinyallerde islem acilacak."
    else
      setenv TRADING_ENABLED false
      echo "HATA: OKX baglantisi kurulamadi. Anahtarlari kontrol edip 'sudo tradepulse-trade kur' ile tekrar deneyin."
    fi
    ;;
  ac)    setenv TRADING_ENABLED true;  echo "Yeni islem acma: ACIK" ;;
  kapat) setenv TRADING_ENABLED false; echo "Yeni islem acma: KAPALI (acik pozisyonlar stop/TP ile yonetilmeye devam eder)" ;;
  acil)
    setenv TRADING_ENABLED false
    echo "Tum pozisyonlar piyasa fiyatindan kapatiliyor..."
    cli acil
    ;;
  risk)
    read -r -p "Islem basina risk % (orn 1): " R; setenv RISK_PER_TRADE_PCT "$(clean "$R")"
    read -r -p "Kaldirac (1-10, orn 3): " L; setenv LEVERAGE "$(clean "$L")"
    read -r -p "Ayni anda en fazla pozisyon (orn 3): " M; setenv MAX_OPEN_POSITIONS "$(clean "$M")"
    echo "Kaydedildi."; cli durum
    ;;
  gercek)
    echo "DIKKAT: GERCEK PARA ile islem acilacak. Kayiplar gercek olur."
    read -r -p "Devam etmek icin buyuk harfle EVET GERCEK yazin: " C
    [ "$C" = "EVET GERCEK" ] || { echo "Iptal edildi."; exit 1; }
    echo "GERCEK hesapta olusturulan API anahtarini girin (izin: Read + Trade, Withdraw KAPALI):"
    read -r -p "API Key: " K; read -rs -p "Secret Key (yazarken gorunmez): " S; echo; read -rs -p "Passphrase (yazarken gorunmez): " P; echo
    setenv OKX_API_KEY "$(clean "$K")"; setenv OKX_API_SECRET "$(clean "$S")"
    setenv OKX_API_PASSPHRASE "$(printf '%s' "$P" | tr -d '\r\n')"
    setenv TRADING_MODE live
    if cli test; then setenv TRADING_ENABLED true; echo "GERCEK mod ACIK."; else setenv TRADING_ENABLED false; echo "Baglanti hatasi, islem kapali."; fi
    ;;
  deneme) setenv TRADING_MODE demo; echo "DENEME moduna gecildi (deneme API anahtari gerekir: sudo tradepulse-trade kur)" ;;
  *) cli durum ;;
esac
