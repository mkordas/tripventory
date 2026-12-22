#!/usr/bin/env bash
# Offline verdict, REST scoping and snapshot-race regression tests.
set -eu
cd "$(dirname "$0")/.."
exec python3 -m unittest discover -s scripts/tests -p 'test_wait_ci*.py'
