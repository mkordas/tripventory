import csv
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from mobile_approvals import HEADER, DECISIONS, controls, read

NOW = datetime(2027, 1, 1, tzinfo=timezone.utc)
ROW = ("AIRALO,TEST,PL,WEB,SABA,TEST/SABA/EXAMPLE,https://airalo.example/test?sig=AB%2FC%3D&lang=pl,"
       "1,3,true,1234,PLN,2027-01-02T00:00:00Z,2027-01-05T00:00:00Z,2027-01-04T00:00:00Z,"
       "2027-01-06T00:00:00Z").split(",")


def preflight(row, reviewed=ROW, rights=("EXAMPLE", "yes", "yes", "no")):
    with tempfile.TemporaryDirectory() as directory:
        def load(name, header, values):
            path = Path(directory) / name
            with path.open("w", newline="") as stream:
                csv.writer(stream).writerows([header, values])
            return read(path, header)
        return controls(load("candidate", HEADER, row),
                        load("review", HEADER + DECISIONS, reviewed + list(rights)), NOW)


class ApprovalTest(unittest.TestCase):
    def test_scoped_pins(self):
        output = preflight(ROW)
        self.assertIn("ENABLED=false\n", output)
        self.assertIn("PRICES=AIRALO.PL.WEB/TEST\n", output)
        self.assertIn("REPEATABLE=\n", output)
        self.assertNotIn("AB%2F", output)
        self.assertIn("APPROVALS=bfb38881e38fcca615efecdeb02fc73c0d58c059df02b661b7a62180cf47b4fb\n", output)

    def test_link_only(self):
        row = ROW.copy()
        row[0], row[3], row[6] = "MOBIMATTER", "IOS", "https://mobi.example/test"
        row[7:13] = [""] * 6
        output = preflight(row, row, ("EXAMPLE", "yes", "no", "no"))
        self.assertIn("HOSTS=MOBIMATTER.PL.IOS=mobi.example", output)
        self.assertIn("PRICES=\n", output)

    def test_independent_approval(self):
        for i in range(len(ROW)):
            with self.subTest(field=HEADER[i]), self.assertRaises(ValueError):
                preflight(ROW[:i] + [ROW[i] + "X"] + ROW[i+1:])
        for rights in (("TEST", "no", "yes", "no"), ("TEST", "yes", "no", "no")):
            with self.assertRaises(ValueError):
                preflight(ROW, rights=rights)

    def test_invalid_even_if_matching(self):
        for i, value in [(4, "BES"), (4, "BONAIRE"), (5, "TEST/BONAIRE/EXAMPLE"),
                         (6, ROW[6] + "&sig=B"), (6, ROW[6] + "#x"), (13, "2027-01-01T00:00:00Z")]:
            row = ROW.copy()
            row[i] = value
            with self.subTest(value=value), self.assertRaises(ValueError):
                preflight(row, row)


if __name__ == "__main__":
    unittest.main()
