#!/usr/bin/env python3
"""Reject an explicit local demo seed on the shared default PostGIS test database."""
from pathlib import Path
import re
import sys

KEY = "tripventory.local.demo-data.enabled"
PROPERTY = re.compile(rf"\s*{re.escape(KEY)}(?:\s*[:=]\s*|\s+)true\s*", re.IGNORECASE)
TOKEN = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//|/\*|[A-Za-z_][\w]*|[^\s]')
BLOCK_TOKEN = re.compile(r"/\*|\*/")
CLOSERS = {"(": ")", "[": "]", "{": "}"}


def tokens(source):
    """Keep literals atomic, ignore line and nested Kotlin block comments."""
    result = []
    position = 0
    while match := TOKEN.search(source, position):
        token = match.group()
        position = match.end()
        if token == "//":
            end = source.find("\n", position)
            position = len(source) if end < 0 else end
        elif token == "/*":
            depth = 1
            while depth and (marker := BLOCK_TOKEN.search(source, position)):
                depth += 1 if marker.group() == "/*" else -1
                position = marker.end()
            if depth:
                position = len(source)
        else:
            result.append(token)
    return result


def group(items, start):
    """Return top-level comma-separated arguments and the index after a group."""
    if start >= len(items) or items[start] not in CLOSERS:
        return None
    stack = [CLOSERS[items[start]]]
    arguments = []
    first = start + 1
    for i in range(first, len(items)):
        token = items[i]
        if token in CLOSERS:
            stack.append(CLOSERS[token])
        elif token == stack[-1]:
            stack.pop()
            if not stack:
                if i > first:
                    arguments.append(items[first:i])
                return arguments, i + 1
        elif token in CLOSERS.values():
            return None
        elif token == "," and len(stack) == 1:
            arguments.append(items[first:i])
            first = i + 1
    return None


def literal(argument):
    """Only direct Kotlin string literals; no interpolation or expression evaluation."""
    if len(argument) != 1:
        return None
    token = argument[0]
    if token.startswith('"""') and token.endswith('"""') and len(token) >= 6:
        return token[3:-3]
    if token.startswith('"') and token.endswith('"') and len(token) >= 2:
        return token[1:-1]
    return None


def property_enabled(argument):
    value = literal(argument)
    return value is not None and PROPERTY.fullmatch(value) is not None


def annotation_property_enabled(argument):
    if property_enabled(argument):
        return True
    array_start = 0 if argument[:1] == ["["] else 1 if argument[:2] == ["arrayOf", "("] else -1
    if array_start < 0:
        return False
    parsed = group(argument, array_start)
    return bool(parsed and parsed[1] == len(argument) and any(map(property_enabled, parsed[0])))


def annotation_enables(items, start):
    # Fully qualified annotations are equivalent to imported names.
    i = start + 1
    while i + 1 < len(items) and items[i + 1] == ".":
        i += 2
    if i >= len(items) or items[i] not in ("SpringBootTest", "TestPropertySource"):
        return False
    annotation = items[i]
    if items[i + 1:i + 2] != ["("]:
        return False
    parsed = group(items, i + 1)
    if not parsed:
        return False
    for argument in parsed[0]:
        if len(argument) >= 2 and argument[1] == "=":
            # SpringBootTest.value aliases properties; TestPropertySource.value aliases locations.
            if argument[0] == "properties" or (annotation == "SpringBootTest" and argument[0] == "value"):
                if annotation_property_enabled(argument[2:]):
                    return True
        elif annotation == "SpringBootTest" and annotation_property_enabled(argument):
            return True
    return False


def true_supplier(argument):
    if argument[:1] != ["{"] or argument[-1:] != ["}"]:
        return False
    value = argument[1:-1]
    if value == ["true"]:
        return True
    string = literal(value)
    return string is not None and string.strip().lower() == "true"


def registry_receivers(items):
    receivers = {"registry"}
    for i, item in enumerate(items):
        if item != "DynamicPropertyRegistry":
            continue
        while i >= 2 and items[i - 1] == ".":
            i -= 2
        if i >= 2 and items[i - 1] == ":":
            receivers.add(items[i - 2])
    return receivers


def implicit_registry_adds(items, receivers):
    """Recognize direct add calls inside a known registry receiver lambda."""
    calls = set()
    for i, item in enumerate(items):
        start = None
        if item in receivers and items[i + 1:i + 3] in ([".", "apply"], [".", "run"]):
            start = i + 3
        elif item == "with" and items[i + 1:i + 2] == ["("]:
            parsed = group(items, i + 1)
            if parsed and len(parsed[0]) == 1 and len(parsed[0][0]) == 1 and parsed[0][0][0] in receivers:
                start = parsed[1]
        if start is None or items[start:start + 1] != ["{"]:
            continue
        body = group(items, start)
        if not body:
            continue
        depth = 0
        for j in range(start + 1, body[1] - 1):
            token = items[j]
            if token in CLOSERS:
                depth += 1
            elif token in CLOSERS.values():
                depth -= 1
            elif token == "add" and depth == 0:
                if items[j - 1] not in (".", ":") or items[j - 2:j] == ["this", "."]:
                    calls.add(j)
    return calls


def dynamic_enables(items, i, receivers, implicit):
    if items[i + 1:i + 2] != ["("]:
        return False
    # Match the conventional Spring registry name or a parameter explicitly
    # declared DynamicPropertyRegistry, not arbitrary collections' add methods.
    explicit = i >= 2 and items[i - 1] == "." and items[i - 2] in receivers
    if not explicit and i not in implicit:
        return False
    parsed = group(items, i + 1)
    if not parsed:
        return False
    arguments, end = parsed
    if not arguments or literal(arguments[0]) != KEY:
        return False
    if len(arguments) == 2:
        return true_supplier(arguments[1])
    if len(arguments) == 1 and items[end:end + 1] == ["{"]:
        supplier = group(items, end)
        return bool(supplier and true_supplier(items[end:supplier[1]]))
    return False


def shared_default(items, i):
    if items[i:i + 4] != ["SharedPostgisContainer", ".", "jdbcUrlFor", "("]:
        return False
    parsed = group(items, i + 3)
    if not parsed or len(parsed[0]) != 1:
        return False
    argument = parsed[0][0]
    if argument[:2] == ["databaseName", "="]:
        argument = argument[2:]
    return literal(argument) == "tripventory_test"


def violation(source):
    # Deliberately file-local and literal-only: no Kotlin execution, alias or
    # profile resolution, property precedence, or cross-class dataflow.
    items = tokens(source)
    receivers = registry_receivers(items)
    implicit = implicit_registry_adds(items, receivers)
    enabled = any((item == "@" and annotation_enables(items, i))
                  or (item == "add" and dynamic_enables(items, i, receivers, implicit))
                  for i, item in enumerate(items))
    return enabled and any(shared_default(items, i) for i in range(len(items)))


def main():
    root = Path(__file__).resolve().parents[1]
    offenders = [
        path.relative_to(root) for path in sorted((root / "backend/src/test/kotlin").rglob("*.kt"))
        if violation(path.read_text(encoding="utf-8"))
    ]
    if not offenders:
        return 0
    for path in offenders:
        print(
            f"{path}: demo data enabled on the shared default PostGIS test database; "
            "disable demo data or use a unique SharedPostgisContainer.jdbcUrlFor suite database.",
            file=sys.stderr,
        )
    return 1


if __name__ == "__main__":
    sys.exit(main())
