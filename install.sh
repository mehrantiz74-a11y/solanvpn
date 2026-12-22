#!/usr/bin/env bash
# SolanVPN one-command installer for Ubuntu 22.04 / 24.04 / 26.04.
# This file contains no passwords, tokens, or signing secrets.
set -euo pipefail

DEFAULT_DIR="/opt/solanvpn"
DEFAULT_PORT="80"
DEFAULT_ADMIN_USER="Mehran"
APP_PORT="8000"
SERVICE_NAME="solanvpn"
DOWNLOAD_DIR="/var/www/solanvpn-dl"
SOLAN_REPO_URL="${SOLAN_REPO_URL:-https://github.com/mehrantiz74-a11y/solanvpn.git}"

SOURCE_ROOT=""
CLONE_DIR=""
PYTHON_BIN=""
GENERATED_PASSWORD=""
PASSWORD_WAS_GENERATED=0
ENV_CREATED=0
PUBLIC_HOST=""

log() { printf '%s\n' "$*"; }
die() { printf 'خطا: %s\n' "$*" >&2; exit 1; }

cleanup() {
  if [[ -n "${CLONE_DIR}" && -d "${CLONE_DIR}" ]]; then
    rm -rf "${CLONE_DIR}"
  fi
}
trap cleanup EXIT

need_root() {
  if [[ "$(id -u)" -eq 0 ]]; then
    return
  fi
  local self="${BASH_SOURCE[0]:-}"
  if [[ -n "${self}" && -f "${self}" ]] && command -v sudo >/dev/null 2>&1; then
    exec sudo -E bash "${self}" "$@"
  fi
  die "این نصب‌کننده را با root یا sudo اجرا کنید."
}

check_ubuntu() {
  [[ -r /etc/os-release ]] || die "فقط روی اوبونتو اجرا می‌شود."
  # shellcheck disable=SC1091
  . /etc/os-release
  [[ "${ID:-}" == "ubuntu" ]] || die "فقط اوبونتو پشتیبانی می‌شود."
  case "${VERSION_ID:-}" in
    22.04|24.04|26.04) ;;
    *) log "هشدار: این نسخه اوبونتو در فهرست اصلی نیست (${VERSION_ID:-unknown}). نصب ادامه پیدا می‌کند." ;;
  esac
}

python_supported() {
  local bin="$1"
  command -v "${bin}" >/dev/null 2>&1 || return 1
  "${bin}" -c 'import sys; raise SystemExit(0 if (3, 11) <= sys.version_info[:2] <= (3, 14) else 1)'
}

select_python() {
  local candidate
  for candidate in python3.14 python3.13 python3.12 python3.11 python3; do
    if python_supported "${candidate}"; then
      PYTHON_BIN="$(command -v "${candidate}")"
      return
    fi
  done
  return 1
}

install_supported_python() {
  local version
  for version in 3.12 3.13 3.11 3.14; do
    if apt-get install -y "python${version}" "python${version}-venv" "python${version}-dev"; then
      if python_supported "python${version}"; then
        PYTHON_BIN="$(command -v "python${version}")"
        return
      fi
    fi
  done
  apt-get install -y software-properties-common
  add-apt-repository -y ppa:deadsnakes/ppa
  apt-get update
  for version in 3.12 3.11 3.13; do
    apt-get install -y "python${version}" "python${version}-venv" "python${version}-dev" || true
    if python_supported "python${version}"; then
      PYTHON_BIN="$(command -v "python${version}")"
      return
    fi
  done
  die "پایتون ۳.۱۱ تا ۳.۱۴ پیدا نشد."
}

install_packages() {
  export DEBIAN_FRONTEND=noninteractive
  apt-get update
  apt-get install -y python3 python3-venv python3-pip nginx git curl ca-certificates rsync
  if ! select_python; then
    install_supported_python
  fi
  local py_ver
  py_ver="$("${PYTHON_BIN}" -c 'import sys; print(f"{sys.version_info.major}.{sys.version_info.minor}")')"
  apt-get install -y "python${py_ver}-venv" "python${py_ver}-dev" || apt-get install -y python3-venv python3-dev
  "${PYTHON_BIN}" -m venv --help >/dev/null
  log "پایتون انتخاب‌شده: ${PYTHON_BIN} (${py_ver})"
}

valid_username() {
  [[ "$1" =~ ^[A-Za-z0-9._-]{1,64}$ ]]
}

valid_port() {
  [[ "$1" =~ ^[0-9]+$ ]] && (( "$1" >= 1 && "$1" <= 65535 ))
}

prompt_settings() {
  SOLAN_DIR="${SOLAN_DIR:-$DEFAULT_DIR}"
  SOLAN_PORT="${SOLAN_PORT:-$DEFAULT_PORT}"
  [[ "${SOLAN_DIR}" == /* ]] || die "SOLAN_DIR باید مسیر مطلق باشد."
  valid_port "${SOLAN_PORT}" || die "SOLAN_PORT نامعتبر است."

  local interactive=0
  if [[ -t 0 && -z "${SOLAN_NONINTERACTIVE:-}" && ! -f "${SOLAN_DIR}/backend/.env" ]]; then
    interactive=1
  fi

  if [[ -z "${SOLAN_ADMIN_USER:-}" ]]; then
    if [[ "${interactive}" -eq 1 ]]; then
      local typed=""
      read -r -p "نام کاربری مدیر [${DEFAULT_ADMIN_USER}]: " typed || true
      SOLAN_ADMIN_USER="${typed:-$DEFAULT_ADMIN_USER}"
    else
      SOLAN_ADMIN_USER="${DEFAULT_ADMIN_USER}"
    fi
  fi
  valid_username "${SOLAN_ADMIN_USER}" || die "نام کاربری فقط می‌تواند حرف، عدد، نقطه، خط تیره یا زیرخط باشد."

  if [[ -z "${SOLAN_ADMIN_PASS:-}" ]]; then
    if [[ "${interactive}" -eq 1 ]]; then
      local typed_pass=""
      read -r -s -p "رمز مدیر (خالی بگذارید تا رمز قوی ساخته شود): " typed_pass || true
      printf '\n'
      SOLAN_ADMIN_PASS="${typed_pass}"
    fi
  fi
  if [[ -z "${SOLAN_ADMIN_PASS:-}" ]]; then
    SOLAN_ADMIN_PASS="$("${PYTHON_BIN}" -c 'import secrets; print(secrets.token_urlsafe(18))')"
    GENERATED_PASSWORD="${SOLAN_ADMIN_PASS}"
    PASSWORD_WAS_GENERATED=1
  fi
  [[ "${#SOLAN_ADMIN_PASS}" -ge 8 ]] || die "رمز مدیر باید حداقل ۸ نویسه باشد."
  [[ "${SOLAN_ADMIN_PASS}" != *$'\n'* ]] || die "رمز مدیر نباید خط جدید داشته باشد."
}

resolve_source() {
  local self="${BASH_SOURCE[0]:-}"
  local candidate=""
  if [[ -n "${self}" && -f "${self}" ]]; then
    candidate="$(cd "$(dirname "${self}")" && pwd)"
    if [[ -f "${candidate}/backend/requirements.txt" && -f "${candidate}/backend/app/main.py" ]]; then
      SOURCE_ROOT="${candidate}"
      return
    fi
  fi
  if [[ -f "${PWD}/backend/requirements.txt" && -f "${PWD}/backend/app/main.py" ]]; then
    SOURCE_ROOT="${PWD}"
    return
  fi
  if [[ -n "${SOLAN_REPO_URL:-}" ]]; then
    CLONE_DIR="$(mktemp -d /tmp/solanvpn-src.XXXXXX)"
    git clone --depth 1 "${SOLAN_REPO_URL}" "${CLONE_DIR}/repo"
    [[ -f "${CLONE_DIR}/repo/backend/requirements.txt" ]] || die "در مخزن کلون‌شده پوشه backend پیدا نشد."
    SOURCE_ROOT="${CLONE_DIR}/repo"
    return
  fi
  die "منبع backend پیدا نشد. اسکریپت را از داخل مخزن اجرا کنید یا SOLAN_REPO_URL را بگذارید."
}

ensure_user() {
  if ! id -u solanvpn >/dev/null 2>&1; then
    useradd --system --home "${SOLAN_DIR}" --shell /usr/sbin/nologin solanvpn
  fi
}

sync_backend() {
  local backend="${SOLAN_DIR}/backend"
  mkdir -p "${backend}" "${backend}/data" "${DOWNLOAD_DIR}"
  rsync -a --delete \
    --exclude '.venv/' \
    --exclude 'data/' \
    --exclude '.env' \
    --exclude '__pycache__/' \
    --exclude '.pytest_cache/' \
    --exclude '*.db' \
    --exclude '*.db-journal' \
    "${SOURCE_ROOT}/backend/" "${backend}/"
  mkdir -p "${backend}/data"
}

env_get() {
  local file="$1" key="$2"
  "${PYTHON_BIN}" - "$file" "$key" <<'PY'
import sys
from pathlib import Path
path = Path(sys.argv[1])
key = sys.argv[2]
if not path.exists():
    raise SystemExit(0)
for raw in path.read_text(encoding="utf-8").splitlines():
    line = raw.strip()
    if not line or line.startswith("#") or "=" not in line:
        continue
    name, value = line.split("=", 1)
    if name.strip() != key:
        continue
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in {'"', "'"}:
        value = value[1:-1]
    print(value)
    break
PY
}

write_fresh_env() {
  local env_file="$1"
  local secret
  secret="$("${PYTHON_BIN}" -c 'import secrets; print(secrets.token_hex(32))')"
  ENV_FILE="${env_file}" \
  SOLAN_DIR="${SOLAN_DIR}" \
  JWT_SECRET="${secret}" \
  SOLAN_ADMIN_USER="${SOLAN_ADMIN_USER}" \
  SOLAN_ADMIN_PASS="${SOLAN_ADMIN_PASS}" \
  "${PYTHON_BIN}" - <<'PY'
import os
from pathlib import Path

def quote(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'

path = Path(os.environ["ENV_FILE"])
backend = Path(os.environ["SOLAN_DIR"]) / "backend"
secret = os.environ["JWT_SECRET"]
lines = [
    f"SOLAN_DB_PATH={backend / 'data' / 'solanvpn.db'}",
    f"JWT_SECRET={secret}",
    f"SOLAN_SECRET_KEY={secret}",
    f"SOLAN_ADMIN_USERNAME={quote(os.environ['SOLAN_ADMIN_USER'])}",
    f"SOLAN_ADMIN_PASSWORD={quote(os.environ['SOLAN_ADMIN_PASS'])}",
    "SOLAN_SEED_DEMO=0",
    "SOLAN_BCRYPT_ROUNDS=12",
    "SOLAN_HOST=127.0.0.1",
    "SOLAN_PORT=8000",
]
path.write_text("\n".join(lines) + "\n", encoding="utf-8")
PY
  ENV_CREATED=1
}

preserve_or_create_env() {
  local env_file="${SOLAN_DIR}/backend/.env"
  if [[ -f "${env_file}" ]]; then
    log "فایل .env قبلی حفظ شد."
    local jwt secret
    jwt="$(env_get "${env_file}" JWT_SECRET)"
    secret="$(env_get "${env_file}" SOLAN_SECRET_KEY)"
    if [[ -z "${jwt}" && -z "${secret}" ]]; then
      local generated
      generated="$("${PYTHON_BIN}" -c 'import secrets; print(secrets.token_hex(32))')"
      printf '\nJWT_SECRET=%s\nSOLAN_SECRET_KEY=%s\n' "${generated}" "${generated}" >> "${env_file}"
    elif [[ -z "${jwt}" ]]; then
      printf '\nJWT_SECRET=%s\n' "${secret}" >> "${env_file}"
    elif [[ -z "${secret}" ]]; then
      printf '\nSOLAN_SECRET_KEY=%s\n' "${jwt}" >> "${env_file}"
    fi
    local existing_user
    existing_user="$(env_get "${env_file}" SOLAN_ADMIN_USERNAME)"
    if [[ -n "${existing_user}" ]]; then
      SOLAN_ADMIN_USER="${existing_user}"
    fi
    PASSWORD_WAS_GENERATED=0
    GENERATED_PASSWORD=""
    return
  fi
  write_fresh_env "${env_file}"
}

install_python_deps() {
  local backend="${SOLAN_DIR}/backend"
  local venv="${backend}/.venv"
  local current=""
  if [[ -x "${venv}/bin/python" ]]; then
    current="$("${venv}/bin/python" -c 'import sys; print(f"{sys.version_info.major}.{sys.version_info.minor}")')"
  fi
  local wanted
  wanted="$("${PYTHON_BIN}" -c 'import sys; print(f"{sys.version_info.major}.{sys.version_info.minor}")')"
  if [[ ! -x "${venv}/bin/python" || "${current}" != "${wanted}" ]]; then
    rm -rf "${venv}"
    "${PYTHON_BIN}" -m venv "${venv}"
  fi
  "${venv}/bin/pip" install --upgrade pip setuptools wheel
  if ! "${venv}/bin/pip" install --prefer-binary -r "${backend}/requirements.txt"; then
    log "نصب چرخ‌های آماده کامل نشد. ابزار ساخت نصب می‌شود و دوباره تلاش می‌کنیم."
    apt-get install -y build-essential libffi-dev libssl-dev pkg-config rustc cargo
    local py_ver
    py_ver="$("${PYTHON_BIN}" -c 'import sys; print(f"{sys.version_info.major}.{sys.version_info.minor}")')"
    apt-get install -y "python${py_ver}-dev" || apt-get install -y python3-dev
    "${venv}/bin/pip" install --prefer-binary -r "${backend}/requirements.txt"
  fi
}

write_service() {
  local backend="${SOLAN_DIR}/backend"
  cat > "/etc/systemd/system/${SERVICE_NAME}.service" <<EOF
[Unit]
Description=SolanVPN API and admin panel
After=network.target

[Service]
Type=simple
User=solanvpn
Group=solanvpn
WorkingDirectory=${backend}
EnvironmentFile=${backend}/.env
ExecStart=${backend}/.venv/bin/uvicorn app.main:app --host 127.0.0.1 --port ${APP_PORT}
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF
}

write_nginx() {
  local listen_line="listen ${SOLAN_PORT};"
  if [[ "${SOLAN_PORT}" == "80" ]]; then
    listen_line="listen 80 default_server;"
  fi
  cat > /etc/nginx/sites-available/solanvpn <<EOF
map \$http_upgrade \$solan_connection_upgrade {
    default upgrade;
    ''      '';
}

server {
    ${listen_line}
    server_name _;

    client_max_body_size 8m;

    location = /api/v1/notifications/stream {
        proxy_pass http://127.0.0.1:${APP_PORT};
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection \$solan_connection_upgrade;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 3600s;
        proxy_send_timeout 3600s;
    }

    location = /api/v1/announcements/stream {
        proxy_pass http://127.0.0.1:${APP_PORT};
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection \$solan_connection_upgrade;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 3600s;
        proxy_send_timeout 3600s;
    }

    location /download/ {
        alias ${DOWNLOAD_DIR}/;
        autoindex off;
        default_type application/vnd.android.package-archive;
    }

    location / {
        proxy_pass http://127.0.0.1:${APP_PORT};
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Upgrade \$http_upgrade;
        proxy_set_header Connection \$solan_connection_upgrade;
        proxy_read_timeout 60s;
    }
}
EOF
  ln -sfn /etc/nginx/sites-available/solanvpn /etc/nginx/sites-enabled/solanvpn
  rm -f /etc/nginx/sites-enabled/default
  nginx -t
}

fix_permissions() {
  local backend="${SOLAN_DIR}/backend"
  chown -R solanvpn:solanvpn "${SOLAN_DIR}"
  chown root:root "${backend}/.env"
  chmod 600 "${backend}/.env"
  chown -R www-data:www-data "${DOWNLOAD_DIR}"
  chmod 755 "${DOWNLOAD_DIR}"
}

public_base() {
  PUBLIC_HOST="$(hostname -I 2>/dev/null | awk '{print $1}')"
  if [[ -z "${PUBLIC_HOST}" ]]; then
    PUBLIC_HOST="127.0.0.1"
  fi
  if [[ "${SOLAN_PORT}" == "80" ]]; then
    printf 'http://%s' "${PUBLIC_HOST}"
  else
    printf 'http://%s:%s' "${PUBLIC_HOST}" "${SOLAN_PORT}"
  fi
}

health_url() {
  if [[ "${SOLAN_PORT}" == "80" ]]; then
    printf 'http://127.0.0.1/api/v1/health'
  else
    printf 'http://127.0.0.1:%s/api/v1/health' "${SOLAN_PORT}"
  fi
}

verify_health() {
  local url code=""
  url="$(health_url)"
  local attempt
  for attempt in $(seq 1 30); do
    code="$(curl -s -o /dev/null -w '%{http_code}' "${url}" || true)"
    if [[ "${code}" == "200" ]]; then
      log "بررسی سلامت موفق بود: ${url}"
      return
    fi
    sleep 1
  done
  journalctl -u "${SERVICE_NAME}" -n 40 --no-pager || true
  die "بررسی سلامت ناموفق بود (${url} کد ${code:-none})."
}

print_summary() {
  local base
  base="$(public_base)"
  printf '\n'
  printf '========================================\n'
  printf 'نصب صولان وی‌پی‌ان انجام شد.\n'
  printf 'پنل مدیریت: %s/admin\n' "${base}"
  printf 'نام کاربری مدیر: %s\n' "${SOLAN_ADMIN_USER}"
  if [[ "${PASSWORD_WAS_GENERATED}" -eq 1 && -n "${GENERATED_PASSWORD}" ]]; then
    printf 'رمز مدیر (فقط همین یک بار نمایش داده می‌شود): %s\n' "${GENERATED_PASSWORD}"
  elif [[ "${ENV_CREATED}" -eq 1 ]]; then
    printf 'رمز مدیر همان رمزی است که هنگام نصب وارد کردید.\n'
  else
    printf 'رمز مدیر و پایگاه داده قبلی حفظ شد. رمز در این پیام تکرار نمی‌شود.\n'
  fi
  printf 'دانلود برنامه: %s/download/SolanVPN-arm64.apk\n' "${base}"
  printf 'اگر فایل APK هنوز آنجا نیست، آن را در %s/SolanVPN-arm64.apk بگذارید.\n' "${DOWNLOAD_DIR}"
  printf 'وضعیت سرویس: systemctl status solanvpn\n'
  printf 'راه‌اندازی دوباره: systemctl restart solanvpn\n'
  printf 'گزارش سرویس: journalctl -u solanvpn -e\n'
  printf '========================================\n'
}

main() {
  need_root "$@"
  check_ubuntu
  install_packages
  prompt_settings
  resolve_source
  ensure_user
  sync_backend
  preserve_or_create_env
  install_python_deps
  fix_permissions
  write_service
  write_nginx
  systemctl daemon-reload
  systemctl enable "${SERVICE_NAME}"
  systemctl restart "${SERVICE_NAME}"
  systemctl reload nginx || systemctl restart nginx
  verify_health
  print_summary
}

main "$@"
