#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP=/opt/solanvpn

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Run as root: sudo bash deploy/install.sh"
  exit 1
fi

apt-get update
apt-get install -y python3 python3-venv python3-pip nginx

id -u solanvpn >/dev/null 2>&1 || useradd --system --home "$APP" --shell /usr/sbin/nologin solanvpn
mkdir -p "$APP/backend" "$APP/backend/data"
rsync -a --delete --exclude .venv --exclude data --exclude __pycache__ "$ROOT/" "$APP/backend/"

python3 -m venv "$APP/backend/.venv"
"$APP/backend/.venv/bin/pip" install --upgrade pip
"$APP/backend/.venv/bin/pip" install -r "$APP/backend/requirements.txt"

if [[ ! -f "$APP/backend/.env" ]]; then
  SECRET="$(python3 -c 'import secrets; print(secrets.token_urlsafe(48))')"
  cat > "$APP/backend/.env" <<EOF
SOLAN_DB_PATH=$APP/backend/data/solanvpn.db
SOLAN_SECRET_KEY=$SECRET
SOLAN_ADMIN_USERNAME=admin
SOLAN_ADMIN_PASSWORD=[redacted]
SOLAN_SEED_DEMO=1
SOLAN_BCRYPT_ROUNDS=12
EOF
  chmod 600 "$APP/backend/.env"
fi

chown -R solanvpn:solanvpn "$APP"
cp "$ROOT/deploy/solanvpn.service" /etc/systemd/system/solanvpn.service
cp "$ROOT/deploy/nginx.conf" /etc/nginx/sites-available/solanvpn
ln -sfn /etc/nginx/sites-available/solanvpn /etc/nginx/sites-enabled/solanvpn
rm -f /etc/nginx/sites-enabled/default
nginx -t
systemctl daemon-reload
systemctl enable --now solanvpn
systemctl reload nginx

echo "Admin: http://SERVER/admin"
echo "Change SOLAN_ADMIN_PASSWORD and SOLAN_SECRET_KEY in $APP/backend/.env, then: systemctl restart solanvpn"
