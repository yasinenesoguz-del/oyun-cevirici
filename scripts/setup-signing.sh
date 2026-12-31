#!/usr/bin/env bash
# Run once from a trusted local machine with gh authenticated to the repository.
# Supply the original single-key PKCS12 when available. It must use one password.
set -euo pipefail
set +x
umask 077
repo=yasinenesoguz-del/oyun-cevirici
gh auth status
existing=$(gh secret list --repo "$repo" --json name --jq '.[].name')
if grep -Eq '^RGT_(KEYSTORE_B64|STORE_PASSWORD)$' <<< "$existing"; then
  echo "Mevcut imza ayarları korunuyor. Anahtar değişimi otomatik yapılmaz." >&2
  exit 1
fi
key=${1:?Güvenli bir kalıcı .p12 dosya yolu belirtin}
read -rsp 'Anahtar parolası: ' RGT_PASSWORD
echo
export RGT_PASSWORD
trap 'unset RGT_PASSWORD' EXIT
if [ ! -f "$key" ]; then
  [ "${2:-}" = --new ] || { echo "Dosya bulunamadı. Yeni imza için --new gerekir."; exit 1; }
  keytool -genkeypair -storetype PKCS12 -keystore "$key" -alias rgt -keyalg RSA -keysize 3072 -validity 12000 -storepass:env RGT_PASSWORD -dname "CN=Red Game Translate"
fi
keytool -list -keystore "$key" -storepass:env RGT_PASSWORD
base64 < "$key" | tr -d '\r\n' | gh secret set RGT_KEYSTORE_B64 --repo "$repo"
printf %s "$RGT_PASSWORD" | gh secret set RGT_STORE_PASSWORD --repo "$repo"
echo "Anahtarı ve parolayı yedekle. APK derlemesini main dalında çalıştır."
