#!/bin/bash
# Thin launcher for Zende under updated Xion (relay profile + TMPDIR remap).
# App code stays stock — no Seatbelt-specific forks required.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

export NODE_ENV=production
export NEXT_TELEMETRY_DISABLED=1
export PORT="${PORT:-8077}"
export HOSTNAME="${XION_IP:-127.0.0.1}"

export DATABASE_URL="${DATABASE_URL:-file:${ROOT}/data-xion/zende.db}"
export ZENDE_RECORDINGS_DIR="${ZENDE_RECORDINGS_DIR:-${ROOT}/data-xion/recordings}"
export ZENDE_SUBTITLES_DIR="${ZENDE_SUBTITLES_DIR:-${ROOT}/data-xion/subtitles}"
export ZENDE_SERIES_CACHE_DIR="${ZENDE_SERIES_CACHE_DIR:-${ROOT}/data-xion/series-info-cache}"
export ZENDE_INTERNAL_DOWNLOAD_ROOTS="${ZENDE_INTERNAL_DOWNLOAD_ROOTS:-${ROOT}/data-xion}"
export LOG_ERROR_FILE="${LOG_ERROR_FILE:-${ROOT}/logs/errors.ndjson}"
export AUTH_JWT_SECRET="${AUTH_JWT_SECRET:-zende-local-dev-jwt-secret-change-in-prod}"

# Prefer host Homebrew ffmpeg on PATH (VideoToolbox).
export PATH="/Volumes/storage/homebrew/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

if [ -z "${CRON_SECRET:-}" ] && [ -s "${ROOT}/data-xion/internal-cron-secret" ]; then
  CRON_SECRET="$(tr -d '\r\n' < "${ROOT}/data-xion/internal-cron-secret")"
  export CRON_SECRET
fi

if [ -f "${ROOT}/.env" ]; then
  set -a
  # shellcheck disable=SC1091
  . "${ROOT}/.env"
  set +a
  export PORT="${PORT:-8077}"
  export HOSTNAME="${XION_IP:-${HOSTNAME:-127.0.0.1}}"
fi

mkdir -p \
  "${ROOT}/data-xion/recordings" \
  "${ROOT}/data-xion/subtitles" \
  "${ROOT}/data-xion/series-info-cache" \
  "${ROOT}/logs"

echo "zende-xion: HOSTNAME=${HOSTNAME} PORT=${PORT} TMPDIR=${TMPDIR:-} ffmpeg=$(command -v ffmpeg || echo missing)"
exec npx next start -H "$HOSTNAME" -p "$PORT"
