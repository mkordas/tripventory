#!/usr/bin/env python3
"""Read paginated GitHub Actions jobs JSON; separate queue and execution latency.

Usage: gh api --paginate --slurp repos/OWNER/REPO/actions/runs/RUN/jobs | python3 scripts/ci-queue-report.py
No new runner, API polling, or repository mutation.
"""
import datetime as dt
import json
import sys


def timestamp(value):
    if not value:
        return None
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00"))


def duration(start, end):
    if start is None or end is None or end < start:
        return None
    return (end - start).total_seconds()


def rows(payload, now):
    pages = payload if isinstance(payload, list) else [payload]
    seen = set()
    for page in pages:
        for job in page["jobs"]:
            if job["id"] in seen or job.get("conclusion") == "skipped":
                continue
            seen.add(job["id"])
            status = job["status"]
            created = timestamp(job.get("created_at"))
            # API can populate started_at for a queued job with no runner. It is
            # not a real runner allocation; never report that as a zero wait.
            started = timestamp(job.get("started_at")) if job.get("runner_name") else None
            ended = timestamp(job.get("completed_at"))
            queue = duration(created, started if started else (now if status in {"queued", "waiting", "pending", "requested"} else None))
            execution = duration(started, ended or (now if status == "in_progress" else None))
            yield job["name"], status, queue, execution


def main():
    print("job\tstatus\tqueue_seconds\texecution_seconds")
    for name, status, queue, execution in rows(json.load(sys.stdin), dt.datetime.now(dt.timezone.utc)):
        values = [name.replace("\t", " ").replace("\n", " "), status,
                  "unknown" if queue is None else str(round(queue)),
                  "unknown" if execution is None else str(round(execution))]
        print("\t".join(values))


if __name__ == "__main__":
    main()
