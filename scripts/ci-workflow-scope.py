#!/usr/bin/env python3
"""Prove isolation of step-only edits to known CI job groups.

Parse both tested revisions using YAML nodes (not regex/line heuristics).
Any missing dependency, YAML reference, unknown job, duplicate key, global
setting, or changed job metadata falls back to the full platform matrix.
"""
import subprocess
import sys

PATH = ".github/workflows/ci.yml"
SCOPES = {
    "changes": "all",
    "verify-jvm-profiled": "jvm",
    "verify-jvm-backend-remaining": "jvm",
    "validate-place-art": "all",
    "compare-fixture-art": "all",
    "verify-android": "android",
    "verify-ios": "ios",
    "build-web-e2e": "web",
    "verify-browser": "web",
}
# The selector assumes these exact prerequisite chains and gating expressions.
# Even a previously merged graph/gate change must not enable narrow routing
# until the contract is updated. This includes changes in the reverse direction
# (e.g. a web job newly depending on a native job).
EXPECTED_NEEDS = {
    "changes": set(),
    "verify-jvm-profiled": {"changes"},
    "verify-jvm-backend-remaining": {"changes"},
    "validate-place-art": {"changes"},
    "compare-fixture-art": {"changes", "validate-place-art"},
    "verify-android": {"changes"},
    "verify-ios": {"changes"},
    "build-web-e2e": {"changes"},
    "verify-browser": {"changes", "build-web-e2e"},
}
EXPECTED_IF = {
    "changes": "!(\n  github.event_name == 'pull_request' &&\n  github.event.action == 'opened' &&\n  github.event.pull_request.draft == true &&\n  github.event.pull_request.commits == 1 &&\n  github.event.pull_request.changed_files == 1 &&\n  github.event.pull_request.head.repo.full_name == github.repository &&\n  github.event.pull_request.base.ref == 'main' &&\n  startsWith(github.event.pull_request.head.ref, 'tv-') &&\n  startsWith(github.event.pull_request.title, 'chore(workflow): ') &&\n  contains(github.event.pull_request.body, 'Work in progress: claim marker only, nothing user-visible yet. The final description replaces this when the ticket is implemented.')\n)",
    "verify-jvm-profiled": "needs.changes.outputs.jvm == 'true' && needs.changes.outputs.reuse_jvm != 'true'",
    "verify-jvm-backend-remaining": "needs.changes.outputs.jvm == 'true' && needs.changes.outputs.reuse_jvm != 'true'",
    "validate-place-art": "needs.changes.outputs.art_shards != ''",
    "compare-fixture-art": (
        "!cancelled() && github.event_name == 'pull_request' && "
        "(needs.validate-place-art.result == 'failure' || needs.changes.outputs.fixture_proof_changed == 'true') "
        "&& contains(needs.changes.outputs.art_shards, 'fixtures/01')"
    ),
    "verify-android": ("needs.changes.outputs.android == 'true' && needs.changes.outputs.reuse_android != 'true' && "
                       "!(github.event_name == 'pull_request' && github.event.pull_request.draft)"),
    "verify-ios": ("needs.changes.outputs.ios == 'true' && needs.changes.outputs.reuse_ios != 'true' && "
                   "!(github.event_name == 'pull_request' && github.event.pull_request.draft)"),
    "build-web-e2e": "needs.changes.outputs.web == 'true' && needs.changes.outputs.reuse_web != 'true'",
    "verify-browser": ("needs.changes.outputs.web == 'true' && needs.changes.outputs.reuse_web != 'true' && "
                       "!(github.event_name == 'pull_request' && github.event.pull_request.draft)"),
}


def validate_routing_contract(job, fields, yaml):
    needs = fields.get("needs")
    if needs is None:
        dependencies = []
    elif isinstance(needs, yaml.ScalarNode):
        dependencies = [needs.value]
    elif isinstance(needs, yaml.SequenceNode):
        if not all(isinstance(item, yaml.ScalarNode) for item in needs.value):
            raise ValueError("unexpected needs item")
        dependencies = [item.value for item in needs.value]
    else:
        raise ValueError("unexpected needs declaration")
    if len(dependencies) != len(set(dependencies)) or set(dependencies) != EXPECTED_NEEDS[job]:
        raise ValueError("unsupported dependency graph")
    condition = fields.get("if")
    if condition is None:
        value = None
    elif isinstance(condition, yaml.ScalarNode):
        value = condition.value.strip()
        if value.startswith("$" + "{{") and value.endswith("}}"):
            value = value[3:-2].strip()
    else:
        raise ValueError("unexpected job condition")
    if value != EXPECTED_IF[job]:
        raise ValueError("unsupported job gate")


def mapping(node, yaml):
    if not isinstance(node, yaml.MappingNode):
        raise ValueError("expected mapping")
    entries = {}
    for key, value in node.value:
        if not isinstance(key, yaml.ScalarNode) or key.value in entries:
            raise ValueError("complex or duplicate mapping key")
        entries[key.value] = value
    return entries


def snapshot(node, yaml):
    # Preserve scalar quoting/type and ordering conservatively; validate nested
    # mapping keys too. BaseLoader avoids YAML 1.1 coercing GitHub's "on" key.
    if isinstance(node, yaml.ScalarNode):
        return (node.tag, node.style, node.value)
    if isinstance(node, yaml.SequenceNode):
        return (node.tag, node.flow_style, tuple(snapshot(v, yaml) for v in node.value))
    if isinstance(node, yaml.MappingNode):
        mapping(node, yaml)
        return (node.tag, node.flow_style,
                tuple((snapshot(k, yaml), snapshot(v, yaml)) for k, v in node.value))
    raise ValueError("unsupported YAML node")


def split_workflow(text, yaml):
    for token in yaml.scan(text, Loader=yaml.BaseLoader):
        if isinstance(token, (yaml.tokens.AnchorToken, yaml.tokens.AliasToken, yaml.tokens.TagToken)):
            raise ValueError("YAML references or explicit tags require full CI")
    root = mapping(yaml.compose(text, Loader=yaml.BaseLoader), yaml)
    jobs = mapping(root.pop("jobs"), yaml)
    if set(jobs) != set(SCOPES):
        raise ValueError("unknown or missing job")
    result = {}
    for job, node in jobs.items():
        fields = mapping(node, yaml)
        validate_routing_contract(job, fields, yaml)
        steps = fields.pop("steps")
        if not isinstance(steps, yaml.SequenceNode) or not steps.value:
            raise ValueError("unexpected job steps")
        result[job] = (
            tuple((key, snapshot(value, yaml)) for key, value in fields.items()),
            snapshot(steps, yaml),
        )
    return tuple((key, snapshot(value, yaml)) for key, value in root.items()), result


def scope(before, after):
    try:
        import yaml
    except ImportError:
        return "all"
    try:
        old_header, old_jobs = split_workflow(before, yaml)
        new_header, new_jobs = split_workflow(after, yaml)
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
    except (ValueError, KeyError, yaml.YAMLError, RecursionError):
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
