#!/usr/bin/env python3
"""Read-only Codex metadata reporter; never selects, claims or grants permission.

Reads one hook payload on stdin. The model is reported only when it is a Claim ID from the
models table in docs/agent/MODEL_GUIDE.md, and the effort only when it is a known effort label.
Anything else is reported as unknown, so /next stops before claim.
"""
import json
from pathlib import Path
import re
import sys

GUIDE = Path(__file__).resolve().parents[1] / "docs/agent/MODEL_GUIDE.md"
EFFORTS = {"low", "medium", "high", "xhigh", "max"}


def known_models():
    text = GUIDE.read_text(encoding="utf-8")
    block = re.search(r"<!-- models:start -->\n(.*?)<!-- models:end -->", text, flags=re.S)
    if not block:
        return set()
    return set(re.findall(r"^\| [^|]+ \| `([a-z0-9.-]+)` \|", block.group(1), flags=re.M))


def session_context(payload):
    if not isinstance(payload, dict):
        return None
    if payload.get("hook_event_name") not in (None, "SessionStart"):
        return None
    model = payload.get("model")
    effort = payload.get("reasoning_effort")
    # Don't echo arbitrary input, provider session IDs, transcript paths or prompts.
    if not isinstance(model, str) or model not in known_models():
        model = "unknown"
    if not isinstance(effort, str) or effort not in EFFORTS:
        effort = "unknown"
    return (f"Tripventory: Codex reports configured model {model}, effort {effort}. "
            "For /next, confirm this is still the actual executing model and effort "
            "in the native UI before claim. If either is unknown, stop automatic selection. "
            "This is metadata only, not a capability or permission grant.")


def main():
    if sys.argv[1:]:
        return 2
    try:
        payload = json.load(sys.stdin)
        context = session_context(payload)
    except (ValueError, OSError):
        context = ("Tripventory: Codex runtime metadata unavailable; "
                   "do not infer the executing model or effort.")
    if context:
        print(context)
    return 0


if __name__ == "__main__":
    sys.exit(main())
