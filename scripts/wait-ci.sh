#!/usr/bin/env bash
# See wait-ci.py --help for the PR waiter and the offline evaluator.
set -eu
exec python3 -I "$(dirname "$0")/wait-ci.py" "$@"
