#!/bin/sh
# Fork addition: start script of the Home Assistant add-on.
# Data lives in the add-on's own config folder (/config), which Home Assistant's
# backups include. On the first start it copies the old add-on's database and
# certificate from /share/easa_web_logbook (read-only) so nothing is retyped.
set -e

DATA=/config
OLD=/share/easa_web_logbook
DB="$DATA/web-logbook.sql"
CERT="$DATA/server_v2.crt"
KEY="$DATA/server_v2.key"
OPTIONS=/data/options.json

mkdir -p "$DATA"

if [ ! -f "$DB" ] && [ -f "$OLD/web-logbook.sql" ]; then
    echo "[INFO] First start: copying the logbook from $OLD (the old copy is left as it is)"
    cp "$OLD/web-logbook.sql" "$DB"
    for f in server_v2.crt server_v2.key; do
        [ -f "$OLD/$f" ] && cp "$OLD/$f" "$DATA/$f"
    done
fi

if [ ! -f "$CERT" ]; then
    echo "[INFO] Creating a self-signed certificate that Android accepts as a user CA"
    SAN="DNS:homeassistant, DNS:homeassistant.local"
    if [ -f "$OPTIONS" ]; then
        for h in $(jq -r '.cert_hosts // ""' "$OPTIONS" | tr ',' ' '); do
            if echo "$h" | grep -Eq '^[0-9.]+$|:'; then SAN="$SAN, IP:$h"; else SAN="$SAN, DNS:$h"; fi
        done
    fi
    cat > /tmp/openssl.cnf <<EOF
[req]
distinguished_name = dn
x509_extensions = v3
prompt = no
[dn]
CN = homeassistant.local
[v3]
basicConstraints = critical, CA:TRUE
keyUsage = critical, digitalSignature, keyEncipherment, keyCertSign
extendedKeyUsage = serverAuth
subjectAltName = $SAN
EOF
    openssl req -x509 -nodes -days 3650 -newkey rsa:2048 -keyout "$KEY" -out "$CERT" -config /tmp/openssl.cnf
fi

# Cloud sync is on when the Firebase options are filled in.
SYNC=""
if [ -f "$OPTIONS" ] && [ -n "$(jq -r '.firebase_api_key // empty' "$OPTIONS")" ]; then
    jq '{api_key: .firebase_api_key, project_id: .firebase_project_id,
         google_client_id: (.google_client_id // ""), google_client_secret: (.google_client_secret // ""),
         device_name: (.device_name // "Home Assistant")}' "$OPTIONS" > /tmp/sync.json
    SYNC="-sync-config /tmp/sync.json"
    echo "[INFO] Cloud sync settings found"
else
    echo "[INFO] Cloud sync is off (no Firebase settings in the add-on options)"
fi

echo "[INFO] Database: $DB"
# shellcheck disable=SC2086
exec /web-logbook/web-logbook -dsn "$DB" -url 0.0.0.0 -port 4000 \
    -cert "$CERT" -key "$KEY" -enable-https $SYNC
