"""Stage only public travel headlines for the existing publisher-side Google cache.

Run on the release checkout, then use google_catalogue.py plan on the printed path.
Do not publish partial packs or enable automated results before attribution review.
"""
import csv
import json
from pathlib import Path

CAT = Path(__file__).resolve().parents[2] / "backend/src/main/resources/catalogue"
UNIT = CAT / "country-headlines-i18n" / "guide"


def main():
    UNIT.mkdir(parents=True, exist_ok=True)
    policy = UNIT / "translation-policy.json"
    if not policy.exists():
        policy.write_text(json.dumps({
            "context": "country-guide",
            "editorial": ["en"],
            "public_prefixes": ["guide.headline."],
            "attribution_ready": False,
        }, indent=2) + "\n", encoding="utf-8")
    with (CAT / "country-profile/essentials-core.tsv").open(encoding="utf-8") as source:
        rows = csv.DictReader(source, delimiter="\t")
        # Iceland has a separately maintained editorial translation in the UI.
        headlines = {row["map_key"]: row["headline"] for row in rows if row["map_key"] != "ISL"}
    lines = []
    for key, headline in sorted(headlines.items()):
        if not headline or any(ch in headline for ch in "\r\n\t<>\\"):
            raise ValueError(f"Review public headline for {key}")
        lines.append(f"guide.headline.{key}={headline}\n")
    (UNIT / "en.properties").write_text("".join(lines), encoding="utf-8")
    print(UNIT)


if __name__ == "__main__":
    main()
