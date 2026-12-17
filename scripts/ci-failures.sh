#!/usr/bin/env bash
# Compact CI diagnosis, without model calls or raw logs. See --help.
set -eu
exec python3 -I "$(dirname "$0")/ci-failures.py" "$@"
