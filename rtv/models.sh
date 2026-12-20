#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "$0")/env.sh"
exec "$PY" "$ROOT/prepare.py" "$@"
