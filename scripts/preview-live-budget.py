#!/usr/bin/env python3
"""Propose a live preview budget reservation. Never deploys, commits or accesses secrets."""
import argparse
import json
import re
import sys
import time

DAY = 24 * 3600
WINDOW = 31 * DAY
DAILY_LIMIT = 2
WINDOW_LIMIT = 50
SESSION_ALLOWANCE = 1
LIFETIME = 15 * 60
MAX_ENTRIES = 100_000
RUN = re.compile(r"[1-9][0-9]{0,19}")


class Denied(ValueError):
    """Fail closed on unavailable, malformed, duplicate or exhausted budget."""


def reserve(ledger, run_id, now):
    if not isinstance(run_id, str) or not RUN.fullmatch(run_id) or type(now) is not int or now <= 0:
        raise Denied("Invalid trusted run identity or clock.")
    if (not isinstance(ledger, dict) or set(ledger) != {"schema", "reservations"}
            or type(ledger["schema"]) is not int or ledger["schema"] != 1
            or not isinstance(ledger["reservations"], list)
            or len(ledger["reservations"]) >= MAX_ENTRIES):
        raise Denied("Missing, malformed or oversized budget ledger.")
    seen = set()
    daily = monthly = 0
    for entry in ledger["reservations"]:
        if not isinstance(entry, dict) or set(entry) != {"run_id", "reserved_at", "expires_at", "calls"}:
            raise Denied("Malformed budget reservation.")
        previous_id, when, end, calls = (entry["run_id"], entry["reserved_at"], entry["expires_at"], entry["calls"])
        if (not isinstance(previous_id, str) or not RUN.fullmatch(previous_id)
                or previous_id in seen or type(when) is not int or not 0 < when <= now
                or type(end) is not int or end != when + LIFETIME
                or type(calls) is not int or calls != SESSION_ALLOWANCE):
            raise Denied("Invalid, duplicate or future budget reservation.")
        seen.add(previous_id)
        daily += calls if now - end < DAY else 0
        monthly += calls if now - end < WINDOW else 0
    if run_id in seen:
        raise Denied("This run already holds a reservation. Retries cannot start another session.")
    if daily + SESSION_ALLOWANCE > DAILY_LIMIT or monthly + SESSION_ALLOWANCE > WINDOW_LIMIT:
        raise Denied("Live preview allowance exhausted.")
    entry = {"run_id": run_id, "reserved_at": now, "expires_at": now + LIFETIME, "calls": SESSION_ALLOWANCE}
    return {"schema": 1, "reservations": [*ledger["reservations"], entry]}


def unique_fields(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise Denied("Duplicate ledger field.")
        result[key] = value
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True, help="Trusted GitHub Actions run ID")
    args = parser.parse_args()
    try:
        # A caller must supply an existing trusted ledger; never synthesize an
        # empty one after read errors. Bytes are bounded before JSON parsing.
        raw = sys.stdin.buffer.read(12_000_001)
        if not raw or len(raw) > 12_000_000:
            raise Denied("Missing or oversized budget ledger.")
        ledger = json.loads(raw, object_pairs_hook=unique_fields)
        print(json.dumps(reserve(ledger, args.run_id, int(time.time())), separators=(",", ":"), sort_keys=True))
    except (Denied, ValueError, RecursionError, UnicodeError) as exc:
        sys.exit(str(exc) if isinstance(exc, Denied) else "Malformed budget ledger.")


if __name__ == "__main__":
    main()
