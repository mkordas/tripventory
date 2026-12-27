#!/usr/bin/env python3
"""Read one ticket and its pinned repository references; never claim or implement."""
import argparse
import os
from pathlib import Path, PurePosixPath
import posixpath
import re
import subprocess
import sys
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[1]
BACKLOG = PurePosixPath("docs/implementation/NEXT_BACKLOG.md")
LINK = re.compile(r"\[[^\]\n]+\]\(([^ )]+)\)")
WIRE_CONTRACT = "docs/architecture/ROADMAP_ARCHITECTURE.md"
OWNER_DECISIONS = "docs/architecture/OWNER_DECISIONS.md"
HEADING = re.compile(r"^(#{1,6}) (.+?)\s*#*\s*$")
CAP = 1800


def slug(value):
    return re.sub(r"[^\w -]", "", value.lower()).replace(" ", "-")


def resolve_link(url, root, source=BACKLOG):
    path, _, anchor = unquote(url).partition("#")
    if ":" in path or path.startswith("/") or not path:
        return None
    relative = posixpath.normpath(str(source.parent / path))
    if not relative.startswith("docs/") or not relative.endswith(".md"):
        return None
    document = (root / relative).resolve()
    if not document.is_relative_to(root.resolve()) or not document.is_file():
        return relative, None, None
    if not anchor:
        return relative, None, None  # Don't guess which part of a document is binding.
    lines = document.read_text(encoding="utf-8").splitlines()
    # Owner decisions are Markdown table rows, not headings. Accept only exact IDs
    # in the first table cell of the canonical document, not incidental references.
    if relative == OWNER_DECISIONS and re.fullmatch(r"od-[0-9]{2}", anchor):
        decision = re.compile(r"^\|\s*(?:\*\*)?`?" + re.escape(anchor) +
                              r"`?(?:\*\*)?\s*(?:/[^|]*)?\s*\|", re.IGNORECASE)
        rows = [(i, line) for i, line in enumerate(lines, 1) if decision.match(line)]
        if len(rows) == 1:
            i, line = rows[0]
            return f"{relative}:{i}-{i}", line, anchor
        return relative + "#" + anchor, None, None
    headings = [(i, len(m[1]), slug(m[2])) for i, line in enumerate(lines) if (m := HEADING.match(line))]
    matches = [(i, level) for i, level, title in headings if title == anchor]
    if len(matches) != 1:
        return relative + "#" + anchor, None, None
    start, level = matches[0]
    end = next((i for i, depth, _ in headings if i > start and depth <= level), len(lines))
    return f"{relative}:{start + 1}-{end}", "\n".join(lines[start:end]).strip(), anchor


def touch_hints(ticket, tracked):
    for line in ticket.splitlines():
        lookup_only = line.startswith("- **Lookup:**")
        if "**Touch:**" not in line and not lookup_only:
            continue
        for hint in re.findall(r"`([A-Za-z0-9._/-]+)`", line):
            if "..." in hint:
                continue
            candidates = [p for p in tracked if p == hint or p.endswith("/" + hint)
                          or PurePosixPath(p).stem == hint]
            if len(candidates) == 1:
                yield ("LOOKUP " if lookup_only else "OPEN ") + candidates[0]
            elif not lookup_only and "/" not in hint:
                yield "SEARCH_SYMBOL " + hint


def owned_attraction_batch(ticket):
    """Only the frozen, uniquely declared TV-1101–1134 batch can expand inherited work."""
    heading = re.match(r"^### TV-([0-9]+) - ", ticket)
    if not heading or not 1101 <= int(heading[1]) <= 1134:
        return None
    number = int(heading[1])
    if heading[1] != str(number):
        raise ValueError("Noncanonical attraction ticket ID")
    batch = f"attractions-{number - 1100:02d}"
    lines = ticket.splitlines()
    fields = [field.strip() for field in lines[1].split("·")[1:]] if len(lines) > 1 and re.match(r"^\*\*[A-Z_]+\*\* · ", lines[1]) else []
    declared = [field for field in fields if field.lower().startswith("lanes:")]
    expected = f"Lanes: data/ratings/{batch}"
    if declared != [expected]:
        raise ValueError(f"TV-{heading[1]} requires exactly one owned batch lane: {expected}")
    return batch


def packet(ticket, root=ROOT, tracked=()):
    batch = owned_attraction_batch(ticket)
    print(ticket.rstrip())
    blocks = 0
    used = 0
    next_id = re.match(r"^### (TV-[0-9]+) - ", ticket)
    if batch:
        print("ATTRACTIONS Apply TV-1101 to this batch. Read docs/research/top-1000/RATING_GUIDE.md "
              "#research-rules-for-batches. Work in small groups and save reviewed rows as you go. "
              "Follow broad searches with targeted checks for each gap. Continue past individual gaps. "
              "Use RATED for supported scores, SEEDED for verified aliases and UNKNOWN with a specific "
              "reason and blank scores only after row-level research. Never mark unattempted rows UNKNOWN. "
              "After each group compare saved keys with the manifest and start the next unresolved group immediately. "
              "Revisit deferred gaps before validation. Preserve unfinished work on quota exhaustion. "
              "For each RATED note identify the ordinary route and decisive encounter. Compare a close peer "
              "on a named dimension. Exclude unverified extras and count each restriction once. "
              "Apply the guide’s Evidence and scoring checks for each group. Cross-check decisive facts "
              "independently where available. Exclude remoteness and fitness. Check natural and scientific "
              "Story. Name both visits and verify that the score order matches the comparison. "
              "Recheck ties, outliers and repeated notes with place names hidden. "
              f"Reconcile every key in ratings/{batch}.tsv and run "
              f"python3 docs/research/top-1000/validate_ratings.py --batch {batch} "
              "plus ticket tests. Require independent review of five random rows.")
    architecture = root / WIRE_CONTRACT
    if next_id and architecture.is_file() and architecture.resolve().is_relative_to(root.resolve()):
        matches = [(index, row) for index, row in enumerate(architecture.read_text(encoding="utf-8").splitlines(), 1)
                   if row.startswith("| ") and re.search(r"\b" + next_id[1] + r"\b", row.split("|", 2)[1])]
        if len(matches) == 1:
            line, row = matches[0]
            if len(row.encode("utf-8")) <= CAP:
                print(f"CONTRACT {WIRE_CONTRACT}:{line}\n{row}")
                blocks += 1
                used += len(row.encode("utf-8"))
            else:
                print(f"READ_RANGE {WIRE_CONTRACT}:{line}-{line}")
    for url in dict.fromkeys(LINK.findall(ticket)):
        resolved = resolve_link(url, root)
        if resolved is None:
            continue
        location, content, _ = resolved
        if not content:
            print(f"READ_IF_BINDING {location}")
        elif len(content.encode("utf-8")) + used > CAP or blocks == 3:
            print(f"READ_RANGE {location}")
        else:
            print(f"CONTRACT {location}\n{content}")
            blocks += 1
            used += len(content.encode("utf-8"))
    # Hints are not scope authority; the original ticket remains intact.
    for hint in list(dict.fromkeys(touch_hints(ticket, tracked)))[:8]:
        print(hint)
    print("PRECLAIM Confirm scope, acceptance and key cross-layer contracts; for UI, pin an existing reference and views. "
          "Apply AGENTS adaptive scope; stop for unresolved binding decisions, external prerequisites or missing evidence plans. No automatic alternate ticket.")
    if next_id:
        print(f"CLAIM Use the pinned launcher if supplied; otherwise bash scripts/backlog-item.sh --claim-direct {next_id[1]} once. "
              "Do not infer model metadata or retry an uncertain claim.")
        print("POSTCLAIM Trust the wrapper-confirmed draft and branch. If local confirmation is missing, check once "
              "with `git log -1 --format='%H %D'`; stop on mismatch or uncertainty. Do not query statusCheckRollup "
              "or rescan ticket/PR metadata here; read exact-head CI only after a push.")
        print("PRECOMMIT After staging only touched files, run `git diff --cached --check` before committing "
              "(includes new files). Review changed hunks and affected callers, not a bulk diff. Keep required preflight.")
        print("PRBODY Preserve exact Claim metadata in one local body draft; validate it with the existing body check "
              "before updating GitHub. Verify the update without rereading unchanged body text or repeating checks.")


def canonical_origin(root, *, push=False):
    """Match effective Git remote identities, never output or rewrite userinfo."""
    command = ["git", "-C", str(root), "remote", "get-url"]
    if push:
        command += ["--push", "--all"]
    result = subprocess.run(command + ["origin"], stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, check=False)
    # RFC 3986 userinfo (including percent escapes), not authority/path delimiters.
    userinfo = rb"(?:[a-z0-9._~!$&'()*+,;=:-]|%[0-9a-f]{2})+"
    repo = rb"mkordas/tripventory(?:\.git)?"
    pattern = (rb"(?:https://(?:" + userinfo + rb"@)?github\.com(?::443)?/"
               rb"|ssh://git@github\.com(?::22)?/|git@github\.com:)" + repo)
    raw = result.stdout.removesuffix(b"\n")
    urls = raw.split(b"\n") if push else [raw]
    return result.returncode == 0 and bool(urls) and all(
        re.fullmatch(pattern, url, re.IGNORECASE | re.ASCII) is not None for url in urls)


def safe_claim_transport(args):
    """Keep the useful transport outcome, never forward potentially secret-bearing raw diagnostics."""
    operation = next((arg for arg in args if arg in {"fetch", "ls-remote", "push"}), None)
    if operation is None:
        return 2
    if operation == "push" and not canonical_origin(ROOT, push=True):
        print("Claim push origin changed; no remote write attempted.", file=sys.stderr)
        return 3
    result = subprocess.run(["git", *args], cwd=ROOT, stdout=subprocess.DEVNULL,
                            stderr=subprocess.PIPE, check=False)
    if result.returncode == 0 or (operation == "ls-remote" and "--exit-code" in args and result.returncode == 2):
        return result.returncode
    diagnostic = result.stderr.lower()
    categories = (
        (("authentication failed", "could not read username", "permission denied", "403", "401"), "authentication or access refused"),
        (("non-fast-forward", "stale info", "fetch first", "[rejected]"), "remote ref changed or update rejected"),
        (("could not resolve", "name or service not known"), "host resolution failed"),
        (("timed out", "connection reset", "failed to connect"), "network connection failed"),
        (("certificate", "ssl", "tls"), "TLS verification failed"),
        (("repository not found", "not a git repository"), "repository unavailable"),
    )
    reason = next((label for tokens, label in categories
                   if any(token.encode("ascii") in diagnostic for token in tokens)), "transport failed")
    print(f"Git {operation}: {reason} (exit {result.returncode}); verify access/remote state before retrying.", file=sys.stderr)
    return result.returncode


def direct_runtime(env):
    """Bind live effort to the current executor, never the entire pool."""
    pool = env.get("TRIPVENTORY_MODELS")
    model = env.get("TRIPVENTORY_CLAIM_MODEL")
    if pool is not None:
        if "," in pool or not pool:
            return  # The dispatcher checks the live executor within a pool.
        model = pool
    if not model or not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9 ._-]{0,127}", model):
        return
    env["TRIPVENTORY_MODELS"] = model
    effort = env.get("TRIPVENTORY_CLAIM_REASONING_EFFORT")
    if pool and env.get("TRIPVENTORY_CLAIM_MODEL") != model:
        effort = None
    if env.get("CLAUDECODE") == "1" and model.lower().startswith("claude"):
        native = env.get("CLAUDE_EFFORT")
        if native in {"low", "medium", "high", "xhigh", "max"}:
            effort = native
    if model == "composer-2.5":
        effort = "fixed"
    if effort and effort != "unknown":
        env["TRIPVENTORY_FIXED_EFFORT"] = effort


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--next", choices=("low", "med", "medium", "high"))
    source.add_argument("--ticket", metavar="TV-N")
    source.add_argument("--validate-claim-origin", action="store_true", help=argparse.SUPPRESS)
    source.add_argument("--safe-claim-transport", nargs=argparse.REMAINDER, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.next == "medium":
        args.next = "med"
    if args.validate_claim_origin:
        if canonical_origin(ROOT) and canonical_origin(ROOT, push=True):
            return 0
        print("Claim requires canonical Tripventory fetch and push origin; no Git write attempted.", file=sys.stderr)
        return 3
    if args.safe_claim_transport is not None:
        return safe_claim_transport(args.safe_claim_transport)
    if args.ticket and not re.fullmatch(r"TV-[0-9]+", args.ticket):
        parser.error("expected a TV-N ticket")
    env = os.environ.copy()
    if args.next:
        direct_runtime(env)
        if not env.get("TRIPVENTORY_MODELS"):
            print("Declare TRIPVENTORY_MODELS with the actual Claim ID(s) before automatic selection; "
                  "use --ticket for read-only inspection.", file=sys.stderr)
            return 2
        env.setdefault("TRIPVENTORY_CAPS", "none")
        # Only the existing explicit offline fixture mode may plan without origin.
        # The portable wrapper strips these overrides for all real planning.
        if not (env.get("SKIP_GH") == "1" and "OPEN_PRS_TEXT" in env):
            if not canonical_origin(ROOT):
                print("Cannot select automatically without canonical Tripventory origin; "
                      "use plan --ticket TV-123 for a named packet.", file=sys.stderr)
                return 3
            # The direct packet entry point must use the same real queue as the wrapper.
            for key in ("OPEN_PRS_TEXT", "SKIP_GH", "BACKLOG_FILE", "STATUS_DIR", "MODEL_GUIDE_FILE"):
                env.pop(key, None)
            env.update(GH_HOST="github.com", GH_REPO="github.com/mkordas/tripventory",
                       GITHUB_REPOSITORY="mkordas/tripventory")
    command = ["--next", args.next] if args.next else [args.ticket]
    result = subprocess.run(["bash", "scripts/backlog-item.sh", *command], cwd=ROOT, text=True,
                            stdout=subprocess.PIPE, check=False, env=env)
    if result.returncode:
        return result.returncode
    if not re.match(r"^### TV-[0-9]+ - ", result.stdout):
        print("No single ticket resolved; no claim was attempted.", file=sys.stderr)
        return 2
    if args.next and not env.get("TRIPVENTORY_FIXED_EFFORT"):
        print("PLAN_ONLY If current effort is not known, confirm the actual runtime effort before claim; "
              "the recommendation is not proof of actual effort.", file=sys.stderr)
    tracked = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, text=True,
                             stdout=subprocess.PIPE, check=False)
    try:
        packet(result.stdout, tracked=tracked.stdout.split("\0") if tracked.returncode == 0 else ())
    except ValueError as exc:
        print(f"Invalid ticket scope: {exc}; no claim was attempted.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
