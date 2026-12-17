#!/usr/bin/env bash
# Read already published screenshots; never build, poll or write to GitHub.
set -euo pipefail
exec python3 "$(dirname "$0")/screenshot-access.py" "$@"
