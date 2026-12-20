#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "$0")/env.sh"
if [[ ! -x "$PY" ]]; then
  echo '请先在 Ubuntu / WSL2 中运行 bash setup.sh。' >&2
  exit 1
fi
exec "$PY" -u "$ROOT/server.py"
