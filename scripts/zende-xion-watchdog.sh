#!/bin/bash
# Run by launchd (com.zende.watchdog) every minute: relaunch Zende under Xion
# when /api/health has failed twice in a row. Two strikes avoid restarting during a slow boot.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
STATE="$HOME/.xion/zende-watchdog.failures"
export PATH="/Volumes/storage/homebrew/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"

mkdir -p "$HOME/.xion"

stamp() { date '+%Y-%m-%dT%H:%M:%S%z'; }

code=$(curl -s -o /dev/null -w '%{http_code}' -m 8 http://127.0.0.1:8077/api/health || echo 000)
if [ "$code" = "200" ]; then
  rm -f "$STATE"
  exit 0
fi

failures=$(( $(cat "$STATE" 2>/dev/null || echo 0) + 1 ))
echo "$failures" > "$STATE"
echo "$(stamp) health=$code failures=$failures"
[ "$failures" -lt 2 ] && exit 0

echo "$(stamp) relaunching zende under xion"
rm -f "$STATE"
"$ROOT/scripts/run-zende-xion.sh" 2>&1 | grep -v ' INFO ' | tail -20
