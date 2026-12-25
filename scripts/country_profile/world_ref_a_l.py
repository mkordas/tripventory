"""
Honest, structured reference table for remaining canonical destinations A..L.
Tuple fields:
  0  currency_code   (ISO 4217 or "" if none)
  1  calling_prefix  (ITU E.164 or "" if none)
  2  tld
  3  capital         ("" if uninhabited / none)
  4  area_total_km2  (float or None)
  5  landlocked      (bool)
  6  island_nation   (bool)
  7  highest_name    ("" if unknown)
  8  highest_m       (int or None)
  9  driving_side    (LEFT | RIGHT | NOT_APPLICABLE | UNKNOWN)
  10 sockets         (comma-separated IEC types or "")
  11 v_min           (int or None)
  12 v_max           (int or None)
  13 frequency_hz    (int or None)
  14 unit_overall    (METRIC | IMPERIAL | MIXED | UNKNOWN)
  15 lang_official   (pipe-separated or "")
  16 script_kind     (LATIN | NON_LATIN | MIXED | UNKNOWN)
  17 is_rtl          (bool)
  18 pl_outcome      (ID_ONLY_OR_PASSPORT | PASSPORT_VISA_FREE | PASSPORT_ETA | PASSPORT_E_VISA | VISA_ON_ARRIVAL | EMBASSY_VISA_REQUIRED | RESTRICTED_OR_SPECIAL_PERMIT | UNKNOWN)
  19 tap_water       (SAFE_TO_DRINK | BOIL_FIRST | BOTTLED_ONLY | DEPENDS_ON_REGION | CHECK_LOCAL_NOTICE | NOT_APPLICABLE | UNKNOWN)
  20 card_cash       (CARD_USUALLY_ENOUGH | CARD_PLUS_CASH_BACKUP | ALWAYS_CARRY_CASH | NOT_APPLICABLE | UNKNOWN)
  21 english_band    (1..5 int or None when unverified)
"""

from __future__ import annotations

WORLD_REF_A_L: dict[str, tuple] = {
    "ABKHAZIA": ("RUB", "+7", "", "Sukhumi", 8665, False, False, "Dombay-Ulgen", 4046, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Abkhaz|Russian", "NON_LATIN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "BOIL_FIRST", "ALWAYS_CARRY_CASH", 1),
    "ABW": ("AWG", "+297", ".aw", "Oranjestad", 180, False, True, "Mount Jamanota", 188, "RIGHT", "A,B,F", 127, 127, 60, "METRIC", "Dutch|Papiamento", "LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "AFG": ("AFN", "+93", ".af", "Kabul", 652230, True, False, "Noshaq", 7492, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Pashto|Dari", "NON_LATIN", True, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "AGO": ("AOA", "+244", ".ao", "Luanda", 1246700, False, False, "Mount Moco", 2620, "RIGHT", "C", 220, 220, 50, "METRIC", "Portuguese", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "AIA": ("XCD", "+1-264", ".ai", "The Valley", 91, False, True, "Crocus Hill", 73, "LEFT", "A,B", 110, 110, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "ALA": ("EUR", "+358", ".ax", "Mariehamn", 1580, False, True, "Orrdalsklint", 129, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Swedish", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "ALB": ("ALL", "+355", ".al", "Tirana", 28748, False, False, "Mount Korab", 2764, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Albanian", "LATIN", False, "ID_ONLY_OR_PASSPORT", "DEPENDS_ON_REGION", "ALWAYS_CARRY_CASH", 3),
    "ALDERNEY": ("GBP", "+44", ".gg", "Saint Anne", 8, False, True, "La Rondelle", 90, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "ARM": ("AMD", "+374", ".am", "Yerevan", 29743, True, False, "Aragats", 4090, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Armenian", "NON_LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_PLUS_CASH_BACKUP", 3),
    "ASCENSION_ISLAND": ("SHP", "+247", ".ac", "Georgetown", 88, False, True, "Green Mountain", 859, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "CHECK_LOCAL_NOTICE", "CARD_PLUS_CASH_BACKUP", 5),
    "ASM": ("USD", "+1-684", ".as", "Pago Pago", 199, False, True, "Lata Mountain", 966, "RIGHT", "A,B,F,I", 120, 120, 60, "IMPERIAL", "English|Samoan", "LATIN", False, "PASSPORT_ETA", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 4),
    "ATF": ("EUR", "+262", ".tf", "Port-aux-Français", 7747, False, True, "Mont Ross", 1850, "NOT_APPLICABLE", "", None, None, None, "METRIC", "French", "LATIN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "NOT_APPLICABLE", "NOT_APPLICABLE", None),
    "ATG": ("XCD", "+1-268", ".ag", "St. John's", 442, False, True, "Mount Obama", 402, "LEFT", "A,B", 230, 230, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "AZE": ("AZN", "+994", ".az", "Baku", 86600, True, False, "Bazardüzü", 4466, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Azerbaijani", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "BDI": ("BIF", "+257", ".bi", "Gitega", 27834, True, False, "Mount Heha", 2684, "RIGHT", "C,E", 220, 220, 50, "METRIC", "Kirundi|French|English", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "BEL": ("EUR", "+32", ".be", "Brussels", 30528, False, False, "Signal de Botrange", 694, "RIGHT", "C,E", 230, 230, 50, "METRIC", "Dutch|French|German", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "BEN": ("XOF", "+229", ".bj", "Porto-Novo", 114763, False, False, "Mont Sokbaro", 658, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "BES": ("USD", "+599", ".bq", "Kralendijk", 322, False, True, "Mount Scenery", 887, "RIGHT", "A,B,F", 127, 220, 50, "METRIC", "Dutch", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 4),
    "BFA": ("XOF", "+226", ".bf", "Ouagadougou", 274200, True, False, "Tena Kourou", 749, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "BGD": ("BDT", "+880", ".bd", "Dhaka", 148460, False, False, "Saka Haphong", 1052, "LEFT", "A,C,D,G,K", 220, 220, 50, "METRIC", "Bengali", "NON_LATIN", False, "VISA_ON_ARRIVAL", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "BGR": ("EUR", "+359", ".bg", "Sofia", 110994, False, False, "Musala", 2925, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Bulgarian", "NON_LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_PLUS_CASH_BACKUP", 3),
    "BHR": ("BHD", "+973", ".bh", "Manama", 786, False, True, "Mountain of Smoke", 134, "RIGHT", "G", 230, 230, 50, "METRIC", "Arabic", "NON_LATIN", True, "PASSPORT_E_VISA", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 4),
    "BHS": ("BSD", "+1-242", ".bs", "Nassau", 13943, False, True, "Mount Alvernia", 63, "LEFT", "A,B", 120, 120, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "BIH": ("BAM", "+387", ".ba", "Sarajevo", 51209, False, False, "Maglić", 2386, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Bosnian|Croatian|Serbian", "MIXED", False, "ID_ONLY_OR_PASSPORT", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 3),
    "BLM": ("EUR", "+590", ".bl", "Gustavia", 21, False, True, "Morne du Vitet", 286, "RIGHT", "C,E", 230, 230, 60, "METRIC", "French", "LATIN", False, "ID_ONLY_OR_PASSPORT", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 4),
    "BLR": ("BYN", "+375", ".by", "Minsk", 207600, True, False, "Dzyarzhynskaya Hara", 345, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Belarusian|Russian", "NON_LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 2),
    "BLZ": ("BZD", "+501", ".bz", "Belmopan", 22966, False, False, "Doyle's Delight", 1124, "RIGHT", "A,B,G", 110, 220, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 5),
    "BMU": ("BMD", "+1-441", ".bm", "Hamilton", 53.2, False, True, "Town Hill", 76, "LEFT", "A,B", 120, 120, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 5),
    "BOL": ("BOB", "+591", ".bo", "Sucre / La Paz", 1098581, True, False, "Nevado Sajama", 6542, "RIGHT", "A,C", 230, 230, 50, "METRIC", "Spanish|Quechua|Aymara", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "BONAIRE": ("USD", "+599", ".bq", "Kralendijk", 288, False, True, "Brandaris", 240, "RIGHT", "A,B,F", 127, 220, 50, "METRIC", "Dutch|Papiamento", "LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "BRB": ("BBD", "+1-246", ".bb", "Bridgetown", 430, False, True, "Mount Hillaby", 340, "LEFT", "A,B", 115, 115, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_PLUS_CASH_BACKUP", 5),
    "BRN": ("BND", "+673", ".bn", "Bandar Seri Begawan", 5765, False, False, "Bukit Pagon", 1850, "LEFT", "G", 240, 240, 50, "METRIC", "Malay", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 4),
    "BTN": ("BTN", "+975", ".bt", "Thimphu", 38394, True, False, "Gangkhar Puensum", 7570, "LEFT", "D,F,G", 230, 230, 50, "METRIC", "Dzongkha", "NON_LATIN", False, "EMBASSY_VISA_REQUIRED", "BOIL_FIRST", "ALWAYS_CARRY_CASH", 3),
    "BVT": ("NOK", "", ".bv", "", 49, False, True, "Olavtoppen", 780, "NOT_APPLICABLE", "", None, None, None, "METRIC", "", "UNKNOWN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "NOT_APPLICABLE", "NOT_APPLICABLE", None),
    "BWA": ("BWP", "+267", ".bw", "Gaborone", 581730, True, False, "Otse Hill", 1491, "LEFT", "D,G,M", 230, 230, 50, "METRIC", "English|Setswana", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 4),
    "CAF": ("XAF", "+236", ".cf", "Bangui", 622984, True, False, "Mont Ngaoui", 1420, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French|Sango", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "CCK": ("AUD", "+61", ".cc", "West Island", 14, False, True, "Unnamed dune", 5, "LEFT", "I", 230, 230, 50, "METRIC", "English|Cocos Malay", "LATIN", False, "PASSPORT_ETA", "CHECK_LOCAL_NOTICE", "CARD_PLUS_CASH_BACKUP", 5),
    "CIV": ("XOF", "+225", ".ci", "Yamoussoukro", 322463, False, False, "Mount Nimba", 1752, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "CMR": ("XAF", "+237", ".cm", "Yaoundé", 475442, False, False, "Mount Cameroon", 4040, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French|English", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 3),
    "COD": ("CDF", "+243", ".cd", "Kinshasa", 2344858, False, False, "Mount Stanley", 5109, "RIGHT", "C,D,E", 220, 220, 50, "METRIC", "French", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "COG": ("XAF", "+242", ".cg", "Brazzaville", 342000, False, False, "Mont Nabeba", 1020, "RIGHT", "C,E", 230, 230, 50, "METRIC", "French", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "COK": ("NZD", "+682", ".ck", "Avarua", 236, False, True, "Te Manga", 652, "LEFT", "I", 240, 240, 50, "METRIC", "English|Cook Islands Māori", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "COL": ("COP", "+57", ".co", "Bogotá", 1141748, False, False, "Pico Cristóbal Colón", 5700, "RIGHT", "A,B", 110, 110, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 2),
    "COM": ("KMF", "+269", ".km", "Moroni", 1862, False, True, "Mount Karthala", 2361, "RIGHT", "C,E", 220, 220, 50, "METRIC", "Comorian|Arabic|French", "MIXED", True, "VISA_ON_ARRIVAL", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "CPV": ("CVE", "+238", ".cv", "Praia", 4033, False, True, "Pico do Fogo", 2829, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Portuguese", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "CRI": ("CRC", "+506", ".cr", "San José", 51100, False, False, "Cerro Chirripó", 3820, "RIGHT", "A,B", 120, 120, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 3),
    "CUB": ("CUP", "+53", ".cu", "Havana", 109884, False, True, "Pico Turquino", 1974, "RIGHT", "A,B,C,L", 110, 220, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "CUW": ("XCG", "+599", ".cw", "Willemstad", 444, False, True, "Christoffelberg", 372, "RIGHT", "A,B", 127, 127, 50, "METRIC", "Dutch|Papiamento|English", "LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "CXR": ("AUD", "+61", ".cx", "Flying Fish Cove", 135, False, True, "Murray Hill", 361, "LEFT", "I", 230, 230, 50, "METRIC", "English", "LATIN", False, "PASSPORT_ETA", "CHECK_LOCAL_NOTICE", "CARD_PLUS_CASH_BACKUP", 5),
    "CYM": ("KYD", "+1-345", ".ky", "George Town", 264, False, True, "The Bluff", 43, "LEFT", "A,B", 120, 120, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "CYP": ("EUR", "+357", ".cy", "Nicosia", 9251, False, True, "Mount Olympus", 1952, "LEFT", "G", 230, 230, 50, "METRIC", "Greek|Turkish", "MIXED", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "DJI": ("DJF", "+253", ".dj", "Djibouti", 23200, False, False, "Mousa Ali", 2028, "RIGHT", "C,E", 220, 220, 50, "METRIC", "French|Arabic", "MIXED", True, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "DMA": ("XCD", "+1-767", ".dm", "Roseau", 751, False, True, "Morne Diablotins", 1447, "LEFT", "D,G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "DNK": ("DKK", "+45", ".dk", "Copenhagen", 42933, False, False, "Møllehøj", 170, "RIGHT", "C,E,F,K", 230, 230, 50, "METRIC", "Danish", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "DOM": ("DOP", "+1-809", ".do", "Santo Domingo", 48671, False, True, "Pico Duarte", 3098, "RIGHT", "A,B", 120, 120, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "DZA": ("DZD", "+213", ".dz", "Algiers", 2381741, False, False, "Mount Tahat", 2908, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Arabic|Amazigh", "NON_LATIN", True, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "ECU": ("USD", "+593", ".ec", "Quito", 283561, False, False, "Chimborazo", 6263, "RIGHT", "A,B", 120, 120, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "ENGLAND": ("GBP", "+44", ".uk", "London", 130279, False, False, "Scafell Pike", 978, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "ERI": ("ERN", "+291", ".er", "Asmara", 117600, False, False, "Emba Soira", 3018, "RIGHT", "C,L", 230, 230, 50, "METRIC", "Tigrinya|Arabic|English", "MIXED", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "ESH": ("MAD", "+212", ".eh", "Laayoune", 266000, False, False, "Unnamed ridge", 805, "RIGHT", "C,E", 220, 220, 50, "METRIC", "Arabic", "NON_LATIN", True, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 1),
    "EST": ("EUR", "+372", ".ee", "Tallinn", 45227, False, False, "Suur Munamägi", 318, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Estonian", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "ETH": ("ETB", "+251", ".et", "Addis Ababa", 1104300, True, False, "Ras Dashen", 4550, "RIGHT", "C,F,L", 220, 220, 50, "METRIC", "Amharic", "NON_LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "FIN": ("EUR", "+358", ".fi", "Helsinki", 338424, False, False, "Halti", 1324, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Finnish|Swedish", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "FLK": ("FKP", "+500", ".fk", "Stanley", 12173, False, True, "Mount Usborne", 705, "LEFT", "G", 240, 240, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "CHECK_LOCAL_NOTICE", "CARD_PLUS_CASH_BACKUP", 5),
    "FRO": ("DKK", "+298", ".fo", "Tórshavn", 1393, False, True, "Slættaratindur", 880, "RIGHT", "C,E,F,K", 230, 230, 50, "METRIC", "Faroese|Danish", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "FSM": ("USD", "+691", ".fm", "Palikir", 702, False, True, "Dolohmwar", 791, "RIGHT", "A,B", 120, 120, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "BOIL_FIRST", "ALWAYS_CARRY_CASH", 3),
    "GAB": ("XAF", "+241", ".ga", "Libreville", 267668, False, False, "Mont Bengoué", 1070, "RIGHT", "C", 220, 220, 50, "METRIC", "French", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "GGY": ("GBP", "+44", ".gg", "Saint Peter Port", 78, False, True, "Le Moulin", 114, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "GHA": ("GHS", "+233", ".gh", "Accra", 238533, False, False, "Mount Afadja", 885, "RIGHT", "D,G", 230, 230, 50, "METRIC", "English", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 4),
    "GIB": ("GIP", "+350", ".gi", "Gibraltar", 6.8, False, False, "Rock of Gibraltar", 426, "RIGHT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "GIN": ("GNF", "+224", ".gn", "Conakry", 245857, False, False, "Mount Nimba", 1752, "RIGHT", "C,F,K", 220, 220, 50, "METRIC", "French", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "GLP": ("EUR", "+590", ".gp", "Basse-Terre", 1628, False, True, "La Grande Soufrière", 1467, "RIGHT", "C,D,E", 230, 230, 50, "METRIC", "French", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 3),
    "GMB": ("GMD", "+220", ".gm", "Banjul", 11295, False, False, "Red Rock", 53, "RIGHT", "G", 230, 230, 50, "METRIC", "English", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 4),
    "GNB": ("XOF", "+245", ".gw", "Bissau", 36125, False, False, "Monte Torin", 262, "RIGHT", "C", 220, 220, 50, "METRIC", "Portuguese", "LATIN", False, "VISA_ON_ARRIVAL", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "GNQ": ("XAF", "+240", ".gq", "Malabo", 28051, False, False, "Pico Basile", 3011, "RIGHT", "C,E", 220, 220, 50, "METRIC", "Spanish|French|Portuguese", "LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "GRD": ("XCD", "+1-473", ".gd", "St. George's", 344, False, True, "Mount Saint Catherine", 840, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "GRL": ("DKK", "+299", ".gl", "Nuuk", 2166086, False, True, "Gunnbjørn Fjeld", 3694, "RIGHT", "C,E,F,K", 230, 230, 50, "METRIC", "Greenlandic|Danish", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "GTM": ("GTQ", "+502", ".gt", "Guatemala City", 108889, False, False, "Volcán Tajumulco", 4220, "RIGHT", "A,B", 120, 120, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "GUERNSEY_ISLAND": ("GBP", "+44", ".gg", "Saint Peter Port", 65, False, True, "Hautnez", 110, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "GUF": ("EUR", "+594", ".gf", "Cayenne", 83534, False, False, "Bellevue de l'Inini", 851, "RIGHT", "C,D,E", 220, 220, 50, "METRIC", "French", "LATIN", False, "ID_ONLY_OR_PASSPORT", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 2),
    "GUM": ("USD", "+1-671", ".gu", "Hagåtña", 549, False, True, "Mount Lamlam", 406, "RIGHT", "A,B", 110, 120, 60, "IMPERIAL", "English|Chamorro", "LATIN", False, "PASSPORT_ETA", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 5),
    "GUY": ("GYD", "+592", ".gy", "Georgetown", 214969, False, False, "Mount Roraima", 2772, "LEFT", "A,B,D,G", 110, 240, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "BOIL_FIRST", "ALWAYS_CARRY_CASH", 5),
    "HKG": ("HKD", "+852", ".hk", "Hong Kong", 1114, False, False, "Tai Mo Shan", 957, "LEFT", "G", 220, 220, 50, "METRIC", "Chinese|English", "MIXED", False, "PASSPORT_VISA_FREE", "BOIL_FIRST", "CARD_PLUS_CASH_BACKUP", 4),
    "HMD": ("AUD", "", ".hm", "", 372, False, True, "Mawson Peak", 2745, "NOT_APPLICABLE", "", None, None, None, "METRIC", "", "UNKNOWN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "NOT_APPLICABLE", "NOT_APPLICABLE", None),
    "HND": ("HNL", "+504", ".hn", "Tegucigalpa", 112492, False, False, "Cerro Las Minas", 2870, "RIGHT", "A,B", 120, 120, 60, "METRIC", "Spanish", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "HTI": ("HTG", "+509", ".ht", "Port-au-Prince", 27750, False, True, "Pic la Selle", 2680, "RIGHT", "A,B", 110, 110, 60, "METRIC", "Haitian Creole|French", "LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "HUN": ("HUF", "+36", ".hu", "Budapest", 93028, True, False, "Kékes", 1014, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Hungarian", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 3),
    "IMN": ("GBP", "+44", ".im", "Douglas", 572, False, True, "Snaefell", 620, "LEFT", "G", 230, 230, 50, "MIXED", "English|Manx", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "IOT": ("USD", "+246", ".io", "Diego Garcia", 60, False, True, "Unnamed point", 15, "NOT_APPLICABLE", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "NOT_APPLICABLE", "NOT_APPLICABLE", None),
    "IRL": ("EUR", "+353", ".ie", "Dublin", 70273, False, True, "Carrauntoohil", 1039, "LEFT", "G", 230, 230, 50, "METRIC", "Irish|English", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "IRN": ("IRR", "+98", ".ir", "Tehran", 1648195, False, False, "Mount Damavand", 5610, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Persian", "NON_LATIN", True, "PASSPORT_E_VISA", "DEPENDS_ON_REGION", "ALWAYS_CARRY_CASH", 2),
    "IRQ": ("IQD", "+964", ".iq", "Baghdad", 438317, False, False, "Cheekha Dar", 3611, "RIGHT", "C,D,G", 230, 230, 50, "METRIC", "Arabic|Kurdish", "NON_LATIN", True, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "JAM": ("JMD", "+1-876", ".jm", "Kingston", 10991, False, True, "Blue Mountain Peak", 2256, "LEFT", "A,B", 110, 110, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "JAN_MAYEN": ("NOK", "+47", ".no", "Olonkinbyen", 377, False, True, "Beerenberg", 2277, "NOT_APPLICABLE", "C,F", 230, 230, 50, "METRIC", "Norwegian", "LATIN", False, "RESTRICTED_OR_SPECIAL_PERMIT", "CHECK_LOCAL_NOTICE", "NOT_APPLICABLE", 4),
    "JEY": ("GBP", "+44", ".je", "Saint Helier", 118.2, False, True, "Les Platons", 136, "LEFT", "G", 230, 230, 50, "MIXED", "English|French", "LATIN", False, "PASSPORT_ETA", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 5),
    "KAZ": ("KZT", "+7", ".kz", "Astana", 2724900, True, False, "Khan Tengri", 7010, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Kazakh|Russian", "NON_LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 2),
    "KEN": ("KES", "+254", ".ke", "Nairobi", 580367, False, False, "Mount Kenya", 5199, "LEFT", "G", 240, 240, 50, "METRIC", "Swahili|English", "LATIN", False, "PASSPORT_ETA", "BOTTLED_ONLY", "CARD_PLUS_CASH_BACKUP", 4),
    "KGZ": ("KGS", "+996", ".kg", "Bishkek", 199951, True, False, "Jengish Chokusu", 7439, "RIGHT", "C,F", 220, 220, 50, "METRIC", "Kyrgyz|Russian", "NON_LATIN", False, "PASSPORT_VISA_FREE", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "KHM": ("KHR", "+855", ".kh", "Phnom Penh", 181035, False, False, "Phnom Aural", 1813, "RIGHT", "A,C,G", 230, 230, 50, "METRIC", "Khmer", "NON_LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "KNA": ("XCD", "+1-869", ".kn", "Basseterre", 261, False, True, "Mount Liamuiga", 1156, "LEFT", "D,G", 230, 230, 60, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "KOSOVO": ("EUR", "+383", ".xk", "Pristina", 10887, True, False, "Gjeravica", 2656, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Albanian|Serbian", "MIXED", False, "ID_ONLY_OR_PASSPORT", "DEPENDS_ON_REGION", "ALWAYS_CARRY_CASH", 3),
    "KWT": ("KWD", "+965", ".kw", "Kuwait City", 17818, False, False, "Mutla Ridge", 306, "RIGHT", "G", 240, 240, 50, "METRIC", "Arabic", "NON_LATIN", True, "PASSPORT_E_VISA", "DEPENDS_ON_REGION", "CARD_USUALLY_ENOUGH", 4),
    "LAO": ("LAK", "+856", ".la", "Vientiane", 236800, True, False, "Phou Bia", 2819, "RIGHT", "A,B,C,E,F", 230, 230, 50, "METRIC", "Lao", "NON_LATIN", False, "PASSPORT_E_VISA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 2),
    "LBN": ("LBP", "+961", ".lb", "Beirut", 10452, False, False, "Qurnat as Sawda'", 3088, "RIGHT", "C,D,G", 230, 230, 50, "METRIC", "Arabic", "NON_LATIN", True, "VISA_ON_ARRIVAL", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 3),
    "LBR": ("LRD", "+231", ".lr", "Monrovia", 111369, False, False, "Mount Wuteve", 1440, "RIGHT", "A,B,C,F", 120, 120, 60, "IMPERIAL", "English", "LATIN", False, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 4),
    "LBY": ("LYD", "+218", ".ly", "Tripoli", 1759540, False, False, "Bikku Bitti", 2267, "RIGHT", "C,L", 230, 230, 50, "METRIC", "Arabic", "NON_LATIN", True, "EMBASSY_VISA_REQUIRED", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 1),
    "LCA": ("XCD", "+1-758", ".lc", "Castries", 616, False, True, "Mount Gimie", 950, "LEFT", "G", 230, 230, 50, "MIXED", "English", "LATIN", False, "PASSPORT_VISA_FREE", "DEPENDS_ON_REGION", "CARD_PLUS_CASH_BACKUP", 5),
    "LKA": ("LKR", "+94", ".lk", "Sri Jayawardenepura Kotte", 65610, False, True, "Pidurutalagala", 2524, "LEFT", "D,G", 230, 230, 50, "METRIC", "Sinhala|Tamil", "NON_LATIN", False, "PASSPORT_ETA", "BOTTLED_ONLY", "ALWAYS_CARRY_CASH", 3),
    "LSO": ("LSL", "+266", ".ls", "Maseru", 30355, True, False, "Thabana Ntlenyana", 3482, "LEFT", "M", 220, 220, 50, "METRIC", "Sesotho|English", "LATIN", False, "PASSPORT_E_VISA", "DEPENDS_ON_REGION", "ALWAYS_CARRY_CASH", 4),
    "LTU": ("EUR", "+370", ".lt", "Vilnius", 65300, False, False, "Aukštojas Hill", 294, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Lithuanian", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "LUX": ("EUR", "+352", ".lu", "Luxembourg", 2586, True, False, "Kneiff", 560, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Luxembourgish|French|German", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
    "LVA": ("EUR", "+371", ".lv", "Riga", 64589, False, False, "Gaiziņkalns", 312, "RIGHT", "C,F", 230, 230, 50, "METRIC", "Latvian", "LATIN", False, "ID_ONLY_OR_PASSPORT", "SAFE_TO_DRINK", "CARD_USUALLY_ENOUGH", 4),
}
