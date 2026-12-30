#!/usr/bin/env python3
"""Names the rendered pictures by their content and writes the manifest. Usage: pack-craft.py RENDERED_DIR server-assets/craft"""
import hashlib
import json
import os
import sys

# Size of each craft in the film, in dp of a 360 dp wide frame. Gentle steps: an A380 is clearly larger without dwarfing a turboprop.
SPRITES = {
    "c172": 32, "c208": 34, "dhc6": 36, "atr72": 41, "dh8d": 42, "crj9": 42, "e190": 43, "a220": 44, "a320": 45, "b737": 45, "a321": 47,
    "b757": 48, "b767": 50, "b787": 53, "a330": 53, "a350": 55, "a340": 54, "b777": 56, "b747": 57, "a380": 60,
    "boat": 34, "catamaran": 42, "ship": 54, "helicopter": 46,
}
UNITS = {"helicopter": 1.58, "boat": 1.24, "catamaran": 1.30, "ship": 1.34}
TYPES = {
    "a220": "BCS1 BCS3", "a320": "A318 A319 A320 A19N A20N MC21 C919", "a321": "A321 A21N",
    "b737": "B731 B732 B733 B734 B735 B736 B737 B738 B739 B37M B38M B39M B3XM", "b757": "B752 B753 T204",
    "b767": "B762 B763 B764 A306 A30B A310", "a330": "A332 A333 A337 A338 A339", "a340": "A342 A343 A345 A346",
    "a350": "A359 A35K", "a380": "A388", "b747": "B741 B742 B743 B744 B748 B74S BLCF", "b777": "B772 B77L B773 B77W B778 B779",
    "b787": "B788 B789 B78X", "e190": "E170 E75S E75L E190 E195 E290 E295 SU95",
    "crj9": "CRJ1 CRJ2 CRJ7 CRJ9 CRJX E135 E145 F70 F100 B712 DC91 DC93 MD81 MD82 MD83 MD87 MD88 MD90 AR21",
    "atr72": "AT43 AT45 AT46 AT72 AT73 AT75 AT76 F50 F27 AN24 AN26 AN32 A140 MA60", "dh8d": "DH8A DH8B DH8C DH8D",
    "dhc6": "DHC6 BN2P BN2T L410 AN28 D228 DO28 SH33 SH36", "c208": "C208 PC12 PC6 DHC2 DHC3 TBM9", "c172": "C150 C152 C172 C182",
}
KINDS = {"LIGHT_PLANE": "dhc6", "TURBOPROP": "atr72", "PLANE": "a320", "WIDE_PLANE": "b777",
         "BOAT": "boat", "CATAMARAN": "catamaran", "SHIP": "ship", "HELICOPTER": "helicopter"}

source, target = sys.argv[1:3]
os.makedirs(target, exist_ok=True)
sprites, total = {}, 0
for key, dp in SPRITES.items():
    data = open(os.path.join(source, key + ".webp"), "rb").read()
    if len(data) > 40_000:
        sys.exit(f"{key} has {len(data)} bytes; the limit is 40000")
    name = f"{key}-{hashlib.sha256(data).hexdigest()[:12]}.webp"
    with open(os.path.join(target, name), "wb") as out:
        out.write(data)
    sprites[key] = {"file": name, "units": UNITS.get(key, 1.16), "dp": dp}
    total += len(data)
types = {t: key for key, all_types in TYPES.items() for t in all_types.split()}
with open(os.path.join(target, "manifest.json"), "w") as out:
    json.dump({"version": 1, "sprites": sprites, "types": dict(sorted(types.items())), "kinds": KINDS}, out, indent=1)
    out.write("\n")
stale = set(os.listdir(target)) - {s["file"] for s in sprites.values()} - {"manifest.json", "README.md"}
print(len(sprites), "pictures,", total, "bytes; stale files to delete:", sorted(stale))
