"""Read Codex usage without starting a turn or consuming reset credits."""
import json
import subprocess
import sys
import time
from threading import Timer


def request_limits():
    # Keep the application server private to this process. No raw RPC output,
    # account identifiers, auth errors or credit details go into the packet.
    with subprocess.Popen(["codex", "app-server", "--listen", "stdio://"],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, text=True) as server:
        def send(**message):
            server.stdin.write(json.dumps(message) + "\n")
            server.stdin.flush()

        timer = Timer(8, server.kill)
        timer.start()
        try:
            send(id=1, method="initialize", params={"clientInfo": {"name": "tripventory", "version": "1"}})
            for raw in server.stdout:
                msg = json.loads(raw)
                if "error" in msg:
                    break
                if msg.get("id") == 1 and "result" in msg:
                    send(method="initialized", params={})
                    send(id=2, method="account/rateLimits/read")
                elif msg.get("id") == 2:
                    return msg["result"]
        finally:
            timer.cancel()
            server.kill()
    return {}


def status(result, now):
    # Only use the native Codex bucket. Other metered pools can have
    # completely different windows, even for the same subscription.
    buckets = result.get("rateLimitsByLimitId") or {}
    bucket = buckets.get("codex") if buckets else result.get("rateLimits")
    if not bucket or bucket.get("limitId") != "codex":
        return "unknown"
    if bucket.get("rateLimitReachedType"):
        return "exhausted"
    known = False
    for key in ("primary", "secondary"):
        window = bucket.get(key)
        if not window or window.get("resetsAt", 0) <= now:
            continue
        used = window.get("usedPercent")
        if type(used) not in (int, float) or not 0 <= used <= 100:
            return "unknown"
        if used == 100:
            return "exhausted"
        known = True
    return "remaining" if known else "unknown"


if __name__ == "__main__":
    try:
        print(status(request_limits(), time.time()))
    except (OSError, KeyError, TypeError, ValueError, AttributeError, subprocess.SubprocessError):
        print("unknown")
