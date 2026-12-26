import io
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import report


def zipped(entries):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive:
        for name, value in entries.items():
            archive.writestr(name, value)
    return data.getvalue()


MANIFEST = b'''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="example.permission.TEST" android:maxSdkVersion="28"/>
    <application>
      <provider android:name="example.Provider" android:exported="false"/>
      <meta-data android:name="example" android:value="SYNTH_PRIVATE"/>
    </application>
</manifest>'''


class ReportTest(unittest.TestCase):
    def test_inventory_must_match_exact_scope_version_and_digest(self):
        data = b"fixture"
        row = ("release", "example", "picker", "1", "picker-1.aar")
        with tempfile.TemporaryDirectory() as temp, patch.object(
            report, "TARGETS", {row: ("sha256", report.digest(data))}
        ):
            stage = Path(temp)
            (stage / "candidate-files.tsv").write_text("")
            inventory = stage / "release-files.tsv"
            line = "\t".join(row) + "\n"
            for bad in ("", line + line, line.replace("release", "candidate"),
                        line.replace("\t1\t", "\t2\t"), line.replace("picker-1.aar", "../other")):
                inventory.write_text(bad)
                with self.assertRaises(ValueError):
                    list(report.read_inventory(stage))
            inventory.write_text(line)
            artifact = stage / row[-1]
            artifact.write_bytes(data)
            self.assertEqual(list(report.read_inventory(stage)), [(row, data)])
            artifact.write_bytes(data + b"changed")
            with self.assertRaisesRegex(ValueError, "digest mismatch"):
                list(report.read_inventory(stage))

    def test_nested_jar_notices_and_scoped_manifest(self):
        inner = zipped({"META-INF/NOTICE": b"credit", "example/Reader.class": b"code"})
        data = zipped({"AndroidManifest.xml": MANIFEST, "classes.jar": inner,
                       "libs/helper.jar": inner, "META-INF/LICENSE.txt": b"terms"})
        classes, notices = {}, {}
        info = report.archive(data, "demo.aar", classes, notices, aar=True)
        self.assertEqual(len(classes), 2)
        self.assertEqual(len(notices), 3)
        self.assertEqual(notices["demo.aar!/libs/helper.jar!/META-INF/NOTICE"]["text"], "credit")
        self.assertEqual(info["nested"]["classes.jar"]["sha256"], report.digest(inner))
        self.assertEqual(info["manifest"], [
            {"tag": "uses-permission", "name": "example.permission.TEST", "maxSdkVersion": "28"},
            {"tag": "provider", "name": "example.Provider", "exported": "false"},
        ])

    @patch("report.references", return_value={"lint": ["java/io/File.exists"]})
    def test_tooling_is_inspected_separately(self, refs):
        tool = zipped({"Lint.class": b"tool", "NOTICE": b"tool credit"})
        data = zipped({"AndroidManifest.xml": MANIFEST, "classes.jar": zipped({"App.class": b"app"}),
                       "lint.jar": tool})
        classes, notices = {}, {}
        info = report.archive(data, "demo.aar", classes, notices, aar=True)
        refs.assert_called_once_with({"demo.aar!/lint.jar!/Lint.class": b"tool"})
        self.assertEqual(list(classes), ["demo.aar!/classes.jar!/App.class"])
        self.assertEqual(info["tooling"]["lint.jar"]["references"], refs.return_value)
        self.assertIn("demo.aar!/lint.jar!/NOTICE", notices)

    def test_uninspected_inputs_fail(self):
        for entries in ({"AndroidManifest.xml": MANIFEST},
                        {"AndroidManifest.xml": MANIFEST, "classes.jar": zipped({}), "jni/lib.so": b"native"}):
            with self.assertRaises(ValueError):
                report.archive(zipped(entries), "demo.aar", {}, {}, aar=True)
        with patch.object(report, "MAX_BYTES", 1), self.assertRaises(ValueError):
            report.archive(zipped({"big": b"xx"}), "demo.jar", {}, {})

    @patch("report.subprocess.run")
    def test_reference_filter_never_copies_literals_or_local_paths(self, run):
        run.return_value = subprocess.CompletedProcess([], 0, stdout="""
Classfile /tmp/0.class
   0: invokestatic #5    // Method android/util/Log.w:(Ljava/lang/String;)I
   5: ldc #6             // String // Method java/net/URL.SYNTH_PRIVATE:
   7: invokeinterface #7,  1  // InterfaceMethod java/lang/Runnable.run:()V
Classfile /tmp/1.class
   0: getfield #2        // Field text:Ljava/lang/String;
""", stderr="")
        classes = {"Example.class": b"one", "com/google/zxing/Result.class": b"two"}
        self.assertEqual(report.references(classes), {
            "Example.class": ["android/util/Log.w"], "com/google/zxing/Result.class": ["text"]})
        run.return_value.stdout = "Classfile /tmp/0.class\n"
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            report.references(classes)


if __name__ == "__main__":
    unittest.main()
