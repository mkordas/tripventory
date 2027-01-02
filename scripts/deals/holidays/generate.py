"""Generate offline date candidates with Python 3.12. Default is a read-only diff."""
import argparse
from datetime import date
import hashlib
import importlib.metadata as metadata
import json
from pathlib import Path
import warnings

import holidays

root = Path(__file__).resolve().parent
target = root.parents[2] / "composeApp/src/commonMain/composeResources/files/workdays"
regional = set("PL DE GB US ES PT IT FR AT CH CA AU BE NL IE CZ SK SE NO FI DK BR MX IN NZ".split())


def generate(first):
    assert holidays.__version__ == "0.111"
    countries = holidays.list_supported_countries(include_aliases=False)
    years = range(first - 1, first + 11)
    series, omitted, files = {}, {}, {}
    for country, subs in sorted(countries.items()):
        lines = []
        for sub in [""] + (sorted(subs) if country in regional else []):
            key = (country + "/" + sub).rstrip("/")
            try:
                with warnings.catch_warnings(record=True) as messages:
                    warnings.simplefilter("always")
                    nominal, combined = (holidays.country_holidays(
                        country, subdiv=sub or None, years=range(first - 2, first + 12),
                        observed=observed, expand=False, language="en_US"
                    ) for observed in (False, True))
                dates = sorted(d for d in set(nominal) | set(combined) if d.year in years)
                if not dates:
                    omitted[key] = "no entries"
                    continue
                counts = []
                for year in years:
                    days = [d for d in dates if d.year == year]
                    counts.append(len(days))
                    if not days:
                        continue
                    def kind(d):
                        if d not in nominal:
                            return "o"
                        if d not in combined:
                            return "n"
                        return "m" if nominal[d] != combined[d] else "p"
                    lines.append(f"{key}\t{year}\tprojected\t" +
                                 ",".join(d.strftime("%m%d") + kind(d) for d in days))
                series[key] = dict(counts=counts, warnings=sorted({str(m.message) for m in messages}))
            except (ValueError, NotImplementedError) as error:
                omitted[key] = str(error)
        if lines:
            files[country + ".tsv"] = "\n".join(lines) + "\n"
    assert all(min(series[c]["counts"]) for c in "PL DE GB US ES PT".split())
    files["official.tsv"] = (root / "official.tsv").read_text()
    for line in files["official.tsv"].splitlines():
        key, year, action, days, source = line.split("\t")
        assert action in ("replace", "add") and source and len(days.split(",")) >= (7 if action == "replace" else 1)
        for day in days.split(","):
            date.fromisoformat(year + day)
    country_count = len(files) - 1
    markets = set(series) | {line.split("\t")[0] for line in files["official.tsv"].splitlines()}
    files["markets.tsv"] = "\n".join(sorted(markets)) + "\n"
    manifest = dict(version=1, first=first, years=list(years), source="holidays-0.111",
                    countries=country_count, series=len(series), omitted=omitted,
                    rows=sum(sum(s["counts"][1:-1]) for s in series.values()),
                    sha256={k: hashlib.sha256(v.encode()).hexdigest() for k,v in files.items()},
                    coverage=series)
    return files, manifest


if __name__ == "__main__":
    options = argparse.ArgumentParser()
    options.add_argument("--first", type=int, default=date.today().year)
    options.add_argument("--write", action="store_true")
    args = options.parse_args()
    files, manifest = generate(args.first)
    print({k:v for k,v in manifest.items() if k not in ("coverage","sha256")})
    report = root / "coverage.json"
    old = json.loads(report.read_text()) if report.exists() else {}
    for key, counts in old.get("coverage", {}).items():
        for year, count in zip(old["years"], counts["counts"]):
            if count and year in manifest["years"]:
                assert manifest["coverage"][key]["counts"][manifest["years"].index(year)], (year,key)
    changes = [k for k,v in files.items() if not (target/k).exists() or (target/k).read_text()!=v]
    print("changed", len(changes), changes)
    if args.write:
        dist = metadata.distribution("holidays")
        license_file = next(dist.locate_file(p) for p in dist.files if str(p).endswith("/LICENSE"))
        target.mkdir(parents=True, exist_ok=True)
        (target/"LICENSE-holidays.txt").write_bytes(license_file.read_bytes())
        for key in changes:
            (target/key).write_text(files[key])
        report.write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + "\n")
