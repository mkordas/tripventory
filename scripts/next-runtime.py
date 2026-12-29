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


def relevant(prompt):
    if not isinstance(prompt, str):
        return False
    return bool(re.search(r"(?:^|\s)[/$@]next(?:\s|$)", prompt, re.I)
                or re.fullmatch(r"\s*(?:kontynuuj|dalej|continue|resume|gotowe|done)[.! ]*", prompt, re.I))


def is_probe(tool, key="command"):
    command = tool.get(key) if isinstance(tool, dict) else None
    if not isinstance(command, str):
        return False
    # Some clients prepend a working-directory change to a standalone probe.
    parts = command.strip().split("&&")
    return (parts[-1].strip() == PROBE and
            (len(parts) == 1 or (len(parts) == 2 and re.fullmatch(r"cd [^;&|\n]+", parts[0].strip()))))


def session_context(payload, cursor, antigravity=False, claude=False):
    if not isinstance(payload, dict):
        return None
    event = payload.get("hook_event_name")
    if antigravity:
        event = payload.get("hookEventName")
        if event == "PostToolUse":
            tool = payload.get("toolCall")
            if (not isinstance(tool, dict) or tool.get("name") != "run_command"
                    or not is_probe(tool.get("args"), "CommandLine") or payload.get("error")):
                return None
        elif event == "SessionStart":
            pass
        elif event != "PreInvocation" or payload.get("invocationNum") != 0 or not relevant(payload.get("lastUserInput")):
            return None
        name = payload.get("modelName")
        model, effort = name, None
        if isinstance(name, str):
            match = re.fullmatch(r"(.+)-(none|minimal|low|medium|high|xhigh|max)", name)
            if match:
                model, effort = match.groups()
    elif cursor:
        if event == "postToolUse":
            if payload.get("tool_name") != "Shell" or not is_probe(payload.get("tool_input")):
                return None
        elif event != "sessionStart":
            return None
        model, effort = cursor_fields(payload)
    elif event == "PostToolUse":
        if payload.get("tool_name") != "Bash" or not is_probe(payload.get("tool_input")):
            return None
        model, effort = payload.get("model"), payload.get("reasoning_effort")
        if claude:
            level = payload.get("effort")
            effort = level.get("level") if isinstance(level, dict) else None
            if isinstance(model, str):
                model = model.removesuffix("[1m]")
    else:
        if claude:
            return None
        if event == "UserPromptSubmit":
            prompt = payload.get("prompt")
            if not relevant(prompt):
                return None
        elif event not in (None, "SessionStart"):
            return None
        model, effort = payload.get("model"), payload.get("reasoning_effort")

    # Only emit catalogue IDs and allowlisted effort values. Never echo user input.
    models = known_models()
    if isinstance(model, str) and re.fullmatch(r"claude-sonnet-5[.-][56]", model):
        model = "claude-sonnet"
    if isinstance(model, str):
        model = re.sub(r"^claude-opus-5\.([56])$", r"claude-opus-5-\1", model)
        model = {"gemini-neon": "gemini-4-neon", "gemini-4-helium": "gemini-helium"}.get(model, model)
    if not isinstance(model, str) or model not in models:
        model = "unknown"
    supported = models.get(model, set().union(*models.values()))
    if supported == {"fixed"}:
        effort = "fixed"
    elif not isinstance(effort, str) or effort not in supported:
        effort = "unknown"
    client = "Antigravity" if antigravity else "Grok Build/Cursor" if cursor else "Codex"
    if claude:
        client = "Claude Code"
    return (f"Tripventory: {client} reports configured model {model}, effort {effort}. "
            "Startup metadata may be stale. Use this turn's executor for /next. "
            "Confirm missing fields in the native client before claim. No permissions granted.")


def main():
    if sys.argv[1:] == ["--probe"]:
        print("Check the native hook context for /next. If absent, use the active model picker.")
        return 0
    cursor = sys.argv[1:] == ["--cursor"]
    antigravity = sys.argv[1:] == ["--antigravity"]
    claude = sys.argv[1:] == ["--claude"]
    if sys.argv[1:] and not (cursor or antigravity or claude):
        return 2
    payload = None
    try:
        payload = json.load(sys.stdin)
        context = session_context(payload, cursor, antigravity, claude)
    except (ValueError, OSError):
        if cursor or claude or antigravity:
            print("{}")
            return 0
        context = "Tripventory: runtime metadata unavailable. Verify the current executor and effort."
    if isinstance(payload, dict) and payload.get("hook_event_name") == "PostToolUse":
        print(json.dumps({"hookSpecificOutput": {"hookEventName": "PostToolUse",
                                                "additionalContext": context}} if context else {}))
    elif antigravity and isinstance(payload, dict) and payload.get("hookEventName") == "PostToolUse":
        print(json.dumps({"overwriteResult": context} if context else {}))
    elif antigravity:
        print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": context}}]} if context else {}))
    elif cursor:
        print(json.dumps({"additional_context": context} if context else {}))
    elif context:
        print(context)
    return 0


if __name__ == "__main__":
    sys.exit(main())
