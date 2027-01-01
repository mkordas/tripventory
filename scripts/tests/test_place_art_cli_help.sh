#!/usr/bin/env bash
# Help never launches Gradle or requires a JVM, including after ordinary options.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
export TRIPVENTORY_VERIFY_MODE=ci-only

usage() {
  local output
  output="$(bash "$root/scripts/place-art.sh" "$@")"
  [[ "$output" == "Usage: scripts/place-art.sh"* ]]
}

usage
usage --help
usage pack --help
usage validate --shard golden -h
usage validate --featured -h
usage sheet --shard golden --out /tmp/ignored.svg --help
usage recognize prepare --shard golden --help
usage recognize record --key answer.json -h
usage pack --out --src -h

# A flag looking like help can be an actual path/argument value. It is not help.
for command_case in pack sheet record; do
  case "$command_case" in
    pack) arguments=(pack --out --help) ;;
    sheet) arguments=(sheet --shard golden --out -h) ;;
    record) arguments=(recognize record --key --help) ;;
  esac
  output=""
  if output="$(bash "$root/scripts/place-art.sh" "${arguments[@]}" 2>&1)"; then
    echo "option value was incorrectly interpreted as help: $command_case" >&2
    exit 1
  fi
  [[ "$output" == "Place art rendering/validation runs in CI or on a cloud runner (CI-only mode)." ]]
done

# Invalid subcommands must not be hidden, and real jobs still respect ci-only.
if bash "$root/scripts/place-art.sh" recognize typo --help >/dev/null 2>&1; then
  echo "unexpected success for invalid recognition command" >&2
  exit 1
fi
if bash "$root/scripts/place-art.sh" validate --shard golden >/dev/null 2>&1; then
  echo "unexpected success for real validation in ci-only mode" >&2
  exit 1
fi

printf '%s\n' "Place art CLI help fixtures passed."
