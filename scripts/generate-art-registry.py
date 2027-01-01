#!/usr/bin/env python3
"""Deterministic generator and verifier for the Living Atlas place-art registry, briefs, and shard plan (TV-812).

Contract: docs/architecture/EXPLORE_ARCHITECTURE.md#registry-and-briefs
Usage:
    python3 scripts/generate-art-registry.py           # regenerate manifest, aliases, registry & briefs
    python3 scripts/generate-art-registry.py --check   # verify bijection, bounds, briefs & determinism offline
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import pathlib
import re
import sys
import shutil
import subprocess
import tempfile
import urllib.parse
import unicodedata
from dataclasses import asdict, dataclass
from datetime import date

ROOT = pathlib.Path(__file__).resolve().parents[1]
CATALOGUE_DIR = ROOT / "backend/src/main/resources/catalogue"
SETS_DIR = CATALOGUE_DIR / "sets"
ART_DIR = ROOT / "catalogue-art"
REGISTRY_DIR = ART_DIR / "registry"
BRIEFS_DIR = ART_DIR / "briefs"
MANIFEST_PATH = ART_DIR / "manifest.json"
ALIASES_PATH = ART_DIR / "aliases.tsv"
UNESCO_METADATA_PATH = ART_DIR / "unesco-metadata.tsv"

MAX_SHARD_SIZE = 45
MAX_FILE_BYTES = 524_288

# Fixed 12-hue atlas accent palette (frozen by TV-890; referenced by brief `accents` column -> t-a1 / t-a2).
ATLAS_PALETTE = (
    "ochre",
    "terracotta",
    "crimson",
    "amber",
    "olive",
    "forest",
    "teal",
    "cobalt",
    "slate",
    "plum",
    "copper",
    "ice",
)
ATLAS_PALETTE_SET = frozenset(ATLAS_PALETTE)

# Structural tokens from EXPLORE_ARCHITECTURE.md#asset-format.
SVG_TOKENS = ("t-ink", "t-shade", "t-mid", "t-light", "t-paper", "t-a1", "t-a2", "t-foliage", "t-brick")

VALID_STATUSES = frozenset({"BRIEFED", "DRAWN", "REVIEWED", "REJECTED"})
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
REFERENCE_RE = re.compile(r"^https://\S+\s+\([^()]+\)$")

SHARD_GROUPS = (
    ("non-unesco", 8),
    ("unesco-natural", 6),
    ("unesco-cultural", 26),
)
# Shards added later go last, so every earlier shard keeps its pack number.
ADDED_SHARDS = tuple(f"non-unesco/{i:02d}" for i in range(9, 16))

SHARD_TICKETS = {
    **{f"non-unesco/{i:02d}": f"TV-{836 + i}" for i in range(1, 9)},
    # Rivers and lakes: one follow-up ticket draws all seven shards.
    **{f"non-unesco/{i:02d}": "TV-1298" for i in range(9, 16)},
    **{f"unesco-cultural/{i:02d}": f"TV-{844 + i}" for i in range(1, 19)},
    **{f"unesco-natural/{i:02d}": f"TV-{862 + i}" for i in range(1, 7)},
    **{f"unesco-cultural/{i:02d}": f"TV-{853 + i}" for i in range(19, 27)},
}

# 24 golden places spanning every category and the hardest look-alike families (TV-890; confirmed in TV-871).
GOLDEN_ART_KEYS = (
    "sight-eiffel-tower",
    "sight-cologne-cathedral",
    "sight-notre-dame-paris",
    "sight-sagrada-familia",
    "sight-colosseum",
    "sight-acropolis",
    "sight-machu-picchu",
    "sight-petra",
    "sight-taj-mahal",
    "sight-angkor-wat",
    "sight-dubrovnik-old-town",
    "sight-prague-castle",
    "sight-matterhorn",
    "sight-fuji",
    "sight-iguazu-falls",
    "sight-victoria-falls",
    "sight-grand-canyon",
    "sight-ha-long-bay",
    "sight-uluru",
    "sight-skocjan-caves",
    "sight-yosemite",
    "sight-santorini",
    "unesco-1363",
    "unesco-1194",
)
GOLDEN_SET = frozenset(GOLDEN_ART_KEYS)
GOLDEN_COMPOSITIONS = json.loads((ROOT / "scripts/golden-icon-compositions.json").read_text(encoding="utf-8"))
if set(GOLDEN_COMPOSITIONS) != GOLDEN_SET:
    raise ValueError("Golden composition defaults must cover exactly the golden set")
SERIAL_COMPONENT_CANDIDATES = json.loads((ROOT / "scripts/serial-component-candidates.json").read_text(encoding="utf-8"))

# Hand-curated brief overrides for the 24 golden places (and signature subjects).
CURATED_BRIEF_OVERRIDES: dict[str, dict[str, str]] = {
    "sight-eiffel-tower": {
        "viewpoint": "straight-on low-angle front elevation",
        "must_show_features": "tapering iron lattice silhouette|wide semicircular base arch|three stepped observation decks|needle spire at summit",
        "accents": "slate|copper",
        "notes": "Golden set (lattice tower). Keep open truss voids legible at 24 dp.",
    },
    "sight-cologne-cathedral": {
        "viewpoint": "three-quarter west front elevation",
        "must_show_features": "twin openwork Gothic spires|deeply recessed triple west portals|steep nave roofline|pointed lancet rose-bay window",
        "accents": "slate|amber",
        "notes": "Golden set (Gothic cathedral family). Twin pierced spires distinguish it from Notre-Dame de Paris.",
    },
    "sight-notre-dame-paris": {
        "viewpoint": "frontal west facade elevation",
        "must_show_features": "twin flat-topped square bell towers|central circular rose window|three pointed arched west portals|slender central crossing fleche",
        "accents": "ochre|slate",
        "notes": "Golden set (Gothic cathedral family). Flat-topped twin towers and rose window distinguish it from Cologne.",
    },
    "sight-sagrada-familia": {
        "viewpoint": "frontal Nativity facade elevation",
        "must_show_features": "cluster of tall perforated spindle towers|sculpted organic gabled portals|rising central crossing lantern|parabolic modernist finials",
        "accents": "ochre|terracotta",
        "notes": "Golden set (modernist basilica spires). Perforated tapered towers must read clearly at 24 dp.",
    },
    "sight-colosseum": {
        "viewpoint": "three-quarter exterior showing the broken outer ring",
        "must_show_features": "broken elliptical amphitheatre outer wall|three arched tiers below a solid attic level|stepped break in the outer ring",
        "accents": "ochre|terracotta",
        "notes": "Editorial icon concept: 24 dp: asymmetric elliptical wall and stepped broken edge; 48 dp: simplify three arcade bands and solid attic band. Depict surviving architecture, not invented historical scenes.",
    },
    "sight-acropolis": {
        "viewpoint": "elevated three-quarter hillside view",
        "must_show_features": "Parthenon Doric colonnade and pediment|steep rocky limestone citadel outcrop|fortified retaining walls along cliff|open ruined roof profile",
        "accents": "ochre|cobalt",
        "notes": "Golden set (hilltop temple ruin). Combine rock cliff base with Parthenon temple silhouette.",
    },
    "sight-machu-picchu": {
        "viewpoint": "classic saddle overlook toward Huayna Picchu",
        "must_show_features": "stepped Inca agricultural terraces|roofless dry-stone ruins|steep Huayna Picchu peak behind",
        "accents": "forest|olive",
        "notes": "Editorial icon concept: 24 dp: Huayna Picchu peak paired with a stepped terrace base; 48 dp: add roofless walls, no invented roof cluster. Respect Inca heritage; use surviving forms rather than speculative reconstruction.",
    },
    "sight-petra": {
        "viewpoint": "narrow Siq canyon approach facing Al-Khazneh",
        "must_show_features": "Al-Khazneh rock-cut classical facade|broken pediment with central tholos urn|Corinthian columns carved into sheer cliff|framing rose-red sandstone canyon walls",
        "accents": "terracotta|ochre",
        "notes": "Golden set (rock-cut monument). Frame the Treasury facade between tight vertical cliff edges.",
    },
    "sight-taj-mahal": {
        "viewpoint": "symmetrical frontal reflecting-pool axis",
        "must_show_features": "central white marble onion dome|four slender corner minarets|grand pointed central iwan arch|flanking stacked arched alcoves",
        "accents": "ice|teal",
        "notes": "Golden set (domed mausoleum). Preserve strict bilateral symmetry and four distinct minarets.",
    },
    "sight-angkor-wat": {
        "viewpoint": "frontal causeway reflection elevation",
        "must_show_features": "five lotus-bud prang towers in quincunx profile|long stepped cruciform gallery base|corbelled sandstone colonnade|horizontal reflecting moat line",
        "accents": "ochre|forest",
        "notes": "Golden set (stepped temple complex). Five-tower lotus silhouette is the defining glyph.",
    },
    "sight-dubrovnik-old-town": {
        "viewpoint": "elevated coastal bastion panorama",
        "must_show_features": "thick seaside limestone fortifications|clustered terracotta pitched rooftops|circular Minceta corner bastion tower|Adriatic headland meeting sea",
        "accents": "terracotta|cobalt",
        "notes": "Golden set (walled coastal old town). Contrast stone sea wall with terracotta roof cluster.",
    },
    "sight-prague-castle": {
        "viewpoint": "riverbank low-angle skyline elevation",
        "must_show_features": "twin spires of St. Vitus Cathedral rising above ridge|long horizontal palace facade below|sloping terraced hillside|foreground river bridge arch hint",
        "accents": "terracotta|copper",
        "notes": "Golden set (hilltop historic centre). St. Vitus spires crowning the long palace ridge define the skyline.",
    },
    "sight-matterhorn": {
        "viewpoint": "classic Zermatt mountain profile",
        "must_show_features": "asymmetric pointed mountain horn with sweeping ridge|steep dark rock face contrasting with snow",
        "accents": "slate|ice",
        "notes": "Editorial icon concept: 24 dp: one asymmetric mountain horn; 48 dp: add the steep dark face and snow contrast. Keep distant ridges out. Keep the scene natural; do not imply a particular climbing route.",
    },
    "sight-fuji": {
        "viewpoint": "distant lakeside frontal silhouette",
        "must_show_features": "broad symmetrical volcanic stratocone|flat truncated crater rim|scalloped white snowcap mantle|calm foreground lake reflection",
        "accents": "cobalt|ice",
        "notes": "Golden set (volcanic cone). Ultra-clean symmetrical cone and snow mantle must hold at 24 dp.",
    },
    "sight-iguazu-falls": {
        "viewpoint": "elevated rim panorama over Devil's Throat",
        "must_show_features": "semicircular curtain of multiple stepped cascades|dark basalt cliff ledges between drops|rising mist plume in gorge|lush subtropical rainforest canopy rim",
        "accents": "teal|forest",
        "notes": "Golden set (multi-tier waterfall). Show multiple parallel water curtains rather than a single drop.",
    },
    "sight-victoria-falls": {
        "viewpoint": "opposite gorge rim frontal elevation",
        "must_show_features": "wide unbroken horizontal basalt chasm lip|sheer vertical sheet of falling Zambezi water|billowing smoke-like spray cloud above|narrow zig-zag gorge foreground",
        "accents": "teal|forest",
        "notes": "Golden set (wide cataract). Wide straight chasm lip and dense spray column distinguish it from Iguazu.",
    },
    "sight-grand-canyon": {
        "viewpoint": "elevated South Rim overlook",
        "must_show_features": "deep V-shaped terraced canyon gorge|horizontal banded red-rock strata walls|stepped central buttes and mesas|winding Colorado River ribbon far below",
        "accents": "terracotta|ochre",
        "notes": "Golden set (canyon). Horizontal geological strata bands are essential at ICON and PLATE.",
    },
    "sight-ha-long-bay": {
        "viewpoint": "low maritime horizon view across bay",
        "must_show_features": "steep vegetated limestone karst pillars|clustered sea stacks receding in depth|calm emerald bay water|traditional junk sail silhouette scale cue",
        "accents": "teal|forest",
        "notes": "Golden set (karst seascape). Steep vertical karst cones rising straight from water define the glyph.",
    },
    "sight-uluru": {
        "viewpoint": "low desert plain three-quarter profile",
        "must_show_features": "massive flat-topped sandstone monolith|vertical weathered ribs and fissures|abrupt rise from flat red desert plain|sparse spinifex scrub foreground",
        "accents": "terracotta|ochre",
        "notes": "Golden set (desert monolith). Long low whaleback profile rising cleanly from flat horizon.",
    },
    "sight-skocjan-caves": {
        "viewpoint": "interior cavern gallery looking toward bridge",
        "must_show_features": "vaulted underground limestone canyon arch|hanging stalactites and rimstone terraces|subterranean river gorge below|slender high footbridge spanning chasm",
        "accents": "plum|teal",
        "notes": "Golden set (limestone cave). Underground canyon arch with high span bridge creates an unmistakable silhouette.",
    },
    "sight-yosemite": {
        "viewpoint": "Half Dome profile above Yosemite Valley",
        "must_show_features": "distinctive sheared Half Dome granite silhouette|low pine-forested valley foreground",
        "accents": "slate|forest",
        "notes": "Editorial icon concept: 24 dp: Half Dome alone is the unmistakable silhouette. 48 dp: a few pine shapes below. Do not assemble multiple distant landmarks. Use the natural profile without claiming an exact photographic viewpoint.",
    },
    "sight-santorini": {
        "viewpoint": "wide view across volcanic caldera toward inhabited cliff",
        "must_show_features": "steep dark volcanic caldera cliff|white settlement ribbon along the cliff rim|deep Aegean water below",
        "accents": "cobalt|terracotta",
        "notes": "Editorial icon concept: 24 dp: sweeping cliff profile with a white settlement ribbon. 48 dp: add a sea band. Oia alone owns the prominent close-up dome motif. Use a generalized caldera landscape, not an asserted exact panorama.",
    },
    "unesco-1363": {
        "viewpoint": "low shoreline three-quarter elevation",
        "must_show_features": "thatched prehistoric timber stilt house|cluster of vertical wooden piles in lake water|timber walkway plank to shore|distant alpine mountain ridge backdrop",
        "accents": "ochre|teal",
        "notes": "Golden set (serial property motif, 111 components). Representative motif: reconstructed Alpine lake pile dwelling on wooden stilts.",
    },
    "unesco-1194": {
        "viewpoint": "elevated view of a documented Subak rice-terrace component",
        "must_show_features": "curving stepped rice terrace contours|small irrigation water channel",
        "accents": "olive|forest",
        "notes": "Editorial icon concept: 24 dp: one layered terrace silhouette; 48 dp: emphasize water channels. A temple may only appear at PLATE if documented in the selected component and view. Respect living religious and agricultural practices; select a documented component before READY.",
    },
}

# Additional place-specific drafts; factual approval still requires independent review.
DRAFT_BRIEF_OVERRIDES = {
    "sight-park-guell": {
        "viewpoint": "terrace-level view of serpentine bench",
        "must_show_features": "serpentine Gaudi mosaic bench silhouette|broken ceramic mosaic pattern",
        "accents": "teal|amber",
        "notes": "Editorial icon concept: 24 dp: one sinuous bench curve; 48 dp: a few mosaic fragments. The terrace or gatehouse is optional at PLATE only. Use original stylization, not a traced decorative design.",
    },
    "sight-santorini-oia": {
        "viewpoint": "close-up of a blue-domed church amid white stepped houses",
        "must_show_features": "cobalt-blue church dome|white stepped Cycladic houses",
        "accents": "cobalt|ice",
        "notes": "Editorial icon concept: 24 dp: dome and white stepped building silhouette; 48 dp: a little adjacent architecture. Do not duplicate the island-wide cliff view. Respect the religious site; omit sacred symbols unless verified.",
    },
    "sight-easter-island": {
        "viewpoint": "wide Rapa Nui coastal landscape with foreground moai",
        "must_show_features": "recognizable foreground moai silhouette|grassy volcanic coastline|Pacific horizon",
        "accents": "teal|cobalt",
        "notes": "Editorial icon concept: 24 dp: one moai dominates against a low land profile; 48 dp: add sea and headland. Keep the separately mapped moai site distinct by making the island landscape the secondary association. Treat Rapa Nui ancestral monuments respectfully; verify local cultural guidance before production.",
    },
    "sight-bwindi": {
        "viewpoint": "forest-floor portrait",
        "must_show_features": "mountain gorilla among broad leaves|layered misty montane rainforest|tangled understory and vines",
        "accents": "forest|olive",
        "notes": "No snow or alpine summit; preserve the forest habitat.",
        "representative_component": ""
    },
    "sight-nazca-lines": {
        "viewpoint": "overhead desert view",
        "must_show_features": "continuous hummingbird geoglyph outline|long pointed beak and spread wings|pale cleared lines against desert pavement",
        "accents": "ochre|terracotta",
        "notes": "Use the Hummingbird geoglyph, not buildings.",
        "representative_component": "Hummingbird geoglyph"
    },
    "sight-christ-the-redeemer": {
        "viewpoint": "frontal low-angle view",
        "must_show_features": "outstretched horizontal arms|tall Art Deco robe silhouette|pedestal on steep Corcovado ridge",
        "accents": "ice|forest",
        "notes": "Keep the statue's arms distinct from generic architecture.",
        "representative_component": ""
    },
    "sight-louvre": {
        "viewpoint": "courtyard three-quarter view",
        "must_show_features": "central glass pyramid with diagonal lattice|historic palace wings behind|small flanking pyramid silhouettes",
        "accents": "slate|ochre",
        "notes": "Make the contrast between glass and historic stone the signature.",
        "representative_component": ""
    },
    "sight-robben-island": {
        "viewpoint": "prison courtyard view",
        "must_show_features": "low prison cell block|barred windows|enclosed exercise yard",
        "accents": "slate|ochre",
        "notes": "Treat incarceration and apartheid history respectfully; no celebratory embellishment.",
        "representative_component": "Robben Island maximum-security prison"
    },
    "sight-sydney-opera-house": {
        "viewpoint": "harbour-side profile",
        "must_show_features": "overlapping pointed shell roofs|stepped podium above harbour|contrasting open water foreground",
        "accents": "ice|cobalt",
        "notes": "Use asymmetrical shell rhythm, not bridge spans.",
        "representative_component": ""
    },
    "sight-big-ben": {
        "viewpoint": "Westminster Bridge viewpoint",
        "must_show_features": "Elizabeth Tower's square clock face|tapering Gothic spire|horizontal Palace of Westminster wing",
        "accents": "ochre|slate",
        "notes": "Keep clock face visible at ICON size.",
        "representative_component": "Elizabeth Tower"
    },
    "sight-great-wall": {
        "viewpoint": "elevated ridge panorama",
        "must_show_features": "crenellated wall winding along mountain ridges|square watchtowers spaced along wall|successive ridgelines",
        "accents": "ochre|forest",
        "notes": "Show a continuous winding wall, not an isolated castle.",
        "representative_component": ""
    },
    "sight-auschwitz-birkenau": {
        "viewpoint": "frontal Birkenau entrance",
        "must_show_features": "brick gatehouse with central rail opening|straight converging railway tracks|low restrained barracks outline",
        "accents": "slate|ochre",
        "notes": "Solemn documentary treatment; no decorative spectacle, victims, or celebratory imagery.",
        "representative_component": "Birkenau entrance gatehouse"
    },
    "sight-sydney-harbour-bridge": {
        "viewpoint": "side elevation across harbour",
        "must_show_features": "single massive steel arch|vertical hangers and flat deck|paired masonry pylons",
        "accents": "slate|cobalt",
        "notes": "Avoid suspension cables; contrast with Opera House shells.",
        "representative_component": ""
    },
    "sight-burj-khalifa": {
        "viewpoint": "upward skyline silhouette",
        "must_show_features": "stepped setbacks tapering upward|three-lobed tower massing|needle-like spire",
        "accents": "slate|ice",
        "notes": "Distinguish from single straight skyscrapers.",
        "representative_component": ""
    },
    "sight-petronas-towers": {
        "viewpoint": "frontal twin tower view",
        "must_show_features": "two matching tapered stainless towers|skybridge joining mid-height|paired pointed spires",
        "accents": "slate|ice",
        "notes": "Keep the skybridge and twin symmetry.",
        "representative_component": ""
    },
    "sight-marina-bay-sands": {
        "viewpoint": "bayfront frontal skyline",
        "must_show_features": "three separate tall towers|continuous boat-shaped rooftop deck|open gaps beneath deck",
        "accents": "slate|teal",
        "notes": "Do not merge the towers into one block.",
        "representative_component": ""
    },
    "sight-gardens-by-the-bay": {
        "viewpoint": "ground-level Supertree Grove view",
        "must_show_features": "tall branching Supertree trunks|wide lattice canopy crowns|elevated walkway between trees",
        "accents": "forest|plum",
        "notes": "No generic palm trees; show the engineered crown structures.",
        "representative_component": ""
    },
    "sight-statue-of-liberty": {
        "viewpoint": "frontal harbour view",
        "must_show_features": "raised torch arm|seven-rayed crown|tablet held at side|tiered pedestal",
        "accents": "teal|ochre",
        "notes": "Preserve torch and crown silhouette.",
        "representative_component": ""
    },
    "sight-golden-gate-bridge": {
        "viewpoint": "oblique bay crossing",
        "must_show_features": "two tall Art Deco bridge towers|curving main suspension cables|vertical hangers above water",
        "accents": "terracotta|teal",
        "notes": "Do not use steel arch geometry.",
        "representative_component": ""
    },
    "sight-space-needle": {
        "viewpoint": "low-angle profile",
        "must_show_features": "slender tripod-like shaft|flying saucer observation deck|central antenna",
        "accents": "slate|teal",
        "notes": "Keep the wide circular top.",
        "representative_component": ""
    },
    "sight-cn-tower": {
        "viewpoint": "skyline profile",
        "must_show_features": "tapered concrete shaft|circular observation pod|long thin antenna",
        "accents": "slate|ice",
        "notes": "Differentiate from Space Needle's broad saucer.",
        "representative_component": ""
    },
    "sight-mount-rushmore": {
        "viewpoint": "frontal mountain face",
        "must_show_features": "four carved presidential faces in granite|uneven natural cliff edge|scattered rocky base",
        "accents": "slate|ochre",
        "notes": "Show carved rock, not freestanding busts.",
        "representative_component": ""
    },
    "sight-hollywood-sign": {
        "viewpoint": "front-facing hillside sign silhouette",
        "must_show_features": "row of tall white block-letter forms depicting the Hollywood Sign|sloping scrub-covered hillside",
        "accents": "ice|olive",
        "notes": "Editorial icon concept: 24 dp: recognizable row of simplified block forms on a slope; 48 dp: individually hand-drawn letter outlines if legible and rights-cleared. Do not use SVG text or a font. Check applicable rights before using exact lettering; do not imply affiliation.",
        "representative_component": ""
    },
    "sight-table-mountain": {
        "viewpoint": "coastal skyline",
        "must_show_features": "broad flat summit plateau|steep sandstone cliff face|lower flanking peaks",
        "accents": "slate|forest",
        "notes": "Flat top is essential; avoid an alpine cone.",
        "representative_component": ""
    },
    "sight-sossusvlei": {
        "viewpoint": "low desert profile",
        "must_show_features": "sharp red dune crest|curved wind-sculpted dune faces|pale clay pan",
        "accents": "terracotta|ochre",
        "notes": "Differentiate from generic desert by dune and pan contrast.",
        "representative_component": ""
    },
    "sight-seychelles-la-digue": {
        "viewpoint": "beach-level coastal view",
        "must_show_features": "rounded sculpted granite boulders|pale sandy beach|turquoise shallow water",
        "accents": "teal|slate",
        "notes": "Representative motif: Anse Source d'Argent boulders.",
        "representative_component": ""
    },
    "sight-azores-sao-miguel": {
        "viewpoint": "caldera rim view",
        "must_show_features": "paired Sete Cidades lakes|green volcanic caldera walls|narrow land strip between lakes",
        "accents": "forest|teal",
        "notes": "Use the twin lake basin, not an active volcano.",
        "representative_component": ""
    },
    "sight-lofoten": {
        "viewpoint": "fjord-side village view",
        "must_show_features": "sharp mountain peaks rising from sea|small red fishing cabins on shore|rocky fjord foreground",
        "accents": "crimson|slate",
        "notes": "Representative motif: Reine coastal village.",
        "representative_component": ""
    },
    "sight-salar-de-uyuni": {
        "viewpoint": "low salt-flat horizon",
        "must_show_features": "hexagonal salt crust pattern|vast flat white horizon|distant low mountain ridge",
        "accents": "ice|cobalt",
        "notes": "No dunes; preserve the enormous flat plane.",
        "representative_component": ""
    },
    "sight-mount-roraima": {
        "viewpoint": "three-quarter plateau view",
        "must_show_features": "flat-topped tepui summit|near-vertical dark cliff walls|clouds against cliff base",
        "accents": "slate|forest",
        "notes": "Avoid a pointed summit.",
        "representative_component": ""
    },
    "sight-torres-del-paine": {
        "viewpoint": "lakefront mountain view",
        "must_show_features": "three narrow granite towers|steep rock and scree bases|glacial lake foreground",
        "accents": "slate|teal",
        "notes": "Use the three distinct Torres rather than generic mountain ridges.",
        "representative_component": ""
    },
    "sight-k2": {
        "viewpoint": "high mountain profile",
        "must_show_features": "steep pyramidal summit|sharp ridges|glaciated mountain flanks",
        "accents": "slate|ice",
        "notes": "Distinguish from Matterhorn by broader massif and ridges.",
        "representative_component": ""
    },
    "sight-mount-bromo": {
        "viewpoint": "elevated caldera view",
        "must_show_features": "Bromo crater with pale plume|striped cone of Batok|vast flat sea of sand",
        "accents": "slate|terracotta",
        "notes": "Show nested volcanoes within Tengger caldera.",
        "representative_component": ""
    },
    "sight-kuang-si": {
        "viewpoint": "frontal cascade view",
        "must_show_features": "stacked turquoise limestone pools|low travertine cascade lips|dense forest framing",
        "accents": "teal|forest",
        "notes": "Distinguish from tall single-drop waterfalls.",
        "representative_component": ""
    },
    "sight-waitomo": {
        "viewpoint": "interior boat-level view",
        "must_show_features": "dark cave vault|dense pinpoints of glowworm light|quiet subterranean water",
        "accents": "plum|teal",
        "notes": "No stars outside the cavern.",
        "representative_component": ""
    },
    "sight-cave-of-crystals": {
        "viewpoint": "interior cavern perspective",
        "must_show_features": "huge intersecting translucent gypsum beams|angular crystal tips|dark cavern wall",
        "accents": "ice|plum",
        "notes": "Show giant crystals, not stalactites.",
        "representative_component": ""
    },
    "sight-fingal-cave": {
        "viewpoint": "seaward portal view",
        "must_show_features": "regular vertical basalt columns|high cave entrance arch|waves entering the sea cave",
        "accents": "slate|teal",
        "notes": "Basalt geometry rather than limestone stalactites.",
        "representative_component": ""
    },
    "sight-stonehenge": {
        "viewpoint": "three-quarter ground-level view",
        "must_show_features": "upright sarsen stones|horizontal lintels across trilithons|open circular arrangement",
        "accents": "slate|olive",
        "notes": "Keep the distinctive stone-and-lintel construction.",
        "representative_component": ""
    },
    "sight-leaning-tower-pisa": {
        "viewpoint": "side elevation",
        "must_show_features": "tilted cylindrical tower|stacked open arcaded galleries|small upper belfry",
        "accents": "ice|ochre",
        "notes": "Show the lean unmistakably; no generic square tower.",
        "representative_component": ""
    },
    "sight-meteora": {
        "viewpoint": "elevated rock pillar panorama",
        "must_show_features": "steep rounded sandstone pillars|small monasteries perched on summits|deep gaps between rock towers",
        "accents": "ochre|forest",
        "notes": "Choose documented representative monastery, e.g. Rousanou.",
        "representative_component": "Rousanou Monastery"
    },
    "sight-hagia-sophia": {
        "viewpoint": "three-quarter skyline",
        "must_show_features": "vast shallow central dome|stepped half-domes|slender surrounding minarets",
        "accents": "ochre|terracotta",
        "notes": "Differentiate from Blue Mosque by central dome mass and four minarets.",
        "representative_component": ""
    },
    "sight-blue-mosque": {
        "viewpoint": "courtyard skyline",
        "must_show_features": "cascading central and secondary domes|six slender minarets|wide courtyard frontage",
        "accents": "slate|cobalt",
        "notes": "Distinguish from Hagia Sophia by six minarets.",
        "representative_component": ""
    },
    "sight-fushimi-inari": {
        "viewpoint": "axial walkway view",
        "must_show_features": "repeating vermilion torii gates|narrow receding path|dark uprights and crossbeams",
        "accents": "crimson|forest",
        "notes": "Make the receding gate tunnel the signature.",
        "representative_component": ""
    },
    "sight-itsukushima-shrine": {
        "viewpoint": "tidal waterfront view",
        "must_show_features": "freestanding vermilion torii gate|wide upper crossbeam|reflective tidal water",
        "accents": "crimson|teal",
        "notes": "Single waterfront gate, not a tunnel.",
        "representative_component": "Great Torii gate"
    },
    "sight-terracotta-army": {
        "viewpoint": "low gallery panorama",
        "must_show_features": "rows of life-sized earthen soldiers|distinct armour plates|excavation trench walls",
        "accents": "terracotta|ochre",
        "notes": "No generic temple roof.",
        "representative_component": ""
    },
    "sight-easter-island-moai": {
        "viewpoint": "coastal three-quarter profile",
        "must_show_features": "row of elongated stone heads and torsos|heavy brows and long noses|raised stone ahu platform",
        "accents": "slate|ochre",
        "notes": "Respect Rapa Nui cultural context; no caricature.",
        "representative_component": "Ahu Tongariki"
    },
    "sight-great-mosque-djenne": {
        "viewpoint": "frontal facade",
        "must_show_features": "tapered mud-brick towers|projecting wooden toron beams|buttressed earthen walls",
        "accents": "ochre|terracotta",
        "notes": "Distinctive Sudano-Sahelian construction.",
        "representative_component": ""
    },
    "sight-lalibela": {
        "viewpoint": "overhead rock-cut view",
        "must_show_features": "cross-shaped rock-hewn church|deep rectangular excavation trench|roof carved from bedrock",
        "accents": "terracotta|ochre",
        "notes": "Representative motif: Bete Giyorgis.",
        "representative_component": ""
    },
    "sight-borobudur": {
        "viewpoint": "elevated terrace view",
        "must_show_features": "concentric stepped terraces|bell-shaped perforated stupas|central large stupa",
        "accents": "slate|forest",
        "notes": "Preserve circular terraces distinct from Prambanan.",
        "representative_component": ""
    },
    "sight-prambanan": {
        "viewpoint": "frontal temple compound",
        "must_show_features": "tall pointed Hindu temple towers|tiered carved stone massing|smaller flanking temples",
        "accents": "slate|ochre",
        "notes": "Vertical spires rather than Borobudur's low terraces.",
        "representative_component": ""
    },
    "sight-registan-samarkand": {
        "viewpoint": "square frontal view",
        "must_show_features": "three monumental madrasa facades around square|tall pointed iwans|turquoise tiled domes and minarets",
        "accents": "cobalt|teal",
        "notes": "Representative composition: the three Registan madrasas.",
        "representative_component": ""
    },
    "sight-abu-simbel": {
        "viewpoint": "frontal rock-cut facade",
        "must_show_features": "four colossal seated figures|central recessed doorway|flat rock-cut temple front",
        "accents": "ochre|terracotta",
        "notes": "Use Great Temple facade, not generic pyramids.",
        "representative_component": "Great Temple of Ramesses II"
    },
    "sight-wieliczka-salt-mine": {
        "viewpoint": "interior chapel view",
        "must_show_features": "vaulted rock-salt chamber|hanging chandeliers|carved relief panels",
        "accents": "slate|amber",
        "notes": "Representative motif: St. Kinga's Chapel.",
        "representative_component": "St. Kinga's Chapel"
    },
    "sight-great-barrier-reef": {
        "viewpoint": "aerial reef-water view",
        "must_show_features": "branching irregular reef patches|shallow turquoise lagoons|deep blue open water boundary",
        "accents": "teal|cobalt",
        "notes": "Show reef geometry, not an island mountain.",
        "representative_component": ""
    },
    "sight-okavango-delta": {
        "viewpoint": "overhead wetland view",
        "must_show_features": "branching water channels|green floodplain islands|reed-fringed waterways",
        "accents": "teal|olive",
        "notes": "Use branching inland delta, not a coastline.",
        "representative_component": ""
    },
    "sight-ngorongoro": {
        "viewpoint": "elevated crater rim view",
        "must_show_features": "broad circular caldera floor|steep surrounding escarpment|shallow lake on floor",
        "accents": "olive|teal",
        "notes": "No active volcanic cone.",
        "representative_component": ""
    },
    "sight-plitvice-lakes": {
        "viewpoint": "elevated lake and cascade view",
        "must_show_features": "stepped turquoise lakes|multiple travertine waterfalls|dense forest on shores",
        "accents": "teal|forest",
        "notes": "Show connected lakes, not a single tall fall.",
        "representative_component": ""
    },
    "sight-bialowieza": {
        "viewpoint": "forest-level view",
        "must_show_features": "European bison silhouette|old-growth broadleaf trunks|fallen deadwood on forest floor",
        "accents": "forest|ochre",
        "notes": "No snow-covered alpine landscape.",
        "representative_component": ""
    },
    "unesco-303": {
        "viewpoint": "Argentine falls walkway view",
        "must_show_features": "horseshoe-shaped Devil's Throat chasm|walkway leading toward the lip|multiple white curtains and mist",
        "accents": "teal|forest",
        "notes": "Use Argentine-side visitor perspective, distinguish from Brazilian panorama.",
        "representative_component": "Devil's Throat Argentine-side walkway"
    },
    "unesco-355": {
        "viewpoint": "Brazilian opposite-bank panorama",
        "must_show_features": "wide panorama of multiple cascades|layered forested basalt escarpments|mist rising across gorge",
        "accents": "teal|forest",
        "notes": "Use Brazilian-side panorama; not the Argentine walkway.",
        "representative_component": "Brazilian-side falls panorama"
    }
}

BRIEF_EXTRA_FIELDS = ["candidate_features","brief_review_status","signature_feature","representative_component","composition","visual_story","avoid","lookalikes","distinguishing_features","cultural_sensitivity","reviewer"]

# Arab States ISO3 codes per UNESCO regional classification (used to map non-UNESCO curated sights).
UNESCO_ARAB_STATES = frozenset({
    "ARE", "BHR", "DZA", "EGY", "IRQ", "JOR", "KWT", "LBN", "LBY",
    "MAR", "MRT", "OMN", "PSE", "QAT", "SAU", "SDN", "SYR", "TUN", "YEM",
})

# Europe & North America special ISO3 overrides in UNESCO classification.
UNESCO_EUR_NA_EXTRA = frozenset({"CAN", "USA", "ISR", "TUR", "ARM", "AZE", "GEO", "CYP", "RUS", "GRL", "BMU", "GIB", "KOSOVO"})

UNESCO_REGION_ORDER = {
    "Africa": 0,
    "Arab States": 1,
    "Asia and the Pacific": 2,
    "Europe and North America": 3,
    "Latin America and the Caribbean": 4,
    "Antarctica": 5,
}


@dataclass(frozen=True)
class PlaceRecord:
    art_key: str
    canonical_id: str
    group: str  # non-unesco | unesco-natural | unesco-cultural
    unesco_region: str
    primary_country: str
    countries: tuple[str, ...]
    name_en: str
    description_en: str
    category: str
    world_icons_rank: int | None
    unesco_ref: str | None
    unesco_category: str | None
    wikidata_id: str | None
    component_count: int
    latitude: str
    longitude: str
    elevation_m: str
    transboundary: bool
    date_inscribed: str
    criteria: str
    hero: bool
    # Sorted internal component references and their exact pinned coordinates.
    components: tuple[tuple[str, str, str], ...] = ()


@dataclass(frozen=True)
class AliasRecord:
    alias_key: str
    canonical_art_key: str
    canonical_id: str
    unesco_ref: str
    shard: str
    reason: str


def read_properties(path: pathlib.Path) -> dict[str, str]:
    out: dict[str, str] = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise ValueError(f"Malformed property line in {path}: {raw!r}")
        k, v = line.split("=", 1)
        out[k.strip()] = v.strip()
    return out


def read_tsv(path: pathlib.Path) -> tuple[list[str], list[dict[str, str]]]:
    lines = [l for l in path.read_text(encoding="utf-8").splitlines() if l.strip() and not l.startswith("#")]
    if not lines:
        raise ValueError(f"Empty TSV: {path}")
    header = lines[0].split("\t")
    if len(header) != len(set(header)):
        raise ValueError(f"Duplicate TSV column in {path}")
    rows: list[dict[str, str]] = []
    for idx, line in enumerate(lines[1:], start=2):
        parts = line.split("\t")
        if len(parts) != len(header):
            raise ValueError(f"{path}: row {idx} has {len(parts)} cols, expected {len(header)}")
        rows.append(dict(zip(header, parts)))
    return header, rows


def map_country_to_unesco_region(iso3: str, m49_map: dict[str, tuple[str, str]]) -> str:
    if iso3 == "ATA":
        return "Antarctica"
    if iso3 in UNESCO_ARAB_STATES:
        return "Arab States"
    if iso3 in UNESCO_EUR_NA_EXTRA:
        return "Europe and North America"
    region, subregion = m49_map.get(iso3, ("", ""))
    if region == "150":
        return "Europe and North America"
    if region == "019":
        return "Europe and North America" if subregion == "021" else "Latin America and the Caribbean"
    if region == "002":
        return "Africa"
    if region in ("142", "009"):
        return "Asia and the Pacific"
    if region == "010":
        return "Antarctica"
    raise ValueError(f"Cannot map ISO3 {iso3!r} to UNESCO region")


def compute_edition_hash(root: pathlib.Path) -> str:
    sets_dir = root / "backend/src/main/resources/catalogue/sets"
    manifest = json.loads((sets_dir / "manifest.json").read_text(encoding="utf-8"))
    files = [
        sets_dir / "manifest.json",
        *(sets_dir.parent / s["file"] for s in manifest["sets"]),
        sets_dir / "unesco-sites.tsv",
        sets_dir / "unesco-curated-map.tsv",
        sets_dir / "unesco-source.properties",
        sets_dir / "unesco-i18n/en.properties",
        sets_dir.parent / "sets-i18n/en.properties",
        root / "catalogue-art/unesco-metadata.tsv",
    ]
    h = hashlib.sha256()
    for path in files:
        rel = path.relative_to(root).as_posix()
        h.update(rel.encode("utf-8"))
        h.update(b"\0")
        h.update(path.read_bytes())
        h.update(b"\0")
    regional = (sets_dir.parent / "continents-m49.json").read_bytes()
    regional_sha = hashlib.sha1(f"blob {len(regional)}\0".encode() + regional).hexdigest()
    previous = hashlib.sha256(f"{h.hexdigest()}:{regional_sha}".encode()).hexdigest()
    components = (sets_dir / "unesco-components.tsv").read_bytes()
    component_blob = hashlib.sha1(f"blob {len(components)}\0".encode() + components).hexdigest()
    return hashlib.sha256(f"{previous}:{component_blob}".encode()).hexdigest()


def load_canonical_places(root: pathlib.Path) -> tuple[list[PlaceRecord], dict[str, str], dict[str, str]]:
    cat_dir = root / "backend/src/main/resources/catalogue"
    sets_dir = cat_dir / "sets"
    art_dir = root / "catalogue-art"

    m49_data = json.loads((cat_dir / "continents-m49.json").read_text(encoding="utf-8"))
    m49_map = {
        t["isoAlpha3"]: (t.get("m49Region", ""), t.get("m49Subregion", ""))
        for t in m49_data["territories"]
    }

    sets_manifest = json.loads((sets_dir / "manifest.json").read_text(encoding="utf-8"))
    sets_i18n = read_properties(cat_dir / "sets-i18n/en.properties")
    unesco_i18n = read_properties(sets_dir / "unesco-i18n/en.properties")

    _, umap_rows = read_tsv(sets_dir / "unesco-curated-map.tsv")
    slug_to_ref: dict[str, str] = {}
    ref_to_slug: dict[str, str] = {}
    for row in umap_rows:
        slug, ref = row["slug"].strip(), row["unesco_ref"].strip()
        if slug in slug_to_ref:
            raise ValueError(f"Duplicate slug in unesco-curated-map.tsv: {slug}")
        if ref in ref_to_slug:
            raise ValueError(f"Duplicate unesco_ref in unesco-curated-map.tsv: {ref}")
        slug_to_ref[slug] = ref
        ref_to_slug[ref] = slug

    curated: dict[str, dict] = {}
    existing_illustration_keys: dict[str, str] = {}
    for s in sets_manifest["sets"]:
        _, rows = read_tsv(cat_dir / s["file"])
        for r in rows:
            slug = r["slug"].strip()
            ikey = r["illustration_key"].strip()
            if ikey:
                if slug in existing_illustration_keys and existing_illustration_keys[slug] != ikey:
                    raise ValueError(f"Conflicting illustration_key for {slug}")
                existing_illustration_keys[slug] = ikey
            if slug not in curated:
                curated[slug] = {
                    "slug": slug,
                    "category": r["category"].strip(),
                    "countries": tuple(c.strip() for c in r["countries"].split("|") if c.strip()),
                    "latitude": r["latitude"].strip(),
                    "longitude": r["longitude"].strip(),
                    "elevation_m": r["elevation_m"].strip(),
                    "illustration_key": ikey,
                    "world_icons_rank": int(r["rank"]) if s["code"] == "WORLD_ICONS_250" else None,
                }
            else:
                if s["code"] == "WORLD_ICONS_250":
                    curated[slug]["world_icons_rank"] = int(r["rank"])
                if ikey and not curated[slug]["illustration_key"]:
                    curated[slug]["illustration_key"] = ikey

    _, unesco_site_rows = read_tsv(sets_dir / "unesco-sites.tsv")
    _, unesco_meta_rows = read_tsv(art_dir / "unesco-metadata.tsv")
    _, component_rows = read_tsv(sets_dir / "unesco-components.tsv")
    components_by_ref: dict[str, list[tuple[str, str, str]]] = {}
    component_ids: set[str] = set()
    for component in component_rows:
        ref, key = component["unesco_ref"], component["component_ref"]
        if key in component_ids or not key.startswith(ref + "-"):
            raise ValueError(f"Duplicate or invalid UNESCO component: {key}")
        component_ids.add(key)
        lat, lon = component["latitude"], component["longitude"]
        if not (-90 <= float(lat) <= 90 and -180 <= float(lon) <= 180):
            raise ValueError(f"Invalid UNESCO component coordinates: {key}")
        components_by_ref.setdefault(ref, []).append((key, lat, lon))
    site_refs = {row["unesco_ref"] for row in unesco_site_rows}
    if set(components_by_ref) - site_refs:
        raise ValueError("UNESCO components reference unknown properties")
    for row in unesco_site_rows:
        if len(components_by_ref.get(row["unesco_ref"], [])) != int(row["component_count"]):
            raise ValueError(f"UNESCO component count mismatch: {row['unesco_ref']}")
    meta_by_ref = {r["unesco_ref"].strip(): r for r in unesco_meta_rows}
    if len(meta_by_ref) != len(unesco_meta_rows):
        raise ValueError("Duplicate UNESCO metadata reference")
    if len({r["unesco_ref"].strip() for r in unesco_site_rows}) != len(unesco_site_rows):
        raise ValueError("Duplicate UNESCO site reference")

    if set(r["unesco_ref"].strip() for r in unesco_site_rows) != set(meta_by_ref):
        raise ValueError("unesco-metadata.tsv does not match unesco-sites.tsv 1:1")

    for slug, ref in slug_to_ref.items():
        if slug not in curated:
            raise ValueError(f"unesco-curated-map.tsv references unknown curated slug: {slug}")
        if ref not in meta_by_ref:
            raise ValueError(f"unesco-curated-map.tsv references unknown unesco_ref: {ref}")

    places: list[PlaceRecord] = []

    # 1) Non-UNESCO curated sights -> group `non-unesco`
    for slug, c in sorted(curated.items()):
        if slug in slug_to_ref:
            continue
        art_key = c["illustration_key"] or f"sight-{slug}"
        if art_key != f"sight-{slug}":
            raise ValueError(f"Unexpected illustration_key {art_key!r} for slug {slug!r}")
        primary_country = c["countries"][0]
        region = map_country_to_unesco_region(primary_country, m49_map)
        rank = c["world_icons_rank"]
        hero = (rank is not None and rank <= 100) or (art_key in GOLDEN_SET)
        places.append(
            PlaceRecord(
                art_key=art_key,
                canonical_id=slug,
                group="non-unesco",
                unesco_region=region,
                primary_country=primary_country,
                countries=c["countries"],
                name_en=sets_i18n[f"{slug}.name"],
                description_en=sets_i18n.get(f"{slug}.description", ""),
                category=c["category"],
                world_icons_rank=rank,
                unesco_ref=None,
                unesco_category=None,
                wikidata_id=None,
                component_count=1,
                latitude=c["latitude"],
                longitude=c["longitude"],
                elevation_m=c["elevation_m"],
                transboundary=len(c["countries"]) > 1,
                date_inscribed="",
                criteria="",
                hero=hero,
            )
        )

    # 2) All UNESCO properties (including the 94 mapped curated sights whose canonical artKey is `sight-<slug>`)
    for u in unesco_site_rows:
        ref = u["unesco_ref"].strip()
        meta = meta_by_ref[ref]
        ucat = meta["category"].strip()
        if ucat not in {"Natural", "Cultural", "Mixed"}:
            raise ValueError(f"Unknown UNESCO category {ucat!r} for {ref}")
        if meta["region"].strip() not in UNESCO_REGION_ORDER:
            raise ValueError(f"Unknown UNESCO region for {ref}")
        group = "unesco-natural" if ucat == "Natural" else "unesco-cultural"
        mapped_slug = ref_to_slug.get(ref)
        if mapped_slug is not None and curated[mapped_slug]["illustration_key"] == f"unesco-{ref}":
            # Its drawing was approved for the UNESCO record before the place joined a set.
            # The set points at that key, and the reviewed record stays as it was.
            mapped_slug = None
        if mapped_slug is not None:
            c = curated[mapped_slug]
            art_key = c["illustration_key"] or f"sight-{mapped_slug}"
            if art_key != f"sight-{mapped_slug}":
                raise ValueError(f"Unexpected illustration_key {art_key!r} for mapped slug {mapped_slug!r}")
            canonical_id = mapped_slug
            name_en = sets_i18n[f"{mapped_slug}.name"]
            desc_en = sets_i18n.get(f"{mapped_slug}.description", "") or meta["short_description_en"]
            category = c["category"]
            countries = c["countries"]
            lat, lon = c["latitude"], c["longitude"]
            elev = c["elevation_m"]
            rank = c["world_icons_rank"]
        else:
            art_key = f"unesco-{ref}"
            canonical_id = ref
            name_en = unesco_i18n[f"unesco.{ref}.name"]
            desc_en = meta["short_description_en"]
            category = "LANDMARK" if ucat != "Natural" else "PARK"
            countries = tuple(x.strip() for x in u["country_codes"].split("|") if x.strip())
            lat, lon = u["latitude"].strip(), u["longitude"].strip()
            elev = ""
            rank = None

        primary_country = countries[0]
        hero = (rank is not None and rank <= 100) or (art_key in GOLDEN_SET)
        places.append(
            PlaceRecord(
                art_key=art_key,
                canonical_id=canonical_id,
                group=group,
                unesco_region=meta["region"].strip(),
                primary_country=primary_country,
                countries=countries,
                name_en=name_en,
                description_en=desc_en,
                category=category,
                world_icons_rank=rank,
                unesco_ref=ref,
                unesco_category=ucat,
                wikidata_id=u["wikidata_id"].strip() or None,
                component_count=int(u["component_count"]),
                latitude=lat,
                longitude=lon,
                elevation_m=elev,
                transboundary=(meta["transboundary"].strip().lower() == "true") or len(countries) > 1,
                date_inscribed=meta["date_inscribed"].strip(),
                criteria=meta["criteria"].strip(),
                hero=hero,
                components=tuple(sorted(components_by_ref.get(ref, []))),
            )
        )

    # A place that kept its UNESCO key needs no alias.
    aliased = {slug: ref for slug, ref in slug_to_ref.items() if existing_illustration_keys.get(slug) != f"unesco-{ref}"}
    return places, existing_illustration_keys, aliased


# Exact, owner-reviewed pre-release catalogue identity corrections. The
# UNESCO classification changes, not the reserved storage shard or pack key.
# No other category/owner mismatch is permitted.
PINNED_GROUP_TRANSITIONS = {
    "sight-everest": ("unesco-natural/03", "non-unesco", None),
    "sight-lalibela": ("non-unesco/01", "unesco-cultural", "18"),
    "sight-yellowstone": ("non-unesco/07", "unesco-natural", "28"),
    "sight-virunga": ("non-unesco/01", "unesco-natural", "63"),
    "sight-everglades": ("non-unesco/07", "unesco-natural", "76"),
    "sight-sagarmatha": ("non-unesco/03", "unesco-natural", "120"),
    "sight-kakadu": ("non-unesco/02", "unesco-cultural", "147"),
    "sight-serengeti": ("non-unesco/01", "unesco-natural", "156"),
}


def assign_shards(places: list[PlaceRecord], root: pathlib.Path = ROOT) -> tuple[dict[str, list[PlaceRecord]], dict[str, str]]:
    """Read pinned ownership and row order; additions require explicit assignments."""
    _, rows = read_tsv(root / "catalogue-art/assignments.tsv")
    by_key = {p.art_key: p for p in places}
    if len(by_key) != len(places) or len({p.canonical_id for p in places}) != len(places):
        raise ValueError("Duplicate canonical place identity")
    shards = {f"{group}/{i:02d}": [] for group, count in SHARD_GROUPS for i in range(1, count + 1)}
    shards.update({shard: [] for shard in ADDED_SHARDS})
    ownership: dict[str, str] = {}
    seen: set[str] = set()
    for row in rows:
        key, shard = row["art_key"], row["shard"]
        if key in seen or shard not in shards:
            raise ValueError(f"Duplicate or invalid assignment: {key} -> {shard}")
        seen.add(key)
        if key not in by_key:
            continue  # Retired keys remain reserved.
        p = by_key[key]
        if (p.group != shard.split("/")[0] and
                PINNED_GROUP_TRANSITIONS.get(key) != (shard, p.group, p.unesco_ref)):
            raise ValueError(f"Assignment group changed for {key}; explicit migration required")
        shards[shard].append(p)
        ownership[key] = shard
    missing = set(by_key) - set(ownership)
    if missing:
        raise ValueError(f"New places need explicit shard assignments: {sorted(missing)}")
    for shard, items in shards.items():
        if len(items) > MAX_SHARD_SIZE:
            raise ValueError(f"Shard {shard} exceeds {MAX_SHARD_SIZE}; explicit new shard required")
    return shards, ownership


def _has_word(text: str, words: tuple[str, ...]) -> bool:
    return any(re.search(rf"\b{re.escape(w)}\b", text) for w in words)


def classify_motif(p: PlaceRecord) -> tuple[str, str, tuple[str, str]]:
    """Return (viewpoint, default_feature_pair_hint, accents) tailored to place category and title/description."""
    name_l = p.name_en.lower()
    text = f"{p.name_en} {p.description_en}".lower()

    if p.category == "WATERFALL" or _has_word(text, ("waterfall", "waterfalls", "cataract", "falls")):
        return ("frontal cascade elevation", "stepped water curtain|misty plunge gorge", ("teal", "forest"))
    if p.category == "VOLCANO" or _has_word(name_l, ("volcano", "volcanoes", "caldera")) or "volcan" in name_l:
        return ("low-angle volcanic cone profile", "steep volcanic cone silhouette|crater rim contour", ("slate", "terracotta"))
    if p.category == "PEAK" or _has_word(name_l, ("mountain", "mountains", "summit", "peak", "peaks", "massif", "alps", "dolomites", "glacier", "glaciers", "mount")):
        return ("dramatic summit profile", "distinctive peak ridge silhouette|steep rock and snow slopes", ("slate", "ice"))
    if p.category == "CAVE" or _has_word(name_l, ("cave", "caves", "cavern", "caverns", "grotto", "grottoes", "karst")):
        return ("interior cavern portal view", "sculpted limestone vault arch|stalactite and cavern floor depth", ("plum", "teal"))
    if p.category == "CANYON" or _has_word(name_l, ("canyon", "gorge", "fiord", "fjord", "fjords")):
        return ("elevated gorge rim panorama", "steep stratified canyon walls|winding river or water floor", ("terracotta", "ochre"))
    if p.category == "ISLAND" or _has_word(name_l, ("island", "islands", "archipelago", "atoll", "reef", "lagoon", "lagoons", "bay")):
        return ("elevated coastal and seascape view", "distinctive island coastline silhouette|surrounding open water framing", ("teal", "cobalt"))
    if _has_word(name_l, ("delta", "wetland", "wetlands", "lake", "lakes", "river", "everglades", "pantanal")):
        return ("elevated wetland and waterway panorama", "braided river channels and floodplain|lush riparian vegetation framing", ("teal", "forest"))
    if p.category == "DESERT" or _has_word(name_l, ("desert", "deserts", "dune", "dunes", "sahara", "wadi", "erg")):
        return ("low desert horizon panorama", "sculpted sandstone or dune ridge|arid horizon line", ("ochre", "terracotta"))

    # Natural UNESCO sites and national parks should match natural landforms before cultural keywords.
    if p.unesco_category == "Natural" or p.category == "PARK":
        if _has_word(text, ("island", "islands", "archipelago", "atoll", "reef", "marine", "coral")):
            return ("elevated coastal and seascape view", "distinctive island or reef silhouette|surrounding open water framing", ("teal", "cobalt"))
        if _has_word(text, ("volcano", "volcanic", "caldera", "geyser")):
            return ("low-angle volcanic cone profile", "steep volcanic terrain silhouette|geothermal or crater contour", ("slate", "terracotta"))
        if _has_word(text, ("mountain", "mountains", "peak", "massif", "glacier", "alpine")):
            return ("dramatic summit profile", "distinctive mountain ridge silhouette|steep rock and snow slopes", ("slate", "ice"))
        if _has_word(text, ("desert", "dunes", "arid", "sandstone")):
            return ("low desert horizon panorama", "sculpted sandstone or dune ridge|arid horizon line", ("ochre", "terracotta"))
        return ("elevated landscape panorama", "signature terrain landform silhouette|layered natural canopy or water framing", ("forest", "teal"))

    if _has_word(text, ("cathedral", "basilica", "church", "churches", "abbey", "monastery", "monasteries", "chapel", "mission", "missions", "convent")):
        return ("three-quarter facade elevation", "primary bell tower or gable silhouette|arched portal and nave roofline", ("slate", "amber"))
    if _has_word(text, ("mosque", "minaret", "medina", "madrasa", "kasbah", "qal'at")):
        return ("three-quarter courtyard and skyline elevation", "domed prayer hall or minaret silhouette|arched facade and geometric stonework", ("ochre", "cobalt"))
    if _has_word(text, ("temple", "temples", "pagoda", "shrine", "stupa", "sanctuary", "wat", "shinto")):
        return ("three-quarter front elevation", "tiered sanctuary roof or tower profile|carved entrance gate and plinth", ("crimson", "amber"))
    if _has_word(text, ("castle", "castles", "fortress", "fortresses", "citadel", "fort", "forts", "fortification", "fortifications", "kremlin")):
        return ("low-angle bastion elevation", "crenellated stone ramparts and towers|elevated defensive keep silhouette", ("slate", "terracotta"))
    if _has_word(text, ("palace", "palaces", "château", "chateau", "residence", "villa", "villas", "pavilion")):
        return ("symmetrical frontal facade elevation", "ornate palace facade and roofline|formal courtyard or garden axis", ("amber", "copper"))
    if any(w in text for w in ("historic centre", "old town", "old city", "historic town", "historic quarter", "historic area")):
        return ("elevated skyline panorama", "clustered vernacular gabled rooftops|dominant civic spire or tower landmark", ("terracotta", "ochre"))
    if _has_word(text, ("archaeological", "ruins", "necropolis", "megalithic", "pyramid", "pyramids", "tumuli", "mound", "petroglyphs")) or "rock art" in text:
        return ("three-quarter archaeological site view", "weathered monumental stone masonry|ancient ceremonial or burial silhouette", ("ochre", "terracotta"))
    if _has_word(text, ("bridge", "aqueduct", "canal", "railway", "mine", "mines", "mining", "industrial", "mill", "mills", "lighthouse", "harbour", "port")):
        return ("three-quarter engineering elevation", "defining structural span or tower profile|repetitive rhythmic bay geometry", ("slate", "copper"))
    if any(w in text for w in ("cultural landscape", "vineyard", "terrace", "terraces", "garden", "gardens")):
        return ("elevated terraced landscape panorama", "patterned cultivated slopes or pathways|focal vernacular architectural anchor", ("olive", "forest"))
    return ("three-quarter landmark elevation", "distinctive primary architectural silhouette|characteristic facade and roof proportions", ("ochre", "slate"))


TRAILING_STOPWORDS = frozenset({
    "a", "an", "and", "are", "as", "at", "by", "for", "from", "in", "into",
    "is", "its", "of", "on", "or", "that", "the", "their", "to", "was", "were",
    "which", "who", "whose", "with",
})


def _trim_clause(clause: str, limit: int = 100) -> str:
    cleaned = re.sub(r"\s+", " ", clause).strip().rstrip(".!?,;:")
    cleaned = cleaned.replace("|", "/")
    if len(cleaned) <= limit:
        return cleaned
    # Prefer cutting at a comma or colon within [45, limit]
    cut = cleaned[:limit]
    for sep in (", ", ": "):
        pos = cut.rfind(sep)
        if pos >= 45:
            cut = cut[:pos]
            break
    else:
        sp = cut.rfind(" ")
        if sp >= 45:
            cut = cut[:sp]
    words = cut.rstrip(",;:–—- ").split()
    while len(words) > 3 and words[-1].lower().strip(",;:") in TRAILING_STOPWORDS:
        words.pop()
    return " ".join(words).rstrip(",;:–—- ")


def extract_features(p: PlaceRecord, fallback_pair: str) -> list[str]:
    """Extract 2-4 concise, factual, distinct visual features from the place's description and metadata."""
    candidates: list[str] = []
    desc = p.description_en.strip()
    if desc:
        raw_clauses = re.split(r"(?<=[.!?])\s+|;\s+|\s+[–—]\s+", desc)
        for clause in raw_clauses:
            cleaned = _trim_clause(clause)
            if len(cleaned) < 16:
                continue
            if cleaned and cleaned.lower() not in {c.lower() for c in candidates}:
                candidates.append(cleaned)
            if len(candidates) == 2:
                break

    for fb in fallback_pair.split("|"):
        fb_clean = fb.strip()
        if fb_clean and fb_clean.lower() not in {c.lower() for c in candidates}:
            candidates.append(fb_clean)
        if len(candidates) >= 3:
            break

    if p.elevation_m and len(candidates) < 4:
        candidates.append(f"high-relief profile ({p.elevation_m} m elevation)")
    elif p.component_count > 1 and len(candidates) < 4:
        candidates.append(f"representative motif for {p.component_count}-component serial property")

    return candidates[:4]


def build_references(p: PlaceRecord) -> list[str]:
    refs: list[str] = []
    if p.unesco_ref is not None:
        refs.append(f"https://whc.unesco.org/en/list/{p.unesco_ref} (UNESCO WHC, licence unverified for visual assets)")
        refs.append(
            f"https://data.unesco.org/explore/dataset/whc001/table/?q=id_no:{p.unesco_ref} (UNESCO DataHub whc001, CC BY-SA 4.0)"
        )
        if p.wikidata_id:
            refs.append(f"https://www.wikidata.org/wiki/{p.wikidata_id} (Wikidata, CC0 1.0)")
    else:
        refs.append(
            f"https://www.openstreetmap.org/?mlat={p.latitude}&mlon={p.longitude}#map=14/{p.latitude}/{p.longitude} (OpenStreetMap, ODbL 1.0)"
        )
        query = urllib.parse.quote_plus(p.name_en)
        refs.append(
            f"https://commons.wikimedia.org/w/index.php?search={query} (Wikimedia Commons, licence unverified; select a specific file)"
        )
    return refs


def build_brief_row(p: PlaceRecord) -> dict[str, str]:
    override = CURATED_BRIEF_OVERRIDES.get(p.art_key) or DRAFT_BRIEF_OVERRIDES.get(p.art_key)
    viewpoint, fallback_pair, accents = classify_motif(p)
    refs = build_references(p)

    if override:
        subject = p.name_en
        viewpoint = override["viewpoint"]
        features = override["must_show_features"]
        accent_str = override["accents"]
        notes = override["notes"]
    else:
        subject = p.name_en
        features = "|".join(extract_features(p, fallback_pair))
        accent_str = "|".join(accents)
        note_parts: list[str] = []
        if p.component_count > 1:
            note_parts.append(
                f"Serial property ({p.component_count} components): select one documented representative motif from a UNESCO component."
            )
        if p.unesco_ref is not None and p.art_key.startswith("sight-"):
            note_parts.append(f"Canonical curated entity with UNESCO alias unesco-{p.unesco_ref}.")
        if p.transboundary:
            note_parts.append(f"Transboundary ({', '.join(p.countries)}).")
        if p.unesco_category == "Mixed":
            note_parts.append("UNESCO Mixed property: balance natural landform and cultural architecture.")
        if p.date_inscribed:
            note_parts.append(f"Inscribed {p.date_inscribed} ({p.criteria})." if p.criteria else f"Inscribed {p.date_inscribed}.")
        if not note_parts:
            note_parts.append(f"Region: {p.unesco_region} ({', '.join(p.countries)}).")
        notes = " ".join(note_parts)

    row = {
        "art_key": p.art_key,
        "subject": subject.replace("\t", " "),
        "viewpoint": viewpoint.replace("\t", " "),
        "must_show_features": "",
        "accents": accent_str,
        "references": "|".join(refs),
        "notes": notes.replace("\t", " "),
        "candidate_features": features.replace("\t", " "),
        "brief_review_status": "DRAFT",
        "signature_feature": features.split("|")[0],
        "representative_component": (override or {}).get("representative_component", "")
            or {"unesco-1363": "Reconstructed Alpine lake pile dwelling"}.get(p.art_key, ""),
        "composition": viewpoint,
        "visual_story": "",
        "avoid": "",
        "lookalikes": "",
        "distinguishing_features": "",
        "cultural_sensitivity": "",
        "reviewer": "",
    }
    if p.art_key in GOLDEN_COMPOSITIONS:
        row.update(GOLDEN_COMPOSITIONS[p.art_key])
        if p.art_key == "unesco-1194":
            row["references"] += ("|https://whc.unesco.org/en/list/1194/maps/ (UNESCO WHC component listing, licence unverified for visual assets)"
                                  "|https://whc.unesco.org/en/documents/117266/ (UNESCO WHC Jatiluwih document, licence unverified for visual assets)")
        elif p.art_key == "unesco-1363":
            row["references"] += "|https://www.new.palafittes.org/sitedetails?unescoid=DE-BW-10 (International Coordination Group UNESCO Palafittes component record, licence unverified for visual assets)"
    component = SERIAL_COMPONENT_CANDIDATES.get(p.art_key)
    if component and str(p.unesco_ref) == component["unesco_ref"] and p.component_count > 1:
        row["representative_component"] = component["representative_component"]
        for field in ("composition", "candidate_features", "signature_feature"):
            if field in component:
                row[field] = component[field]
        row["references"] += "|" + component["source"]
        if component.get("evidence_url"):
            row["references"] += "|" + component["evidence_url"] + " (UNESCO WHC boundary map, licence unverified for visual assets)"
        if component.get("candidate_features") and not row["visual_story"]:
            row["visual_story"] = (row["subject"] + ": " + "; ".join(row["candidate_features"].split("|"))
                                   + ". Candidate scene, not an independently verified depiction.")
        row["notes"] += (" Component candidate: " + component["concept_note"]
                         + ". UNESCO listing confirms component identity only; motif and rights require independent review.")
    return row


def shard_filename(shard_key: str) -> str:
    return shard_key.replace("/", "-") + ".tsv"


def pack_chunk_name(pack_index: int) -> str:
    return f"places-{pack_index:02d}.bin"


def render_tsv(header: list[str], rows: list[dict[str, str]], comments: list[str]) -> str:
    lines = list(comments)
    lines.append("\t".join(header))
    for r in rows:
        lines.append("\t".join(r[col] for col in header))
    return "\n".join(lines) + "\n"


def load_existing_registry_state(path: pathlib.Path) -> dict[str, tuple[str, str, str]]:
    if not path.is_file():
        return {}
    _, rows = read_tsv(path)
    if len({r["art_key"] for r in rows}) != len(rows):
        raise ValueError(f"Duplicate registry art key in {path}")
    return {
        r["art_key"]: (r["status"], r["source_hash"], r["sibling_of"])
        for r in rows
    }


def build_expected_artifacts(root: pathlib.Path, preserve_existing_lifecycle: bool = True) -> dict[str, object]:
    edition_hash = compute_edition_hash(root)
    places, existing_keys, slug_to_ref = load_canonical_places(root)
    shards, art_key_to_shard = assign_shards(places, root)
    for path in (root / "catalogue-art/registry").glob("*.tsv"):
        _, previous = read_tsv(path)
        if previous:
            shard = previous[0]["shard"]
            previous_active = [r["art_key"] for r in previous if r["art_key"] in art_key_to_shard]
            assigned = [p.art_key for p in shards.get(shard, [])]
            if assigned[:len(previous_active)] != previous_active:
                raise ValueError(f"Existing shard order changed in {shard}; append only")
            if len(assigned) > len(previous_active) and any(r["status"] != "BRIEFED" for r in previous):
                raise ValueError(f"Cannot append to shard {shard} with drawing work started")
        for row in previous:
            key = row["art_key"]
            if key in art_key_to_shard and row["shard"] != art_key_to_shard[key]:
                raise ValueError(f"Existing art key {key} cannot move shards")
            if key not in art_key_to_shard and row["status"] != "BRIEFED":
                raise ValueError(f"Retiring drawn/reviewed art {key} requires explicit migration")

    # Verify all golden art keys exist
    all_art_keys = {p.art_key for p in places}
    missing_golden = [k for k in GOLDEN_ART_KEYS if k not in all_art_keys]
    if missing_golden:
        raise ValueError(f"Golden set references unknown artKeys: {missing_golden}")

    # Verify all existing illustration_keys are preserved verbatim
    for slug, ikey in sorted(existing_keys.items()):
        if ikey not in all_art_keys:
            raise ValueError(f"Existing illustration_key {ikey!r} for {slug!r} missing from registry")

    # Build aliases (all 94 unesco-curated-map.tsv mappings)
    aliases: list[AliasRecord] = []
    for slug, ref in sorted(slug_to_ref.items(), key=lambda kv: int(kv[1])):
        canonical_art_key = f"sight-{slug}"
        aliases.append(
            AliasRecord(
                alias_key=f"unesco-{ref}",
                canonical_art_key=canonical_art_key,
                canonical_id=slug,
                unesco_ref=ref,
                shard=art_key_to_shard[canonical_art_key],
                reason="unesco-curated-map.tsv",
            )
        )

    reg_dir = root / "catalogue-art/registry"
    registry_files: dict[str, str] = {}
    brief_files: dict[str, str] = {}
    shard_summaries: list[dict[str, object]] = []

    reg_header = ["art_key", "canonical_id", "shard", "hero", "status", "source_hash", "sibling_of"]
    brief_header = ["art_key", "subject", "viewpoint", "must_show_features", "accents", "references", "notes", *BRIEF_EXTRA_FIELDS]

    for pack_index, (shard_key, items) in enumerate(shards.items(), start=1):
        fname = shard_filename(shard_key)
        existing_state = load_existing_registry_state(reg_dir / fname) if preserve_existing_lifecycle else {}

        reg_rows: list[dict[str, str]] = []
        brief_rows: list[dict[str, str]] = []
        for p in items:
            status, source_hash, sibling_of = existing_state.get(p.art_key, ("BRIEFED", "", ""))
            reg_rows.append(
                {
                    "art_key": p.art_key,
                    "canonical_id": p.canonical_id,
                    "shard": shard_key,
                    "hero": "true" if p.hero else "false",
                    "status": status,
                    "source_hash": source_hash,
                    "sibling_of": sibling_of,
                }
            )
            brief_rows.append(build_brief_row(p))

        registry_files[fname] = render_tsv(
            reg_header,
            reg_rows,
            [
                f"# Living Atlas place-art registry shard {shard_key} (TV-812; ticket {SHARD_TICKETS[shard_key]}).",
                "# Canonical columns (art_key, canonical_id, shard, hero) are generated; status/source_hash/sibling_of are updated per shard PR.",
            ],
        )
        brief_files[fname] = render_tsv(
            brief_header,
            brief_rows,
            [
                f"# Living Atlas place-art briefs for shard {shard_key} (TV-812; ticket {SHARD_TICKETS[shard_key]}).",
                "# Drafts are not drawing instructions. READY requires factual review and verified visual references.",
            ],
        )

        regions = sorted({p.unesco_region for p in items}, key=lambda r: UNESCO_REGION_ORDER.get(r, 99))
        countries = sorted({p.primary_country for p in items})
        shard_summaries.append(
            {
                "shard": shard_key,
                "group": shard_key.split("/")[0],
                "ticket": SHARD_TICKETS[shard_key],
                "registryFile": f"catalogue-art/registry/{fname}",
                "briefsFile": f"catalogue-art/briefs/{fname}",
                "packChunk": f"composeApp/src/commonMain/composeResources/files/art/{pack_chunk_name(pack_index)}",
                "count": len(items),
                "heroCount": sum(1 for p in items if p.hero),
                "goldenCount": sum(1 for p in items if p.art_key in GOLDEN_SET),
                "regions": regions,
                "countryRange": [countries[0], countries[-1]] if countries else [],
            }
        )

    alias_header = ["alias_key", "canonical_art_key", "canonical_id", "unesco_ref", "shard", "reason"]
    alias_rows = [
        {
            "alias_key": a.alias_key,
            "canonical_art_key": a.canonical_art_key,
            "canonical_id": a.canonical_id,
            "unesco_ref": a.unesco_ref,
            "shard": a.shard,
            "reason": a.reason,
        }
        for a in aliases
    ]
    aliases_content = render_tsv(
        alias_header,
        alias_rows,
        [
            "# Living Atlas canonical art-key aliases derived from backend/src/main/resources/catalogue/sets/unesco-curated-map.tsv.",
            "# Alias keys share the artwork of their canonical curated sight row; never create duplicate registry rows for aliases.",
        ],
    )

    manifest_obj = {
        "schemaVersion": 1,
        "ticket": "TV-812",
        "catalogueEditionSha256": edition_hash,
        "totalCanonicalPlaces": len(places),
        "countsByGroup": {
            group: sum(1 for p in places if p.group == group) for group, _ in SHARD_GROUPS
        },
        "totalAliases": len(aliases),
        "preservedIllustrationKeys": len(existing_keys),
        "heroCount": sum(1 for p in places if p.hero),
        "maxShardSize": MAX_SHARD_SIZE,
        "shardCount": len(shard_summaries),
        "svgTokens": list(SVG_TOKENS),
        "accentPalette": list(ATLAS_PALETTE),
        "goldenArtKeys": list(GOLDEN_ART_KEYS),
        "shards": shard_summaries,
    }
    manifest_content = json.dumps(manifest_obj, indent=2, ensure_ascii=False) + "\n"

    return {
        "manifest": manifest_content,
        "manifest_obj": manifest_obj,
        "aliases": aliases_content,
        "registry_files": registry_files,
        "brief_files": brief_files,
        "places": places,
        "aliases_list": aliases,
    }


def write_artifacts(root: pathlib.Path, overwrite_briefs: bool = False) -> None:
    expected = build_expected_artifacts(root, preserve_existing_lifecycle=True)
    art_dir = root / "catalogue-art"
    outputs = {"manifest.json": expected["manifest"], "aliases.tsv": expected["aliases"]}
    for folder in ("registry", "briefs"):
        actual = {p.name for p in (art_dir / folder).glob("*.tsv")}
        extra = actual - set(expected["brief_files" if folder == "briefs" else "registry_files"])
        if extra:
            raise ValueError(f"Unexpected {folder} files; explicit migration required: {sorted(extra)}")
    for fname, content in expected["registry_files"].items():
        outputs[f"registry/{fname}"] = content
    for fname, content in expected["brief_files"].items():
        target = art_dir / "briefs" / fname
        if target.exists():
            old_header, old_rows = read_tsv(target)
            old_by_key = {r["art_key"]: r for r in old_rows}
            if len(old_by_key) != len(old_rows):
                raise ValueError(f"Duplicate brief art key in {target}")
            lines = content.splitlines()
            header = lines[2].split("\t")
            if old_header != header:
                raise ValueError(f"Brief schema mismatch: {target}; explicit migration required")
            new_rows = [dict(zip(header, line.split("\t"))) for line in lines[3:]]
            if overwrite_briefs and any(old_by_key.get(r["art_key"], r) != r for r in new_rows):
                raise ValueError(f"Refusing to overwrite edited briefs in {target}")
            merged = [old_by_key.get(r["art_key"], r) for r in new_rows]
            content = render_tsv(header, merged, lines[:2])
        outputs[f"briefs/{fname}"] = content
    with tempfile.TemporaryDirectory() as tmp:
        staged = pathlib.Path(tmp)
        catalogue = "backend/src/main/resources/catalogue"
        shutil.copytree(root / catalogue, staged / catalogue)
        staged_art = staged / "catalogue-art"
        staged_art.mkdir()
        for name in ("unesco-metadata.tsv", "assignments.tsv"):
            shutil.copyfile(art_dir / name, staged_art / name)
        # The featured edition is pinned source policy, not a generated output.
        # Carry the actual bytes into staging; missing or drifted policy must
        # still fail check_artifacts rather than be silently recreated.
        featured = art_dir / "featured-edition.json"
        if featured.is_file():
            shutil.copyfile(featured, staged_art / featured.name)
        for name, content in outputs.items():
            dest = staged_art / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(content, encoding="utf-8")
        if (art_dir / "STYLE.md").is_file():
            shutil.copyfile(art_dir / "STYLE.md", staged_art / "STYLE.md")
        for directory in ("reviews", "places", "artwork-reviews"):
            if (art_dir / directory).is_dir():
                shutil.copytree(art_dir / directory, staged_art / directory)
        errors = check_artifacts(staged)
        if errors:
            raise ValueError("Staged registry invalid: " + "; ".join(errors[:20]))
        for name, content in outputs.items():
            dest = art_dir / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="\n",
                                             dir=dest.parent, delete=False) as handle:
                handle.write(content)
                pending = pathlib.Path(handle.name)
            pending.replace(dest)


def is_original_golden(row: dict[str, str]) -> bool:
    """A narrow owner-reviewed path for original TV-890 artwork, never imported assets."""
    return (row.get("art_key") in GOLDEN_SET and row.get("brief_review_status") == "READY"
            and not row.get("references", "").strip())


def validate_brief_row(row: dict[str, str], shard_key: str) -> list[str]:
    errors: list[str] = []
    art_key = row["art_key"]
    if not row["subject"].strip():
        errors.append(f"{shard_key}/{art_key}: empty subject")
    if not row["viewpoint"].strip():
        errors.append(f"{shard_key}/{art_key}: empty viewpoint")

    features = [f.strip() for f in row["must_show_features"].split("|") if f.strip()]
    status = row.get("brief_review_status", "LEGACY")
    if status not in {"DRAFT", "READY"} and "brief_review_status" in row:
        errors.append(f"{shard_key}/{art_key}: invalid brief review status")
    if status == "DRAFT" and features:
        errors.append(f"{shard_key}/{art_key}: DRAFT features belong in candidate_features")
    if not ((len(features) == 0) if status == "DRAFT" else (2 <= len(features) <= 4)):
        errors.append(f"{shard_key}/{art_key}: expected 2-4 must_show_features, got {len(features)}")
    elif len({f.casefold() for f in features}) != len(features):
        errors.append(f"{shard_key}/{art_key}: duplicate must_show_features")

    if status == "DRAFT":
        candidates = [f.strip() for f in row.get("candidate_features", "").split("|") if f.strip()]
        if not 2 <= len(candidates) <= 4 or len({f.casefold() for f in candidates}) != len(candidates):
            errors.append(f"{shard_key}/{art_key}: DRAFT needs 2-4 distinct candidate_features")
        if row.get("signature_feature", "").strip() not in candidates:
            errors.append(f"{shard_key}/{art_key}: DRAFT signature must be an active candidate feature")
        if not row.get("composition", "").strip():
            errors.append(f"{shard_key}/{art_key}: DRAFT needs composition guidance")

    accents = [a.strip() for a in row["accents"].split("|") if a.strip()]
    if not (1 <= len(accents) <= 2):
        errors.append(f"{shard_key}/{art_key}: expected 1-2 accents, got {len(accents)}")
    elif len(set(accents)) != len(accents):
        errors.append(f"{shard_key}/{art_key}: duplicate accents")
    for a in accents:
        if a not in ATLAS_PALETTE_SET:
            errors.append(f"{shard_key}/{art_key}: unknown accent token {a!r}")

    refs = [r.strip() for r in row["references"].split("|") if r.strip()]
    if len(refs) < 2 and not is_original_golden(row):
        errors.append(f"{shard_key}/{art_key}: expected >=2 references, got {len(refs)}")
    urls = [ref.split(" ", 1)[0] for ref in refs]
    if len(urls) != len(set(urls)):
        errors.append(f"{shard_key}/{art_key}: duplicate reference URL")
    for ref in refs:
        label = ref.rsplit("(", 1)[-1].removesuffix(")")
        source, sep, licence = label.rpartition(", ")
        parsed = urllib.parse.urlsplit(ref.split(" ", 1)[0])
        licence_ok = re.fullmatch(r"(?:CC0(?: 1\.0)?|CC BY(?:-SA)? [1-4]\.0(?: IGO)?|Public Domain|ODbL 1\.0)", licence)
        pending = status == "DRAFT" and licence.startswith("licence unverified")
        if (not REFERENCE_RE.fullmatch(ref) or not sep or not source or not parsed.hostname
                or parsed.scheme != "https" or parsed.username or parsed.password or not (licence_ok or pending)):
            errors.append(f"{shard_key}/{art_key}: reference missing https URL or (source, licence): {ref!r}")

    if status == "READY":
        if row.get("signature_feature", "").strip() not in features:
            errors.append(f"{shard_key}/{art_key}: READY signature must be an approved must_show_feature")
        if row.get("lookalikes", "").startswith("Pending visual research") or row.get("distinguishing_features", "").startswith("Candidate comparison:"):
            errors.append(f"{shard_key}/{art_key}: READY needs verified visual comparisons, not draft suggestions")
        fields = ("signature_feature", "composition", "avoid", "lookalikes", "distinguishing_features", "reviewer")
        if not is_original_golden(row):
            fields += ("visual_story", "cultural_sensitivity")
        for field in fields:
            if not row.get(field, "").strip():
                errors.append(f"{shard_key}/{art_key}: READY brief needs {field}")
        for ref in refs:
            if any(token in ref.lower() for token in ("licence unverified", "search=", "openstreetmap.org/",
                                                     "wikidata.org/wiki/", "data.unesco.org/explore/")):
                errors.append(f"{shard_key}/{art_key}: READY requires specific verified references: {ref}")
        for feature in features:
            if any(token in feature.casefold() for token in ("distinctive primary architectural silhouette",
                       "characteristic facade and roof proportions", "representative motif for",
                       "signature terrain landform silhouette", "or water framing")):
                errors.append(f"{shard_key}/{art_key}: generic feature is not a factual checklist")
    if not row["notes"].strip():
        errors.append(f"{shard_key}/{art_key}: empty notes")
    return errors


def fingerprint(value: object) -> str:
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False,
                                     separators=(",", ":")).encode("utf-8")).hexdigest()


def review_path(root: pathlib.Path, shard: str, key: str) -> pathlib.Path:
    return root / "catalogue-art/reviews" / shard / f"{key}.json"


def review_template(place: PlaceRecord, row: dict[str, str]) -> dict:
    return {
        "schemaVersion": 2, "artKey": place.art_key,
        "placeSha256": fingerprint(asdict(place)), "briefSha256": fingerprint(row),
        "author": "", "reviewer": row.get("reviewer", ""), "reviewedOn": "",
        **({"method": "ORIGINAL_GOLDEN", "ownerReviewUrl": "", "originalWork": False,
            "verifiedFeatures": []} if is_original_golden(row) else {}),
        **({"componentSelection": {"scope": "", "componentRef": "", "rationale": ""}}
           if place.component_count > 1 else {}),
        "sources": [
            {"url": ref.split(" ", 1)[0], "title": "", "author": "",
             "licence": ref.rsplit(", ", 1)[-1].removesuffix(")"),
             "attribution": "", "features": [], "representativeComponent": "",
             "componentScope": "", "componentRef": ""}
            for ref in row["references"].split("|") if ref.strip()
        ],
    }


def validate_review(root: pathlib.Path, shard: str, place: PlaceRecord,
                    row: dict[str, str]) -> list[str]:
    path = review_path(root, shard, place.art_key)
    prefix = f"{place.art_key}: "
    if not path.is_file():
        return [prefix + "READY requires independent review evidence JSON"]
    try:
        evidence = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(evidence, dict):
            raise ValueError("review must be an object")
        expected = review_template(place, row)
        errors = []
        for field in ("schemaVersion", "artKey", "placeSha256", "briefSha256", "reviewer"):
            if evidence.get(field) != expected[field]:
                errors.append(prefix + f"review {field} mismatch; renewed review required")
        def nonempty(value):
            return isinstance(value, str) and bool(value.strip())
        author, reviewer = evidence.get("author"), evidence.get("reviewer")
        if not nonempty(author) or not nonempty(reviewer) or author.strip().casefold() == reviewer.strip().casefold():
            errors.append(prefix + "author and independent reviewer must be distinct declared identities")
        try:
            reviewed = date.fromisoformat(evidence["reviewedOn"])
            if reviewed.isoformat() != evidence["reviewedOn"]:
                raise ValueError("not ISO date")
        except (ValueError, KeyError, TypeError):
            errors.append(prefix + "reviewedOn must be an ISO calendar date")
        sources = evidence.get("sources")
        if not isinstance(sources, list) or not all(isinstance(item, dict) for item in sources):
            return errors + [prefix + "sources must be a list of evidence objects"]
        required = {f.strip() for f in row["must_show_features"].split("|") if f.strip()}
        covered = set()
        expected_refs = {source["url"]: source["licence"] for source in expected["sources"]}
        seen = set()
        component = row.get("representative_component", "").strip()
        component_covered = False
        selection = evidence.get("componentSelection")
        scope = component_ref = None
        if place.component_count > 1:
            if not isinstance(selection, dict):
                errors.append(prefix + "serial review needs structured componentSelection")
            else:
                scope, component_ref = selection.get("scope"), selection.get("componentRef")
                if not nonempty(selection.get("rationale")):
                    errors.append(prefix + "componentSelection needs a documented rationale")
                if scope == "COMPONENT":
                    if not isinstance(component_ref, str) or component_ref not in {p[0] for p in place.components}:
                        errors.append(prefix + "componentSelection must identify a pinned component of this property")
                elif scope == "PROPERTY_SYMBOLIC":
                    if component_ref != "":
                        errors.append(prefix + "property-wide symbolic motif must not assert a component ID")
                else:
                    errors.append(prefix + "componentSelection scope must be COMPONENT or PROPERTY_SYMBOLIC")
        elif selection is not None:
            errors.append(prefix + "non-serial review must not declare componentSelection")
        if is_original_golden(row):
            # This offline gate checks the declared repository owner, not who wrote the linked review.
            if reviewer != "mkordas":
                errors.append(prefix + "source-free golden review must declare the repository owner mkordas")
            if nonempty(author) and author.strip().lstrip("@").casefold() == "mkordas":
                errors.append(prefix + "the source-free golden reviewer must not author the artwork")
            if evidence.get("method") != "ORIGINAL_GOLDEN" or evidence.get("originalWork") is not True:
                errors.append(prefix + "source-free golden review requires original-work attestation")
            review_url = evidence.get("ownerReviewUrl")
            if not isinstance(review_url, str) or not re.fullmatch(
                r"https://github\.com/mkordas/tripventory/pull/[1-9][0-9]*(?:#(?:pullrequestreview|issuecomment)-[1-9][0-9]*)?",
                review_url,
            ):
                errors.append(prefix + "source-free golden review requires an owner review or merged PR link")
            verified = evidence.get("verifiedFeatures")
            if not isinstance(verified, list) or not all(isinstance(f, str) for f in verified) or (
                len(verified) != len(required) or set(verified) != required
            ):
                errors.append(prefix + "owner review must confirm the complete approved feature checklist")
            if sources:
                errors.append(prefix + "source-free golden review must not include source evidence")
            # Serial component pin and rationale above still apply; feature review
            # replaces the external source cross-reference for an original motif.
            return errors
        for source in sources:
            url = source.get("url")
            if not isinstance(url, str) or url in seen or url not in expected_refs:
                errors.append(prefix + "unknown or duplicate evidence URL")
                continue
            seen.add(url)
            if source.get("licence") != expected_refs[url]:
                errors.append(prefix + "source licence differs from brief")
            for field in ("title", "author", "attribution"):
                if not nonempty(source.get(field)):
                    errors.append(prefix + f"source needs {field}: {url}")
            features = source.get("features")
            if not isinstance(features, list) or not features or not all(isinstance(f, str) and f in required for f in features):
                errors.append(prefix + f"source needs exact approved feature evidence: {url}")
            else:
                covered.update(features)
            component_covered |= bool(component and scope in {"COMPONENT", "PROPERTY_SYMBOLIC"}
                                      and source.get("representativeComponent") == component
                                      and source.get("componentScope") == scope
                                      and source.get("componentRef") == component_ref)
        if seen != set(expected_refs) or len(seen) < 2:
            errors.append(prefix + "review must cover every specific reference (at least two)")
        if covered != required:
            errors.append(prefix + "approved features lack source evidence")
        if place.component_count > 1 and not component_covered:
            errors.append(prefix + "representative component lacks matching structured source evidence")
        return errors
    except (ValueError, OSError, TypeError, KeyError) as exc:
        return [prefix + f"invalid review evidence: {exc}"]


def validate_artwork_binding(root: pathlib.Path, shard: str, place: PlaceRecord,
                             row: dict[str, str], source_hash: str) -> list[str]:
    """Bind REVIEWED to the exact inputs; TV-870 verifies the actual G1–G4 results."""
    art_dir = root / "catalogue-art"
    path = art_dir / "artwork-reviews" / shard / f"{place.art_key}.json"
    try:
        evidence = json.loads(path.read_text(encoding="utf-8"))
        style = (art_dir / "STYLE.md").read_bytes()
        factual = review_path(root, shard, place.art_key).read_bytes()
        expected = {
            "schemaVersion": 1, "artKey": place.art_key, "svgSha256": source_hash,
            "placeSha256": fingerprint(asdict(place)), "briefSha256": fingerprint(row),
            "directionSha256": hashlib.sha256(style).hexdigest(),
            "factualReviewSha256": hashlib.sha256(factual).hexdigest(),
        }
        if not isinstance(evidence, dict):
            raise ValueError("artwork review must be an object")
        errors = [f"{place.art_key}: artwork review {field} mismatch"
                  for field, value in expected.items() if evidence.get(field) != value]
        if not isinstance(evidence.get("rendererVersion"), str) or not evidence["rendererVersion"].strip():
            errors.append(f"{place.art_key}: artwork review requires rendererVersion")
        return errors
    except (OSError, ValueError, TypeError) as exc:
        return [f"{place.art_key}: REVIEWED requires artwork review binding: {exc}"]


def check_artifacts(root: pathlib.Path, strict_briefs: bool = False, require_ready: bool = False,
                    ready_shard: str | None = None) -> list[str]:
    errors: list[str] = []
    art_dir = root / "catalogue-art"
    production = art_dir / "places" / "production"
    approval = production / "owner-approved.json"
    approved_sources = {
        record["canonicalKey"]: production / f'{record["packKey"]}.svg'
        for record in json.loads(approval.read_text(encoding="utf-8"))["artwork"]
    } if approval.is_file() else {}
    reg_dir = art_dir / "registry"
    briefs_dir = art_dir / "briefs"

    expected = build_expected_artifacts(root, preserve_existing_lifecycle=True)
    if ready_shard not in (None, "golden") and ready_shard not in {s["shard"] for s in expected["manifest_obj"]["shards"]}:
        return [f"Unknown readiness shard: {ready_shard}"]

    manifest_path = art_dir / "manifest.json"
    if not manifest_path.is_file():
        errors.append("Missing catalogue-art/manifest.json")
    elif manifest_path.read_text(encoding="utf-8") != expected["manifest"]:
        errors.append("catalogue-art/manifest.json is out of date (run scripts/generate-art-registry.py)")

    aliases_path = art_dir / "aliases.tsv"
    if not aliases_path.is_file():
        errors.append("Missing catalogue-art/aliases.tsv")
    elif aliases_path.read_text(encoding="utf-8") != expected["aliases"]:
        errors.append("catalogue-art/aliases.tsv is out of date (run scripts/generate-art-registry.py)")

    featured_path = art_dir / "featured-edition.json"
    if not featured_path.is_file():
        errors.append("Missing catalogue-art/featured-edition.json")
    else:
        try:
            featured = json.loads(featured_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as exc:
            errors.append(f"catalogue-art/featured-edition.json is not valid JSON: {exc}")
        else:
            keys = featured.get("artKeys") if isinstance(featured, dict) else None
            if (
                not isinstance(featured, dict)
                or set(featured) != {"schemaVersion", "ticket", "edition", "denominator", "artKeys"}
                or type(featured.get("schemaVersion")) is not int
                or featured.get("schemaVersion") != 1
                or featured.get("ticket") != "TV-817"
                or featured.get("edition") != "golden"
                or type(featured.get("denominator")) is not int
                or featured.get("denominator") != 24
                or keys != list(GOLDEN_ART_KEYS)
            ):
                errors.append("catalogue-art/featured-edition.json must list the exact fixed golden 24")

    expected_fnames = set(expected["registry_files"].keys())
    actual_reg_fnames = {p.name for p in reg_dir.glob("*.tsv")} if reg_dir.is_dir() else set()
    actual_brief_fnames = {p.name for p in briefs_dir.glob("*.tsv")} if briefs_dir.is_dir() else set()

    if actual_reg_fnames != expected_fnames:
        errors.append(f"Registry shard file mismatch: extra={sorted(actual_reg_fnames - expected_fnames)}, missing={sorted(expected_fnames - actual_reg_fnames)}")
    if actual_brief_fnames != expected_fnames:
        errors.append(f"Brief shard file mismatch: extra={sorted(actual_brief_fnames - expected_fnames)}, missing={sorted(expected_fnames - actual_brief_fnames)}")

    places_by_key = {p.art_key: p for p in expected["places"]}
    seen_art_keys: set[str] = set()
    seen_canonical_ids: set[str] = set()
    alias_keys = {a.alias_key for a in expected["aliases_list"]}
    sibling_links: list[tuple[str, str]] = []
    pack_chunks: set[str] = set()

    for s in expected["manifest_obj"]["shards"]:
        if s["count"] > MAX_SHARD_SIZE:
            errors.append(f"Shard {s['shard']} exceeds max size {MAX_SHARD_SIZE}: {s['count']}")
        if s["packChunk"] in pack_chunks:
            errors.append(f"Duplicate packChunk assignment: {s['packChunk']}")
        pack_chunks.add(s["packChunk"])

    for fname in sorted(expected_fnames):
        reg_path = reg_dir / fname
        brief_path = briefs_dir / fname
        if not reg_path.is_file() or not brief_path.is_file():
            continue

        if reg_path.stat().st_size > MAX_FILE_BYTES:
            errors.append(f"{reg_path.name} exceeds {MAX_FILE_BYTES} bytes")
        if brief_path.stat().st_size > MAX_FILE_BYTES:
            errors.append(f"{brief_path.name} exceeds {MAX_FILE_BYTES} bytes")

        actual_reg_text = reg_path.read_text(encoding="utf-8")
        if actual_reg_text != expected["registry_files"][fname]:
            errors.append(f"catalogue-art/registry/{fname} differs from deterministic expected registry")

        _, reg_rows = read_tsv(reg_path)
        brief_header, brief_rows = read_tsv(brief_path)
        if brief_header != ["art_key", "subject", "viewpoint", "must_show_features", "accents", "references", "notes", *BRIEF_EXTRA_FIELDS]:
            errors.append(f"{fname}: incorrect brief schema")

        if len(reg_rows) > MAX_SHARD_SIZE:
            errors.append(f"catalogue-art/registry/{fname} has {len(reg_rows)} rows (limit {MAX_SHARD_SIZE})")

        if [r["art_key"] for r in reg_rows] != [r["art_key"] for r in brief_rows]:
            errors.append(f"Bijection/order mismatch between registry/{fname} and briefs/{fname}")

        for r in reg_rows:
            ak = r["art_key"]
            cid = r["canonical_id"]
            if ak in seen_art_keys:
                errors.append(f"Duplicate art_key across registry: {ak}")
            seen_art_keys.add(ak)
            if cid in seen_canonical_ids:
                errors.append(f"Duplicate canonical_id across registry: {cid}")
            seen_canonical_ids.add(cid)
            if ak in alias_keys:
                errors.append(f"Alias key {ak} appears as standalone registry row")
            status = r["status"]
            shash = r["source_hash"]
            if status not in VALID_STATUSES:
                errors.append(f"{ak}: invalid status {status!r}")
            if status == "BRIEFED" and shash:
                errors.append(f"{ak}: BRIEFED row must not have source_hash")
            if (status in ("DRAWN", "REVIEWED") or shash) and not SHA256_RE.fullmatch(shash):
                errors.append(f"{ak}: {status} row must have 64-char sha256 source_hash")
            shard_svg = art_dir / "places" / r["shard"] / f"{ak}.svg"
            if ak in approved_sources and shard_svg.is_file():
                errors.append(f"{ak}: approved production drawing already exists; remove duplicate shard SVG")
            if status in {"DRAWN", "REVIEWED"}:
                svg = approved_sources.get(ak, shard_svg)
                if not svg.is_file():
                    errors.append(f"{ak}: {status} requires an existing SVG")
                elif hashlib.sha256(svg.read_bytes()).hexdigest() != shash:
                    errors.append(f"{ak}: source_hash does not match SVG bytes")
            if r["sibling_of"]:
                sibling_links.append((ak, r["sibling_of"]))

        parts = fname[:-4].rsplit("-", 1)
        shard_key = f"{parts[0]}/{parts[1]}"
        registry_by_key = {r["art_key"]: r for r in reg_rows}
        lifecycle_by_key = {key: row["status"] for key, row in registry_by_key.items()}
        for b in brief_rows:
            errors.extend(validate_brief_row(b, shard_key))
            key = b["art_key"]
            ready = b.get("brief_review_status") == "READY"
            required_here = require_ready and (
                ready_shard is None or ready_shard == shard_key or (ready_shard == "golden" and key in GOLDEN_SET)
            )
            if (required_here or lifecycle_by_key.get(key) in {"DRAWN", "REVIEWED"}) and not ready:
                errors.append(f"{key}: factual brief must be READY before drawing")
            place = places_by_key.get(key)
            if ready and place:
                candidate = SERIAL_COMPONENT_CANDIDATES.get(key)
                if candidate and candidate.get("reconciliation_reason"):
                    errors.append(f"{key}: resolve official/pinned component crosswalk before READY")
                errors.extend(validate_review(root, shard_key, place, b))
                if lifecycle_by_key.get(key) == "REVIEWED":
                    errors.extend(validate_artwork_binding(root, shard_key, place, b,
                                                          registry_by_key[key]["source_hash"]))
            if ready and place and place.component_count > 1 and not b.get("representative_component", "").strip():
                errors.append(f"{key}: READY serial brief needs a named representative component")

        if strict_briefs and brief_path.read_text(encoding="utf-8") != expected["brief_files"][fname]:
            errors.append(f"catalogue-art/briefs/{fname} differs from generated default briefs")

    for ak, sib in sibling_links:
        if sib == ak:
            errors.append(f"{ak}: sibling_of cannot reference itself")
        elif sib not in seen_art_keys:
            errors.append(f"{ak}: sibling_of references unknown art_key {sib!r}")

    links = dict(sibling_links)
    for origin in links:
        seen: set[str] = set()
        current = origin
        while current in links:
            if current in seen:
                errors.append(f"{origin}: cyclic sibling_of chain")
                break
            seen.add(current)
            current = links[current]

    expected_art_keys = {p.art_key for p in expected["places"]}
    if seen_art_keys != expected_art_keys:
        errors.append(
            f"Canonical bijection failed: missing={len(expected_art_keys - seen_art_keys)}, extra={len(seen_art_keys - expected_art_keys)}"
        )

    return errors


# Lexical signals help prioritize actual render comparisons; they are not visual recognition scores.
ICON_MOTIF_STOPWORDS = frozenset(
    "a an and the of in at with on to from for by or as its their this that visible documented "
    "distinctive large small low high wide narrow dark light ancient historic original characteristic "
    "representative feature view exterior interior landscape surrounding background foreground detail "
    "shape forms form primary main central stone site area natural scenic different quiet typical "
    "traditional local scene silhouette simplified symbolic proposed actual specific near steep broad "
    "long tall layered neutral".split()
)


def _normalized_icon_motif(value: str) -> str:
    normalized = unicodedata.normalize("NFKD", value.casefold())
    return " ".join(re.findall(r"[a-z0-9]+", "".join(c for c in normalized if not unicodedata.combining(c))))


def _icon_motif_tokens(value: str) -> frozenset[str]:
    return frozenset(
        word.removesuffix("s") for word in _normalized_icon_motif(value).split()
        if len(word) >= 3 and word.removesuffix("s") not in ICON_MOTIF_STOPWORDS
    )


def icon_motif_pairs(rows: list[dict[str, str]]) -> list[dict]:
    """Deterministic exact/near textual matches, never an automatic rejection."""
    ordered = sorted(rows, key=lambda row: row["art_key"])
    normalized = [_normalized_icon_motif(row["primary_motif"]) for row in ordered]
    tokens = [_icon_motif_tokens(row["primary_motif"]) for row in ordered]
    result = []
    for i, left in enumerate(ordered):
        for j in range(i + 1, len(ordered)):
            exact = bool(normalized[i]) and normalized[i] == normalized[j]
            shared = tokens[i] & tokens[j]
            if not exact and len(shared) < 2:
                continue
            union = tokens[i] | tokens[j]
            # Integer comparison avoids threshold rounding differences.
            if not exact and 100 * len(shared) < 65 * len(union):
                continue
            result.append({
                "left": left["art_key"],
                "right": ordered[j]["art_key"],
                "left_motif": left["primary_motif"],
                "right_motif": ordered[j]["primary_motif"],
                "kind": "EXACT_TEXT" if exact else "TOKEN_OVERLAP",
                "token_similarity": round(len(shared) / len(union), 4) if union else None,
                "shared_terms": sorted(shared),
            })
    return result


def effective_lod_guidance(brief: dict[str, str]) -> dict[str, str]:
    """Resolve explicit per-size overrides or shared defaults without duplicating editorial prose."""
    field = "must_show_features" if brief["brief_review_status"] == "READY" else "candidate_features"
    primary = brief["signature_feature"].strip()
    secondary = [f.strip() for f in brief[field].split("|") if f.strip() and f.strip() != primary]
    composition = brief["composition"].strip()
    parts = re.split(r"(24 dp|48 dp|PLATE):", composition, flags=re.IGNORECASE)
    explicit = {parts[i].casefold(): parts[i + 1].strip()
                for i in range(1, len(parts), 2) if parts[i + 1].strip()}
    cue = secondary[0] if secondary else "a documented distinguishing feature"
    return {
        "glyph_guidance": explicit.get("24 dp", f"One recognizable silhouette: {primary}."),
        "icon_guidance": explicit.get("48 dp", f"Keep the primary silhouette; add at most one distinguishing cue ({cue}) if legible."),
        "plate_guidance": explicit.get("plate", "Add only documented supporting context from the brief and selected references; do not invent detail."),
    }


def build_icon_audit(root: pathlib.Path = ROOT) -> dict:
    """Read live brief files, not historical editorial reports."""
    places, _, _ = load_canonical_places(root)
    shards, owners = assign_shards(places, root)
    rows: list[dict[str, str]] = []
    seen: set[str] = set()
    for shard in sorted(shards):
        if not shards[shard]:
            continue
        _, briefs = read_tsv(root / "catalogue-art/briefs" / shard_filename(shard))
        for brief in briefs:
            key = brief["art_key"]
            if key in seen or owners.get(key) != shard:
                raise ValueError(f"Duplicate, unknown or misplaced icon brief: {key}")
            seen.add(key)
            errors = validate_brief_row(brief, shard)
            if errors:
                raise ValueError("; ".join(errors))
            status = brief["brief_review_status"]
            primary = brief["signature_feature"].strip()
            rows.append({
                "art_key": key, "shard": shard, "subject": brief["subject"],
                "primary_motif": primary, "brief_review_status": status,
                "composition": brief["composition"],
                "representative_component": brief["representative_component"],
                **effective_lod_guidance(brief),
            })
    if seen != set(owners):
        raise ValueError(f"Icon audit coverage mismatch: missing {sorted(set(owners) - seen)}")
    rows.sort(key=lambda row: row["art_key"])
    place_by_key = {p.art_key: p for p in places}
    component_research_queue = []
    component_reconciliation_queue = []
    for row in rows:
        place = place_by_key[row["art_key"]]
        candidate = SERIAL_COMPONENT_CANDIDATES.get(row["art_key"])
        if place.component_count > 1 and candidate and candidate.get("reconciliation_reason"):
            component_reconciliation_queue.append({
                "art_key": row["art_key"], "shard": row["shard"],
                "official_component_ref": candidate["official_component_ref"],
                "reason": candidate["reconciliation_reason"],
                "evidence_url": candidate["evidence_url"],
            })
        if place.component_count > 1 and not row["representative_component"].strip():
            component_research_queue.append({
                "art_key": row["art_key"], "shard": row["shard"], "subject": row["subject"],
                "component_count": place.component_count,
                "component_listing": (f"https://whc.unesco.org/en/list/{place.unesco_ref}/maps/"
                                      if place.unesco_ref else ""),
            })
    return {
        "catalogue_edition_sha256": compute_edition_hash(root),
        "total": len(rows),
        "method": "Normalized exact text or >=0.65 Jaccard overlap with >=2 shared motif terms. Not visual evidence.",
        "briefs": rows,
        "potential_pairs": icon_motif_pairs(rows),
        "component_research_queue": component_research_queue,
        "component_reconciliation_queue": component_reconciliation_queue,
    }


def validate_ownership_transition(old_assignments: list[dict[str, str]], new_assignments: list[dict[str, str]],
                                  old_manifest: dict, new_manifest: dict) -> list[str]:
    """Compare against a trusted base revision, including retired reservations."""
    errors = []
    new_owners = {r["art_key"]: r["shard"] for r in new_assignments}
    for row in old_assignments:
        if new_owners.get(row["art_key"]) != row["shard"]:
            errors.append(f"Existing assignment moved or removed: {row['art_key']}")
    for shard in {r["shard"] for r in old_assignments}:
        previous = [r["art_key"] for r in old_assignments if r["shard"] == shard]
        current = [r["art_key"] for r in new_assignments if r["shard"] == shard]
        if current[:len(previous)] != previous:
            errors.append(f"Existing assignment order changed: {shard}")
    new_shards = {s["shard"]: s for s in new_manifest["shards"]}
    for previous in old_manifest["shards"]:
        current = new_shards.get(previous["shard"], {})
        for field in ("ticket", "registryFile", "briefsFile", "packChunk"):
            if current.get(field) != previous[field]:
                errors.append(f"Existing shard {previous['shard']} changed {field}")
    return errors


def check_base_ownership(root: pathlib.Path, base_ref: str) -> list[str]:
    if not re.fullmatch(r"[0-9a-f]{40}", base_ref):
        raise ValueError("base ref must be a full Git commit SHA")
    def git(*args):
        return subprocess.check_output(["git", "-C", str(root), *args], text=True, encoding="utf-8")
    assignments = "catalogue-art/assignments.tsv"
    manifest = "catalogue-art/manifest.json"
    existing = git("ls-tree", "--name-only", base_ref, "--", assignments, manifest).splitlines()
    if not existing:
        return []  # Initial registry introduction.
    if set(existing) != {assignments, manifest}:
        raise ValueError("Base revision has incomplete ownership files")
    with tempfile.TemporaryDirectory() as tmp:
        base_file = pathlib.Path(tmp) / "assignments.tsv"
        base_file.write_text(git("show", f"{base_ref}:{assignments}"), encoding="utf-8")
        _, previous = read_tsv(base_file)
    _, current = read_tsv(root / assignments)
    return validate_ownership_transition(previous, current, json.loads(git("show", f"{base_ref}:{manifest}")),
                                         json.loads((root / manifest).read_text(encoding="utf-8")))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate or verify the Living Atlas art registry, briefs, and shard plan.")
    parser.add_argument("--icon-audit", action="store_true", help="Print current motif inventory and lexical collision candidates as JSON; no file changes.")
    parser.add_argument("--review-template", metavar="ART_KEY", help="Print unsigned evidence template for a prepared READY brief.")
    parser.add_argument("--check", action="store_true", help="Verify existing registry, briefs, aliases, and manifest offline.")
    parser.add_argument("--base-ref", help="With --check, protect existing assignments and pack ownership against a full base commit SHA.")
    parser.add_argument("--require-ready", action="store_true", help="Require every brief to pass the factual readiness gate.")
    parser.add_argument("--shard", help="Limit factual readiness to one shard (e.g. non-unesco/01) or the golden 24.")
    parser.add_argument("--strict-briefs", action="store_true", help="With --check, also require byte-exact match with generated briefs.")
    parser.add_argument("--overwrite-briefs", action="store_true", help="Require generated defaults; refuse to overwrite edited briefs.")
    args = parser.parse_args(argv)
    if (args.require_ready or args.strict_briefs or args.base_ref) and not args.check:
        parser.error("--require-ready, --strict-briefs and --base-ref require --check")
    if args.shard and not args.require_ready:
        parser.error("--shard requires --require-ready")

    if args.icon_audit:
        if args.check or args.review_template or args.overwrite_briefs:
            parser.error("--icon-audit cannot be combined with check, template or generation flags")
        try:
            print(json.dumps(build_icon_audit(ROOT), indent=2, ensure_ascii=False))
            return 0
        except (ValueError, OSError, KeyError) as exc:
            print(f"ERROR: cannot audit icon motifs: {exc}", file=sys.stderr)
            return 1

    if args.review_template:
        if args.check or args.overwrite_briefs:
            parser.error("--review-template cannot be combined with check or generation flags")
        try:
            places, _, _ = load_canonical_places(ROOT)
            place = next(p for p in places if p.art_key == args.review_template)
            _, owners = assign_shards(places, ROOT)
            _, rows = read_tsv(BRIEFS_DIR / shard_filename(owners[place.art_key]))
            row = next(r for r in rows if r["art_key"] == place.art_key)
            if row["brief_review_status"] != "READY":
                raise ValueError("prepare the READY row before creating its unsigned evidence template")
            print(json.dumps(review_template(place, row), indent=2, ensure_ascii=False))
            return 0
        except (StopIteration, ValueError, OSError, KeyError) as exc:
            print(f"ERROR: cannot prepare review template: {exc}", file=sys.stderr)
            return 1

    if args.check:
        try:
            errors = check_artifacts(ROOT, strict_briefs=args.strict_briefs, require_ready=args.require_ready, ready_shard=args.shard)
            if args.base_ref:
                errors.extend(check_base_ownership(ROOT, args.base_ref))
        except (ValueError, OSError, KeyError, subprocess.CalledProcessError) as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 1
        if errors:
            for e in errors[:40]:
                print(f"ERROR: {e}", file=sys.stderr)
            if len(errors) > 40:
                print(f"... and {len(errors) - 40} more errors", file=sys.stderr)
            return 1
        manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
        print(
            f"OK: {manifest['totalCanonicalPlaces']} canonical places across {manifest['shardCount']} shards "
            f"(max <= {manifest['maxShardSize']}), {manifest['totalAliases']} aliases, "
            f"{manifest['heroCount']} heroes, edition {manifest['catalogueEditionSha256'][:12]}."
        )
        return 0

    try:
        write_artifacts(ROOT, overwrite_briefs=args.overwrite_briefs)
    except (ValueError, OSError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    errors = check_artifacts(ROOT, strict_briefs=args.overwrite_briefs)
    if errors:
        for e in errors[:20]:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    print(
        f"Generated {manifest['totalCanonicalPlaces']} canonical places across {manifest['shardCount']} shards "
        f"({manifest['totalAliases']} aliases, {manifest['heroCount']} heroes, edition {manifest['catalogueEditionSha256'][:12]})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
