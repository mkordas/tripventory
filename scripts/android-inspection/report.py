"""Static inspection only. Never load dependency classes or unpack archive paths."""
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

# TV-725 publisher references. Central publishes a SHA-1 for Core, so always
# report our SHA-256 separately. A digest match does not establish approval.
TARGETS = {
    ("candidate", "com.google.zxing", "core", "3.5.4", "core-3.5.4.jar"):
        ("sha1", "955fcd6bcd0723ddfb8ee6ed502d5fdf0e9676a9"),
    ("release", "androidx.activity", "activity", "1.13.0", "activity-1.13.0.aar"):
        ("sha256", "bd4f19a5f00effed0eecad0a310b1f2169b9fc66236a3ba743a222eb77747ee1"),
    ("release", "androidx.activity", "activity-compose", "1.13.0", "activity-compose-1.13.0.aar"):
        ("sha256", "2b5da3033d4924e833868e140c3edfc0c03208710b6b9fb2c9d9a47560ba55fa"),
}
NOTICE = re.compile(r"(?:^|/)(?:licen[cs]e|notice|copyright|dependencies|third[-_ ]?party)", re.I)
ANDROID = "{http://schemas.android.com/apk/res/android}"
MAX_BYTES = 64 * 1024 * 1024


def digest(data):
    return hashlib.sha256(data).hexdigest()


def manifest(data):
    root = ET.fromstring(data)
    if root.tag != "manifest":
        raise ValueError("Invalid Android manifest")
    # Explicit selection excludes meta-data values, placeholders and signing inputs.
    tags = {"uses-permission", "uses-permission-sdk-23", "permission", "uses-feature",
            "activity", "activity-alias", "service", "provider", "receiver"}
    return [dict(tag=node.tag, **{key: node.attrib[ANDROID + key]
                                 for key in ("name", "maxSdkVersion", "exported", "permission")
                                 if ANDROID + key in node.attrib})
            for node in root.iter() if node.tag in tags]


def read_inventory(stage):
    rows = []
    for scope in ("release", "candidate"):
        for line in (stage / f"{scope}-files.tsv").read_text().splitlines():
            row = tuple(line.split("\t"))
            if row[0] != scope or row not in TARGETS or row in rows:
                raise ValueError("Unexpected or duplicate resolved artifact")
            rows.append(row)
    if set(rows) != TARGETS.keys():
        raise ValueError("Missing resolved artifact")
    for row in rows:
        path = stage / row[-1]
        if path.stat().st_size > MAX_BYTES:
            raise ValueError("Oversized artifact")
        algorithm, reference = TARGETS[row]
        data = path.read_bytes()
        if hashlib.new(algorithm, data).hexdigest() != reference:
            raise ValueError(f"Publisher digest mismatch for {path.name}")
        yield row, data


def archive(data, name, classes, notices, *, aar=False):
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        entries = jar.infolist()
        names = {entry.filename for entry in entries}
        if len(entries) != len(names) or len(entries) > 10000 or sum(e.file_size for e in entries) > MAX_BYTES:
            raise ValueError("Ambiguous or oversized archive")
        if aar and not {"AndroidManifest.xml", "classes.jar"} <= names:
            raise ValueError("Incomplete AAR")
        result = {"sha256": digest(data), "bytes": len(data), "nested": {}}
        if aar:
            result["manifest"] = manifest(jar.read("AndroidManifest.xml"))
            result["tooling"] = {}
        for entry in entries:
            path = entry.filename
            if entry.is_dir():
                continue
            label = f"{name}!/{path}"
            if path.endswith(".class"):
                classes[label] = jar.read(entry)
            elif aar and path in ("lint.jar", "inspector.jar"):
                # Embedded build/IDE tools are not part of the scanner runtime.
                tools = {}
                info = archive(jar.read(entry), label, tools, notices)
                info.update(class_count=len(tools), references=references(tools))
                result["tooling"][path] = info
            elif aar and (path == "classes.jar" or (path.startswith("libs/") and path.endswith(".jar"))):
                result["nested"][path] = archive(jar.read(entry), label, classes, notices)
            elif path.lower().endswith((".dex", ".so", ".jar", ".aar")):
                raise ValueError("Unreviewed additional executable payload")
            elif NOTICE.search(path):
                raw = jar.read(entry)
                notices[label] = {"sha256": digest(raw), "text": raw.decode("utf-8")}
        return result


# Extract only symbolic references. Never publish disassembly or string literals.
REFERENCE = re.compile(r"^\s*\d+:\s+(?:invoke\w+|(?:get|put)(?:field|static))\s+#\d+(?:,\s*\d+)?"
                       r"\s+// (?:Method|InterfaceMethod|Field) ([\w$/.\"<>-]+):", re.M)
SINK = re.compile(r"^(?:android/(?:util/Log|os/(?:Bundle|Parcel)|content/(?:ContentResolver|SharedPreferences))|"
                  r"java/(?:net/|io/|lang/reflect/)|javax/net/|okhttp3/|com/google/(?:firebase|android/gms)/)")
FOCUS = ("ActivityResultRegistry", "ActivityResultContracts$PickVisualMedia",
         "com/google/zxing/Result.class", "com/google/zxing/MultiFormatReader.class")


def references(classes):
    """Use JDK javap on numbered local files, with no dependency classpath."""
    hits = {}
    labels = sorted(classes)
    with tempfile.TemporaryDirectory() as tmp:
        for start in range(0, len(labels), 64):
            batch = labels[start:start + 64]
            paths = [Path(tmp) / f"{i}.class" for i in range(len(batch))]
            for path, label in zip(paths, batch):
                path.write_bytes(classes[label])
            result = subprocess.run(["javap", "-J-Duser.language=en", "-sysinfo", "-p", "-c", *paths],
                                    capture_output=True, text=True, timeout=60, check=True)
            sections = re.split(r"^Classfile .+$", result.stdout, flags=re.M)[1:]
            if len(sections) != len(batch) or result.stderr.strip():
                raise ValueError("Incomplete class inspection")
            for label, section in zip(batch, sections):
                refs = set(REFERENCE.findall(section))
                if not any(target in label for target in FOCUS):
                    refs = {ref for ref in refs if SINK.match(ref)}
                if refs:
                    hits[label] = sorted(refs)
    return hits


def inspect(row, data):
    scope, group, module, version, name = row
    classes, notices = {}, {}
    info = archive(data, name, classes, notices, aar=name.endswith(".aar"))
    if not classes:
        raise ValueError("No JVM classes inspected")
    refs = references(classes)
    if module == "activity" and not any("android/util/Log.w" in values for key, values in refs.items()
                                        if key.endswith("/ActivityResultRegistry.class")):
        raise ValueError("Missing expected ActivityResultRegistry logging reference")
    if module == "core" and not any("text" in values for key, values in refs.items()
                                    if key.endswith("/com/google/zxing/Result.class")):
        raise ValueError("Missing expected ZXing Result text reference")
    info.update(scope=scope, coordinate=f"{group}:{module}:{version}", class_count=len(classes),
                publisher_digest=TARGETS[row], notices=notices, references=refs)
    return info


def main():
    build = Path("androidApp/build")
    stage = build / "dependency-inspection"
    merged, = (build / "intermediates").glob("*/release/processReleaseMainManifest/AndroidManifest.xml")
    report = {
        "event": os.environ["GITHUB_EVENT_NAME"],
        "ref": os.environ["GITHUB_REF"],
        "revision": os.environ["GITHUB_SHA"],
        "run": os.environ["GITHUB_RUN_ID"],
        "attempt": os.environ["GITHUB_RUN_ATTEMPT"],
        "artifacts": {row[-1]: inspect(row, data) for row, data in read_inventory(stage)},
        "release_manifest": manifest(merged.read_bytes()),
    }
    out = Path("build/android-inspection")
    out.mkdir(parents=True, exist_ok=False)
    for scope in ("release", "candidate"):
        edges = (stage / f"{scope}.tsv").read_text().splitlines()
        if not edges or any(len(edge.split("\t")) != 3 for edge in edges):
            raise ValueError("Invalid dependency graph")
        (out / f"{scope}.tsv").write_text("from\trequested\tselected\n" + "\n".join(edges) + "\n")
    (out / "report.json").write_text(json.dumps(report, indent=2, sort_keys=True) + "\n")
    for name, info in report["artifacts"].items():
        print(f"{name} SHA-256 {info['sha256']} ({info['class_count']} classes, {len(info['notices'])} notice files)")


if __name__ == "__main__":
    main()
