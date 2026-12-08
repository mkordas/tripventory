#!/usr/bin/env bash
# Offline source for the local demo's city search: the GeoNames "cities500" extract (about 235,000 places with at least 500 residents,
# every settlement most travellers will ever type) taken from the MIT-licensed `geonamescache` wheel on PyPI, so it works when
# download.geonames.org is blocked. Data (c) GeoNames, CC BY 4.0, snapshot of 2020-02-02. Sourced by scripts/run-local-demo.sh.
#
#   geonames_offline_prepare <dir>    writes <dir>/cities500.zip and <dir>/countryInfo.txt in the GeoNames dump format the importer reads

GEONAMESCACHE_VERSION="3.0.2"
GEONAMESCACHE_SHA256="b830e8942f2d58c7e68782dcf4dff2ffe8c4104a35ee881ed1ad4023cefcdba4"

geonames_offline_prepare() {
  local dir="$1" tmp
  have python3 || die "python3 is needed for the offline city list (or make download.geonames.org reachable)."
  tmp="$(mktemp -d)"
  echo "Fetching the offline city list (geonamescache $GEONAMESCACHE_VERSION from PyPI, one-time, about 35 MB) ..."
  python3 -m pip download "geonamescache==$GEONAMESCACHE_VERSION" --no-deps --quiet -d "$tmp" || { rm -rf "$tmp"; die "Could not download geonamescache from PyPI."; }
  python3 -I - "$tmp" "$dir" "$GEONAMESCACHE_SHA256" <<'PY' || { rm -rf "$tmp"; die "Could not convert the offline city list."; }
import glob, hashlib, json, sys, zipfile
tmp, out, want = sys.argv[1], sys.argv[2], sys.argv[3]
wheel = glob.glob(tmp + "/geonamescache-*.whl")[0]
digest = hashlib.sha256(open(wheel, "rb").read()).hexdigest()
if digest != want:
    sys.exit("geonamescache checksum mismatch: " + digest)
z = zipfile.ZipFile(wheel)
cities = json.loads(z.read("geonamescache/data/cities500.json"))
countries = json.loads(z.read("geonamescache/data/countries.json"))
def clean(v):
    return str(v if v is not None else "").replace("\t", " ").replace("\n", " ")
with zipfile.ZipFile(out + "/cities500.zip", "w", zipfile.ZIP_DEFLATED) as zo:
    rows = []
    for c in cities.values():
        rows.append("\t".join([
            str(c["geonameid"]), clean(c["name"]), clean(c["name"]), ",".join(clean(a) for a in c.get("alternatenames", [])),
            str(c["latitude"]), str(c["longitude"]), "P", "PPL", clean(c.get("countrycode")), "", clean(c.get("admin1code")), "", "", "",
            str(c.get("population") or 0), "", "", clean(c.get("timezone")), "2020-02-02"]))
    zo.writestr("cities500.txt", "\n".join(rows) + "\n")
with open(out + "/countryInfo.txt", "w", encoding="utf-8") as f:
    f.write("#ISO\tISO3\tISO-Numeric\tfips\tCountry\tCapital\tArea\tPopulation\tContinent\ttld\tCurrencyCode\tCurrencyName\tPhone\tPostal\tRegex\tLanguages\tgeonameid\tneighbours\tEquivalentFipsCode\n")
    for c in countries.values():
        f.write("\t".join([c["iso"], c["iso3"], str(c.get("isonumeric", "")), clean(c.get("fips")), clean(c["name"]), clean(c.get("capital")),
            str(c.get("areakm2", "")), str(c.get("population", "")), clean(c.get("continentcode")), clean(c.get("tld")), clean(c.get("currencycode")),
            clean(c.get("currencyname")), clean(c.get("phone")), "", "", clean(c.get("languages")), str(c["geonameid"]), clean(c.get("neighbours")), ""]) + "\n")
print("Offline city list ready:", len(cities), "places,", len(countries), "countries")
PY
  rm -rf "$tmp"
}
