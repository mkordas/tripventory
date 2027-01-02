#!/usr/bin/env python3
"""Writes the offline place index of the Timeline film from reviewed catalogue files. Offline: no request is made.

Usage: scripts/timeline/places-index.py --geonames-wheel geonamescache-3.0.2-py3-none-any.whl [--check]

UNESCO points are locators, not boundaries, so the app only ever suggests them. City points come from the wheel that
scripts/resolve_city_set_geonames.py pins; names follow the catalogue, with Polish exonyms for well-known cities.
"""
import argparse, collections, csv, hashlib, io, json, pathlib, sys, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
CATALOGUE = ROOT / "backend/src/main/resources/catalogue"
TARGET = ROOT / "composeApp/src/commonMain/composeResources/files/timeline"
WHEEL_SHA256 = "b830e8942f2d58c7e68782dcf4dff2ffe8c4104a35ee881ed1ad4023cefcdba4"
LOCALES = ["en", "pl", "de", "es", "fr", "it", "pt"]
SETS = [("islands", "I"), ("national-parks", "P"), ("world-icons-250", "S"), ("waterfalls-caves-deserts", "S"), ("peaks-volcanoes", "S")]
PL = dict(x.split("=") for x in """London=Londyn|Edinburgh=Edynburg|Paris=Paryż|Nice=Nicea|Lyon=Lyon|Marseille=Marsylia|Rome=Rzym|Venice=Wenecja|Florence=Florencja|Milan=Mediolan|Naples=Neapol|Turin=Turyn|Verona=Werona|Bologna=Bolonia|Genoa=Genua|Siena=Siena|Vienna=Wiedeń|Prague=Praga|Budapest=Budapeszt|Munich=Monachium|Cologne=Kolonia|Dresden=Drezno|Brussels=Bruksela|Bruges=Brugia|Ghent=Gandawa|Antwerp=Antwerpia|Copenhagen=Kopenhaga|Stockholm=Sztokholm|Gothenburg=Göteborg|Lisbon=Lizbona|Madrid=Madryt|Barcelona=Barcelona|Seville=Sewilla|Valencia=Walencja|Granada=Grenada|Córdoba=Kordoba|Cordoba=Kordoba|Athens=Ateny|Thessaloniki=Saloniki|Istanbul=Stambuł|Ankara=Ankara|Warsaw=Warszawa|Krakow=Kraków|Kraków=Kraków|Gdansk=Gdańsk|Wroclaw=Wrocław|Lviv=Lwów|Kyiv=Kijów|Vilnius=Wilno|Bucharest=Bukareszt|Sofia=Sofia|Belgrade=Belgrad|Sarajevo=Sarajewo|Zagreb=Zagrzeb|Ljubljana=Lublana|Bratislava=Bratysława|Zurich=Zurych|Zürich=Zurych|Geneva=Genewa|Bern=Berno|Lucerne=Lucerna|Basel=Bazylea|Luxembourg=Luksemburg|Moscow=Moskwa|Saint Petersburg=Petersburg|Tbilisi=Tbilisi|Yerevan=Erywań|Jerusalem=Jerozolima|Tel Aviv=Tel Awiw|Cairo=Kair|Alexandria=Aleksandria|Marrakesh=Marrakesz|Marrakech=Marrakesz|Tunis=Tunis|Algiers=Algier|Beijing=Pekin|Shanghai=Szanghaj|Tokyo=Tokio|Kyoto=Kioto|Seoul=Seul|Bangkok=Bangkok|Hanoi=Hanoi|Singapore=Singapur|Delhi=Delhi|New Delhi=Nowe Delhi|Mumbai=Mumbaj|Kathmandu=Katmandu|Damascus=Damaszek|Baghdad=Bagdad|Tehran=Teheran|Isfahan=Isfahan|Dubai=Dubaj|Abu Dhabi=Abu Zabi|New York=Nowy Jork|New York City=Nowy Jork|Washington=Waszyngton|New Orleans=Nowy Orlean|Mexico City=Meksyk|Havana=Hawana|Cape Town=Kapsztad|Nicosia=Nikozja|Valletta=Valletta|Reykjavik=Reykjavík|Reykjavík=Reykjavík|Rio de Janeiro=Rio de Janeiro|Vatican City=Watykan|Monaco=Monako|San Marino=San Marino|Nuremberg=Norymberga|Leipzig=Lipsk|Salzburg=Salzburg|The Hague=Haga|Chisinau=Kiszyniów|Tashkent=Taszkent|Samarkand=Samarkanda|Bukhara=Buchara|Khiva=Chiwa""".split("|"))


def rows(path):
    lines = [l for l in (CATALOGUE / path).read_text("utf-8").splitlines() if l.strip() and not l.startswith("#")]
    return list(csv.DictReader(lines, delimiter="\t", quoting=csv.QUOTE_NONE))


def properties(path):
    return dict(l.split("=", 1) for l in (CATALOGUE / path).read_text("utf-8").splitlines() if "=" in l and not l.startswith("#"))


def build(wheel):
    data = pathlib.Path(wheel).read_bytes()
    if hashlib.sha256(data).hexdigest() != WHEEL_SHA256:
        sys.exit("Unexpected GeoNames wheel")
    archive = zipfile.ZipFile(io.BytesIO(data))
    cities = json.loads(archive.read(next(n for n in archive.namelist() if n.endswith("/cities500.json"))))
    index, names = [], {l: {} for l in LOCALES}

    def add(key, kind, countries, points, label):
        index.append((key, kind, countries, ";".join(f"{float(a):.5f}".rstrip("0").rstrip(".") + "," + f"{float(b):.5f}".rstrip("0").rstrip(".") for a, b in points)))
        for locale in LOCALES:
            names[locale][key] = label(locale)

    missing = []
    seen = set()
    for source in ("world-capitals.tsv", "top-cities.tsv"):
        for row in rows("sets/" + source):
            iso, name, gid = list(row.values())[:3]
            if gid in seen: continue
            seen.add(gid)
            city = cities.get(gid)
            if not city:
                missing.append(name); continue
            add("g" + gid, "C", iso, [(city["latitude"], city["longitude"])], lambda l, n=name: PL.get(n, n) if l == "pl" else n)
    sights = {l: properties(f"sets-i18n/{l}.properties") for l in LOCALES}
    # A sight that is a UNESCO property is listed once, as the property.
    mapped = {list(r.values())[0] for r in rows("sets/unesco-curated-map.tsv")} | {list(r.values())[1] for r in rows("sets/unesco-curated-map.tsv")}
    taken = set()
    for file, kind in SETS:
        for row in rows(f"sets/{file}.tsv"):
            slug = row["slug"]
            if slug in taken or (slug in mapped and kind != "I"): continue
            taken.add(slug)
            if f"{slug}.name" not in sights["en"]: sys.exit(f"No name for {slug}")
            add("s" + slug, kind, row["countries"], [(row["latitude"], row["longitude"])], lambda l, s=slug: sights[l].get(f"{s}.name", sights["en"][f"{s}.name"]))
    points = collections.defaultdict(list)
    for row in rows("sets/unesco-components.tsv"):
        points[row["unesco_ref"]].append((row["latitude"], row["longitude"]))
    heritage = {l: properties(f"sets/unesco-i18n/{l}.properties") for l in LOCALES}
    for row in rows("sets/unesco-sites.tsv"):
        ref = row["unesco_ref"]
        places = points.get(ref) or ([(row["latitude"], row["longitude"])] if row["latitude"] else [])
        if places:
            add("u" + ref, "U", row["country_codes"], list(dict.fromkeys(places)), lambda l, r=ref: heritage[l].get(f"unesco.{r}.name") or heritage["en"][f"unesco.{r}.name"])
    if missing: print("No point for: " + ", ".join(missing), file=sys.stderr)
    files = {"places.tsv": "# Generated by scripts/timeline/places-index.py. UNESCO DataHub CC BY-SA 4.0, GeoNames CC BY 4.0, Tripventory sets.\n" + "".join("\t".join(r) + "\n" for r in index)}
    for locale in LOCALES:
        files[f"names-{locale}.tsv"] = "".join(f"{key}\t{name}\n" for key, name in names[locale].items() if locale == "en" or name != names["en"][key])
    return files


parser = argparse.ArgumentParser()
parser.add_argument("--geonames-wheel", required=True)
parser.add_argument("--check", action="store_true")
options = parser.parse_args()
for name, text in build(options.geonames_wheel).items():
    if "\t" not in text or len(text.encode()) >= 512 * 1024: sys.exit(f"Bad size: {name}")
    target = TARGET / name
    if options.check:
        if target.read_text("utf-8") != text: sys.exit(f"Stale: {name}")
    else:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, "utf-8")
