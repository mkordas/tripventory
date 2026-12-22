# Signature Places & City-Attraction Equivalents Coverage (`TV-1170`, `OD-62`, `OD-64`)

## Purpose & Honesty Rules

1. **OD-64 — City becomes its attraction (`city-attraction-equivalents.tsv`).**
   When a city has a reviewed, destination-equivalent UNESCO property (e.g., Siena → *Historic Centre of Siena*, Assisi → *Assisi, the Basilica of San Francesco and Other Franciscan Sites*, Venice → *Venice and its Lagoon*), every trip flow shows and saves **one** attraction item with a one-tap **"Just the town"** (`PL: "Tylko miasto"`) toggle. The attraction implies its city at read time via reviewed `WITHIN_CITY_BOUNDARY` edges imported by `SignaturePlaceCatalogImporter` (`@Order(30)`).
2. **OD-62 — Signature Places (`signature-places.tsv`).**
   Only reviewed `DESTINATION_EQUIVALENT` or strictly vetted compact `SIGNATURE_LANDMARK` rows may be preselected in Story Review. A model confidence score never triggers preselection. Large multi-purpose cities (Paris, London, New York, Sydney, Cologne, Rome, etc.) are **never** preselected.
3. **Suppression rules.**
   Substitutions and suggestions are suppressed on: transit / "drove through", business-only visits, "saw from far away", visit years earlier than `historical_from_year`, and explicit negations appearing **anywhere** in the story (before or after a positive mention). Per-visit `"Just the town"` choices and rejected suggestions persist so retries never re-select them.

## Global Coverage Summary (v2 — Pass 2 Reconciled)

| Region | `city-attraction-equivalents.tsv` rows | Notable Examples |
|---|---:|---|
| Europe | 37 | Siena (`717`), Assisi (`990`), Venice (`394`), Verona (`797`), Bruges (`996`), Dubrovnik (`95`), Toledo (`379`), Český Krumlov (`617`), Salzburg (`784`), Tallinn (`822`), Vilnius (`541`), Valletta (`131`), Zamość (`564`), Kotor (`125`), Bath (`428`), Berne (`267`), San Marino (`1245`), Safranbolu (`614`) |
| Asia | 10 | Hoi An (`948`), Luang Prabang (`479`), Lijiang (`811`), Ping Yao (`812`), Ayutthaya (`576`), Galle (`451`), Vigan (`502`), Bukhara (`602`), Khiva (`543`), Macao (`1110`) |
| Americas | 11 | Antigua Guatemala (`65`), Cartagena (`285`), Quebec City (`300`), Sucre (`566`), Arequipa (`1016`), Ouro Preto (`124`), Olinda (`189`), Colonia del Sacramento (`747`), Guanajuato (`482`), Lunenburg (`741`), Quito (`2`) |
| Africa | 5 | Lamu (`1055`), Stone Town / Zanzibar City (`173`), Essaouira (`753`), Fez (`170`), Sousse (`498`) |
| **Total OD-64 mapped pairs** | **63** | All 63 verified against `unesco-sites.tsv`; **38** carry verified `city_geonames_id` (incl. `Tallinn 588409`, `Vilnius 593116`, `Valletta 2562305` from `world-capitals.tsv`, plus `Verona 6541865`, `Khiva 1513604` from `unesco-sites.tsv`); **25** fall back deterministically to `(iso3, canonical_name/alias)` rather than fabricating unverified IDs |

**Curated-map reconciliation:** Auditing `city-attraction-equivalents.tsv` and `signature-places.tsv` against `unesco-curated-map.tsv` confirms that only two OD-64 pairs appear in the curated map: **Dubrovnik (`95` / `dubrovnik-old-town`, *Old City of Dubrovnik*)** and **Cartagena (`285` / `cartagena-old-town`, *Port, Fortresses and Group of Monuments, Cartagena*)**. Both describe the walled historic city itself rather than a single monument conflated with a broader historic centre, so both remain OD-53-safe.

**OD-11 City Progress note:** `WITHIN_CITY_BOUNDARY` links allow attraction visits to imply their city in history and footprint. Only capitals and *World Top Cities 250* (e.g., **Venice**) appear as counted/ranked visible cities. Compact towns such as **Siena**, **Assisi**, **Pisa**, and **Mariazell** belong in story and visit history but are **not** counted or ranked in visible city totals.

## §4.6 Monument-vs-Historic-Centre Conflated Pairs (Owner Decision Required — OD-53)

Per `OD-53` (merge only identical objects) and brief §4.6, **none** of the pairs below are mapped in `city-attraction-equivalents.tsv` or allowed to preselect in `signature-places.tsv`. No entities were split or merged autonomously.

| UNESCO Ref | Curated Slug | UNESCO Property Name | Conflict / Note |
|---|---|---|---|
| `91` | `colosseum` | Historic Centre of Rome, the Properties of the Holy See… | Transboundary `ITA|VAT`; Colosseum is `ITA` only; conflates whole historic centre with one monument |
| `395` | `leaning-tower-pisa` | Piazza del Duomo, Pisa | Conflates Leaning Tower with full Piazza del Duomo ensemble |
| `174` | `duomo-florence` | Historic Centre of Florence | Conflates cathedral with entire historic centre |
| `29` | `wawel-castle` | Historic Centre of Kraków | Conflates Wawel Castle with historic centre |
| `616` | `prague-castle` | Historic Centre of Prague | Conflates Prague Castle with historic centre |
| `540` | `hermitage-winter-palace` | Historic Centre of Saint Petersburg… | Conflates museum/palace with full historic centre |
| `313` | `mezquita-cordoba` | Historic Centre of Cordoba | Conflates Mezquita with historic centre |
| `331` | `jemaa-el-fnaa` | Medina of Marrakesh | Conflates square with entire medina |
| `148` | `western-wall-jerusalem` | Old City of Jerusalem and its Walls | Conflates Western Wall with entire Old City |
| `603` | `registan-samarkand` | Samarkand – Crossroad of Cultures | Conflates Registan with whole property |
| `116` | `great-mosque-djenne` | Old Towns of Djenné | Conflates Great Mosque with old towns |
| `356` | `hagia-sophia` | Historic Areas of Istanbul | Large multi-purpose city + monument conflation |
| `400` | `buda-castle` | Budapest, Banks of the Danube and Buda Castle Quarter | Large multi-purpose city + district conflation |
| `688` | `kinkaku-ji` | Historic Monuments of Ancient Kyoto | Multi-city serial property conflated with one pavilion |
| `545` | `kremlin-red-square` | Kremlin and Red Square, Moscow | Multi-purpose capital landmark |
| `707` | `potala-palace` | Historic Ensemble of the Potala Palace, Lhasa | Ensemble vs palace |

## Missing-Catalogue Candidates (Not Yet Added)

| Candidate Place | Country | Source / Note |
|---|---|---|
| Basilica of Mariazell (*Basilika Mariä Geburt*) | `AUT` | Major Central European pilgrimage church referenced in Travel Story acceptance structure; not currently in UNESCO WHL or curated sets. Adding it requires following the standalone-sight catalogue, rights, and art rules. |
| Compact historic towns outside UNESCO (e.g., Hallstatt outskirts, Alberobello already covered by `787`, Rothenburg ob der Tauber) | Various | Tracked for future reviewed editions; no unverified runtime guesses. |

## Verification & Repeatability

- `SignaturePlaceCatalogIntegrityTest` checks TSV structure, duplicate refs, UNESCO existence, and zero §4.6 violations.
- `SignaturePlacesIntegrationTest` verifies `WITHIN_CITY_BOUNDARY` propagation on real PostGIS, OD-11 city visibility rules (Siena vs Venice), suppression rules, and `"Just the town"` toggling both ways.
- To extend coverage, append reviewed rows with bumped `version`, verify `city_geonames_id` / `attraction_unesco_ref` against `unesco-sites.tsv`, run `SignaturePlaceCatalogIntegrityTest` and `SignaturePlacesIntegrationTest`, and update the regional table above.
