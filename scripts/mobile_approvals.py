"""Offline preflight. Compare a candidate with independent human decisions, never a feed."""
import argparse
import csv
import hashlib
import re
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

HEADER = "partner,sku,market,channel,keys,evidence,url,gb,days,hotspot,minor,currency,priceUntil,linkUntil,coverageUntil,availableUntil".split(",")
DECISIONS = ["reviewRef", "linkApproved", "priceApproved", "repeatApproved"]
IDENT = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,100}")
KEYS = Path(__file__).resolve().parents[1] / "backend/src/main/resources/catalogue/country-profile/essentials-core.tsv"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read(path, header):
    require(path.stat().st_size <= 1_000_000, "file too large")
    with path.open(encoding="utf-8-sig", newline="") as src:
        rows = csv.reader(src, strict=True)
        require(next(rows, None) == header, "check header")
        result = {}
        for row in rows:
            require(len(row) == len(header) and all("\0" not in v for v in row), "invalid fields")
            key = row[0], row[1], row[3]
            require(key not in result, "duplicate partner, SKU and channel")
            result[key] = row
        require(0 < len(result) <= 2000, "invalid row count")
        return result


def digest(value):
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def controls(candidate, decisions, now):
    with KEYS.open(encoding="utf-8") as src:
        keys = {line.split("\t")[0] for line in src} - {"map_key", "BES", ""}
    require(candidate.keys() == decisions.keys(), "review and candidate product sets differ")
    out = {k: set() for k in ("HOSTS", "PARAMETERS", "DESTINATIONS", "APPROVALS", "PRICES", "REPEATABLE")}
    for n, (key, row) in enumerate(candidate.items(), 2):
        def check(ok, field):
            require(ok, f"record {n}: check {field}")

        decision = decisions[key]
        check(decision[:16] == row, "exact match against review")
        ref, link, price, repeat = decision[16:]
        check(IDENT.fullmatch(ref) and link == "yes" and price in ("yes", "no") and repeat in ("yes", "no"), "rights")
        partner, sku, channel = key
        check(partner in ("AIRALO", "MOBIMATTER") and IDENT.fullmatch(sku) and row[2] == "PL"
              and channel in ("WEB", "IOS", "ANDROID"), "scope")
        scope = f"{partner}.PL.{channel}"
        product = f"{scope}/{sku}"
        places, proofs = row[4].split("|"), row[5].split("|")
        check(len(places) == len(set(places)) == len(proofs), "territories")
        for place, proof in zip(places, proofs):
            prefix = f"{sku}/{place}/"
            check(place in keys and proof.startswith(prefix) and IDENT.fullmatch(proof[len(prefix):]), "coverage proof")
        raw = row[6]
        check(re.fullmatch(r"https://[!-~]{1,2040}", raw) and "#" not in raw and "\\" not in raw
              and not re.search(r"%(?![0-9A-Fa-f]{2})", raw), "URL")
        url = urlsplit(raw)
        check(url.hostname == url.netloc and re.fullmatch(r"[a-z0-9.-]+", url.netloc)
              and len(url.path) > 1 and not url.path.startswith("//") and not raw.endswith("?"), "destination")
        out["HOSTS"].add(f"{scope}={url.netloc}")
        params = [p.split("=")[0] for p in url.query.split("&")] if url.query else []
        check(len(params) == len(set(params)), "duplicate parameter")
        for param in params:
            check(re.fullmatch(r"[a-zA-Z0-9_~-]+", param), "parameter")
            out["PARAMETERS"].add(f"{scope}={param}")
        out["DESTINATIONS"].add(f"{product}={digest(raw)}")
        pin = digest("\0".join(row))
        out["APPROVALS"].add(pin)
        check(row[9] in ("", "true", "false"), "hotspot")
        if row[7] or row[8]:
            for value, maximum in zip(row[7:9], (1000, 365)):
                check(re.fullmatch("[0-9]{1,4}", value) and 1 <= int(value) <= maximum, "allowance")
        else:
            check(repeat == price == "no" and not row[9], "link only")
        if repeat == "yes":
            out["REPEATABLE"].add(pin)
        if price == "yes":
            check(re.fullmatch("[0-9]{1,13}", row[10]) and 1 <= int(row[10]) <= 10**12
                  and re.fullmatch("[A-Z]{3}", row[11]), "retail price")
            out["PRICES"].add(product)
        else:
            check(not any(row[10:13]), "remove unauthorized quote")
        for value in row[12 if price == "yes" else 13:]:
            check(re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ", value)
                  and datetime.fromisoformat(value[:-1] + "+00:00") > now, "expiry")
    return "TRIPVENTORY_MOBILE_ENABLED=false\n" + "".join(
        f"TRIPVENTORY_MOBILE_{k}={','.join(sorted(v))}\n" for k, v in out.items()
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("candidate", "review", "output"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    try:
        result = controls(read(args.candidate, HEADER), read(args.review, HEADER + DECISIONS), datetime.now(timezone.utc))
        with args.output.open("x", encoding="utf-8") as target:
            target.write(result)
    except (OSError, ValueError, csv.Error) as error:
        parser.exit(1, (str(error) if type(error) is ValueError and str(error).startswith("record ") else
                        "Preflight failed. Check files, headers, dates, duplicates and output path.") + "\n")
