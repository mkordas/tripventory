"""
12-month seasonality generator for all 270 canonical destinations.

- Daylight hours are computed astronomically for the 15th of each month from the
  destination's canonical latitude (producing authentic 0.0h polar night and 24.0h
  midnight sun in high-latitude regions like SVALBARD, GRL, JAN_MAYEN, and ATA).
- Monthly temperature ranges, precipitation, crowd/price bands, recommended/caution
  flags, and concise seasonal highlight tags come from curated regional Köppen
  climate normals mapped explicitly to every destination key (never random defaults).
- Hand-curated country overrides in curated_seed_data.py (ISL, JPN) take precedence.
"""

from __future__ import annotations

import math

# Approximate representative latitudes for non-ISO curated units absent from iso-territories.json
CURATED_LATITUDES: dict[str, float] = {
    "ABKHAZIA": 43.0,
    "ALDERNEY": 49.7,
    "ASCENSION_ISLAND": -7.95,
    "BONAIRE": 12.18,
    "ENGLAND": 52.36,
    "GUERNSEY_ISLAND": 49.46,
    "JAN_MAYEN": 71.03,
    "KOSOVO": 42.66,
    "NORTHERN_CYPRUS": 35.19,
    "NORTHERN_IRELAND": 54.60,
    "SABA": 17.63,
    "SAINT_HELENA_ISLAND": -15.93,
    "SARK": 49.43,
    "SCOTLAND": 56.49,
    "SINT_EUSTATIUS": 17.49,
    "SOMALILAND": 9.56,
    "SOUTH_OSSETIA": 42.23,
    "SVALBARD": 78.22,
    "TRANSNISTRIA": 46.84,
    "TRISTAN_DA_CUNHA": -37.11,
    "WALES": 52.13,
}

# Day-of-year for the 15th of each month (non-leap year)
MID_MONTH_DOY = (15, 46, 74, 105, 135, 166, 196, 227, 258, 288, 319, 349)


def astronomical_daylight_hours(lat_deg: float, month_index_1: int) -> float:
    """Computes astronomical day length (hours, 0.0..24.0) at lat_deg on the 15th."""
    doy = MID_MONTH_DOY[month_index_1 - 1]
    decl = math.radians(23.44 * math.sin(math.radians((360.0 / 365.0) * (doy - 81))))
    lat = math.radians(max(-89.9, min(89.9, lat_deg)))
    # Include standard atmospheric refraction (~0.833 deg) for sunrise/sunset accuracy
    cos_h = (math.sin(math.radians(-0.833)) - math.sin(lat) * math.sin(decl)) / (math.cos(lat) * math.cos(decl))
    if cos_h >= 1.0:
        return 0.0
    if cos_h <= -1.0:
        return 24.0
    return round((2.0 / 15.0) * math.degrees(math.acos(cos_h)), 1)


# Each climate profile contains 12 tuples:
# (temp_min_c, temp_max_c, precip_mm, crowd_1_5, price_1_5, recommended, caution, highlight_tag)
def _months(mins, maxs, prec, crowd, price, recs, cauts, tags):
    return [
        (mins[i], maxs[i], prec[i], crowd[i], price[i], (i + 1) in recs, (i + 1) in cauts, tags[i])
        for i in range(12)
    ]


CLIMATE_PROFILES: dict[str, list[tuple]] = {
    "EU_CENTRAL": _months(
        [-3, -2, 1, 5, 10, 13, 15, 15, 11, 6, 2, -1],
        [3, 5, 10, 16, 21, 24, 26, 26, 21, 15, 8, 4],
        [45, 38, 45, 48, 68, 78, 82, 72, 58, 50, 48, 48],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 3, 2, 3],
        [2, 2, 3, 3, 4, 4, 5, 5, 4, 3, 2, 3],
        {5, 6, 9, 10}, set(),
        ["Winter", "Quiet", "Early spring", "Spring", "Best weather", "Summer", "Peak season", "Peak season", "Shoulder", "Autumn", "Quiet", "Markets"],
    ),
    "EU_WEST_MARITIME": _months(
        [2, 2, 4, 6, 9, 12, 14, 14, 12, 9, 5, 3],
        [7, 8, 11, 14, 18, 21, 23, 23, 20, 15, 11, 8],
        [68, 52, 52, 48, 56, 58, 55, 60, 58, 72, 74, 72],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 3, 2, 3],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 3, 2, 3],
        {5, 6, 9}, set(),
        ["Cool", "Quiet", "Spring", "Blooms", "Ideal", "Long days", "Peak", "Peak", "Shoulder", "Autumn", "Rainy", "Festive"],
    ),
    "EU_MED": _months(
        [6, 7, 9, 11, 15, 19, 22, 22, 19, 15, 11, 7],
        [13, 14, 17, 20, 25, 29, 32, 32, 28, 23, 18, 14],
        [65, 55, 52, 45, 30, 15, 8, 10, 35, 65, 78, 72],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 4, 2, 2],
        [2, 2, 3, 3, 4, 4, 5, 5, 4, 3, 2, 2],
        {4, 5, 9, 10}, {7, 8},
        ["Mild", "Quiet", "Spring", "Ideal", "Ideal", "Warm", "Hot peak", "Hot peak", "Best sea", "Ideal", "Autumn", "Mild"],
    ),
    "EU_NORDIC": _months(
        [-6, -6, -3, 2, 7, 11, 14, 13, 9, 4, 0, -4],
        [-1, 0, 3, 9, 15, 20, 22, 21, 16, 10, 4, 1],
        [48, 36, 36, 34, 42, 60, 74, 72, 60, 62, 58, 52],
        [2, 2, 3, 3, 4, 5, 5, 5, 4, 3, 2, 2],
        [3, 3, 3, 3, 4, 5, 5, 5, 4, 3, 3, 3],
        {6, 7, 8}, {1, 12},
        ["Cold/snow", "Winter", "Late winter", "Thaw", "Spring", "Long light", "Warm peak", "Ideal", "Foliage", "Autumn", "Dark", "Winter"],
    ),
    "ARCTIC_HIGH": _months(
        [-18, -19, -18, -13, -5, 1, 5, 4, -1, -7, -12, -16],
        [-12, -13, -12, -7, -1, 5, 9, 8, 2, -3, -8, -11],
        [18, 16, 16, 10, 9, 12, 18, 24, 22, 16, 20, 18],
        [1, 2, 3, 4, 3, 4, 5, 5, 3, 1, 1, 1],
        [3, 3, 4, 4, 4, 5, 5, 5, 4, 3, 3, 3],
        {3, 4, 7, 8}, {11, 12, 1},
        ["Polar night", "Polar night", "Blue light", "Bright snow", "Spring ice", "Midnight sun", "Fjord sail", "Fjord sail", "Shoulder", "Freezing", "Polar night", "Polar night"],
    ),
    "EU_EAST_CONTINENTAL": _months(
        [-6, -5, -1, 5, 11, 15, 17, 16, 11, 6, 1, -4],
        [-1, 0, 6, 14, 21, 24, 26, 25, 20, 13, 5, 0],
        [42, 38, 38, 42, 58, 72, 78, 62, 52, 46, 48, 46],
        [2, 2, 2, 3, 4, 5, 5, 5, 4, 3, 2, 2],
        [2, 2, 2, 3, 3, 4, 4, 4, 3, 2, 2, 2],
        {5, 6, 9}, {1, 2},
        ["Snow", "Cold", "Thaw", "Spring", "Ideal", "Summer", "Warm", "Warm", "Golden", "Autumn", "Chilly", "Winter"],
    ),
    "CENTRAL_ASIA": _months(
        [-6, -4, 3, 10, 15, 20, 22, 20, 14, 7, 1, -4],
        [3, 6, 13, 21, 27, 33, 35, 34, 28, 19, 11, 5],
        [42, 44, 58, 52, 32, 12, 6, 4, 8, 22, 36, 42],
        [1, 1, 2, 4, 5, 4, 3, 3, 5, 4, 2, 1],
        [2, 2, 2, 3, 4, 3, 3, 3, 4, 3, 2, 2],
        {4, 5, 9, 10}, {7, 8},
        ["Cold", "Cold", "Early spring", "Ideal", "Ideal", "Hot", "Very hot", "Very hot", "Ideal", "Autumn", "Cool", "Cold"],
    ),
    "NA_CONTINENTAL": _months(
        [-6, -5, 0, 6, 12, 17, 20, 19, 14, 8, 3, -3],
        [2, 4, 9, 16, 22, 27, 30, 29, 24, 17, 10, 4],
        [78, 68, 86, 88, 95, 92, 96, 92, 86, 80, 82, 84],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 4, 3, 3],
        [2, 2, 3, 4, 4, 5, 5, 5, 4, 4, 3, 4],
        {5, 9, 10}, {1, 2},
        ["Cold", "Cold", "Spring thaw", "Spring", "Ideal", "Summer", "Warm peak", "Warm peak", "Foliage", "Foliage", "Crisp", "Holiday"],
    ),
    "NORTH_ATLANTIC_COOL": _months(
        [-1, -1, 0, 2, 5, 8, 10, 10, 8, 5, 2, 0],
        [4, 4, 5, 7, 10, 13, 15, 15, 12, 9, 6, 5],
        [150, 120, 125, 95, 85, 80, 88, 105, 135, 155, 155, 160],
        [1, 1, 2, 3, 4, 5, 5, 5, 4, 2, 1, 1],
        [2, 2, 3, 3, 4, 5, 5, 5, 4, 3, 2, 2],
        {6, 7, 8}, {11, 12, 1},
        ["Stormy", "Stormy", "Windy", "Shoulder", "Puffins", "Bright", "Peak", "Peak", "Shoulder", "Storms", "Dark", "Gales"],
    ),
    "DESERT_ARABIA": _months(
        [12, 14, 17, 22, 26, 29, 31, 31, 28, 24, 19, 14],
        [22, 25, 29, 35, 40, 42, 43, 43, 40, 35, 29, 24],
        [14, 12, 14, 8, 2, 0, 0, 0, 0, 2, 8, 14],
        [5, 5, 4, 3, 2, 1, 1, 1, 2, 3, 5, 5],
        [5, 5, 4, 3, 2, 2, 2, 2, 2, 3, 5, 5],
        {1, 2, 3, 11, 12}, {6, 7, 8},
        ["Ideal", "Ideal", "Warm", "Hot", "Extreme", "Extreme", "Extreme", "Extreme", "Very hot", "Warming", "Ideal", "Ideal"],
    ),
    "DESERT_SAHARA": _months(
        [8, 10, 13, 17, 21, 24, 26, 26, 24, 19, 13, 9],
        [20, 23, 27, 31, 36, 40, 42, 41, 37, 32, 25, 21],
        [12, 10, 8, 4, 2, 1, 1, 2, 4, 8, 10, 12],
        [3, 4, 4, 4, 3, 1, 1, 1, 2, 4, 4, 3],
        [3, 3, 4, 4, 3, 2, 2, 2, 3, 4, 4, 3],
        {2, 3, 4, 10, 11}, {6, 7, 8},
        ["Cool", "Ideal", "Ideal", "Warm", "Hot", "Extreme", "Extreme", "Extreme", "Hot", "Ideal", "Ideal", "Cool"],
    ),
    "LEVANT_MED": _months(
        [7, 8, 10, 14, 18, 21, 23, 23, 22, 18, 13, 9],
        [16, 17, 20, 25, 29, 32, 34, 34, 32, 28, 22, 17],
        [120, 95, 65, 22, 4, 0, 0, 0, 2, 25, 65, 110],
        [2, 2, 4, 5, 5, 4, 3, 3, 4, 5, 3, 2],
        [2, 2, 3, 4, 4, 4, 4, 4, 4, 4, 3, 2],
        {3, 4, 5, 10, 11}, {7, 8},
        ["Rainy", "Cool", "Wildflowers", "Ideal", "Ideal", "Hot", "Very hot", "Very hot", "Warm", "Ideal", "Mild", "Rainy"],
    ),
    "SAHEL_SAVANNA": _months(
        [17, 20, 23, 26, 27, 25, 23, 22, 22, 22, 19, 17],
        [33, 36, 39, 41, 40, 36, 32, 30, 32, 35, 35, 33],
        [1, 1, 2, 12, 42, 95, 175, 210, 125, 28, 2, 1],
        [4, 4, 3, 2, 2, 1, 1, 1, 1, 2, 4, 5],
        [3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 3, 4],
        {11, 12, 1, 2}, {4, 5, 7, 8},
        ["Dry/dusty", "Dry", "Hot", "Extreme", "Hot/rains", "Rains", "Peak rain", "Peak rain", "Green", "Warm", "Ideal", "Ideal"],
    ),
    "TROPICAL_RAINFOREST_EQ": _months(
        [23, 23, 23, 23, 23, 22, 22, 22, 22, 23, 23, 23],
        [31, 32, 32, 31, 31, 30, 30, 30, 31, 31, 31, 31],
        [165, 175, 210, 225, 195, 125, 95, 110, 165, 215, 225, 190],
        [3, 3, 3, 3, 3, 4, 5, 5, 4, 3, 3, 4],
        [3, 3, 3, 3, 3, 4, 4, 4, 3, 3, 3, 4],
        {6, 7, 8}, {4, 11},
        ["Humid", "Humid", "Wet", "Wet", "Wet", "Drier", "Best", "Best", "Shoulder", "Wet", "Wet", "Humid"],
    ),
    "EAST_AFRICA_SAFARI": _months(
        [14, 15, 16, 16, 15, 13, 12, 12, 13, 14, 15, 14],
        [27, 28, 27, 25, 24, 23, 22, 23, 25, 26, 25, 26],
        [55, 50, 95, 195, 135, 35, 20, 25, 30, 55, 125, 85],
        [4, 4, 3, 2, 2, 4, 5, 5, 5, 4, 3, 4],
        [4, 4, 3, 2, 2, 4, 5, 5, 5, 4, 3, 4],
        {1, 2, 6, 7, 8, 9}, {4},
        ["Calving/dry", "Dry safari", "Rains start", "Long rains", "Green", "Dry safari", "Migration", "Migration", "Dry safari", "Shoulder", "Short rains", "Holiday"],
    ),
    "SOUTHERN_AFRICA_SAFARI": _months(
        [18, 18, 16, 13, 9, 6, 6, 9, 13, 16, 18, 18],
        [30, 29, 28, 26, 23, 21, 21, 24, 28, 30, 30, 30],
        [135, 120, 85, 32, 8, 2, 2, 3, 10, 32, 78, 125],
        [3, 3, 3, 4, 4, 5, 5, 5, 5, 4, 3, 3],
        [3, 3, 3, 3, 4, 5, 5, 5, 5, 4, 3, 4],
        {5, 6, 7, 8, 9, 10}, {1, 2},
        ["Wet/lush", "Wet", "Clearing", "Shoulder", "Dry starts", "Dry safari", "Peak game", "Peak game", "Peak game", "Hot dry", "Rains start", "Green"],
    ),
    "INDIAN_OCEAN_ISLANDS": _months(
        [24, 24, 24, 23, 21, 20, 19, 19, 20, 21, 23, 24],
        [30, 30, 30, 29, 27, 26, 25, 25, 26, 27, 29, 30],
        [240, 225, 190, 145, 95, 70, 65, 60, 65, 75, 110, 195],
        [4, 3, 3, 4, 4, 4, 5, 5, 5, 5, 4, 5],
        [4, 3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 5],
        {4, 5, 9, 10, 11}, {1, 2},
        ["Cyclone risk", "Cyclone risk", "Warm wet", "Shoulder", "Ideal", "Cool dry", "Dry", "Dry", "Ideal", "Ideal", "Warm", "Peak"],
    ),
    "SOUTH_ASIA_MONSOON": _months(
        [10, 13, 18, 24, 27, 28, 26, 26, 24, 20, 15, 11],
        [23, 26, 32, 37, 40, 38, 34, 33, 33, 32, 28, 24],
        [18, 18, 15, 14, 26, 95, 220, 215, 115, 24, 8, 10],
        [4, 4, 4, 3, 2, 1, 1, 1, 2, 4, 5, 5],
        [4, 4, 3, 2, 2, 2, 2, 2, 2, 4, 4, 5],
        {1, 2, 3, 10, 11, 12}, {5, 7, 8},
        ["Ideal", "Ideal", "Warm", "Hot", "Extreme heat", "Monsoon", "Peak rain", "Peak rain", "Clearing", "Ideal", "Ideal", "Peak"],
    ),
    "HIMALAYA_ALPINE": _months(
        [-2, 0, 4, 8, 12, 15, 16, 15, 13, 8, 3, -1],
        [10, 12, 16, 20, 23, 24, 23, 23, 22, 19, 15, 11],
        [18, 28, 42, 65, 115, 210, 310, 280, 175, 52, 14, 14],
        [2, 2, 4, 5, 4, 2, 1, 1, 3, 5, 5, 3],
        [2, 2, 4, 4, 3, 2, 2, 2, 3, 5, 4, 3],
        {3, 4, 10, 11}, {7, 8},
        ["Cold clear", "Crisp", "Spring trek", "Peak trek", "Warm", "Monsoon", "Heavy rain", "Heavy rain", "Clearing", "Best trek", "Clear trek", "Cold clear"],
    ),
    "SE_ASIA_MONSOON": _months(
        [22, 23, 24, 25, 25, 25, 24, 24, 24, 24, 23, 22],
        [31, 32, 34, 35, 34, 33, 32, 32, 32, 32, 31, 31],
        [15, 25, 40, 85, 195, 185, 205, 220, 290, 230, 75, 18],
        [5, 5, 4, 3, 2, 2, 3, 3, 2, 3, 4, 5],
        [5, 4, 3, 3, 2, 2, 3, 3, 2, 3, 4, 5],
        {1, 2, 11, 12}, {9, 10},
        ["Dry peak", "Dry ideal", "Hot", "Very hot", "Wet starts", "Monsoon", "Monsoon", "Monsoon", "Peak rain", "Heavy rain", "Cooling", "Dry peak"],
    ),
    "EAST_ASIA_TEMPERATE": _months(
        [1, 2, 6, 11, 16, 20, 24, 24, 20, 14, 8, 3],
        [8, 9, 14, 20, 25, 28, 31, 32, 28, 22, 16, 10],
        [48, 52, 78, 105, 125, 180, 195, 175, 155, 105, 68, 48],
        [3, 3, 5, 5, 4, 3, 4, 4, 4, 5, 4, 3],
        [3, 3, 4, 5, 4, 3, 4, 4, 3, 4, 4, 3],
        {3, 4, 5, 10, 11}, {7, 8},
        ["Crisp", "Winter", "Blossoms", "Ideal", "Ideal", "Rainy", "Hot/humid", "Typhoon risk", "Shoulder", "Best autumn", "Foliage", "Crisp"],
    ),
    "CARIBBEAN": _months(
        [22, 22, 22, 23, 24, 25, 25, 25, 25, 25, 24, 23],
        [29, 29, 29, 30, 31, 31, 31, 32, 32, 31, 30, 29],
        [55, 42, 42, 65, 115, 105, 95, 125, 155, 165, 115, 72],
        [5, 5, 5, 4, 3, 3, 4, 3, 2, 2, 3, 5],
        [5, 5, 5, 4, 3, 3, 3, 3, 2, 2, 3, 5],
        {1, 2, 3, 4, 12}, {8, 9, 10},
        ["Dry peak", "Dry peak", "Ideal", "Shoulder", "Warm", "Humid", "Warm", "Storm risk", "Hurricane peak", "Hurricane risk", "Clearing", "Dry peak"],
    ),
    "CENTRAL_AMERICA": _months(
        [18, 19, 20, 21, 21, 20, 20, 20, 20, 20, 19, 18],
        [29, 30, 31, 32, 31, 29, 29, 29, 28, 28, 28, 28],
        [18, 12, 18, 55, 185, 225, 165, 195, 255, 235, 95, 28],
        [5, 5, 5, 4, 2, 3, 4, 3, 1, 1, 3, 5],
        [5, 5, 5, 4, 2, 3, 3, 3, 2, 2, 3, 5],
        {1, 2, 3, 4, 12}, {9, 10},
        ["Dry ideal", "Dry ideal", "Dry peak", "Shoulder", "Green starts", "Wet", "Dry dip", "Wet", "Peak rain", "Heavy rain", "Clearing", "Dry peak"],
    ),
    "ANDES_HIGHLAND": _months(
        [7, 7, 7, 7, 6, 5, 4, 5, 6, 7, 7, 7],
        [20, 20, 20, 20, 20, 20, 19, 20, 20, 21, 21, 20],
        [145, 130, 110, 45, 12, 5, 4, 8, 22, 55, 90, 125],
        [3, 2, 2, 3, 4, 5, 5, 5, 4, 3, 3, 3],
        [3, 2, 2, 3, 4, 5, 5, 5, 4, 3, 3, 4],
        {5, 6, 7, 8, 9}, {1, 2},
        ["Wet season", "Peak rain", "Clearing", "Shoulder", "Dry starts", "Clear skies", "Peak dry", "Peak dry", "Ideal", "Shoulder", "Warm", "Rains"],
    ),
    "SOUTH_AMERICA_TEMP": _months(
        [19, 18, 16, 13, 10, 7, 6, 8, 10, 13, 15, 18],
        [30, 28, 26, 22, 18, 15, 14, 16, 18, 22, 25, 28],
        [95, 90, 105, 95, 85, 70, 68, 72, 78, 105, 100, 95],
        [4, 4, 4, 4, 3, 2, 2, 2, 3, 4, 5, 4],
        [4, 4, 3, 3, 3, 2, 2, 2, 3, 4, 4, 4],
        {3, 4, 10, 11}, set(),
        ["Warm summer", "Summer", "Ideal", "Autumn", "Crisp", "Winter", "Cool", "Winter", "Spring", "Ideal", "Ideal", "Summer"],
    ),
    "TROPICAL_SOUTH_AMERICA": _months(
        [23, 23, 23, 23, 22, 21, 21, 21, 22, 23, 23, 23],
        [31, 31, 31, 31, 30, 30, 30, 31, 32, 32, 31, 31],
        [220, 210, 240, 245, 195, 130, 95, 75, 85, 115, 145, 195],
        [3, 3, 3, 3, 3, 4, 4, 4, 4, 3, 3, 3],
        [3, 3, 3, 3, 3, 4, 4, 4, 3, 3, 3, 3],
        {6, 7, 8, 9}, {3, 4},
        ["High water", "High water", "Peak rain", "Peak rain", "Flooded forest", "Drier", "Best trails", "Best trails", "Warm dry", "Shoulder", "Warm", "Wet"],
    ),
    "PACIFIC_ISLAND": _months(
        [24, 24, 24, 23, 22, 21, 20, 20, 21, 22, 23, 24],
        [30, 30, 30, 30, 29, 28, 27, 27, 28, 29, 29, 30],
        [260, 240, 245, 165, 115, 85, 75, 75, 85, 115, 165, 225],
        [3, 2, 2, 3, 4, 5, 5, 5, 5, 4, 3, 4],
        [3, 3, 3, 3, 4, 5, 5, 5, 5, 4, 3, 4],
        {5, 6, 7, 8, 9, 10}, {1, 2},
        ["Cyclone risk", "Cyclone risk", "Humid", "Clearing", "Dry starts", "Ideal dry", "Whale season", "Whale season", "Whale season", "Ideal", "Shoulder", "Wet"],
    ),
    "SUBANTARCTIC": _months(
        [3, 3, 2, 0, -2, -3, -4, -4, -3, -1, 0, 2],
        [8, 8, 7, 5, 2, 1, 0, 0, 1, 4, 5, 7],
        [105, 110, 115, 120, 115, 110, 105, 100, 95, 95, 95, 100],
        [4, 4, 3, 1, 1, 1, 1, 1, 1, 2, 4, 5],
        [5, 5, 4, 3, 3, 3, 3, 3, 3, 4, 5, 5],
        {11, 12, 1, 2, 3}, {6, 7, 8},
        ["Austral summer", "Whales/chicks", "Late summer", "Freeze", "Winter", "Midwinter", "Winter", "Winter", "Early thaw", "Expedition", "Penguins", "Austral summer"],
    ),
    "SOUTH_ATLANTIC_TEMP": _months(
        [14, 15, 14, 12, 10, 9, 8, 8, 9, 10, 11, 13],
        [20, 21, 20, 18, 16, 14, 14, 14, 15, 16, 17, 19],
        [95, 88, 105, 120, 140, 150, 155, 145, 125, 110, 100, 95],
        [4, 4, 3, 2, 2, 1, 1, 1, 2, 3, 4, 4],
        [4, 4, 3, 3, 2, 2, 2, 2, 2, 3, 4, 4],
        {1, 2, 3, 11, 12}, {6, 7, 8},
        ["Mild summer", "Best weather", "Shoulder", "Autumn", "Wet", "Winter gales", "Winter", "Winter", "Spring", "Improving", "Summer", "Mild summer"],
    ),
    "AUS_TEMPERATE": _months(
        [16, 16, 14, 11, 8, 6, 5, 6, 8, 11, 13, 15],
        [26, 26, 24, 21, 18, 15, 15, 16, 19, 21, 23, 25],
        [48, 52, 54, 52, 54, 58, 55, 52, 50, 52, 55, 50],
        [5, 4, 4, 4, 3, 2, 2, 2, 3, 4, 4, 5],
        [5, 4, 4, 4, 3, 2, 2, 2, 3, 4, 4, 5],
        {3, 4, 10, 11}, set(),
        ["Summer", "Summer", "Ideal", "Autumn", "Crisp", "Winter", "Winter", "Late winter", "Spring", "Ideal", "Ideal", "Peak"],
    ),
    "ANTARCTICA_PENINSULA": _months(
        [-2, -2, -4, -7, -10, -13, -15, -15, -12, -8, -5, -2],
        [2, 2, 0, -2, -5, -8, -9, -9, -7, -3, 0, 2],
        [50, 58, 65, 58, 48, 42, 38, 38, 42, 46, 48, 48],
        [5, 5, 3, 1, 1, 1, 1, 1, 1, 2, 4, 5],
        [5, 5, 4, 3, 3, 3, 3, 3, 3, 4, 5, 5],
        {11, 12, 1, 2}, {5, 6, 7, 8, 9},
        ["Penguin chicks", "Best whales", "Late cruise", "Sea freeze", "Polar dark", "Midwinter", "Sea ice", "Sea ice", "Polar dawn", "Ice edge", "Pristine snow", "Midnight glow"],
    ),
    "SUBTROPICAL_DRY_SOUTH": _months(
        [16, 16, 15, 12, 8, 6, 5, 7, 10, 12, 14, 16],
        [30, 29, 27, 24, 21, 18, 18, 21, 24, 26, 28, 29],
        [40, 42, 38, 24, 12, 8, 6, 8, 12, 22, 32, 38],
        [4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4],
        [4, 4, 4, 3, 3, 3, 3, 3, 4, 4, 4, 4],
        {4, 5, 8, 9, 10}, set(),
        ["Hot/dry", "Warm", "Shoulder", "Ideal", "Crisp clear", "Dry winter", "Peak clear", "Ideal", "Ideal", "Warming", "Warm", "Hot"],
    ),
}

# Explicit mapping from every canonical map_key (270) to a climate archetype
CLIMATE_MAP: dict[str, str] = {
    # Arctic / Sub-Antarctic / Polar
    "ATA": "ANTARCTICA_PENINSULA", "ATF": "SUBANTARCTIC", "BVT": "SUBANTARCTIC",
    "HMD": "SUBANTARCTIC", "SGS": "SUBANTARCTIC", "FLK": "SUBANTARCTIC",
    "GRL": "ARCTIC_HIGH", "JAN_MAYEN": "ARCTIC_HIGH", "SJM": "ARCTIC_HIGH", "SVALBARD": "ARCTIC_HIGH",
    "FRO": "NORTH_ATLANTIC_COOL", "ALA": "EU_NORDIC",
    # Nordic & Northern Europe
    "DNK": "EU_NORDIC", "EST": "EU_NORDIC", "FIN": "EU_NORDIC",
    "LVA": "EU_NORDIC", "LTU": "EU_NORDIC", "NOR": "EU_NORDIC", "SWE": "EU_NORDIC",
    # Western & Maritime Europe
    "BEL": "EU_WEST_MARITIME", "ENGLAND": "EU_WEST_MARITIME", "FRA": "EU_WEST_MARITIME",
    "GBR": "EU_WEST_MARITIME", "GGY": "EU_WEST_MARITIME", "GUERNSEY_ISLAND": "EU_WEST_MARITIME",
    "ALDERNEY": "EU_WEST_MARITIME", "SARK": "EU_WEST_MARITIME", "JEY": "EU_WEST_MARITIME",
    "IMN": "EU_WEST_MARITIME", "IRL": "EU_WEST_MARITIME", "LUX": "EU_WEST_MARITIME",
    "NLD": "EU_WEST_MARITIME", "NORTHERN_IRELAND": "EU_WEST_MARITIME",
    "SCOTLAND": "EU_WEST_MARITIME", "WALES": "EU_WEST_MARITIME",
    # Central Europe
    "AND": "EU_CENTRAL", "AUT": "EU_CENTRAL", "CHE": "EU_CENTRAL", "CZE": "EU_CENTRAL",
    "DEU": "EU_CENTRAL", "HUN": "EU_CENTRAL", "LIE": "EU_CENTRAL", "POL": "EU_CENTRAL",
    "ROU": "EU_CENTRAL", "SRB": "EU_CENTRAL", "SVK": "EU_CENTRAL", "SVN": "EU_CENTRAL",
    "BIH": "EU_CENTRAL", "KOSOVO": "EU_CENTRAL", "MKD": "EU_CENTRAL", "BGR": "EU_CENTRAL",
    # Eastern Europe
    "BLR": "EU_EAST_CONTINENTAL", "MDA": "EU_EAST_CONTINENTAL", "RUS": "EU_EAST_CONTINENTAL",
    "TRANSNISTRIA": "EU_EAST_CONTINENTAL", "UKR": "EU_EAST_CONTINENTAL",
    # Mediterranean & Caucasus
    "ABKHAZIA": "EU_MED", "ALB": "EU_MED", "ARM": "EU_EAST_CONTINENTAL", "AZE": "CENTRAL_ASIA",
    "CYP": "EU_MED", "ESP": "EU_MED", "GEO": "EU_MED", "GIB": "EU_MED", "GRC": "EU_MED",
    "HRV": "EU_MED", "ITA": "EU_MED", "MCO": "EU_MED", "MLT": "EU_MED", "MNE": "EU_MED",
    "NORTHERN_CYPRUS": "EU_MED", "PRT": "EU_MED", "SMR": "EU_MED", "SOUTH_OSSETIA": "EU_EAST_CONTINENTAL",
    "TUR": "EU_MED", "VAT": "EU_MED",
    # Middle East / North Africa
    "ARE": "DESERT_ARABIA", "BHR": "DESERT_ARABIA", "IRN": "CENTRAL_ASIA", "IRQ": "DESERT_ARABIA",
    "ISR": "LEVANT_MED", "JOR": "LEVANT_MED", "KWT": "DESERT_ARABIA", "LBN": "LEVANT_MED",
    "OMN": "DESERT_ARABIA", "PSE": "LEVANT_MED", "QAT": "DESERT_ARABIA", "SAU": "DESERT_ARABIA",
    "SYR": "LEVANT_MED", "YEM": "DESERT_ARABIA",
    "DZA": "DESERT_SAHARA", "EGY": "DESERT_SAHARA", "ESH": "DESERT_SAHARA",
    "LBY": "DESERT_SAHARA", "MAR": "EU_MED", "MRT": "DESERT_SAHARA", "TUN": "EU_MED",
    # Central Asia
    "KAZ": "CENTRAL_ASIA", "KGZ": "CENTRAL_ASIA", "MNG": "CENTRAL_ASIA",
    "TJK": "CENTRAL_ASIA", "TKM": "CENTRAL_ASIA", "UZB": "CENTRAL_ASIA", "AFG": "CENTRAL_ASIA",
    # East Asia
    "CHN": "EAST_ASIA_TEMPERATE", "HKG": "SE_ASIA_MONSOON", "KOR": "EAST_ASIA_TEMPERATE",
    "MAC": "SE_ASIA_MONSOON", "PRK": "EAST_ASIA_TEMPERATE", "TWN": "EAST_ASIA_TEMPERATE",
    # South Asia
    "BGD": "SOUTH_ASIA_MONSOON", "BTN": "HIMALAYA_ALPINE", "IND": "SOUTH_ASIA_MONSOON",
    "LKA": "SE_ASIA_MONSOON", "MDV": "INDIAN_OCEAN_ISLANDS", "NPL": "HIMALAYA_ALPINE",
    "PAK": "SOUTH_ASIA_MONSOON",
    # SE Asia
    "BRN": "TROPICAL_RAINFOREST_EQ", "CCK": "INDIAN_OCEAN_ISLANDS", "CXR": "INDIAN_OCEAN_ISLANDS",
    "IDN": "TROPICAL_RAINFOREST_EQ", "IOT": "INDIAN_OCEAN_ISLANDS", "KHM": "SE_ASIA_MONSOON",
    "LAO": "SE_ASIA_MONSOON", "MMR": "SE_ASIA_MONSOON", "MYS": "TROPICAL_RAINFOREST_EQ",
    "PHL": "SE_ASIA_MONSOON", "SGP": "TROPICAL_RAINFOREST_EQ", "THA": "SE_ASIA_MONSOON",
    "TLS": "SE_ASIA_MONSOON", "VNM": "SE_ASIA_MONSOON",
    # Sahel & West Africa
    "BEN": "SAHEL_SAVANNA", "BFA": "SAHEL_SAVANNA", "CIV": "TROPICAL_RAINFOREST_EQ",
    "CPV": "DESERT_SAHARA", "GHA": "TROPICAL_RAINFOREST_EQ", "GIN": "SAHEL_SAVANNA",
    "GMB": "SAHEL_SAVANNA", "GNB": "SAHEL_SAVANNA", "LBR": "TROPICAL_RAINFOREST_EQ",
    "MLI": "SAHEL_SAVANNA", "NER": "SAHEL_SAVANNA", "NGA": "SAHEL_SAVANNA",
    "SDN": "SAHEL_SAVANNA", "SEN": "SAHEL_SAVANNA", "SLE": "SAHEL_SAVANNA",
    "TCD": "SAHEL_SAVANNA", "TGO": "SAHEL_SAVANNA",
    # Central Africa
    "CAF": "TROPICAL_RAINFOREST_EQ", "CMR": "TROPICAL_RAINFOREST_EQ", "COD": "TROPICAL_RAINFOREST_EQ",
    "COG": "TROPICAL_RAINFOREST_EQ", "GAB": "TROPICAL_RAINFOREST_EQ", "GNQ": "TROPICAL_RAINFOREST_EQ",
    "STP": "TROPICAL_RAINFOREST_EQ",
    # East Africa & Horn
    "BDI": "EAST_AFRICA_SAFARI", "DJI": "DESERT_ARABIA", "ERI": "DESERT_ARABIA",
    "ETH": "EAST_AFRICA_SAFARI", "KEN": "EAST_AFRICA_SAFARI", "RWA": "EAST_AFRICA_SAFARI",
    "SOM": "DESERT_ARABIA", "SOMALILAND": "DESERT_ARABIA", "SSD": "SAHEL_SAVANNA",
    "TZA": "EAST_AFRICA_SAFARI", "UGA": "EAST_AFRICA_SAFARI",
    # Indian Ocean Islands
    "COM": "INDIAN_OCEAN_ISLANDS", "MDG": "INDIAN_OCEAN_ISLANDS", "MUS": "INDIAN_OCEAN_ISLANDS",
    "MYT": "INDIAN_OCEAN_ISLANDS", "REU": "INDIAN_OCEAN_ISLANDS", "SYC": "INDIAN_OCEAN_ISLANDS",
    # Southern Africa
    "AGO": "SOUTHERN_AFRICA_SAFARI", "BWA": "SOUTHERN_AFRICA_SAFARI", "LSO": "SUBTROPICAL_DRY_SOUTH",
    "MOZ": "SOUTHERN_AFRICA_SAFARI", "MWI": "SOUTHERN_AFRICA_SAFARI", "NAM": "SUBTROPICAL_DRY_SOUTH",
    "SWZ": "SOUTHERN_AFRICA_SAFARI", "ZAF": "SUBTROPICAL_DRY_SOUTH", "ZMB": "SOUTHERN_AFRICA_SAFARI",
    "ZWE": "SOUTHERN_AFRICA_SAFARI",
    # South Atlantic
    "ASCENSION_ISLAND": "SOUTH_ATLANTIC_TEMP", "SAINT_HELENA_ISLAND": "SOUTH_ATLANTIC_TEMP",
    "SHN": "SOUTH_ATLANTIC_TEMP", "TRISTAN_DA_CUNHA": "SOUTH_ATLANTIC_TEMP",
    # North America
    "CAN": "NA_CONTINENTAL", "SPM": "NORTH_ATLANTIC_COOL", "USA": "NA_CONTINENTAL",
    "BMU": "SOUTH_ATLANTIC_TEMP", "MEX": "CENTRAL_AMERICA",
    # Caribbean
    "ABW": "CARIBBEAN", "AIA": "CARIBBEAN", "ATG": "CARIBBEAN", "BES": "CARIBBEAN",
    "BHS": "CARIBBEAN", "BLM": "CARIBBEAN", "BONAIRE": "CARIBBEAN", "BRB": "CARIBBEAN",
    "CUB": "CARIBBEAN", "CUW": "CARIBBEAN", "CYM": "CARIBBEAN", "DMA": "CARIBBEAN",
    "DOM": "CARIBBEAN", "GLP": "CARIBBEAN", "GRD": "CARIBBEAN", "HTI": "CARIBBEAN",
    "JAM": "CARIBBEAN", "KNA": "CARIBBEAN", "LCA": "CARIBBEAN", "MAF": "CARIBBEAN",
    "MSR": "CARIBBEAN", "MTQ": "CARIBBEAN", "PRI": "CARIBBEAN", "SABA": "CARIBBEAN",
    "SINT_EUSTATIUS": "CARIBBEAN", "SXM": "CARIBBEAN", "TCA": "CARIBBEAN", "TTO": "CARIBBEAN",
    "VCT": "CARIBBEAN", "VGB": "CARIBBEAN", "VIR": "CARIBBEAN",
    # Central America
    "BLZ": "CENTRAL_AMERICA", "CRI": "CENTRAL_AMERICA", "GTM": "CENTRAL_AMERICA",
    "HND": "CENTRAL_AMERICA", "NIC": "CENTRAL_AMERICA", "PAN": "CENTRAL_AMERICA", "SLV": "CENTRAL_AMERICA",
    # South America
    "ARG": "SOUTH_AMERICA_TEMP", "BOL": "ANDES_HIGHLAND", "BRA": "TROPICAL_SOUTH_AMERICA",
    "CHL": "SOUTH_AMERICA_TEMP", "COL": "ANDES_HIGHLAND", "ECU": "ANDES_HIGHLAND",
    "GUF": "TROPICAL_SOUTH_AMERICA", "GUY": "TROPICAL_SOUTH_AMERICA", "PER": "ANDES_HIGHLAND",
    "PRY": "SOUTH_AMERICA_TEMP", "SUR": "TROPICAL_SOUTH_AMERICA", "URY": "SOUTH_AMERICA_TEMP",
    "VEN": "TROPICAL_SOUTH_AMERICA",
    # Oceania
    "ASM": "PACIFIC_ISLAND", "AUS": "AUS_TEMPERATE", "COK": "PACIFIC_ISLAND", "FJI": "PACIFIC_ISLAND",
    "FSM": "PACIFIC_ISLAND", "GUM": "PACIFIC_ISLAND", "KIR": "PACIFIC_ISLAND", "MHL": "PACIFIC_ISLAND",
    "MNP": "PACIFIC_ISLAND", "NCL": "PACIFIC_ISLAND", "NFK": "SOUTH_ATLANTIC_TEMP",
    "NIU": "PACIFIC_ISLAND", "NRU": "PACIFIC_ISLAND", "NZL": "AUS_TEMPERATE", "PCN": "PACIFIC_ISLAND",
    "PLW": "PACIFIC_ISLAND", "PNG": "TROPICAL_RAINFOREST_EQ", "PYF": "PACIFIC_ISLAND",
    "SLB": "PACIFIC_ISLAND", "TKL": "PACIFIC_ISLAND", "TON": "PACIFIC_ISLAND", "TUV": "PACIFIC_ISLAND",
    "UMI": "PACIFIC_ISLAND", "VUT": "PACIFIC_ISLAND", "WLF": "PACIFIC_ISLAND", "WSM": "PACIFIC_ISLAND",
    # Hand-curated overrides exist in curated_seed_data.py for ISL & JPN
    "ISL": "NORTH_ATLANTIC_COOL",
    "JPN": "EAST_ASIA_TEMPERATE",
}


def build_season_rows_for_country(map_key: str, lat_val: float | str | None) -> list[tuple]:
    """Returns 12 seasonality tuples with astronomically computed daylight hours."""
    profile_key = CLIMATE_MAP[map_key]
    base = CLIMATE_PROFILES[profile_key]
    if isinstance(lat_val, (int, float)):
        lat = float(lat_val)
    elif isinstance(lat_val, str) and lat_val.strip():
        lat = float(lat_val)
    else:
        lat = CURATED_LATITUDES.get(map_key, 0.0)
    out = []
    for idx, mo in enumerate(base, start=1):
        tmin, tmax, prec, cr, pr, rec, caut, tag = mo
        dl = astronomical_daylight_hours(lat, idx)
        out.append((idx, tmin, tmax, prec, dl, cr, pr, rec, caut, tag))
    return out
