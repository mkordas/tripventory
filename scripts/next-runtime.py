#!/usr/bin/env python3
"""Read-only native hook context for /next. Never stores payloads or grants permissions."""
import json
from pathlib import Path
import re
import sys

GUIDE = Path(__file__).resolve().parents[1] / "docs/agent/MODEL_GUIDE.md"
PROBE = "python3 -I scripts/next-runtime.py --probe"


def known_models():
    text = GUIDE.read_text(encoding="utf-8")
    block = re.search(r"<!-- models:start -->\n(.*?)<!-- models:end -->", text, flags=re.S)
    if not block:
        return {}
    rows = re.findall(r"^\| [^|]+ \| `([a-z0-9.-]+)` \| [^|]+ \| ([a-z, ]+) \|", block[1], re.M)
    return {model: set(efforts.split(", ")) for model, efforts in rows}


def cursor_fields(payload):
    # Grok Build Agents Window and Cursor share this protocol. Prefer the
    # structured ID over the legacy slug, which may contain model parameters.
    model = payload.get("model_id", payload.get("model"))
    params = payload.get("model_params")
    efforts = [p.get("value") for p in params if isinstance(p, dict) and p.get("id") == "effort"] \
        if isinstance(params, list) else []
    return model, efforts[0] if len(efforts) == 1 else None


def session_context(payload, cursor):
    if not isinstance(payload, dict):
        return None
    event = payload.get("hook_event_name")
    if cursor:
        if event == "postToolUse":
            tool = payload.get("tool_input")
            if payload.get("tool_name") != "Shell" or not isinstance(tool, dict) or tool.get("command") != PROBE:
                return None
        elif event != "sessionStart":
            return None
        model, effort = cursor_fields(payload)
    else:
        if event == "UserPromptSubmit":
            prompt = payload.get("prompt")
            if not isinstance(prompt, str) or not re.search(r"(?:^|\s)[/$]next(?:\s|$)", prompt):
                return None
        elif event not in (None, "SessionStart"):
            return None
        model, effort = payload.get("model"), payload.get("reasoning_effort")

    # Only emit catalogue IDs and allowlisted effort values. Never echo user input.
    models = known_models()
    if isinstance(model, str) and re.fullmatch(r"claude-sonnet-5[.-][56]", model):
        model = "claude-sonnet"
    if not isinstance(model, str) or model not in models:
        model = "unknown"
    supported = models.get(model, set().union(*models.values()))
    if supported == {"fixed"}:
        effort = "fixed"
    elif not isinstance(effort, str) or effort not in supported:
        effort = "unknown"
    client = "Grok Build/Cursor" if cursor else "Codex"
    return (f"Tripventory: {client} reports configured model {model}, effort {effort}. "
            "Startup metadata may be stale. Use this turn's executor for /next. "
            "Confirm missing fields in the native client before claim. No permissions granted.")


def main():
    if sys.argv[1:] == ["--probe"]:
        print("Check the native hook context for /next. If absent, use the active model picker.")
        return 0
    cursor = sys.argv[1:] == ["--cursor"]
    if sys.argv[1:] and not cursor:
        return 2
    try:
        context = session_context(json.load(sys.stdin), cursor)
    except (ValueError, OSError):
        context = "Tripventory: runtime metadata unavailable. Verify the current executor and effort."
    if cursor:
        print(json.dumps({"additional_context": context} if context else {}))
    elif context:
        print(context)
    return 0


if __name__ == "__main__":
    sys.exit(main())
