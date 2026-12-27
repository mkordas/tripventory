#!/usr/bin/env python3
"""Read-only Claude Code metadata reporter; never selects, claims or grants permission."""
import json
import os
from pathlib import Path
import re
import sys

GUIDE = Path(__file__).resolve().parents[1] / "docs/agent/MODEL_GUIDE.md"
EFFORTS = {"low", "medium", "high", "xhigh", "max"}


def known_models():
    return set(re.findall(r"^\| Claude [^|]+\| `(claude-[a-z0-9-]+)` \|",
                          GUIDE.read_text(encoding="utf-8"), flags=re.MULTILINE))


def session_context(payload):
    if not isinstance(payload, dict):
        return None
    event = payload.get("hook_event_name")
    if event == "SessionStart":
        model = payload.get("model")
    elif event == "PostModelSwitch":
        model = payload.get("to_model")
    else:
        return None
    if isinstance(model, str):
        model = model.removesuffix("[1m]")
    # The guide lists Sonnet once, without a version, so any release reports that Claim ID.
    if isinstance(model, str) and re.fullmatch(r"claude-sonnet([.-][0-9]{1,8}){1,3}", model):
        model = "claude-sonnet"
    # Don't echo arbitrary input, provider session IDs, transcript paths or prompts.
    if not isinstance(model, str) or model not in known_models():
        model = "unknown"
    return (f"Tripventory: Claude Code reports configured model {model}. "
            "For /next, confirm this is still the actual executing model; "
            "use the current Bash CLAUDE_EFFORT, not a recommendation. "
            "If either is unknown, stop automatic selection. "
            "This is metadata only, not a capability or permission grant.")


def main():
    if sys.argv[1:] == ["--effort"]:
        effort = os.environ.get("CLAUDE_EFFORT")
        print(effort if effort in EFFORTS else "unknown")
        return 0
    if sys.argv[1:]:
        return 2
    try:
        payload = json.load(sys.stdin)
        context = session_context(payload)
    except (ValueError, OSError):
        context = ("Tripventory: Claude Code runtime metadata unavailable; "
                   "do not infer the executing model or effort.")
    if context:
        print(context)
    return 0


if __name__ == "__main__":
    sys.exit(main())
