#!/bin/bash
# Run Zende under stock Xion (relay sandbox) on host port 8077.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
XION="${ROOT}/xion/bin/xion"
DAEMON_LABEL="${XION_DAEMON_LABEL:-com.zende.xion.daemon}"

if [ ! -x "$XION" ]; then
  echo "Missing $XION — build xion first: (cd xion && ./mvnw -DskipTests package)" >&2
  exit 1
fi

if docker ps --format '{{.Names}}' 2>/dev/null | grep -qx zende; then
  echo "Stopping Docker zende…"
  (cd "$ROOT" && docker compose stop zende) || true
fi

if ! "$XION" ps >/dev/null 2>&1; then
  if launchctl print "gui/$(id -u)/${DAEMON_LABEL}" >/dev/null 2>&1; then
    echo "Restarting Xion daemon (launchd)…"
    rm -f "$HOME/.xion/xion.sock"
    launchctl kickstart -k "gui/$(id -u)/${DAEMON_LABEL}"
  else
    echo "Starting Xion daemon (detached)…"
    rm -f "$HOME/.xion/xion.sock"
    # New session + double fork: the daemon is reparented to launchd, so closing the
    # terminal/agent shell that ran this script can't take Xion and Zende down with it.
    ( /usr/bin/perl -MPOSIX -e 'POSIX::setsid(); exec @ARGV' \
        "$XION" daemon start </dev/null >"$HOME/.xion/daemon.log" 2>&1 & )
  fi
  for _ in $(seq 1 30); do
    "$XION" ps >/dev/null 2>&1 && break
    sleep 1
  done
fi

"$XION" rm --force zende >/dev/null 2>&1 || true

mkdir -p "${ROOT}/logs"

# No -p: the relay profile shares the host network, so Next binds 127.0.0.1:8077 itself.
# Publishing the same port adds a dual-stack proxy on *:8077 that forwards to 127.0.0.1:8077;
# any connection arriving before Next is listening loops back into the proxy until the
# daemon runs out of threads, leaving the port wedged.
"$XION" run \
  --name zende \
  --sandbox-profile=relay \
  --memory 4g \
  --cpus 4 \
  -v "${ROOT}:${ROOT}" \
  -v "${ROOT}/data-xion:${ROOT}/data-xion" \
  -v "${ROOT}/logs:${ROOT}/logs" \
  -v /Volumes/storage/homebrew:/Volumes/storage/homebrew:ro \
  -- \
  /bin/bash "${ROOT}/scripts/zende-xion-start.sh"

echo "Zende under Xion: http://127.0.0.1:8077  (logs: $XION logs zende)"
