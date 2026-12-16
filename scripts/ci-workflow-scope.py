#!/usr/bin/env python3
"""Narrow CI workflow edits only when the existing job layout proves isolation.

This is deliberately not a general YAML parser. Any structural ambiguity, global
setting, job metadata, unknown job, missing revision, or cross-job YAML alias
falls back to the full matrix. Only step bodies of independent known jobs can
be classified. The workflow itself is separately linted in CI.
"""
import re
import subprocess
import sys

PATH = ".github/workflows/ci.yml"
SCOPES = {
    "changes": "all",
    "digest": "all",
    "verify-jvm": "jvm",
    "validate-place-art": "all",
    "verify-android": "android",
    "verify-ios": "ios",
    "build-web-e2e": "web",
    "verify-browser": "web",
    "publish-evidence": "web",
}
# Reject YAML anchors/aliases, including flow-style ones. False positives are
# intentionally conservative. A shell wildcard can at worst cause full CI.
REFERENCE = re.compile(r"(?:^|[\s:\[\{,])(?:[&*])[^\s]", re.MULTILINE)
JOB = re.compile(r"  ([A-Za-z0-9_-]+):\n")


def split_workflow(text):
    if "\t" in text or REFERENCE.search(text) or text.count("\njobs:\n") != 1:
        raise ValueError("unrecognized workflow layout")
    header, body = text.split("\njobs:\n", 1)
    jobs = {}
    current = None
    for line in body.splitlines(keepends=True):
        if line.strip() and not line.startswith("    "):
            match = JOB.fullmatch(line)
            if not match or match[1] in jobs:
                raise ValueError("unexpected job declaration")
            current = match[1]
            jobs[current] = []
        else:
            if current is None:
                raise ValueError("unexpected content before jobs")
            jobs[current].append(line)
    if set(jobs) != set(SCOPES):
        raise ValueError("unknown or missing job")
    result = {}
    for job, lines in jobs.items():
        if lines.count("    steps:\n") != 1:
            raise ValueError("unexpected job layout")
        i = lines.index("    steps:\n")
        # No job-level keys may follow steps; a changed output/if/needs/name
        # must never be treated as an isolated step edit.
        if any(line.strip() and not line.startswith("      ") for line in lines[i + 1:]):
            raise ValueError("unexpected job metadata after steps")
        result[job] = ("".join(lines[:i]), "".join(lines[i + 1:]))
    return header, result


def scope(before, after):
    try:
        old_header, old_jobs = split_workflow(before)
        new_header, new_jobs = split_workflow(after)
        if old_header != new_header or list(old_jobs) != list(new_jobs):
            return "all"
        selected = set()
        for job, (old_metadata, old_steps) in old_jobs.items():
            new_metadata, new_steps = new_jobs[job]
            if old_metadata != new_metadata:
                return "all"
            if old_steps != new_steps:
                selected.add(SCOPES[job])
        if not selected or "all" in selected:
            return "all"
        return " ".join(sorted(selected))
    except ValueError:
        return "all"


def git(*args):
    return subprocess.check_output(["git", *args], text=True, stderr=subprocess.DEVNULL)


def main():
    try:
        base = git("merge-base", sys.argv[1], "HEAD").strip()
        print(scope(git("show", f"{base}:{PATH}"), git("show", f"HEAD:{PATH}")))
    except (IndexError, OSError, subprocess.SubprocessError, UnicodeError):
        print("all")


if __name__ == "__main__":
    main()
