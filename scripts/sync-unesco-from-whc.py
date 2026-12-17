#!/usr/bin/env python3
"""Build the complete UNESCO World Heritage manifest from UNESCO DataHub.

UNESCO DataHub (dataset whc001) is the authoritative inventory source.
Wikidata and the Unesco.cc CC BY-SA 4.0 mirror are used only to enrich fields
that are absent from the UNESCO DataHub records.

Usage:
  python3 -I scripts/generate-unesco-manifest.py [--cache-dir DIR]

The output is deterministic for fixed source responses. Never hand-edit generated files.
"""
import argparse
import json
import math
import os
import re
import unicodedata
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

API_ROOT = "https://data.unesco.org/api/explore/v2.1/catalog/datasets/whc001/records/"
MIRROR_URL = "https://www.unesco.cc/assets/dati/patrimonio-mondiale.json"
USER_AGENT = "Tripventory-UNESCO-catalogue/2.0 (https://github.com/mkordas/tripventory)"
PAGE_SIZE = 100
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "backend/src/main/resources/catalogue/sets"
ISO_FILE = ROOT / "backend/src/main/resources/catalogue/iso-territories.json"

COUNTRY_ALIASES = {"DDR": "DEU"}
DISSOLVED_COUNTRY_CODES = {"SUN"}

# Curated locale corrections and translations for labels that were missing or
# demonstrably malformed in the legacy Wikidata label snapshot. These are
# applied after authoritative source labels so they remain reproducible.
LOCALE_OVERRIDES = {
    "pl": {
        "8": "Park Narodowy Ichkeul",
        "17": "Dolna Dolina Omo",
        "20": "Starożytne miasto Damaszku",
        "18": "Skalne kościoły w Lalibeli",
        "25": "Narodowy Rezerwat Ptaków Djoudj",
        "26": "Wyspa Gorée",
        "34": "Forty i zamki regionów Volta, Greater Accra, Central i Western",
        "35": "Tradycyjne budowle Aszanti",
        "37": "Stanowisko archeologiczne w Kartaginie",
        "55": "Górnicze miasto Røros i okolice",
        "64": "Park Narodowy Tikal",
        "99": "Przyrodnicze i kulturowe dziedzictwo regionu Ochrydy",
        "147": "Park Narodowy Kakadu",
        "91": "Historyczne centrum Rzymu, posiadłości Stolicy Apostolskiej korzystające w mieście z praw eksterytorialnych oraz Bazylika św. Pawła za Murami",
        "134": "Parki Narodowe i Stanowe Redwood",
        "148": "Stare Miasto Jerozolimy i jego mury",
        "174": "Historyczne centrum Florencji",
        "183": "Stanowisko archeologiczne w Leptis Magna",
        "189": "Historyczne centrum miasta Olinda",
        "205": "Rezerwaty pasma Talamanca-La Amistad / Park Narodowy La Amistad",
        "228": "Historyczne centrum Awinionu: Pałac Papieski, zespół biskupi i most w Awinionie",
        "262": "Morski Park Narodowy Sanganeb i Morski Park Narodowy Zatoki Dungonab oraz Wyspy Mukkawar",
        "289": "Park Narodowy Jeziora Malawi",
        "311": "Stare Miasto Segowii i jego akwedukt",
        "302": "Park Narodowy Mana Pools oraz obszary safari Sapi i Chewore",
        "303": "Park Narodowy Iguazú",
        "309": "Historyczne centrum Salvador da Bahia",
        "313": "Historyczne centrum Kordoby",
        "335": "Parki Narodowe Nanda Devi i Doliny Kwiatów",
        "348": "Stare Miasto Ávili z kościołami poza murami",
        "357": "Park Narodowy Göreme i stanowiska skalne Kapadocji",
        "361": "Historyczne centrum Évory",
        "393": "Stanowisko archeologiczne w Delfach",
        "411": "Prekolumbijskie miasto i Park Narodowy Palenque",
        "451": "Stare Miasto Galle i jego fortyfikacje",
        "412": "Historyczne centrum Miasta Meksyk i Xochimilco",
        "415": "Historyczne centrum Oaxaca i stanowisko archeologiczne Monte Albán",
        "416": "Historyczne centrum Puebli",
        "500": "Historyczne centrum Limy",
        "511": "Stanowisko archeologiczne w Mistrze",
        "517": "Stanowisko archeologiczne w Olimpii",
        "540": "Historyczne centrum Petersburga i zespoły zabytkowe",
        "575": "Stanowisko archeologiczne Ban Chiang",
        "699": "Miasto Luksemburg: stare dzielnice i fortyfikacje",
        "712": "Miasto Vicenza i wille palladiańskie w Wenecji Euganejskiej",
        "755": "Historyczne centrum Porto, most Ludwika I i klasztor Serra do Pilar",
        "784": "Historyczne centrum Salzburga",
        "789": "Historyczne centrum Pienzy",
        "616": "Historyczne centrum Pragi",
        "675": "Stanowisko archeologiczne Joya de Cerén",
        "686": "Park Narodowy Miguasha",
        "780": "Stanowisko archeologiczne w Aigai (współcześnie Vergina)",
        "836": "Stanowisko archeologiczne Volubilis",
        "839": "Park Narodowy Alejandro de Humboldt",
        "890": "Historyczne centrum miasta Diamantina",
        "931": "Miasto Graz: historyczne centrum i zamek Eggenberg",
        "993": "Historyczne centrum miasta Goiás",
        "1031": "Historyczne centrum Guimarães i strefa Couros",
        "1155": "Stare miasto Ratyzbony wraz z Stadtamhof",
        "852": "Historyczne centrum Rygi",
        "885": "Historyczne centrum Szachrisabzu",
        "951": "Park Narodowy Phong Nha-Ke Bang i Park Narodowy Hin Nam No",
        "956": "Wyspa Saint-Louis",
        "1202": "Miejskie centrum historyczne Cienfuegos",
        "1270": "Historyczne centrum Camagüey",
        "1411": "Starożytne miasto Chersonez Taurydzki i jego chora",
        "1549": "Historyczne centrum Şəki z pałacem chana",
        "1277": "Hiraizumi: świątynie, ogrody i stanowiska archeologiczne reprezentujące buddyjską Krainę Czystą",
        "13": "Stanowiska archeologiczne i paleontologiczne Melka Kunture i Balchit na Wyżynie Etiopskiej",
        "29": "Historyczne centrum Krakowa",
        "33": "Puszcza Białowieska",
        "87": "Starożytne Teby i ich nekropolia",
        "93": "Kościół i klasztor dominikanów Santa Maria delle Grazie z Ostatnią Wieczerzą Leonarda da Vinci",
        "203": "Od Wielkich Warzelni Soli w Salins-les-Bains po Królewskie Warzelnie Soli w Arc-et-Senans: produkcja soli w otwartych panwiach",
        "208": "Krajobraz kulturowy i pozostałości archeologiczne doliny Bamianu",
        "211": "Minaret i pozostałości archeologiczne w Dżam",
        "230": "Kościół opacki w Saint-Savin-sur-Gartempe",
        "244": "Jaskinie Elefanta",
        "263": "Klasztor Hieronimitów i Wieża Belém w Lizbonie",
        "287": "Stanowiska sztuki naskalnej Tadrart Akakus",
        "292": "Katedra w Kolonii",
        "314": "Alhambra, Generalife i Albaicín w Granadzie",
        "320": "Dzieła Antoniego Gaudíego",
        "417": "Ibiza, bioróżnorodność i kultura",
        "450": "Święte miasto Kandy",
        "491": "Sanktuarium Asklepiosa w Epidauros",
        "600": "Paryż, brzegi Sekwany",
        "618": "Historyczne miasto Bańska Szczawnica i zabytki techniki w jej okolicy",
        "726": "Historyczne centrum Neapolu",
        "1715": "Modernistyczne centrum Gdyni",
        "4": "Narodowe miejsce historyczne L’Anse aux Meadows",
        "23": "Stanowisko w Palmyrze",
        "36": "Medyna Tunisu",
        "83": "Pałac i park w Wersalu",
        "84": "Vézelay: kościół i wzgórze",
        "85": "Prehistoryczne stanowiska i zdobione jaskinie doliny Vézère",
        "88": "Zabytki nubijskie od Abu Simbel do File",
        "89": "Historyczny Kair",
        "97": "Zespół historyczny Splitu z Pałacem Dioklecjana",
        "129": "Stanowisko Majów w Copán",
        "135": "Fortyfikacje po karaibskiej stronie Panamy: Portobelo–San Lorenzo",
        "140": "Buddyjskie ruiny Takht-i-Bahi i pozostałości sąsiedniego miasta Sahr-i-Bahlol",
        "143": "Zabytki historyczne w Makli, Thatta",
        "144": "Ruiny Kilwa Kisiwani i Songo Mnara",
        "149": "Park archeologiczny i ruiny Quiriguá",
        "155": "Ścisły rezerwat przyrody Góry Nimba",
        "163": "Teatr rzymski z otoczeniem i Łuk Triumfalny w Orange",
        "164": "Arles: zabytki rzymskie i romańskie",
        "169": "Rezydencja w Würzburgu z ogrodami dworskimi i placem rezydencji",
        "170": "Medyna Fezu",
        "171": "Fort i ogrody Shalimar w Lahore",
        "180": "Narodowy Park Historyczny: Cytadela, Sans-Souci i Ramiers",
        "186": "Archipelag Lord Howe",
        "187": "Katedra Najświętszej Marii Panny i kościół św. Michała w Hildesheim",
        "198": "Stanowisko historyczne Cahokia Mounds",
        "200": "Święte miasto Anuradhapura",
        "206": "Centralna część miasta Angra do Heroísmo na Azorach",
        "216": "Monastyr Rilski",
        "231": "Kompleks Czerwonego Fortu",
        "240": "Zespół zabytków w Khajuraho",
        "258": "Zatoka Porto: Calanche di Piana, zatoka Girolata i rezerwat Scandola",
        "261": "Rezerwat przyrody Vallée de Mai",
        "266": "La Fortaleza i Narodowe Miejsce Historyczne San Juan w Portoryko",
        "272": "Lubeka, miasto hanzeatyckie",
        "274": "Historyczne sanktuarium Machu Picchu",
        "276": "Stanowisko archeologiczne w Samarze",
        "285": "Port, forty i zespół zabytków w Kartagenie",
        "304": "Parki Gór Skalistych Kanady",
        "310": "Jaskinia Altamira i paleolityczna sztuka naskalna północnej Hiszpanii",
        "318": "Klasztor i zespół pałacowy El Escorial pod Madrytem",
        "321": "Historyczne miasto meczetów Bagerhat",
        "322": "Ruiny buddyjskiej wihary w Paharpur",
        "331": "Medyna Marrakeszu",
        "332": "Punickie miasto Kerkouane i jego nekropolia",
        "347": "Stare Miasto Santiago de Compostela",
        "354": "Międzynarodowy Park Pokoju Waterton–Glacier",
        "356": "Historyczne dzielnice Stambułu",
        "365": "Narodowy Pomnik Ruin Khami",
        "366": "Strefa archeologiczna Chan Chan",
        "367": "Zabytki rzymskie, katedra św. Piotra i kościół Najświętszej Marii Panny w Trewirze",
        "370": "Zamek i katedra w Durham",
        "372": "Park Studley Royal z ruinami opactwa Fountains",
        "383": "Katedra, Alkazar i Archiwum Indii w Sewilli",
        "401": "Stara wieś Hollókő i okolice",
        "422": "Kraina Jezior w Anglii",
        "426": "Pałac Westminsterski, Opactwo Westminsterskie i kościół św. Małgorzaty",
        "456": "Zabytki wczesnochrześcijańskie i bizantyjskie w Salonikach",
        "460": "Trynidad i Dolina Cukrowni",
        "481": "Wat Phou i dawne osady w krajobrazie kulturowym Champasak",
        "482": "Historyczne miasto Guanajuato i sąsiednie kopalnie",
        "493": "Średniowieczne miasto Rodos",
        "496": "Katedra w Canterbury, opactwo św. Augustyna i kościół św. Marcina",
        "498": "Medyna Susy",
        "526": "Kolonialne miasto Santo Domingo",
        "527": "Kijów: Sobór Mądrości Bożej i powiązane zabudowania monastyczne, Ławra Peczerska",
        "535": "Kolegiata, zamek i Stare Miasto Quedlinburga",
        "549": "XVIII-wieczny Pałac Królewski w Casercie z parkiem, akweduktem Vanvitelliego i kompleksem San Leucio",
        "554": "Rezerwat wielorybów El Vizcaíno",
        "560": "Strefa archeologiczna Paquimé, Casas Grandes",
        "569": "Historyczne centra Beratu i Gjirokastry",
        "574": "Historyczne miasto Sukhothai i powiązane miasta historyczne",
        "590": "Kompleks leśny Dong Phayayen–Khao Yai",
        "592": "Zespół świątynny Borobudur",
        "601": "Katedra Notre-Dame, dawne opactwo Saint-Rémi i Pałac Tau w Reims",
        "604": "Zabytki historyczne Nowogrodu i okolic",
        "623": "Kopalnie Rammelsberg, historyczne miasto Goslar i system gospodarki wodnej Górnego Harzu",
        "637": "Dolina Jiuzhaigou, obszar krajobrazowy i historyczny",
        "640": "Obszar krajobrazowo-historyczny Wulingyuan",
        "642": "Zespoły świątynne Prambanan",
        "659": "Brú na Bóinne: zespół archeologiczny Zakola Boyne",
        "660": "Zabytki buddyjskie w rejonie Hōryū-ji",
        "665": "Królewski klasztor Santa María de Guadalupe",
        "670": "Sassi i park kościołów wykutych w skale w Materze",
        "678": "Zespół zabytków Huế",
        "173": "Kamienne Miasto Zanzibaru",
        "697": "Kurhany w Jelling, kamienie runiczne i kościół",
        "703": "Kompleks pałacowy i świątynie w Chengde",
        "704": "Świątynia i cmentarz Konfucjusza oraz rezydencja rodu Kongów w Qufu",
        "707": "Historyczny zespół Pałacu Potala w Lhasie",
        "708": "Zabytki historyczne Mcchety",
        "710": "Klasztor Gelati",
        "723": "Krajobraz kulturowy Sintry",
        "724": "Średniowieczne zabytki Kosowa",
        "725": "Jaskinie Krasu Aggtelek i Krasu Słowackiego",
        "731": "Hanzeatyckie miasto Visby",
        "732": "Kutná Hora: historyczne centrum z kościołem św. Barbary i katedrą Najświętszej Marii Panny w Sedlcu",
        "733": "Ferrara, miasto renesansu i delta Padu",
        "736": "Grota Seokguram i świątynia Bulguksa",
        "737": "Świątynia Haeinsa: budynek Janggyeong Panjeon z drewnianymi tablicami Tripitaka Koreana",
        "741": "Stare Miasto Lunenburg",
        "744": "Park archeologiczny San Agustín",
        "747": "Historyczna dzielnica miasta Colonia del Sacramento",
        "753": "Medyna As-Suwajry (dawniej Mogador)",
        "761": "Wyspa Kunta Kinteh i powiązane miejsca",
        "763": "Krajobraz kulturowy Lednice-Valtice",
        "772": "Krajobraz kulturowy Fertő–Neusiedlersee",
        "781": "Historyczne ufortyfikowane miasto Cuenca",
        "786": "Pałac i ogrody Schönbrunn",
        "788": "Wczesnochrześcijańskie zabytki Rawenny",
        "791": "Prehiszpańskie miasto Uxmal",
        "792": "Strefa zabytków historycznych Querétaro",
        "800": "Park Narodowy i Rezerwat Leśny Mount Kenya",
        "801": "Parki Narodowe Jeziora Turkana",
        "806": "Krajobraz kulturowy Hallstatt-Dachstein/Salzkammergut",
        "813": "Klasyczne ogrody Suzhou",
        "816": "Kompleks pałacowy Changdeokgung",
        "817": "Twierdza Hwaseong",
        "819": "Historyczny obszar Willemstad: centrum miasta i port na Curaçao",
        "825": "Obszar archeologiczny i bazylika patriarchalna w Akwilei",
        "827": "Katedra, Torre Civica i Piazza Grande w Modenie",
        "829": "Obszary archeologiczne Pompejów, Herkulanum i Torre Annunziata",
        "837": "Medyna Tetouanu (dawniej Titawin)",
        "840": "Dolina Viñales",
        "850": "Wadi Kadisza (Święta Dolina) i Las Cedrów Bożych",
        "860": "Ogrody i zamek w Kromieryżu",
        "862": "Strefa zabytków historycznych Tlacotalpan",
        "866": "Prehistoryczne stanowiska sztuki naskalnej w dolinie Côa i Siega Verde",
        "872": "Zabytkowe centrum Lyonu",
        "629": "Wyspa Macquarie",
        "842": "Park Narodowy Cilento i Vallo di Diano wraz ze stanowiskami archeologicznymi Paestum i Velia oraz klasztorem Certosa di Padula",
        "873": "Provins, miasto średniowiecznych jarmarków",
        "876": "Uniwersytet i historyczny zespół miejski Alcalá de Henares",
        "884": "Trzy zamki, mur obronny i fortyfikacje miasta targowego Bellinzona",
        "892": "Rezerwaty lasów atlantyckich Wybrzeża Odkrywców",
        "893": "Rezerwaty południowo-wschodnich lasów atlantyckich",
        "895": "Historyczne ufortyfikowane miasto Campeche",
        "898": "Wysokie Wybrzeże / Archipelag Kvarken",
        "927": "Starożytne buddyjskie miejsce kultu w Sarnath",
        "933": "Dolina Loary między Sully-sur-Loire a Chalonnes",
        "938": "Krajobraz kulturowy Sukur",
        "939": "Strefa zabytków archeologicznych Xochicalco",
        "940": "Historyczne centrum Paramaribo",
        "941": "Stanowiska archeologiczne Myken i Tirynsu",
        "942": "Historyczne centrum Chorá z klasztorem św. Jana Teologa i Grotą Apokalipsy na wyspie Patmos",
        "946": "Obszar Starego Mostu w Starym Mieście Mostar",
        "958": "Otoczone murami miasto Baku z pałacem Szyrwanszachów i Basztą Dziewiczą",
        "959": "Historyczna dzielnica portowego miasta Valparaíso",
        "960": "Klasztor Geghard i górna dolina Azatu",
        "970": "Krajobraz kulturowy Wachau",
        "973": "Rezerwat konserwatorski miasta Bardejov",
        "976": "Historyczne dzielnice Gyeongju",
        "981": "Historyczny i archeologiczny kompleks Bolgar",
        "983": "Historyczne miasto St George i powiązane fortyfikacje na Bermudach",
        "984": "Krajobraz przemysłowy Blaenavon",
        "990": "Asyż, bazylika św. Franciszka i inne miejsca franciszkańskie",
        "998": "Centralny kompleks obszarów chronionych Amazonii",
        "1014": "Dziedzictwo archeologiczne kompleksu jaskiń Parku Narodowego Niah",
        "1016": "Historyczne centrum miasta Arequipa",
        "1030": "Zakłady przemysłowe w dolinie Derwent",
        "1044": "Krajobraz kulturowy Aranjuez",
        "1055": "Stare Miasto Lamu",
        "1058": "Portugalskie miasto Mazagan (El Jadida)",
        "1060": "System jezior Kenii w Wielkim Rowie Afrykańskim",
        "1061": "Starożytne miasto Majów i chronione lasy tropikalne Calakmul w Campeche",
        "1063": "Historyczny krajobraz kulturowy regionu winiarskiego Tokaj",
        "1066": "Górna Dolina Środkowego Renu",
        "1067": "Historyczne centra Stralsundu i Wismaru",
        "1070": "Cytadela, starożytne miasto i budowle obronne Derbentu",
        "1078": "Dzielnica żydowska i bazylika św. Prokopa w Třebíču",
        "1081": "Krajobraz kulturowy doliny Orchonu",
        "1084": "Królewskie Ogrody Botaniczne w Kew",
        "1100": "Rio de Janeiro: krajobrazy Carioca między górami a morzem",
        "1121": "Krajobraz kulturowy kawy w Kolumbii",
        "1131": "Królewski Budynek Wystawowy i Ogrody Carlton",
        "1141": "Proto-miejska osada Sarazm",
        "1143": "Vegaøyan – Archipelag Vega",
        "1147": "Ekosystem i reliktowy krajobraz kulturowy Lopé-Okanda",
        "1170": "Historyczne centrum miasta Jarosław",
        "1189": "Harar Jugol, ufortyfikowane miasto historyczne",
        "1194": "Krajobraz kulturowy prowincji Bali: system subak jako przejaw filozofii Tri Hita Karana",
        "1208": "Bam i jego krajobraz kulturowy",
        "1216": "Rezerwat fauny i flory Malpelo",
        "1223": "Melaka i George Town, historyczne miasta cieśniny Malakka",
        "1236": "Katedra w León",
        "1245": "Historyczne centrum San Marino i góra Titano",
        "1253": "Gamzigrad-Romuliana, pałac Galeriusza",
        "1259": "Krajobraz kulturowy Le Morne",
        "1264": "Wulkaniczna wyspa Czedżu i tunele lawowe",
        "1265": "Krajobraz kulturowy i botaniczny Richtersveld",
        "1269": "Święte miasto Caral-Supe",
        "1272": "Plac São Francisco w mieście São Cristóvão",
        "1274": "Ufortyfikowane miasto San Miguel i sanktuarium Jesús Nazareno de Atotonilco",
        "1278": "Zabytki historyczne i stanowiska archeologiczne w Kaesong",
        "1290": "Rezerwat biosfery motyla monarcha",
        "1305": "Zabytki historyczne Dengfeng w „Centrum Nieba i Ziemi”",
        "1310": "Cidade Velha, historyczne centrum Ribeira Grande",
        "1315": "Historyczny system hydrauliczny Shushtar",
        "1324": "Historyczne wioski Korei: Hahoe i Yangdong",
        "1333": "Krajobraz kulturowy Konso",
        "1334": "Krajobraz kulturowy Jeziora Zachodniego w Hangzhou",
        "1336": "Stanowiska archeologiczne na wyspie Meroe",
        "1337": "Biskupie miasto Albi",
        "1346": "Historyczny kompleks bazarowy w Tabrizie",
        "1352": "Prehistoryczne jaskinie Yagul i Mitla w środkowej dolinie Oaxaca",
        "1361": "Historyczna Dżudda, brama do Mekki",
        "1364": "Poławiacze pereł, świadectwo gospodarki wyspiarskiej",
        "1367": "Elvas, przygraniczne miasto garnizonowe i jego fortyfikacje",
        "1370": "Jaskinie Maresha i Bet-Guvrin na Nizinie Judzkiej jako mikrokosmos krainy jaskiń",
        "1371": "Krajobraz kulturowy Serra de Tramuntana",
        "1372": "Ogród perski",
        "1376": "Historyczne Bridgetown i jego garnizon",
        "1393": "Stanowiska ewolucji człowieka na górze Karmel: jaskinie Nahal Me’arot / Wadi el-Mughara",
        "1399": "Levuka, historyczne miasto portowe",
        "1401": "Rabat, nowoczesna stolica i miasto historyczne: wspólne dziedzictwo",
        "1403": "Rezerwat przyrody pasma górskiego Hamiguitan",
        "1404": "Krajobraz Grand Pré",
        "1405": "Neolityczne stanowisko Çatalhöyük",
        "1423": "Krajobraz kulturowy Maymand",
        "1431": "Przybrzeżne i morskie ekosystemy archipelagu Bijagós – Omatí Minhô",
        "1450": "Stanowisko archeologiczne Thimlich Ohinga",
        "1457": "Pergamon i jego wielowarstwowy krajobraz kulturowy",
        "1461": "Kompleks leśny Kaeng Krachan",
        "1463": "Akwedukt Padre Tembleque i system hydrauliczny",
        "1464": "Krajobraz przemysłowy Fray Bentos",
        "1468": "Osady Kościoła morawskiego",
        "1470": "Katedra w Naumburgu",
        "1485": "Most Forth",
        "1487": "Arabsko-normańskie Palermo oraz katedry w Cefalù i Monreale",
        "1488": "Twierdza Diyarbakır i krajobraz kulturowy ogrodów Hevsel",
        "1492": "Palestyna: kraina oliwek i winorośli – krajobraz kulturowy południowej Jerozolimy, Battir",
        "1499": "Stocznia morska Antigua i powiązane stanowiska archeologiczne",
        "1500": "Kompleks jaskiń Gorhama",
        "1508": "Krajobraz kulturowy sztuki naskalnej Zuojiang Huashan",
        "1527": "Jaskinie i sztuka epoki lodowcowej w Jurze Szwabskiej",
        "1532": "Strefa świątynna Sambor Prei Kuk, stanowisko archeologiczne starożytnego Ishanapury",
        "1534": "Dolina Tehuacán-Cuicatlán: pierwotne siedlisko Mezoameryki",
        "1538": "Ivrea, miasto przemysłowe XX wieku",
        "1541": "Kulangsu, historyczna osada międzynarodowa",
        "1552": "Krajobraz górniczy Roșia Montană",
        "1553": "Archeologiczny kompleks graniczny Hedeby i Danevirke",
        "1558": "Žatec i krajobraz upraw chmielu Saaz",
        "1562": "Sansa, buddyjskie klasztory górskie w Korei",
        "1565": "Stare Miasto Hebronu / Al-Khalil",
        "1568": "Sasanidzki krajobraz archeologiczny regionu Fars",
        "1570": "Świątynia Kakatiya Rudreshwara (Ramappa) w Telanganie",
        "1573": "Królewski kompleks w Mafra: pałac, bazylika, klasztor, ogród Cerco i park łowiecki Tapada",
        "1574": "Wyspy Amami-Ōshima, Tokunoshima, północna część Okinawy i Iriomote",
        "1577": "Krajobraz kulturowy Budj Bim",
        "1589": "Krajobraz hodowli i tresury ceremonialnych koni zaprzęgowych w Kladrubach nad Łabą",
        "1592": "Ruiny archeologiczne miasta Liangzhu",
        "1595": "Zespół archeologiczny Port Royal z XVII wieku",
        "1612": "Dzieło inżyniera Eladia Dieste: kościół w Atlántidzie",
        "1618": "Paseo del Prado i Buen Retiro, krajobraz sztuki i nauki",
        "1621": "Pomniki jeleniokamienne i powiązane stanowiska z epoki brązu",
        "1624": "Kompleks archeoastronomiczny Chankillo",
        "1633": "Krajobraz łupkowy północno-zachodniej Walii",
        "1634": "Osadnictwo i sztuczna mumifikacja kultury Chinchorro w regionie Arica i Parinacota",
        "1635": "Nicea, zimowy kurort Riwiery",
        "1647": "Krajobraz kulturowy Hawraman/Uramanat",
        "1662": "Starożytne miasto Si Thep i powiązane zabytki Dvaravati",
        "1663": "Narodowy Park Archeologiczny Tak’alik Ab’aj",
        "1665": "Krajobraz kulturowy dawnych lasów herbacianych góry Jingmai w Pu’er",
        "1671": "Oś kosmologiczna Yogyakarty i jej zabytki historyczne",
        "1673": "Jaskinia Vjetrenica w Ravnie",
        "1680": "Stanowisko archeologiczne Jodensavanne: osada Jodensavanne i cmentarz nad potokiem Cassipora",
        "1681": "Muzeum ESMA i miejsce pamięci – dawny tajny ośrodek przetrzymywania, tortur i eksterminacji",
        "1685": "Lasy tugajskie rezerwatu przyrody Tigrovaya Balka",
        "1688": "Krajobraz kulturowy jeziora Kenozero",
        "1692": "Kras ewaporatowy i jaskinie północnych Apeninów",
        "1696": "Krajobraz kulturowy ludu Khinalig i szlak wędrówek „Köç Yolu”",
        "1698": "Kopalnie złota na wyspie Sado",
        "1703": "Historyczne centrum Odessy",
        "1709": "Krajobraz kulturowy Murujuga",
        "1732": "Kompleks zabytków i krajobrazów Yen Tu–Vinh Nghiem–Con Son–Kiep Bac",
        "1734": "Park leśny Selangor przy Malezyjskim Instytucie Badawczym Leśnictwa",
        "1742": "Rezerwat morski Akaba",
        "1744": "Prehistoryczne stanowiska doliny Khorramabad",
        "1745": "Krajobraz kulturowy gór Mandara Diy-Gid-Biy",
        "1746": "Kompleks Gola-Tiwai",
        "1747": "Kanion rzeki Peruaçu",
        "1749": "Klasztor św. Hilariona / Tell Umm Amer",
        "1759": "Kompleksy cmentarne arystokracji Xiongnu",
        "1768": "Medyny historycznych sułtanatów Komorów",
        "1769": "Wieś Sidi Bou Saïd",
        "1770": "Zamek Alamut i powiązane fortyfikacje",
        "1808": "Krajobraz migracyjny Boma–Badingilo",
        "166": "Opera w Sydney",
        "705": "Starożytny kompleks architektoniczny w górach Wudang",
        "749": "Kompleks W-Arly-Pendjari",
        "1477": "Historyczne obszary Baekje",
    },
    "de": {
        "17": "Unteres Omo-Tal",
        "134": "Redwood-Nationalparks und Staatsparks",
        "311": "Altstadt von Segovia und ihr Aquädukt",
        "755": "Historisches Zentrum von Porto, Brücke Dom Luís I und Kloster Serra do Pilar",
        "931": "Stadt Graz: Historisches Zentrum und Schloss Eggenberg",
        "951": "Nationalparks Phong Nha-Ke Bang und Hin Nam No",
        "1411": "Antike Stadt Chersonesos Taurica und ihre Chora",
        "25": "Nationales Vogelschutzgebiet Djoudj",
        "451": "Altstadt von Galle und ihre Befestigungsanlagen",
        "26": "Insel Gorée",
        "148": "Altstadt von Jerusalem und ihre Mauern",
        "174": "Historisches Zentrum von Florenz",
        "183": "Archäologische Stätte von Leptis Magna",
        "228": "Historisches Zentrum von Avignon: Papstpalast, Bischofsensemble und Pont d’Avignon",
        "262": "Sanganeb-Meeresnationalpark und Meeresnationalpark der Dungonab-Bucht mit der Insel Mukkawar",
        "357": "Göreme-Nationalpark und Felsstätten Kappadokiens",
        "540": "Historisches Zentrum von Sankt Petersburg und zugehörige Denkmalgruppen",
        "616": "Historisches Zentrum von Prag",
        "780": "Archäologische Stätte von Aigai (heute Vergina)",
        "13": "Archäologische und paläontologische Fundstätten von Melka Kunture und Balchit im äthiopischen Hochland",
        "33": "Białowieża-Urwald",
        "87": "Das antike Theben mit seiner Nekropole",
        "93": "Kirche und Dominikanerkonvent Santa Maria delle Grazie mit dem Abendmahl von Leonardo da Vinci",
        "203": "Von den Großen Salinen von Salins-les-Bains zu den Königlichen Salinen von Arc-et-Senans: die Herstellung von Siedesalz",
        "208": "Kulturlandschaft und archäologische Überreste des Bamiyan-Tals",
        "211": "Minarett und archäologische Überreste von Jam",
        "230": "Abteikirche Saint-Savin-sur-Gartempe",
        "244": "Höhlen von Elephanta",
        "263": "Hieronymitenkloster und Turm von Belém in Lissabon",
        "271": "Wallfahrtskirche von Wies",
        "287": "Felsbildstätten des Tadrart Acacus",
        "292": "Kölner Dom",
        "302": "Nationalpark Mana Pools, Safari-Gebiete Sapi und Chewore",
        "314": "Alhambra, Generalife und Albaicín in Granada",
        "320": "Werke von Antoni Gaudí",
        "344": "Pont du Gard (römischer Aquädukt)",
        "411": "Vorspanische Stadt und Nationalpark von Palenque",
        "417": "Ibiza, Biodiversität und Kultur",
        "450": "Heilige Stadt Kandy",
        "482": "Historische Stadt Guanajuato und angrenzende Bergwerke",
        "575": "Archäologische Stätte von Ban Chiang",
        "600": "Paris, Seineufer",
        "618": "Historische Stadt Banská Štiavnica und die technischen Denkmäler in ihrer Umgebung",
        "642": "Tempelanlagen von Prambanan",
        "675": "Archäologische Stätte von Joya de Cerén",
        "678": "Denkmalensemble von Huế",
        "1715": "Modernistisches Stadtzentrum von Gdynia",
        "23": "Stätte von Palmyra",
        "129": "Maya-Stätte von Copán",
        "149": "Archäologischer Park und Ruinen von Quiriguá",
        "188": "M'Zab-Tal",
        "200": "Heilige Stadt Anuradhapura",
        "231": "Komplex des Roten Forts",
        "261": "Naturreservat Vallée de Mai",
        "304": "Kanadische Rocky-Mountain-Parks",
        "322": "Ruinen des buddhistischen Vihara von Paharpur",
        "365": "Nationaldenkmal der Khami-Ruinen",
        "366": "Archäologische Zone von Chan Chan",
        "401": "Altes Dorf Hollókő und seine Umgebung",
        "422": "Der englische Lake District",
        "560": "Archäologische Zone von Paquimé, Casas Grandes",
        "604": "Historische Denkmäler von Nowgorod und Umgebung",
        "640": "Landschaftlich und historisch bedeutendes Gebiet Wulingyuan",
        "659": "Brú na Bóinne: archäologisches Ensemble der Boyne-Schleife",
        "705": "Antiker Gebäudekomplex im Wudang-Gebirge",
        "707": "Historisches Ensemble des Potala-Palasts in Lhasa",
        "708": "Historische Denkmäler von Mzcheta",
        "710": "Gelati-Kloster",
        "736": "Seokguram-Grotte und Bulguksa-Tempel",
        "737": "Haeinsa-Tempel Janggyeong Panjeon, Aufbewahrungsgebäude der Tripitaka-Koreana-Holzdruckstöcke",
        "747": "Historisches Viertel der Stadt Colonia del Sacramento",
        "753": "Medina von Essaouira (ehemals Mogador)",
        "173": "Steinstadt Sansibar",
        "198": "Historische Stätte Cahokia Mounds",
        "266": "La Fortaleza und die nationale historische Stätte San Juan in Puerto Rico",
        "276": "Archäologische Stadt Samarra",
        "354": "Internationaler Friedenspark Waterton–Glacier",
        "370": "Schloss und Kathedrale von Durham",
        "372": "Studley-Royal-Park mit den Ruinen der Fountains Abbey",
        "629": "Insel Macquarie",
        "697": "Jelling-Hügel, Runensteine und Kirche",
        "741": "Altstadt von Lunenburg",
        "761": "Insel Kunta Kinteh und zugehörige Stätten",
        "764": "Belize-Barrier-Riff-Reservatssystem",
        "772": "Kulturlandschaft Fertő–Neusiedlersee",
        "791": "Präkolumbische Stadt Uxmal",
        "816": "Changdeokgung-Palastkomplex",
        "825": "Archäologisches Gebiet und Patriarchalbasilika von Aquileia",
        "840": "Viñales-Tal",
        "861": "Historisches Dorf Holašovice",
        "862": "Zone historischer Denkmäler von Tlacotalpan",
        "866": "Prähistorische Felskunststätten im Côa-Tal und in Siega Verde",
        "872": "Historische Stätte von Lyon",
        "892": "Schutzgebiete des Entdeckerküsten-Atlantikwaldes",
        "905": "Kalwaria Zebrzydowska: manieristischer Architektur- und Parkkomplex mit Wallfahrtspark",
        "927": "Antike buddhistische Stätte von Sarnath",
        "549": "Königlicher Palast des 18. Jahrhunderts in Caserta mit Park, Vanvitelli-Aquädukt und San-Leucio-Komplex",
        "938": "Kulturlandschaft von Sukur",
        "946": "Bereich der Alten Brücke in der Altstadt von Mostar",
        "958": "Ummauerte Stadt Baku mit dem Palast der Schirwanschahs und dem Jungfernturm",
        "959": "Historisches Viertel der Hafenstadt Valparaíso",
        "960": "Kloster Geghard und das obere Azat-Tal",
        "970": "Wachauer Kulturlandschaft",
        "973": "Denkmalgeschützte Stadt Bardejov",
        "981": "Historischer und archäologischer Komplex von Bolgar",
        "983": "Historische Stadt St George und zugehörige Befestigungsanlagen auf Bermuda",
        "1023": "Natursystem des Wrangelinsel-Reservats",
        "1058": "Portugiesische Stadt Mazagan (El Jadida)",
        "1060": "Kenianisches Seensystem im Großen Afrikanischen Grabenbruch",
        "1061": "Antike Maya-Stadt und geschützte tropische Wälder von Calakmul, Campeche",
        "1063": "Historische Kulturlandschaft der Weinregion Tokaj",
        "1070": "Zitadelle, antike Stadt und Festungsbauten von Derbent",
        "1078": "Jüdisches Viertel und Basilika des heiligen Prokop in Třebíč",
        "1084": "Königliche Botanische Gärten in Kew",
        "1121": "Kaffeekulturlandschaft Kolumbiens",
        "1147": "Ökosystem und relikte Kulturlandschaft von Lopé-Okanda",
        "1170": "Historisches Zentrum der Stadt Jaroslawl",
        "1189": "Harar Jugol, die befestigte historische Stadt",
        "1194": "Kulturlandschaft der Provinz Bali: das Subak-System als Ausdruck der Tri-Hita-Karana-Philosophie",
        "1202": "Historisches Stadtzentrum von Cienfuegos",
        "1208": "Bam und seine Kulturlandschaft",
        "1216": "Malpelo-Fauna- und -Flora-Schutzgebiet",
        "1236": "Kathedrale von León",
        "1259": "Kulturlandschaft Le Morne",
        "1269": "Heilige Stadt Caral-Supe",
        "1272": "São-Francisco-Platz in der Stadt São Cristóvão",
        "1277": "Hiraizumi: Tempel, Gärten und archäologische Stätten als Zeugnisse des buddhistischen Reinen Landes",
        "1278": "Historische Denkmäler und Stätten in Kaesong",
        "1310": "Cidade Velha, historisches Zentrum von Ribeira Grande",
        "1333": "Kulturlandschaft Konso",
        "1334": "Westsee-Kulturlandschaft von Hangzhou",
        "1364": "Perlenfischerei, Zeugnis einer Inselwirtschaft",
        "1389": "Stätte von Xanadu",
        "1401": "Rabat, moderne Hauptstadt und historische Stadt: ein gemeinsames Erbe",
        "1403": "Wildschutzgebiet der Hamiguitan-Bergkette",
        "1404": "Landschaft von Grand-Pré",
        "1405": "Neolithische Stätte Çatalhöyük",
        "1431": "Küsten- und Meeresökosysteme des Bijagós-Archipels – Omatí Minhô",
        "1450": "Archäologische Stätte Thimlich Ohinga",
        "1457": "Pergamon und seine vielschichtige Kulturlandschaft",
        "1461": "Waldkomplex Kaeng Krachan",
        "1468": "Siedlungen der Herrnhuter Brüdergemeine",
        "1470": "Naumburger Dom",
        "1485": "Forth Bridge",
        "1492": "Palästina: Land der Oliven und Reben – Kulturlandschaft im südlichen Jerusalem, Battir",
        "1499": "Antigua Naval Dockyard und zugehörige archäologische Stätten",
        "1532": "Tempelzone von Sambor Prei Kuk, archäologische Stätte des antiken Ishanapura",
        "1534": "Tehuacán-Cuicatlán-Tal: ursprünglicher Lebensraum Mesoamerikas",
        "1541": "Kulangsu, eine historische internationale Siedlung",
        "1552": "Bergbaulandschaft Roșia Montană",
        "1577": "Kulturlandschaft Budj Bim",
        "1595": "Archäologisches Ensemble von Port Royal aus dem 17. Jahrhundert",
        "1640": "Djerba: Zeugnis eines Siedlungsmusters in einem Inselgebiet",
        "1663": "Nationaler archäologischer Park Tak’alik Ab’aj",
        "1667": "Koh Ker: archäologische Stätte des antiken Lingapura oder Chok Gargyar",
        "1673": "Höhle Vjetrenica, Ravno",
        "1680": "Archäologische Stätte Jodensavanne: Siedlung Jodensavanne und Friedhof am Cassipora Creek",
        "1695": "Kulturlandschaft Zagori",
        "1712": "Kulturlandschaft des archäologischen Gebiets Al-Faw",
        "1732": "Denkmal- und Landschaftskomplex Yen Tu–Vinh Nghiem–Con Son–Kiep Bac",
        "1734": "Waldpark des Forest Research Institute Malaysia in Selangor",
        "1744": "Prähistorische Stätten des Khorramabad-Tals",
        "1745": "Kulturlandschaft der Mandara-Berge Diy-Gid-Biy",
        "1747": "Peruaçu-Flussschlucht",
        "1770": "Burg Alamut und zugehörige Befestigungsanlagen",
        "71": "Dinosaurier-Provinzpark",
        "166": "Opernhaus von Sydney",
        "425": "Schloss Blenheim",
    },
    "es": {
        "25": "Santuario Nacional de Aves de Djoudj",
        "29": "Centro histórico de Cracovia",
        "134": "Parques nacionales y estatales de Redwood",
        "755": "Centro histórico de Oporto, puente Dom Luís I y monasterio de Serra do Pilar",
        "32": "Minas reales de sal de Wieliczka y Bochnia",
        "34": "Fuertes y castillos de las regiones de Volta, Gran Acra, Central y Occidental",
        "154": "La Gran Barrera de Coral",
        "1715": "Centro de la ciudad modernista de Gdynia",
    },
    "fr": {
        "31": "Auschwitz-Birkenau. Camp allemand nazi de concentration et d'extermination (1940-1945)",
        "134": "Parcs nationaux et d'État de Redwood",
    },
    "it": {
        "17": "Bassa valle dell’Omo",
    },
    "pt": {
        "4": "Sítio Histórico Nacional de L’Anse aux Meadows",
        "17": "Vale Inferior do Omo",
        "134": "Parques Nacionais e Estaduais de Redwood",
        "311": "Cidade velha de Segóvia e seu aqueduto",
        "13": "Sítios arqueológicos e paleontológicos de Melka Kunture e Balchit, nas terras altas da Etiópia",
        "32": "Minas Reais de Sal de Wieliczka e Bochnia",
        "699": "Cidade de Luxemburgo: bairros antigos e fortificações",
        "755": "Centro histórico do Porto, Ponte Luís I e Mosteiro da Serra do Pilar",
        "784": "Centro histórico da cidade de Salzburgo",
        "789": "Centro histórico da cidade de Pienza",
        "1411": "Cidade antiga de Quersoneso Táurico e sua chora",
        "1549": "Centro histórico de Şəki com o Palácio do Khan",
        "37": "Sítio arqueológico de Cartago",
        "55": "Cidade mineira de Røros e arredores",
        "64": "Parque Nacional de Tikal",
        "86": "Mênfis e sua necrópole: os campos de pirâmides de Gizé a Dachur",
        "91": "Centro histórico de Roma, propriedades extraterritoriais da Santa Sé na cidade e San Paolo Fuori le Mura",
        "93": "Igreja e Convento Dominicano de Santa Maria delle Grazie com A Última Ceia, de Leonardo da Vinci",
        "95": "Cidade Antiga de Dubrovnik",
        "99": "Patrimônio natural e cultural da região de Ohrid",
        "116": "Cidades antigas de Djenné",
        "129": "Sítio Maia de Copán",
        "132": "Templos Megalíticos de Malta",
        "147": "Parque Nacional de Kakadu",
        "148": "Cidade Antiga de Jerusalém e suas Muralhas",
        "149": "Parque arqueológico e ruínas de Quiriguá",
        "174": "Centro histórico de Florença",
        "205": "Reservas da Cordilheira de Talamanca-La Amistad / Parque Nacional La Amistad",
        "228": "Centro histórico de Avignon: Palácio dos Papas, conjunto episcopal e Ponte de Avignon",
        "262": "Parque Nacional Marinho de Sanganeb e Parque Nacional Marinho da Baía de Dungonab e da Ilha Mukkawar",
        "303": "Parque Nacional do Iguaçu",
        "357": "Parque Nacional de Göreme e sítios rupestres da Capadócia",
        "393": "Sítio arqueológico de Delfos",
        "411": "Cidade pré-hispânica e Parque Nacional de Palenque",
        "412": "Centro histórico da Cidade do México e Xochimilco",
        "415": "Centro histórico de Oaxaca e sítio arqueológico de Monte Albán",
        "500": "Centro histórico de Lima",
        "540": "Centro histórico de São Petersburgo e conjuntos monumentais associados",
        "616": "Centro histórico de Praga",
        "675": "Sítio arqueológico de Joya de Cerén",
        "686": "Parque Nacional de Miguasha",
        "780": "Sítio arqueológico de Aigai (nome moderno: Vergina)",
        "836": "Sítio arqueológico de Volubilis",
        "839": "Parque Nacional Alejandro de Humboldt",
        "852": "Centro histórico de Riga",
        "885": "Centro histórico de Shakhrisyabz",
        "931": "Cidade de Graz: centro histórico e Schloss Eggenberg",
        "951": "Parques Nacionais de Phong Nha-Ke Bang e Hin Nam No",
        "956": "Ilha de Saint-Louis",
        "1270": "Centro histórico de Camagüey",
        "33": "Floresta de Białowieża",
        "84": "Vézelay, Igreja e Colina",
        "87": "Tebas Antiga e sua Necrópole",
        "138": "Ruínas Arqueológicas de Moenjodaro",
        "140": "Ruínas Budistas de Takht-i-Bahi e vestígios da cidade vizinha de Sahr-i-Bahlol",
        "166": "Ópera de Sydney",
        "173": "Cidade de Pedra de Zanzibar",
        "186": "Grupo de Ilhas Lord Howe",
        "200": "Cidade Sagrada de Anuradhapura",
        "206": "Zona Central da Cidade de Angra do Heroísmo nos Açores",
        "208": "Paisagem cultural e vestígios arqueológicos do Vale de Bamiyan",
        "211": "Minarete e vestígios arqueológicos de Jam",
        "216": "Mosteiro de Rila",
        "230": "Igreja Abacial de Saint-Savin-sur-Gartempe",
        "231": "Complexo do Forte Vermelho",
        "244": "Grutas de Elephanta",
        "263": "Mosteiro dos Jerónimos e Torre de Belém, em Lisboa",
        "292": "Catedral de Colônia",
        "314": "Alhambra, Generalife e Albaicín, Granada",
        "320": "Obras de Antoni Gaudí",
        "417": "Ibiza, biodiversidade e cultura",
        "450": "Cidade Sagrada de Kandy",
        "491": "Santuário de Asclépio em Epidauro",
        "600": "Paris, margens do Sena",
        "618": "Cidade histórica de Banská Štiavnica e monumentos técnicos nas proximidades",
        "1715": "Centro da cidade modernista de Gdynia",
        "163": "Teatro romano e seus arredores e o Arco do Triunfo de Orange",
        "169": "Residência de Würzburg com os Jardins da Corte e a Praça da Residência",
        "192": "Cidade murada histórica de Shibam",
        "198": "Sítio histórico estadual de Cahokia Mounds",
        "258": "Golfo do Porto: Calanche de Piana, Golfo de Girolata e Reserva de Scandola",
        "272": "Cidade Hanseática de Lübeck",
        "274": "Santuário Histórico de Machu Picchu",
        "276": "Cidade arqueológica de Samarra",
        "285": "Porto, fortalezas e conjunto de monumentos de Cartagena",
        "300": "Centro histórico de Vieux-Québec",
        "304": "Parques das Montanhas Rochosas Canadenses",
        "312": "Monumentos de Oviedo e do Reino das Astúrias",
        "322": "Ruínas do vihara budista de Paharpur",
        "330": "Chavín (sítio arqueológico)",
        "332": "Cidade púnica de Kerkouane e sua necrópole",
        "335": "Parques Nacionais de Nanda Devi e do Vale das Flores",
        "338": "Santuário de Vida Selvagem de Manas",
        "347": "Santiago de Compostela (Cidade Velha)",
        "354": "Parque Internacional da Paz Waterton–Glacier",
        "356": "Áreas históricas de Istambul",
        "365": "Monumento Nacional das Ruínas de Khami",
        "366": "Zona arqueológica de Chan Chan",
        "401": "Aldeia antiga de Hollókő e arredores",
        "414": "Cidade pré-hispânica de Teotihuacán",
        "422": "Região dos Lagos da Inglaterra",
        "460": "Trinidad e o Vale dos Engenhos",
        "482": "Cidade histórica de Guanajuato e minas adjacentes",
        "493": "Cidade medieval de Rodes",
        "496": "Catedral de Canterbury, Abadia de Santo Agostinho e Igreja de São Martinho",
        "527": "Kyiv: Catedral de Santa Sofia e edifícios monásticos associados, Lavra das Grutas de Kyiv",
        "541": "Centro Histórico de Vilnius",
        "549": "Palácio Real do século XVIII de Caserta com o parque, o aqueduto de Vanvitelli e o complexo de San Leucio",
        "554": "Santuário de baleias de El Vizcaíno",
        "560": "Zona arqueológica de Paquimé, Casas Grandes",
        "569": "Centros históricos de Berat e Gjirokastra",
        "574": "Cidade histórica de Sukhothai e cidades históricas associadas",
        "575": "Sítio arqueológico de Ban Chiang",
        "579": "Sítio funerário da Idade do Bronze de Sammallahdenmäki",
        "592": "Conjuntos de templos de Borobudur",
        "601": "Catedral de Notre-Dame, antiga Abadia de Saint-Rémi e Palácio do Tau, em Reims",
        "620": "Levoča, Castelo de Spiš e monumentos culturais associados",
        "634": "Igreja da Ascensão em Kolomenskoye",
        "640": "Área de interesse paisagístico e histórico de Wulingyuan",
        "660": "Monumentos budistas da região de Hōryū-ji",
        "670": "Os Sassi e o Parque das Igrejas Rupestres de Matera",
        "678": "Complexo de Monumentos de Huế",
        "692": "Maciço florestal de Odzala-Kokoua",
        "697": "Túmulos de Jelling, pedras rúnicas e igreja",
        "707": "Conjunto histórico do Palácio de Potala, Lhasa",
        "708": "Monumentos históricos de Mtskheta",
        "710": "Mosteiro de Gelati",
        "731": "Cidade Hanseática de Visby",
        "732": "Kutná Hora: centro histórico com a Igreja de Santa Bárbara e a Catedral de Nossa Senhora em Sedlec",
        "733": "Ferrara, cidade do Renascimento, e seu delta do Pó",
        "734": "Aldeias históricas de Shirakawa-go e Gokayama",
        "737": "Templo Haeinsa Janggyeong Panjeon, depósitos das matrizes de madeira do Tripitaka Koreana",
        "741": "Cidade Antiga de Lunenburg",
        "753": "Medina de Essaouira (antiga Mogador)",
        "761": "Ilha Kunta Kinteh e sítios relacionados",
        "772": "Paisagem cultural de Fertő / Neusiedlersee",
        "781": "Cidade murada histórica de Cuenca",
        "786": "Palácio e Jardins de Schönbrunn",
        "788": "Monumentos paleocristãos de Ravena",
        "791": "Cidade pré-hispânica de Uxmal",
        "819": "Área histórica de Willemstad, centro da cidade e porto, Curaçao",
        "825": "Área arqueológica e Basílica Patriarcal de Aquileia",
        "827": "Catedral, Torre Cívica e Piazza Grande, Modena",
        "829": "Áreas arqueológicas de Pompeia, Herculano e Torre Annunziata",
        "835": "Cidade medieval de Toruń",
        "840": "Vale de Viñales",
        "860": "Jardins e Castelo de Kroměříž",
        "861": "Aldeia histórica de Holašovice",
        "862": "Zona de monumentos históricos de Tlacotalpan",
        "866": "Sítios de arte rupestre pré-histórica do Vale do Côa e Siega Verde",
        "872": "Sítio histórico de Lyon",
        "623": "Minas de Rammelsberg, cidade histórica de Goslar e sistema de gestão de água do Alto Harz",
        "629": "Ilha Macquarie",
        "842": "Parque Nacional do Cilento e Vallo di Diano com os sítios arqueológicos de Paestum e Velia e a Certosa di Padula",
        "850": "Uádi Qadisha (Vale Sagrado) e a Floresta dos Cedros de Deus (Horsh Arz el-Rab)",
        "873": "Provins, cidade das feiras medievais",
        "876": "Universidade e recinto histórico de Alcalá de Henares",
        "886": "Parque Histórico e Cultural Estatal da Antiga Merv",
        "892": "Reservas da Mata Atlântica da Costa do Descobrimento",
        "895": "Cidade fortificada histórica de Campeche",
        "898": "Costa Alta / Arquipélago de Kvarken",
        "905": "Kalwaria Zebrzydowska: conjunto paisagístico maneirista arquitetônico e parque de peregrinação",
        "927": "Antigo sítio budista de Sarnath",
        "933": "Vale do Loire entre Sully-sur-Loire e Chalonnes",
        "939": "Zona de monumentos arqueológicos de Xochicalco",
        "941": "Sítios arqueológicos de Micenas e Tirinto",
        "946": "Área da Ponte Velha da cidade velha de Mostar",
        "958": "Cidade murada de Baku com o Palácio dos Shirvanshahs e a Torre da Donzela",
        "959": "Bairro histórico da cidade portuária de Valparaíso",
        "960": "Mosteiro de Geghard e o Alto Vale do Azat",
        "973": "Reserva de conservação da cidade de Bardejov",
        "981": "Complexo histórico e arqueológico de Bolgar",
        "983": "Cidade histórica de St George e fortificações associadas, Bermudas",
        "984": "Paisagem industrial de Blaenavon",
        "985": "Parque Maloti-Drakensberg",
        "990": "Assis, a Basílica de São Francisco e outros sítios franciscanos",
        "1011": "Catedral e igrejas de Echmiatsin e sítio arqueológico de Zvartnots",
        "1023": "Sistema natural da Reserva da Ilha Wrangel",
        "1058": "Cidade portuguesa de Mazagão (El Jadida)",
        "1060": "Sistema lacustre do Quênia no Grande Vale do Rift",
        "1061": "Antiga cidade maia e florestas tropicais protegidas de Calakmul, Campeche",
        "1063": "Paisagem cultural histórica da região vinícola de Tokaj",
        "1078": "Bairro judeu e Basílica de São Procópio em Třebíč",
        "1121": "Paisagem cultural do café da Colômbia",
        "1131": "Edifício Real de Exposições e Jardins Carlton",
        "1137": "Sítio arqueológico de Kernavė (Reserva Cultural de Kernavė)",
        "1138": "Parque Nacional de Coiba e sua zona especial de proteção marinha",
        "1141": "Sítio proto-urbano de Sarazm",
        "1143": "Vegaøyan – Arquipélago de Vega",
        "1147": "Ecossistema e paisagem cultural relíquia de Lopé-Okanda",
        "1186": "Uádi Al-Hitan (Vale das Baleias)",
        "1189": "Harar Jugol, a cidade histórica fortificada",
        "1194": "Paisagem cultural da província de Bali: o sistema subak como manifestação da filosofia Tri Hita Karana",
        "1208": "Bam e sua paisagem cultural",
        "1216": "Santuário de fauna e flora de Malpelo",
        "1223": "Melaka e George Town, cidades históricas do Estreito de Malaca",
        "1236": "Catedral de León",
        "1245": "Centro histórico de San Marino e Monte Titano",
        "1253": "Gamzigrad-Romuliana, Palácio de Galério",
        "1263": "Arquipélago de Socotra",
        "1269": "Cidade Sagrada de Caral-Supe",
        "1272": "Praça São Francisco na cidade de São Cristóvão",
        "1274": "Cidade protetora de San Miguel e Santuário de Jesús Nazareno de Atotonilco",
        "1277": "Hiraizumi: templos, jardins e sítios arqueológicos que representam a Terra Pura budista",
        "1278": "Monumentos históricos e sítios de Kaesong",
        "1305": "Monumentos históricos de Dengfeng no “Centro do Céu e da Terra”",
        "1310": "Cidade Velha, centro histórico de Ribeira Grande",
        "1317": "Pitons, circos e muralhas da Ilha da Reunião",
        "1324": "Aldeias históricas da Coreia: Hahoe e Yangdong",
        "1333": "Paisagem cultural de Konso",
        "1334": "Paisagem cultural do Lago Oeste de Hangzhou",
        "1336": "Sítios arqueológicos da Ilha de Meroé",
        "1337": "Cidade episcopal de Albi",
        "1352": "Cavernas pré-históricas de Yagul e Mitla no Vale Central de Oaxaca",
        "1361": "Jeddah histórica, a porta de Meca",
        "1364": "Pérolas, testemunho de uma economia insular",
        "1370": "Cavernas de Maresha e Bet-Guvrin nas terras baixas da Judeia como microcosmo da Terra das Cavernas",
        "1371": "Paisagem cultural da Serra de Tramuntana",
        "1372": "O Jardim Persa",
        "1376": "Bridgetown histórica e sua guarnição",
        "1389": "Sítio de Xanadu",
        "1396": "Patrimônio arqueológico do Vale de Lenggong",
        "1399": "Levuka, cidade portuária histórica",
        "1401": "Rabat, capital moderna e cidade histórica: um patrimônio compartilhado",
        "1402": "Sítio arqueológico de Al Zubarah",
        "1403": "Santuário de vida selvagem da Serra do Monte Hamiguitan",
        "1404": "Paisagem de Grand-Pré",
        "1405": "Sítio neolítico de Çatalhöyük",
        "1440": "Grande Montanha Burkhan Khaldun e sua paisagem sagrada circundante",
        "1450": "Sítio arqueológico de Thimlich Ohinga",
        "1457": "Pérgamo e sua paisagem cultural multifacetada",
        "1461": "Complexo florestal de Kaeng Krachan",
        "1468": "Assentamentos da Igreja Morávia",
        "1470": "Catedral de Naumburgo",
        "1475": "Maciço de Ennedi: paisagem natural e cultural",
        "1481": "Os Ahwar do sul do Iraque: refúgio de biodiversidade e paisagem relíquia das cidades mesopotâmicas",
        "1492": "Palestina: terra das oliveiras e vinhas – paisagem cultural do sul de Jerusalém, Battir",
        "1499": "Estaleiro Naval de Antígua e sítios arqueológicos associados",
        "1500": "Complexo de cavernas de Gorham",
        "1532": "Zona de templos de Sambor Prei Kuk, sítio arqueológico da antiga Ishanapura",
        "1534": "Vale de Tehuacán-Cuicatlán: habitat originário da Mesoamérica",
        "1535": "Ilha sagrada de Okinoshima e sítios associados na região de Munakata",
        "1538": "Ivrea, cidade industrial do século XX",
        "1541": "Kulangsu, assentamento internacional histórico",
        "1552": "Paisagem mineira de Roșia Montană",
        "1553": "Complexo arqueológico fronteiriço de Hedeby e Danevirke",
        "1558": "Žatec e a paisagem do lúpulo Saaz",
        "1562": "Sansa, mosteiros budistas de montanha na Coreia",
        "1574": "Ilha Amami-Oshima, Ilha Tokunoshima, parte norte da Ilha de Okinawa e Ilha Iriomote",
        "1577": "Paisagem Cultural de Budj Bim",
        "1578": "Paisagem cultural de Risco Caído e das Montanhas Sagradas de Gran Canaria",
        "1589": "Paisagem de criação e treinamento de cavalos de carruagem cerimonial em Kladruby nad Labem",
        "1592": "Ruínas arqueológicas da cidade de Liangzhu",
        "1595": "Conjunto arqueológico de Port Royal do século XVII",
        "1618": "Paseo del Prado e Buen Retiro, paisagem de artes e ciências",
        "1621": "Monumentos de pedras de cervos e sítios associados da Idade do Bronze",
        "1624": "Complexo arqueoastronômico de Chankillo",
        "1633": "Paisagem de ardósia do noroeste do País de Gales",
        "1634": "Assentamento e mumificação artificial da cultura Chinchorro na região de Arica e Parinacota",
        "1635": "Nice, cidade balneária de inverno da Riviera",
        "1640": "Djerba: testemunho de um padrão de assentamento em território insular",
        "1641": "Paisagem cultural de Gedeo",
        "1647": "Paisagem cultural de Hawraman/Uramanat",
        "1654": "Petroglifos do Lago Onega e do Mar Branco",
        "1663": "Parque Arqueológico Nacional Tak’alik Ab’aj",
        "1665": "Paisagem cultural das antigas florestas de chá da Montanha Jingmai em Pu’er",
        "1667": "Koh Ker: sítio arqueológico da antiga Lingapura ou Chok Gargyar",
        "1671": "Eixo cosmológico de Yogyakarta e seus marcos históricos",
        "1673": "Caverna Vjetrenica, Ravno",
        "1680": "Sítio arqueológico de Jodensavanne: assentamento de Jodensavanne e cemitério do riacho Cassipora",
        "1692": "Carste evaporítico e cavernas dos Apeninos setentrionais",
        "1695": "Paisagem cultural de Zagori",
        "1696": "Paisagem cultural do povo Khinalig e rota de transumância “Köç Yolu”",
        "1698": "Minas de ouro da Ilha de Sado",
        "1709": "Paisagem cultural de Murujuga",
        "1712": "Paisagem cultural da área arqueológica de Al-Faw",
        "1720": "A cidade histórica e sítio arqueológico de Gedi",
        "1732": "Complexo de monumentos e paisagens de Yen Tu–Vinh Nghiem–Con Son–Kiep Bac",
        "1734": "Parque florestal do Instituto de Pesquisa Florestal da Malásia, Selangor",
        "1742": "Reserva Marinha de Aqaba",
        "1744": "Sítios pré-históricos do Vale de Khorramabad",
        "1745": "Paisagem cultural das Montanhas Mandara de Diy-Gid-Biy",
        "1746": "Complexo Gola-Tiwai",
        "1749": "Mosteiro de São Hilarion / Tell Umm Amer",
        "1759": "Complexos funerários da nobreza Xiongnu",
        "1768": "Medinas dos sultanatos históricos das Comores",
        "1769": "Vila de Sidi Bou Saïd",
        "1770": "Castelo de Alamut e fortificações associadas",
        "1808": "Paisagem migratória de Boma–Badingilo",
    },
}

# UNESCO ID 148 is the Old City in East Jerusalem. UNESCO's "site proposed by
# Jordan" label describes the nominating State Party, not the property's
# geographic country. UN and ICRC classify East Jerusalem as occupied
# Palestinian territory, so Tripventory uses the ISO alpha-3 location code.

# Second-pass translations for descriptive UNESCO labels that had survived as English fallbacks.
# Kept separate from the first curated batch to make the review provenance explicit.
LOCALE_OVERRIDES["pl"].update({
    "80": "Mont-Saint-Michel i jego zatoka",
    "86": "Memfis i jego nekropolia: pola piramid od Gizy do Dahszur",
    "116": "Stare miasta Dżenne",
    "204": "Stara Hawana i jej system fortyfikacji",
    "247": "Forty na wzgórzach Radżastanu",
    "250": "Wielkie świątynie dynastii Ćolów",
    "368": "Lasy deszczowe Gondwany w Australii",
    "373": "Stonehenge, Avebury i powiązane obiekty",
    "377": "Hattusa: stolica Hetytów",
    "378": "Architektura mudejar w Aragonii",
    "394": "Wenecja i jej laguna",
    "400": "Budapeszt: nabrzeża Dunaju, dzielnica Zamku w Budzie i aleja Andrássyego",
    "430": "Granice Imperium Rzymskiego",
    "438": "Wielki Mur Chiński",
    "439": "Cesarskie pałace dynastii Ming i Qing w Pekinie i Shenyang",
    "441": "Mauzoleum Pierwszego Cesarza Qin",
    "509": "Mosi-oa-Tunya / Wodospady Wiktorii",
    "514": "Serce neolitycznych Orkadów",
    "522": "Renesansowe zespoły monumentalne Úbedy i Baezy",
    "537": "Klasztory Dafni, Osiosa Lukasa i Nea Moni na Chios",
    "565": "Kazba Algieru",
    "573": "Rezerwaty przyrody Aïr i Ténéré",
    "577": "Wyspy Heard i McDonalda",
    "578": "Zatoka Rekina w Australii Zachodniej",
    "591": "Rezerwaty dzikiej przyrody Thungyai i Huai Kha Khaeng",
    "593": "Stanowisko człowieka pierwotnego w Sangiran",
    "595": "Pitagorejon i Herajon na Samos",
    "598": "Kościoły Mołdawii",
    "603": "Samarkanda: skrzyżowanie kultur",
    "631": "El Tajín, miasto prekolumbijskie",
    "658": "Coro i jego port",
    "666": "Lumbini, miejsce narodzin Buddy",
    "669": "Szlaki Santiago de Compostela: Camino Francés i szlaki północnej Hiszpanii",
    "702": "Najstarsze klasztory XVI wieku na stokach Popocatépetl",
    "714": "Malowidła naskalne Sierra de San Francisco",
    "722": "Tarasy ryżowe filipińskich Kordylierów",
    "728": "Stare i nowe miasta Edynburga",
    "739": "Schokland i okolice",
    "751": "Fabryka masy drzewnej i tektury w Verli",
    "759": "Holenderskie linie obrony wodnej",
    "765": "Wulkany Kamczatki",
    "768": "Złote Góry Ałtaju",
    "777": "Klasztory Haghpat i Sanahin",
    "783": "Miejsca pamięci Lutra w Eisleben i Wittenberdze",
    "804": "Palau de la Música Catalana i szpital Sant Pau w Barcelonie",
    "805": "Klasztory Yuso i Suso w San Millán",
    "826": "Portovenere, Cinque Terre i wyspy Palmaria, Tino i Tinetto",
    "868": "Szlaki Santiago de Compostela we Francji",
    "871": "Port wojenny w Karlskronie",
    "874": "Sztuka naskalna basenu Morza Śródziemnego na Półwyspie Iberyjskim",
    "915": "Stanowiska skamieniałych hominidów w Afryce Południowej",
    "917": "Obszar Wielkich Gór Błękitnych",
    "934": "Lasy wawrzynolistne Madery",
    "948": "Stare miasto Hoi An",
    "966": "Parki przyrodnicze Ischigualasto i Talampaya",
    "977": "Stanowiska dolmenów Gochang, Hwasun i Ganghwa",
})
LOCALE_OVERRIDES["de"].update({
    "116": "Altstädte von Djenné",
    "247": "Bergfestungen Rajasthans",
    "307": "Freiheitsstatue",
    "486": "Feuchttropen von Queensland",
    "598": "Kirchen der Moldau",
    "631": "El Tajín, präkolumbische Stadt",
    "658": "Coro und sein Hafen",
    "666": "Lumbini, Geburtsort des Buddha",
    "739": "Schokland und Umgebung",
    "751": "Verla-Holzschliff- und Kartonfabrik",
    "777": "Klöster von Haghpat und Sanahin",
    "779": "Landschaftsgebiet des Emei Shan einschließlich des Großen Buddha von Leshan",
    "1024": "Spätbarocke Städte des Val di Noto (Südostsizilien)",
    "1029": "Küste von Dorset und East Devon",
    "1046": "Weinregion Alto Douro",
    "1102": "Saryarka: Steppen und Seen Nordkasachstans",
    "1140": "Koutammakou, das Land der Batammariba",
    "1183": "Felskunststätten von Kondoa",
    "1195": "Westnorwegische Fjorde: Geirangerfjord und Nærøyfjord",
    "1214": "Bergbaustadt Sewell",
    "1220": "Bahá’í-Heiligtümer in Haifa und Westgaliläa",
    "1231": "Heilige Kaya-Wälder der Mijikenda",
    "1237": "Dolomiten",
    "1242": "Parthische Festungen von Nisa",
    "1256": "Bordeaux, Hafen des Mondes",
    "1295": "Fort Jesus in Mombasa",
    "1306": "Australische Strafgefangenenstätten",
    "1321": "Das architektonische Werk von Le Corbusier: ein herausragender Beitrag zur Moderne",
    "1338": "Das Jantar Mantar in Jaipur",
    "1369": "Ningaloo-Küste",
    "1387": "Universität Coimbra: Alta und Sofia",
    "1418": "Fujisan, heiliger Ort und Quelle künstlerischer Inspiration",
    "1435": "Monumentale Erdwerke von Poverty Point",
    "1449": "Seidenspinnerei von Tomioka und zugehörige Stätten",
    "1453": "Präkolumbische Häuptlingssiedlungen mit Steinkugeln von Diquís",
    "1496": "Architektur des 20. Jahrhunderts von Frank Lloyd Wright",
    "1503": "Nan Madol: Zeremonialzentrum Ost-Mikronesiens",
    "1536": "Kujataa, Grönland: nordische und inuitische Landwirtschaft am Rande des Inlandeises",
    "1557": "Aasivissuit–Nipisat: Inuit-Jagdgebiet zwischen Eis und Meer",
    "1561": "Quanzhou: Welthandelszentrum der Song- und Yuan-Zeit",
    "1567": "Begräbnis- und Gedenkstätten des Ersten Weltkriegs (Westfront)",
    "1569": "Die Maison Carrée von Nîmes",
    "1605": "Jaipur in Rajasthan",
    "1608": "Grenzen des Römischen Reiches: Donaulimes (westlicher Abschnitt)",
    "1645": "Dholavira: eine Harappa-Stadt",
    "1704": "Wixárika-Route zu den heiligen Stätten von Wirikuta (Tatehuarí Huajuyé)",
    "1714": "Pekinger Zentralachse: ein Bauensemble, das die ideale Ordnung der chinesischen Hauptstadt zeigt",
    "1725": "Megalithen von Carnac und an der Küste des Morbihan",
    "1731": "Sardes und die lydischen Tumuli von Bin Tepe",
    "1740": "Petroglyphen am Bangucheon-Bach",
    "1748": "Kambodschanische Gedenkstätten: von Orten der Repression zu Orten des Friedens und der Besinnung",
})
LOCALE_OVERRIDES["es"].update({
    "1503": "Nan Madol: centro ceremonial de Micronesia oriental",
})
LOCALE_OVERRIDES["pt"].update({
    "31": "Auschwitz-Birkenau. Campo alemão nazi de concentração e extermínio (1940–1945)",
    "203": "Das Grandes Salinas de Salins-les-Bains às Salinas Reais de Arc-et-Senans: produção de sal em tachos abertos",
    "204": "Havana Antiga e seu sistema de fortificações",
    "229": "Praças Stanislas, de la Carrière e d'Alliance em Nancy",
    "247": "Fortes das colinas do Rajastão",
    "287": "Sítios de arte rupestre de Tadrart Acacus",
    "306": "Colinas de Matobo",
    "373": "Stonehenge, Avebury e sítios associados",
    "377": "Hattusha: a capital dos hititas",
    "378": "Arquitetura mudéjar de Aragão",
    "394": "Veneza e sua lagoa",
    "438": "Grande Muralha da China",
    "454": "Monte Athos",
    "495": "Estrasburgo, Grande-Île e Neustadt",
    "509": "Mosi-oa-Tunya / Cataratas Vitória",
    "522": "Conjuntos monumentais renascentistas de Úbeda e Baeza",
    "537": "Mosteiros de Dafni, Hosios Loukas e Nea Moni de Quios",
    "567": "Tiwanaku: centro espiritual e político da cultura Tiwanaku",
    "577": "Ilhas Heard e McDonald",
    "578": "Baía dos Tubarões, Austrália Ocidental",
    "593": "Sítio do Homem Primitivo de Sangiran",
    "595": "Pitagoreion e Heraion de Samos",
    "598": "Igrejas da Moldávia",
    "603": "Samarcanda: encruzilhada de culturas",
    "631": "El Tajín, cidade pré-hispânica",
    "648": "Missões jesuíticas de La Santísima Trinidad de Paraná e Jesús de Tavarangue",
    "658": "Coro e seu porto",
    "666": "Lumbini, local de nascimento do Senhor Buda",
    "669": "Rotas de Santiago de Compostela: Caminho Francês e rotas do norte da Espanha",
    "728": "Cidades antiga e nova de Edimburgo",
})


# Third-pass translations for remaining descriptive English fallbacks found by the expanded audit.
LOCALE_OVERRIDES["pl"].update({
    "1": "Wyspy Galápagos",
    "19": "Fasil Ghebbi w regionie Gondar",
    "96": "Stari Ras i Sopoćani",
    "229": "Place Stanislas, Place de la Carrière i Place d'Alliance w Nancy",
    "306": "Wzgórza Matobo",
    "442": "Monticello i Uniwersytet Wirginii w Charlottesville",
    "495": "Strasburg, Grande-Île i Neustadt",
    "555": "Birka i Hovgården",
    "648": "Misje jezuickie La Santísima Trinidad de Paraná i Jesús de Tavarangue",
    "698": "Australijskie stanowiska skamieniałości ssaków (Riversleigh / Naracoorte)",
    "729": "Bauhaus i jego obiekty w Weimarze, Dessau i Bernau",
    "740": "Wyspy Gough i Inaccessible",
    "750": "Starożytne ksary Ouadane, Chinguetti, Tichitt i Oualata",
    "779": "Rejon widokowy góry Emei, w tym rejon Wielkiego Buddy z Leshan",
    "787": "Trulli z Alberobello",
    "932": "Jurysdykcja Saint-Émilion",
    "950": "Królewskie wzgórze Ambohimanga",
    "972": "Stanowiska gusuku i powiązane obiekty królestwa Riukiu",
    "995": "Zespół jezuicki i estancje Kordoby",
    "1000": "Brazylijskie wyspy Atlantyku: rezerwaty Fernando de Noronha i atolu das Rocas",
    "1001": "Góra Qingcheng i system irygacyjny Dujiangyan",
    "1002": "Starożytne wsie południowego Anhui: Xidi i Hongcun",
    "1004": "Grobowce cesarskie dynastii Ming i Qing",
    "1005": "Główne kamienice miejskie architekta Victora Horty (Bruksela)",
    "1006": "Neolityczne kopalnie krzemienia w Spiennes (Mons)",
    "1010": "Kraina kadzidła",
    "1024": "Późnobarokowe miasta doliny Val di Noto (południowo-wschodnia Sycylia)",
    "1029": "Wybrzeże Dorset i wschodniego Devonu",
    "1035": "Obszary chronione Cerrado: parki narodowe Chapada dos Veadeiros i Emas",
    "1046": "Region winiarski Alto Douro",
    "1073": "Gebel Barkal i stanowiska regionu Napata",
    "1079": "Misje franciszkańskie w Sierra Gorda w Querétaro",
    "1083": "Obszary chronione Trzech Równoległych Rzek Junnanu",
    "1087": "Ratusz i pomnik Rolanda na rynku w Bremie",
    "1102": "Saryarka: stepy i jeziora północnego Kazachstanu",
    "1107": "Szlak kadzidła: miasta pustynne na Negewie",
    "1112": "Diaolou i wsie Kaiping",
    "1135": "Stolice i grobowce starożytnego królestwa Kogurjo",
    "1140": "Koutammakou, kraina Batammaribów",
    "1167": "Tropikalne dziedzictwo lasów deszczowych Sumatry",
    "1182": "Wyspy i obszary chronione Zatoki Kalifornijskiej",
    "1183": "Stanowiska sztuki naskalnej Kondoa",
    "1195": "Zachodnie fiordy Norwegii: Geirangerfjord i Nærøyfjord",
    "1200": "Syrakuzy i skalna nekropolia Pantaliki",
    "1213": "Rezerwaty pandy wielkiej w Syczuanie: Wolong, góra Siguniang i góry Jiajin",
    "1220": "Święte miejsca bahaizmu w Hajfie i zachodniej Galilei",
    "1226": "Kamienne kręgi Senegambii",
    "1229": "Krak des Chevaliers i Qal’at Salah El-Din",
    "1231": "Święte lasy Kaya ludu Mijikenda",
    "1237": "Dolomity",
})
LOCALE_OVERRIDES["de"].update({
    "19": "Fasil Ghebbi in der Region Gondar",
    "306": "Matobo-Hügel",
    "522": "Renaissance-Monumentalensembles von Úbeda und Baeza",
    "567": "Tiwanaku: spirituelles und politisches Zentrum der Tiwanaku-Kultur",
    "577": "Heard- und McDonaldinseln",
    "578": "Shark Bay in Westaustralien",
    "593": "Frühmensch-Fundstätte Sangiran",
    "669": "Jakobswege in Santiago de Compostela: Camino Francés und Wege in Nordspanien",
    "689": "As-Salt: Ort der Toleranz und urbanen Gastfreundschaft",
    "950": "Königlicher Hügel von Ambohimanga",
    "1000": "Brasilianische Atlantikinseln: Schutzgebiete von Fernando de Noronha und Atol das Rocas",
    "1107": "Weihrauchstraße: Wüstenstädte im Negev",
    "1229": "Crac des Chevaliers und Qal’at Salah El-Din",
    "1308": "Paraty und Ilha Grande: Kultur und Biodiversität",
    "1356": "Blue- und John-Crow-Berge",
    "1507": "Phu Phrabat: Zeugnis der Sīma-Steintradition der Dvaravati-Zeit",
})
LOCALE_OVERRIDES["pt"].update({
    "1": "Ilhas Galápagos",
    "96": "Stari Ras e Sopoćani",
    "555": "Birka e Hovgården",
    "689": "As-Salt, lugar de tolerância e hospitalidade urbana",
    "739": "Schokland e arredores",
    "740": "Ilhas Gough e Inaccessible",
    "751": "Fábrica de pasta mecânica e cartão de Verla",
    "765": "Vulcões de Kamchatka",
    "777": "Mosteiros de Haghpat e Sanahin",
    "779": "Área cênica do Monte Emei, incluindo a área cênica do Grande Buda de Leshan",
    "787": "Os trulli de Alberobello",
    "804": "Palau de la Música Catalana e Hospital de Sant Pau, em Barcelona",
    "805": "Mosteiros de Yuso e Suso de San Millán",
    "868": "Rotas de Santiago de Compostela na França",
    "871": "Porto naval de Karlskrona",
    "917": "Grande Área das Montanhas Azuis",
    "932": "Jurisdição de Saint-Émilion",
    "966": "Parques naturais de Ischigualasto e Talampaya",
    "988": "Igrejas românicas catalãs do Vall de Boí",
    "1000": "Ilhas Atlânticas brasileiras: reservas de Fernando de Noronha e do Atol das Rocas",
    "1001": "Monte Qingcheng e sistema de irrigação de Dujiangyan",
    "1002": "Aldeias antigas do sul de Anhui: Xidi e Hongcun",
    "1005": "Principais casas urbanas do arquiteto Victor Horta (Bruxelas)",
    "1006": "Minas neolíticas de sílex de Spiennes (Mons)",
    "1024": "Cidades do barroco tardio do Val di Noto (sudeste da Sicília)",
    "1073": "Gebel Barkal e sítios da região de Napata",
    "1087": "Câmara Municipal e Rolando na praça do mercado de Bremen",
    "1102": "Saryarka: estepes e lagos do norte do Cazaquistão",
    "1107": "Rota do Incenso: cidades do deserto no Neguev",
    "1140": "Koutammakou, a terra dos Batammariba",
    "1158": "Necrópoles etruscas de Cerveteri e Tarquinia",
    "1181": "Le Havre, a cidade reconstruída por Auguste Perret",
    "1183": "Sítios de arte rupestre de Kondoa",
    "1195": "Fiordes do oeste da Noruega: Geirangerfjord e Nærøyfjord",
    "1200": "Siracusa e a necrópole rochosa de Pantalica",
    "1220": "Lugares sagrados bahá’ís em Haifa e na Galileia Ocidental",
    "1226": "Círculos de pedra da Senegâmbia",
    "1229": "Crac des Chevaliers e Qal’at Salah El-Din",
    "1231": "Florestas sagradas Kaya dos Mijikenda",
    "1237": "Dolomitas",
    "1242": "Fortalezas partas de Nisa",
    "1276": "Ferrovia Rética nas paisagens de Albula e Bernina",
    "1287": "Mântua e Sabbioneta",
    "1295": "Forte Jesus, em Mombaça",
    "1308": "Paraty e Ilha Grande: cultura e biodiversidade",
    "1321": "A obra arquitetônica de Le Corbusier, uma contribuição notável para o movimento moderno",
    "1329": "Distrito de At-Turaif em ad-Dir'iyah",
    "1338": "O Jantar Mantar, em Jaipur",
    "1343": "Sítios culturais de Al Ain (Hafit, Hili, Bidaa Bint Saud e áreas dos oásis)",
    "1356": "Montanhas Blue e John Crow",
})


# Additional curated translations found during the expanded editorial review.
LOCALE_OVERRIDES["pl"].update({
    "72": "Kluane, Wrangell–St. Elias, Glacier Bay i Tatshenshini-Alsek",
    "454": "Góra Athos",
    "798": "Sundarbany",
    "1242": "Twierdze partyjskie w Nisie",
    "1250": "Centralny kampus uniwersytecki Narodowego Autonomicznego Uniwersytetu Meksyku (UNAM)",
    "1256": "Bordeaux, Port Księżyca",
    "1262": "Ormiańskie zespoły klasztorne w Iranie",
    "1276": "Kolej Retycka w krajobrazach Albula i Bernina",
    "1287": "Mantua i Sabbioneta",
    "1295": "Fort Jesus w Mombasie",
    "1308": "Paraty i Ilha Grande: kultura i bioróżnorodność",
    "1321": "Dzieło architektoniczne Le Corbusiera: wybitny wkład w modernizm",
    "1325": "Obszar Chroniony Wysp Feniks",
    "1329": "Dzielnica At-Turaif w ad-Dir'iyah",
    "1343": "Obiekty kulturowe Al Ain (Hafit, Hili, Bidaa Bint Saud i obszary oaz)",
    "1344": "Główne stanowiska górnicze Walonii",
    "1345": "Chanaka Szejcha Safiego ad-Dina i zespół sanktuarium w Ardabilu",
    "1349": "Obszar siedemnastowiecznego pierścienia kanałów Amsterdamu wewnątrz Singelgracht",
    "1356": "Góry Blue i John Crow",
    "1387": "Uniwersytet w Coimbrze: Alta i Sofia",
    "1388": "Stanowisko skamieniałości w Chengjiang",
    "1412": "Baskijska stacja wielorybnicza w Red Bay",
    "1418": "Fujisan: święte miejsce i źródło inspiracji artystycznej",
    "1425": "Klimaty Burgundii",
    "1427": "Góra Etna",
    "1435": "Monumentalne wały ziemne Poverty Point",
    "1442": "Jedwabne szlaki: sieć szlaków Chang’an–Tien-szan",
    "1448": "Krajobrazy Daurii",
    "1449": "Fabryka jedwabiu w Tomioce i powiązane obiekty",
    "1452": "Bursa i Cumalıkızık: narodziny Imperium Osmańskiego",
    "1453": "Prekolumbijskie osady wodzowskie z kamiennymi kulami Diquís",
    "1465": "Wzgórza Szampanii, domy i piwnice",
    "1467": "Speicherstadt i dzielnica Kontorhaus z Chilehaus",
    "1473": "Monumentalny zespół Brâncușiego w Târgu Jiu",
    "1474": "Stanowiska Tusi",
    "1478": "Region górniczy Rudaw (Erzgebirge/Krušnohoří)",
    "1480": "Zespoły architektury wiktoriańskiego neogotyku i art déco w Mumbaju",
    "1496": "Architektura XX wieku Franka Lloyda Wrighta",
    "1501": "Stanowisko dolmenów w Antequerze",
    "1503": "Nan Madol: centrum ceremonialne wschodniej Mikronezji",
    "1506": "Perski qanat",
    "1507": "Phu Phrabat: świadectwo tradycji kamieni Sīma z okresu Dvaravati",
    "1511": "Mbanza Kongo: pozostałości stolicy dawnego królestwa Kongo",
    "1533": "Weneckie dzieła obronne z XVI i XVII wieku: Stato da Terra i zachodnie Stato da Mar",
    "1536": "Kujataa na Grenlandii: nordyckie i inuickie rolnictwo na skraju lądolodu",
    "1550": "Asmara: modernistyczne miasto Afryki",
    "1555": "Kolonie Dobroczynności",
    "1557": "Aasivissuit–Nipisat: tereny łowieckie Inuitów między lodem a morzem",
    "1561": "Quanzhou: światowe centrum handlu dynastii Song i Yuan",
    "1567": "Miejsca pochówku i pamięci I wojny światowej (Front Zachodni)",
    "1569": "Maison Carrée w Nîmes",
    "1581": "Plaże lądowań w Normandii w czasie D-Day, 1944",
    "1582": "Kolonialny szlak transisthmijski Panamy",
    "1584": "Lasy hyrkańskie",
    "1586": "Miejsca pamięci ludobójstwa: Nyamata, Murambi, Gisozi i Bisesero",
    "1593": "Zespół kurhanów Mozu-Furuichi: grobowce kopcowe starożytnej Japonii",
    "1599": "Prehistoryczny region wydobycia pasiastego krzemienia w Krzemionkach",
    "1605": "Miasto Jaipur w Radżastanie",
    "1606": "Rezerwaty ptaków wędrownych wzdłuż wybrzeża Morza Żółtego i Zatoki Pohajskiej w Chinach",
    "1608": "Granice Imperium Rzymskiego: limes naddunajski (odcinek zachodni)",
    "1613": "Wielkie miasta uzdrowiskowe Europy",
    "1627": "Obiekty dziedzictwa kulturowego starożytnego Chuttalu",
    "1631": "Granice Imperium Rzymskiego: limes dolnogermański",
    "1636": "Stanowiska SchUM w Spirze, Wormacji i Moguncji",
    "1638": "Pustynia Badain Jaran: wieże piaskowe i jeziora",
    "1643": "Dzieła Jožego Plečnika w Lublanie: urbanistyka zorientowana na człowieka",
    "1650": "Portyki Bolonii",
    "1656": "Żydowskie dziedzictwo średniowiecznego Erfurtu",
    "1657": "Wulkany i lasy góry Pelée oraz szczyty północnej Martyniki",
    "1661": "Modernistyczne Kowno: architektura optymizmu, 1919–1939",
    "1668": "Perski karawanseraj",
    "1670": "Święte zespoły świątynne Hoysala",
    "1678": "Obserwatoria astronomiczne Uniwersytetu Federalnego w Kazaniu",
    "1700": "Zabytki starożytnego królestwa Saby w Marib",
    "1704": "Szlak Wixárika przez święte miejsca do Wirikuty (Tatehuarí Huajuyé)",
    "1711": "Moidamy: system kurhanów dynastii Ahom",
    "1714": "Oś centralna Pekinu: zespół budowli ukazujący idealny porządek chińskiej stolicy",
    "1718": "Granice Imperium Rzymskiego: Dacja",
    "1719": "Rozległy obszar góry Olimp",
    "1722": "Kraina Flow",
    "1723": "Powstanie współczesnych zachowań człowieka: stanowiska osadnictwa plejstoceńskiego w Afryce Południowej",
    "1725": "Megality Carnac i wybrzeża Morbihan",
    "1726": "Pałace króla Ludwika II Bawarskiego: Neuschwanstein, Linderhof, Schachen i Herrenchiemsee",
    "1730": "Tradycja pogrzebowa w prehistorii Sardynii: domus de janas",
    "1731": "Sardes i kurhany lidyjskie w Bin Tepe",
    "1739": "Krajobrazy militarne Marathów w Indiach",
    "1740": "Petroglify wzdłuż potoku Bangucheon",
    "1748": "Kambodżańskie miejsca pamięci: od ośrodków represji do miejsc pokoju i refleksji",
    "1750": "Roças Wysp Świętego Tomasza i Książęcej: kolonialny system rolniczy i praca przymusowa",
    "1751": "Narodowy Rezerwat Przyrody Okefenokee",
    "1755": "Królewskie twierdze Kapetyngów w Langwedocji",
    "1757": "Starożytne stolice Asuki i Fujiwary",
    "1758": "Skamieniałości ryb kostnoszkieletowych zachodniego Limfjordu: ewolucja i adaptacja klimatyczna we wczesnym eocenie",
    "1760": "Skalne meczety i powiązane miejsca święte Mangystau",
    "1762": "System teatrów condominio w stylu włoskim z XVIII i XIX wieku w środkowych Włoszech",
    "1765": "Obiekty rzemieślniczego przemysłu porcelanowego Jingdezhen",
    "1766": "Modernistyczna architektura Taszkentu: nowoczesność i tradycja w Azji Środkowej",
    "1810": "Zamki na górze Amel",
})
LOCALE_OVERRIDES["de"].update({
    "72": "Kluane, Wrangell-St. Elias, Glacier Bay und Tatshenshini-Alsek",
    "454": "Berg Athos",
    "798": "Sundarbans",
    "1722": "Flow Country",
})
LOCALE_OVERRIDES["pt"].update({
    "798": "Sundarbans",
    "1386": "Lagoa meridional das Rock Islands",
    "1412": "Estação baleeira basca de Red Bay",
    "1418": "Fujisan, lugar sagrado e fonte de inspiração artística",
    "1427": "Monte Etna",
    "1435": "Monumentais obras de terraplenagem de Poverty Point",
    "1448": "Paisagens da Dauria",
    "1449": "Fábrica de seda de Tomioka e sítios associados",
    "1452": "Bursa e Cumalıkızık: o nascimento do Império Otomano",
    "1453": "Assentamentos de chefias pré-colombianas com esferas de pedra de Diquís",
    "1467": "Speicherstadt e bairro Kontorhaus com Chilehaus",
    "1473": "Conjunto monumental de Brâncuși em Târgu Jiu",
    "1478": "Região mineira de Erzgebirge/Krušnohoří",
    "1496": "Arquitetura do século XX de Frank Lloyd Wright",
    "1501": "Sítio dos dolmens de Antequera",
    "1503": "Nan Madol: centro cerimonial da Micronésia Oriental",
    "1506": "O qanat persa",
    "1507": "Phu Phrabat: testemunho da tradição das pedras Sīma do período Dvaravati",
    "1523": "Igrejas da Escola de Arquitetura de Pskov",
    "1536": "Kujataa, na Gronelândia: agricultura nórdica e inuíte na orla do manto de gelo",
    "1539": "Mina de chumbo, prata e zinco de Tarnowskie Góry e seu sistema subterrâneo de gestão da água",
    "1550": "Asmara: cidade africana modernista",
    "1555": "Colónias da Benevolência",
    "1557": "Aasivissuit–Nipisat: território de caça inuíte entre o gelo e o mar",
    "1561": "Quanzhou: empório do mundo na época Song-Yuan",
    "1567": "Locais funerários e memoriais da Primeira Guerra Mundial (Frente Ocidental)",
    "1569": "A Maison Carrée de Nîmes",
    "1580": "Sistema de gestão da água de Augsburgo",
    "1581": "Praias do desembarque do Dia D, na Normandia, 1944",
    "1582": "Rota transístmica colonial do Panamá",
    "1584": "Florestas hircanianas",
    "1586": "Locais memoriais do genocídio: Nyamata, Murambi, Gisozi e Bisesero",
    "1593": "Grupo de kofun de Mozu-Furuichi: túmulos em montículo do Japão antigo",
    "1599": "Região pré-histórica de mineração de sílex listrado de Krzemionki",
    "1602": "Antigos sítios de metalurgia do ferro do Burkina Faso",
    "1603": "Terras e mares austrais franceses",
    "1605": "Cidade de Jaipur, Rajastão",
    "1606": "Santuários de aves migratórias ao longo da costa do Mar Amarelo e do Golfo de Bohai, na China",
    "1608": "Fronteiras do Império Romano: limes do Danúbio (setor ocidental)",
    "1616": "Florestas tropicais e zonas húmidas da Cólquida",
    "1627": "Sítios do património cultural do antigo Khuttal",
    "1631": "Fronteiras do Império Romano: limes da Germânia Inferior",
    "1632": "Sítios pré-históricos Jomon do norte do Japão",
    "1636": "Sítios SchUM de Speyer, Worms e Mainz",
    "1643": "Obras de Jože Plečnik em Liubliana: desenho urbano centrado nas pessoas",
    "1648": "Mesquitas de estilo sudanês no norte da Côte d’Ivoire",
    "1656": "Património judaico-medieval de Erfurt",
    "1657": "Vulcões e florestas do Monte Pelée e dos Pitons do norte da Martinica",
    "1660": "Fortalezas circulares da Era Viking",
    "1661": "Kaunas modernista: arquitetura do otimismo, 1919–1939",
    "1668": "O caravançarai persa",
    "1670": "Conjuntos sagrados dos Hoysala",
    "1676": "Direitos humanos, libertação e reconciliação: sítios do legado de Nelson Mandela",
    "1678": "Observatórios astronómicos da Universidade Federal de Kazan",
    "1693": "Desertos frios de inverno de Turan",
    "1694": "Mesquitas hipostilas de madeira da Anatólia medieval",
    "1700": "Marcos do antigo Reino de Sabá, em Marib",
    "1704": "Rota Wixárika pelos locais sagrados até Wirikuta (Tatehuarí Huajuyé)",
    "1711": "Moidams: sistema de sepultamentos em montículos da dinastia Ahom",
    "1713": "Corte Real de Tiébélé",
    "1714": "Eixo Central de Pequim: conjunto arquitetónico que representa a ordem ideal da capital chinesa",
    "1718": "Fronteiras do Império Romano: Dácia",
    "1719": "Área alargada do Monte Olimpo",
    "1722": "A região de Flow Country",
    "1723": "O surgimento do comportamento humano moderno: sítios de ocupação do Pleistoceno na África do Sul",
    "1725": "Megalitos de Carnac e das margens do Morbihan",
    "1726": "Palácios do rei Ludwig II da Baviera: Neuschwanstein, Linderhof, Schachen e Herrenchiemsee",
    "1730": "Tradição funerária na pré-história da Sardenha: as domus de janas",
    "1731": "Sardes e os túmulos tumulares lídios de Bin Tepe",
    "1739": "Paisagens militares dos Maratas da Índia",
    "1740": "Petroglifos ao longo do riacho Bangucheon",
    "1748": "Sítios memoriais do Camboja: de centros de repressão a lugares de paz e reflexão",
    "1751": "Refúgio Nacional de Vida Selvagem de Okefenokee",
    "1755": "Fortalezas reais capetíngias do Languedoc",
    "1757": "Antigas capitais de Asuka e Fujiwara",
    "1758": "Fósseis de peixes ósseos do oeste do Limfjord: evolução e adaptação climática no Eoceno inicial",
    "1760": "Mesquitas escavadas na rocha e sítios sagrados associados de Mangystau",
    "1765": "Sítios da indústria artesanal de porcelana de Jingdezhen",
    "1766": "Arquitetura modernista de Tashkent: modernidade e tradição na Ásia Central",
    "1810": "Castelos do Monte Amel",
})


# Further descriptive labels identified by the manual same-as-English review.
LOCALE_OVERRIDES["pl"].update({
    "181": "Dzika przyroda Tasmanii",
    "582": "Stara Rauma",
    "696": "Zamek Kronborg",
    "738": "Świątynia Jongmyo",
    "774": "Obszar Lapoński",
    "846": "Klasyczny Weimar",
    "859": "Kolumna Trójcy Przenajświętszej w Ołomuńcu",
    "900": "Kaukaz Zachodni",
    "954": "Rejon św. Katarzyny",
    "999": "Obszar chroniony Pantanal",
    "1108": "Biblijne tels: Megiddo, Hazor i Beer Szewa",
    "1161": "Obszar ochrony Pitons",
    "1214": "Górnicze miasto Sewell",
    "1221": "Kanał Rideau",
    "1243": "Tarasy winnic Lavaux",
    "1248": "Kras południowych Chin",
    "1302": "La Chaux-de-Fonds / Le Locle: urbanistyka ośrodka zegarmistrzowskiego",
    "1377": "Obszar chroniony Wadi Rum",
    "1430": "Morze Piasków Namib",
    "1434": "Chaîne des Puys: arena tektoniczna uskoku Limagne",
    "1444": "Starożytne miasta Pyu",
    "1466": "Misje San Antonio",
    "1490": "Zachodni Tien-Szan",
    "1498": "Seowon: koreańskie akademie neokonfucjańskie",
    "1504": "Średniowieczne cmentarzyska z nagrobkami stećci",
    "1542": "Kurhany Dilmun",
    "1591": "Getbol: koreańskie równiny pływowe",
    "1623": "Czternastowieczne cykle fresków w Padwie",
    "1666": "Kurhany Gaya",
    "1675": "Jedwabne szlaki: korytarz Zarafshan-Karakum",
    "1687": "Starożytne Jerycho / Tell es-Sultan",
    "1702": "Międzynarodowe Targi Rachida Karamiego w Trypolisie",
    "1705": "Zespół rezydencji w Schwerinie",
    "1733": "Minojskie ośrodki pałacowe",
    "1735": "Paleokrajobraz Faya",
    "1736": "Grobowce cesarskie Xixia",
    "1752": "Dzieła Aalta",
    "1774": "Teatry Amazonii",
})
LOCALE_OVERRIDES["de"].update({
    "774": "Lappländisches Gebiet",
    "859": "Dreifaltigkeitssäule in Olmütz",
    "900": "Westkaukasus",
    "999": "Schutzgebiet Pantanal",
    "1161": "Schutzgebiet der Pitons",
    "1314": "Wattenmeer",
    "1377": "Schutzgebiet Wadi Rum",
    "1434": "Chaîne des Puys: tektonische Vulkanarena des Limagne-Grabens",
    "1622": "Hügel von Arslantepe",
    "1683": "Eisinga-Planetarium in Franeker",
    "1689": "Zeremonielle Erdwerke von Hopewell",
})
LOCALE_OVERRIDES["pt"].update({
    "759": "Linhas de defesa contra a água dos Países Baixos",
    "818": "Rede de moinhos de Kinderdijk-Elshout",
    "999": "Área de conservação do Pantanal",
    "1108": "Tels bíblicos: Megiddo, Hazor e Beer Sheba",
    "1161": "Área de gestão dos Pitons",
    "1314": "Mar de Wadden",
    "1377": "Área protegida de Wadi Rum",
    "1430": "Mar de Areias do Namibe",
    "1434": "Chaîne des Puys: arena tectónica da falha de Limagne",
    "1444": "Cidades antigas de Pyu",
    "1466": "Missões de San Antonio",
    "1490": "Tien Shan Ocidental",
    "1498": "Seowon, academias neoconfucionistas coreanas",
    "1504": "Cemitérios medievais de lápides stećci",
    "1505": "Deserto de Lut",
    "1622": "Monte de Arslantepe",
    "1623": "Ciclos de frescos do século XIV de Pádua",
    "1666": "Túmulos de Gaya",
    "1675": "Rotas da Seda: corredor Zarafshan-Karakum",
    "1687": "Jericó Antiga / Tell es-Sultan",
    "1689": "Obras cerimoniais de terraplenagem de Hopewell",
    "1702": "Feira Internacional Rachid Karami de Trípoli",
    "1705": "Conjunto residencial de Schwerin",
    "1733": "Centros palacianos minoicos",
    "1735": "Paleopaisagem de Faya",
    "1736": "Túmulos imperiais de Xixia",
})


# Final descriptive English fallbacks found during the same-as-English review.
LOCALE_OVERRIDES["pl"].update({
    "371": "Wąwóz Ironbridge",
    "841": "Zamek San Pedro de la Roca w Santiago de Cuba",
})
LOCALE_OVERRIDES["de"].update({
    "841": "Burg San Pedro de la Roca in Santiago de Cuba",
    "1052": "Villa Tugendhat in Brünn",
})
LOCALE_OVERRIDES["pt"].update({
    "859": "Coluna da Santíssima Trindade de Olomouc",
    "900": "Cáucaso Ocidental",
})


# Last remaining descriptive titles surfaced by the broadened editorial audit.
LOCALE_OVERRIDES["pl"].update({
    "897": "Zamek Wartburg",
})
LOCALE_OVERRIDES["de"].update({
    "738": "Jongmyo-Schrein",
    "897": "Wartburg",
    "1243": "Weinbauterrassen von Lavaux",
})
LOCALE_OVERRIDES["es"].update({
    "1774": "Teatros de la Amazonía",
})
LOCALE_OVERRIDES["pt"].update({
    "1243": "Terraços vinícolas de Lavaux",
    "1591": "Getbol, planícies de maré coreanas",
})

LOCALE_OVERRIDES["de"].update({"1687": "Das antike Jericho / Tell es-Sultan"})

LOCALE_OVERRIDES["pl"].update({
    "34": "Forty i zamki w regionach Wolty, Wielkiej Akry, Centralnym i Zachodnim",
    "42": "Cerkiew Bojańska",
    "233": "Kutb Minar i jego zabytki w Delhi",
    "259": "Park Narodowy Wielkich Gór Dymnych",
    "353": "Kultura Chaco",
    "476": "Obszar sztuki naskalnej Chongoni",
    "516": "Skarpa Bandiagara (kraina Dogonów)",
    "551": "Te Wahipounamu – południowo-zachodnia Nowa Zelandia",
    "596": "Wioski z kościołami obronnymi w Siedmiogrodzie",
    "695": "Katedra w Roskilde",
    "709": "Górna Swanetia",
    "766": "Centralny Sikhote-Alin",
    "795": "Greenwich i jego dziedzictwo morskie",
    "810": "Historyczne miasto Trogir",
    "820": "Park Narodowy Wyspy Kokosowej",
    "914": "Park Mokradeł iSimangaliso i Park Narodowy Maputo",
    "1306": "Brytyjskie kolonie karne w Australii",
    "1382": "Zespoły petroglifów w mongolskim Ałtaju",
    "1386": "Południowa laguna Wysp Skalistych",
    "1580": "Historyczny system wodociągowy w Augsburgu",
    "1585": "Kolej transirańska",
    "1603": "Francuskie Ziemie Południowe i Antarktyczne",
    "1632": "Stanowiska prehistoryczne Jōmon na północy Japonii",
    "1720": "Historyczne miasto i stanowisko archeologiczne Gedi",
})

LOCALE_OVERRIDES["de"].update({
    "34": "Festungen und Schlösser in der Volta-, Groß-Accra-, Zentral- und Westregion",
    "150": "Mammuthöhlen-Nationalpark",
    "259": "Nationalpark der Großen Rauchberge",
    "353": "Chaco-Kultur",
    "476": "Felsbildgebiet Chongoni",
    "551": "Te Wahipounamu – Südwestneuseeland",
    "684": "Nationalpark des Ruwenzori-Gebirges",
    "773": "Pyrenäen – Mont Perdu",
    "853": "Frühchristlicher Friedhof von Pécs",
    "910": "Nationalpark der Festung Brimstone Hill",
    "917": "Gebiet der Großen Blauen Berge",
    "1044": "Kulturlandschaft von Aranjuez",
    "1371": "Kulturlandschaft der Serra de Tramuntana",
    "1386": "Südliche Lagune der Felseninseln",
    "1501": "Dolmenstätten von Antequera",
    "1734": "Waldpark des Malaysischen Forstforschungsinstituts in Selangor",
})

LOCALE_OVERRIDES["es"].update({
    "34": "Fuertes y castillos de las regiones de Volta, Gran Acra, Central y Occidental",
    "150": "Parque nacional de la Cueva del Mamut",
    "259": "Parque nacional de las Grandes Montañas Humeantes",
    "261": "Reserva natural del valle de Mai",
    "289": "Parque nacional del lago Malawi",
    "335": "Parques nacionales de Nanda Devi y el valle de las Flores",
    "548": "Parque nacional del río Abiseo",
    "558": "Cementerio del bosque de Estocolmo",
    "625": "Conjunto del castillo de Mir",
    "721": "Parque nacional de las cuevas de Carlsbad",
    "766": "Sijote-Alin central",
    "785": "Línea de ferrocarril de Semmering",
    "800": "Parque nacional/bosque natural del Monte Kenya",
    "801": "Parques nacionales del lago Turkana",
    "850": "Valle Santo (Uadi Qadisha) y bosque de los cedros de Dios (Horsh Arz Al Rab)",
    "1017": "Reserva natural del Surinam central",
    "1031": "Centro histórico de Guimarães y zona de Couros",
    "1117": "Paisaje vitícola de la isla del Pico",
    "1264": "Paisaje volcánico y túneles de lava de la isla de Jeju",
    "1274": "Villa protectora de San Miguel el Grande y Santuario de Jesús Nazareno de Atotonilco",
    "1317": "Pitones, circos y escarpaduras de la isla de la Reunión",
    "1574": "Isla de Amami-Oshima, isla de Tokunoshima, parte norte de la isla de Okinawa e isla de Iriomote",
    "1642": "Monte Kumgang – la montaña de diamante junto al mar",
    "1654": "Petroglifos del lago Onega y del mar Blanco",
    "1714": "Eje central de Pekín: un conjunto de edificios que representa el orden ideal de la capital china",
})

LOCALE_OVERRIDES["fr"].update({
    "12": "Stèles de Tiya",
    "150": "Parc national de la grotte du Mammouth",
    "259": "Parc national des Grandes Montagnes Fumantes",
    "544": "Pogost de Kiji",
    "558": "Cimetière boisé de Stockholm",
    "661": "Château de Himeji",
    "770": "Canal du Midi",
    "795": "Greenwich maritime",
    "907": "Villa d'Hadrien",
    "986": "Cité universitaire de Caracas",
    "1025": "Villa d'Este",
    "1090": "Site fossilifère du Monte San Giorgio",
    "1326": "Monument national marin de Papahānaumokuākea",
    "1497": "Réserve écologique de Mistaken Point",
    "1597": "Parc provincial Writing-on-Stone",
    "1620": "Site Roberto Burle Marx",
    "1708": "Voie Appienne",
})

LOCALE_OVERRIDES["it"].update({
    "150": "Parco nazionale della Grotta del Mammut",
    "259": "Parco nazionale delle Grandi Montagne Fumose",
    "630": "K’gari",
    "1386": "Laguna meridionale delle Isole Rocciose",
})

LOCALE_OVERRIDES["pt"].update({
    "34": "Fortalezas e castelos das regiões de Volta, Grande Acra, Central e Ocidental",
    "81": "Catedral de Chartres",
    "124": "Cidade histórica de Ouro Preto",
    "148": "Cidade antiga de Jerusalém e suas muralhas",
    "150": "Parque nacional da Caverna do Mamute",
    "169": "Residência de Würzburg com os jardins da corte e a Praça da Residência",
    "170": "Almedina de Fez",
    "171": "Forte e jardins de Shalimar em Lahore",
    "259": "Parque nacional das Grandes Montanhas Fumegantes",
    "313": "Centro histórico de Córdoba",
    "353": "Cultura Chaco",
    "379": "Cidade histórica de Toledo",
    "476": "Área de arte rupestre de Chongoni",
    "551": "Te Wahipounamu – sudoeste da Nova Zelândia",
    "576": "Cidade histórica de Ayutthaya",
    "588": "Delta do Danúbio",
    "611": "Cidade histórica de Zabid",
    "703": "Residência de montanha e templos vizinhos em Chengde",
    "709": "Alta Svanetia",
    "721": "Parque nacional das cavernas de Carlsbad",
    "793": "Cidade histórica de Meknès",
    "795": "Greenwich marítimo",
    "801": "Parques nacionais do lago Turkana",
    "816": "Complexo de palácios de Ch'angdokkgung",
    "820": "Parque nacional da Ilha do Coco",
    "884": "Três castelos, muralhas e defesas do burgo de Bellinzona",
    "914": "Parque das zonas húmidas de iSimangaliso e Parque Nacional de Maputo",
    "917": "Grande área das Montanhas Azuis",
    "975": "Complexo industrial da mina de carvão de Zollverein",
    "1008": "Paisagem arqueológica das primeiras plantações de café do sudeste de Cuba",
    "1014": "Patrimônio arqueológico do complexo de cavernas do Parque Nacional de Niah",
    "1031": "Centro histórico de Guimarães e zona de Couros",
    "1035": "Parque nacional das cavernas do Peruaçu",
    "1083": "Três Rios Paralelos das áreas protegidas de Yunnan",
    "1112": "Diaolou de Kaiping",
    "1117": "Paisagem da cultura da vinha da ilha do Pico",
    "1209": "Paisagem de agave e antigas instalações industriais de Tequila",
    "1250": "Campus central da Cidade Universitária da Universidade Nacional Autónoma do México",
    "1317": "Pitons, circos e muralhas da ilha da Reunião",
    "1386": "Lagoa meridional das Ilhas Rochosas",
    "1410": "Reserva da biosfera El Pinacate e Grande Deserto de Altar",
    "1440": "Grande montanha Burkhan Khaldun e sua paisagem sagrada circundante",
    "1574": "Ilha Amami-Oshima, ilha Tokunoshima, parte norte da ilha de Okinawa e ilha Iriomote",
    "1654": "Petroglifos do lago Onega e do mar Branco",
    "1688": "Paisagem cultural do lago Kenozero",
    "1698": "Minas de ouro da ilha de Sado",
    "1747": "Área de proteção ambiental das cavernas do Peruaçu",
})

LOCALE_OVERRIDES["pl"].update({
    "392": "Świątynia Apollina Epikuriosa w Bassaj",
    "785": "Linia kolejowa Semmering",
})

LOCALE_OVERRIDES["es"].update({
    "72": "Kluane / Wrangell-St. Elias / Bahía de los Glaciares / Tatshenshini-Alsek",
    "420": "Ciudad de Potosí",
    "439": "Palacios imperiales de las dinastías Ming y Qing en Beijing y Shenyang",
    "449": "Sitio del hombre de Pekín en Zhoukoudian",
    "529": "Misiones jesuíticas de Chiquitos",
    "880": "Palacio de verano y jardín imperial de Beijing",
    "1005": "Casas principales del arquitecto Víctor Horta (Bruselas)",
})

LOCALE_OVERRIDES["pt"].update({
    "914": "Parque das zonas húmidas de iSimangaliso e parque nacional de Maputo",
    "1014": "Patrimônio arqueológico do complexo de cavernas do parque nacional de Niah",
})

LOCALE_OVERRIDES["pl"].update({
    "158": "Urwisko wykorzystywane do polowań na bizony Head-Smashed-In",
})

LOCALE_OVERRIDES["de"].update({
    "158": "Bisonjagd-Abbruchkante Head-Smashed-In",
})

LOCALE_OVERRIDES["pt"].update({
    "158": "Escarpa de caça aos bisões Head-Smashed-In",
    "766": "Área central de Sikhote-Alin",
})

LOCALE_OVERRIDES["pl"].update({
    "185": "Atol Aldabra",
    "769": "Kotlina Uvs Nuur",
    "854": "Rennell Wschodni",
    "1314": "Morze Wattowe",
    "1335": "Danxia w Chinach",
    "1359": "Delta Saloum",
    "1380": "Trójnarodowy obszar Sangha",
})

LOCALE_OVERRIDES["de"].update({
    "185": "Aldabra-Atoll",
    "769": "Uvs-Nuur-Becken",
    "854": "Ost-Rennell",
    "1280": "Herrschaftsgebiet des Häuptlings Roi Mata",
    "1285": "Fossilklippen von Joggins",
    "1335": "Danxia in China",
    "1380": "Trinationales Schutzgebiet Sangha",
})

LOCALE_OVERRIDES["pt"].update({
    "769": "Bacia de Uvs Nuur",
    "1280": "Domínio do chefe Roi Mata",
    "1380": "Área trinacional de Sangha",
})

LOCALE_OVERRIDES["pt"].update({
    "185": "Atol de Aldabra",
})

# Follow-up editorial corrections: eliminate mixed-language geographic descriptors,
# normalize the transliteration of the 2023 Saudi Arabian property, and preserve
# these values when the static catalogue is regenerated.
LOCALE_OVERRIDES["pl"].update({
    "1292": "Park Narodowy Góry Sanqingshan",
    "72": "Kluane, Wrangell–St. Elias, Zatoka Lodowcowa i Tatshenshini-Alsek",
    "111": "Park Narodowy Gór Bale",
    "684": "Park Narodowy Gór Rwenzori",
    "721": "Park Narodowy Jaskiń Carlsbad",
    "800": "Park Narodowy Góry Kenia / Las Naturalny",
    "910": "Park Narodowy Twierdzy Brimstone Hill",
    "1699": "‘Uruq Bani Ma’arid",
})
LOCALE_OVERRIDES["de"].update({
    "72": "Kluane, Wrangell-St. Elias, Gletscherbucht und Tatshenshini-Alsek",
    "111": "Nationalpark der Bale-Berge",
    "154": "Großes Barriereriff",
    "405": "Sinharaja-Waldreservat",
    "721": "Carlsbad-Höhlen-Nationalpark",
    "1329": "At-Turaif-Viertel in ad-Dir'iyah",
    "1699": "‘Uruq Bani Ma’arid",
    "800": "Nationalpark/Naturwald am Mount Kenya",
})
LOCALE_OVERRIDES["es"].update({
    "1230": "Montaña sagrada de Sulaiman-Too",
    "1269": "Ciudad sagrada de Caral-Supe",
    "1699": "‘Uruq Bani Ma’arid",
})
LOCALE_OVERRIDES["it"].update({
    "800": "Parco nazionale/Foresta naturale del Monte Kenya",
})
LOCALE_OVERRIDES["fr"].update({
    "72": "Kluane / Wrangell - Saint-Élie / baie des Glaciers / Tatshenshini-Alsek",
    "1714": "Axe central de Beijing : un ensemble de constructions représentant l’ordre idéal de la capitale chinoise",
})
LOCALE_OVERRIDES["it"].update({
    "72": "Kluane, Wrangell-St. Elias, Baia dei Ghiacciai e Tatshenshini-Alsek",
    "721": "Parco nazionale delle grotte di Carlsbad",
})
LOCALE_OVERRIDES["pt"].update({
    "800": "Parque nacional/Floresta natural do Monte Quénia",
    "405": "Reserva florestal de Sinharaja",
    "72": "Kluane/Wrangell-St Elias/Baía dos Glaciares/Tatshenshini-Alsek",
    "684": "Parque nacional dos montes Rwenzori",
    "976": "Áreas históricas de Gyeongju",
    "1221": "Canal Rideau",
    "1328": "Setor central da cidadela imperial de Thang Long-Hanói",
    "1358": "Cidadela da dinastia Ho",
    "143": "Monumentos históricos de Makli, Thatta",
    "1508": "Paisagem cultural da arte rupestre de Zuojiang Huashan",
})

# Geographic location for Tripventory's travel lenses, not UNESCO State Party attribution.
# Each property ID has an official source at https://whc.unesco.org/en/list/<id>/ .
# See docs/data/UNESCO_SOURCES.md for the rationale and serial-property exceptions.
GEOGRAPHIC_COUNTRY_OVERRIDES = {
    "148": ("PSE",),
    "266": ("PRI",),
    "487": ("PCN",),
    "577": ("HMD",),
    "724": ("KOSOVO",),
    "740": ("SHN",),
    "819": ("CUW",),
    "983": ("BMU",),
    "1110": ("MAC",),
    "1115": ("NCL",),
    "1149": ("GRL",),
    "1306": ("AUS", "NFK"),
    "1317": ("REU",),
    "1326": ("USA", "UMI"),
    "1500": ("GIB",),
    "1529": ("PYF",),
    "1536": ("GRL",),
    "1557": ("GRL",),
    "1603": ("ATF",),
    "1657": ("MTQ",),
    "1707": ("PYF",),
}
# Kosovo is a curated non-ISO map key, never an invented ISO alpha-3 assignment.
GEOGRAPHIC_NON_ISO_KEYS = {"KOSOVO"}


def request_json(url, *, retries=4, timeout=90):
    headers = {"Accept": "application/json", "User-Agent": USER_AGENT}
    api_key = os.environ.get("UNESCO_DATAHUB_API_KEY")
    if api_key:
        headers["Authorization"] = f"Apikey {api_key}"
    request = urllib.request.Request(url, headers=headers)

    for attempt in range(retries):
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except Exception as exc:  # noqa: BLE001 - retry transient provider failures
            if attempt == retries - 1:
                raise RuntimeError(f"Unable to fetch JSON from {url}: {exc}") from exc
            delay = min(5 * (attempt + 1), 20)
            print(f"Retrying {url} after {exc} in {delay}s", file=sys.stderr)
            time.sleep(delay)


def read_json_cache(path, url):
    if path and path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    payload = request_json(url)
    if path:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(payload, ensure_ascii=False, sort_keys=True), encoding="utf-8")
    return payload


def fetch_official_records(cache_dir):
    records = []
    total_count = None
    offset = 0

    while total_count is None or offset < total_count:
        cache_path = cache_dir / f"whc001-{offset:05d}.json" if cache_dir else None
        query = urllib.parse.urlencode({"limit": PAGE_SIZE, "offset": offset, "lang": "en"})
        page = read_json_cache(cache_path, API_ROOT + "?" + query)
        if not isinstance(page, dict) or not isinstance(page.get("results"), list):
            raise ValueError(f"UNESCO DataHub returned an unexpected page at offset {offset}")
        page_count = page.get("total_count")
        if not isinstance(page_count, int) or page_count <= 0:
            raise ValueError(f"UNESCO DataHub omitted a valid total_count at offset {offset}")
        if total_count is None:
            total_count = page_count
        elif total_count != page_count:
            raise ValueError(f"UNESCO DataHub total_count changed during pagination: {total_count} -> {page_count}")

        page_records = page["results"]
        if not page_records:
            raise ValueError(f"UNESCO DataHub returned an empty page before offset {total_count}")
        records.extend(page_records)
        offset += len(page_records)
        if len(page_records) < PAGE_SIZE and offset < total_count:
            raise ValueError(f"UNESCO DataHub pagination stopped early at {offset}/{total_count}")

    normalized = [normalize_api_record(record) for record in records]
    ids = [record["id"] for record in normalized]
    if len(normalized) != total_count:
        raise ValueError(f"Downloaded {len(normalized)} UNESCO records, expected {total_count}")
    if len(ids) != len(set(ids)):
        raise ValueError("UNESCO DataHub returned duplicate id_no values")
    return sorted(normalized, key=lambda record: int(record["id"])), total_count


def normalize_api_record(record):
    if isinstance(record.get("record"), dict):
        record = record["record"].get("fields", record["record"])
    elif isinstance(record.get("fields"), dict):
        record = record["fields"]

    raw_id = record.get("id_no")
    if raw_id is None or not str(raw_id).strip().isdigit():
        raise ValueError(f"UNESCO record has a missing or invalid id_no: {record!r}")
    return {
        "id": str(raw_id).strip(),
        "category": one_line(record.get("category")).upper(),
        "name_en": one_line(record.get("name_en")),
        "name_fr": one_line(record.get("name_fr")),
        "name_es": one_line(record.get("name_es")),
        "iso_codes": record.get("iso_codes"),
        "geo_point_2d": record.get("geo_point_2d"),
        "coordinates": record.get("coordinates"),
        "components_list": record.get("components_list"),
    }



# Corrections from the deeper all-locale editorial audit (2026-12-10).
# Keep these final overrides after legacy and incremental batches so regeneration
# cannot restore English connectors, non-localized exonyms, or title-case drift.
LOCALE_OVERRIDES["pl"].update({
    "79": "Pafos",
    "278": "Babilon",
    "299": "Tyr",
    "928": "Obszar ochrony Guanacaste",
    "1018": "Efez",
    "1255": "Twyfelfontein lub /Ui-//aes",
    "1528": "Talajocka Minorka",
    "445": "Brasília",
})
LOCALE_OVERRIDES["de"].update({
    "1018": "Ephesos",
    "1255": "Twyfelfontein oder /Ui-//aes",
})
LOCALE_OVERRIDES["it"].update({
    "1255": "Twyfelfontein o /Ui-//aes",
})
LOCALE_OVERRIDES["pt"].update({
    "32": "Minas reais de sal de Wieliczka e Bochnia",
    "79": "Pafos",
    "134": "Parques nacionais e estaduais de Redwood",
    "203": "Das grandes salinas de Salins-les-Bains às salinas reais de Arc-et-Senans: produção de sal em tachos abertos",
    "278": "Babilônia",
    "299": "Tiro",
    "323": "Palácios reais de Abomei",
    "439": "Palácios imperiais das dinastias Ming e Qing em Pequim e Shenyang",
    "665": "Mosteiro real de Santa Maria de Guadalupe",
    "724": "Monumentos medievais do Kosovo",
    "951": "Parques nacionais de Phong Nha-Ke Bang e Hin Nam No",
    "1004": "Túmulos imperiais das dinastias Ming e Qing",
    "1018": "Éfeso",
    "1084": "Reais jardins botânicos de Kew",
    "1131": "Edifício real de exposições e jardins Carlton",
    "1142": "Locais sagrados e rotas de peregrinação nos Montes Kii",
    "1203": "Planaltos centrais do Sri Lanka",
    "1255": "Twyfelfontein ou /Ui-//aes",
    "1319": "Túmulos reais da dinastia Joseon",
    "1528": "Menorca talayótica",
    "1578": "Paisagem cultural de Risco Caído e das montanhas sagradas de Gran Canaria",
    "1683": "Planetário de Eisinga em Franeker",
    "1713": "Corte real de Tiébélé",
})

LOCALE_CASE_REPLACEMENTS = {
    "es": (("Parque Nacional", "Parque nacional"), ("Centro Histórico", "Centro histórico"),
           ("Santuario Nacional", "Santuario nacional"), ("Paisaje Cultural", "Paisaje cultural"),
           ("Reserva Natural", "Reserva natural"), ("Montaña Sagrada", "Montaña sagrada"),
           ("Ciudad Sagrada", "Ciudad sagrada"), ("Jardín Botánico", "Jardín botánico")),
    "pt": (("Parque Nacional", "Parque nacional"), ("Centro Histórico", "Centro histórico"),
           ("Cidade Antiga", "Cidade antiga"), ("Paisagem Cultural", "Paisagem cultural"),
           ("Santuário Nacional", "Santuário nacional"), ("Vale Inferior", "Vale inferior"),
           ("Igrejas Rupestres", "Igrejas rupestres"), ("Ruínas Arqueológicas", "Ruínas arqueológicas"),
           ("Monumentos Históricos", "Monumentos históricos"), ("Cidade Sagrada", "Cidade sagrada"),
           ("Cidade Colonial", "Cidade colonial"), ("Sítios de Arte Rupestre", "Sítios de arte rupestre"),
           ("de Arte Rupestre", "de arte rupestre"), ("Gravuras Rupestres", "Gravuras rupestres"),
           ("Parque Marinho", "Parque marinho"), ("Pinturas Rupestres", "Pinturas rupestres"),
           ("Jardim Botânico", "Jardim botânico"), ("Esculturas Rupestres", "Esculturas rupestres"),
           ("Áreas Históricas", "Áreas históricas"), ("Centros Históricos", "Centros históricos"),
           ("Centro histórico Urbano", "Centro histórico urbano"),
           ("Complexo de Conservação", "Complexo de conservação"),
           ("Reserva Florestal", "Reserva florestal"), ("Reserva Marinha", "Reserva marinha"),
           ("Paisagem Industrial", "Paisagem industrial"), ("Complexo Industrial", "Complexo industrial"),
           ("Eixo Central", "Eixo central"), ("Itália Central", "Itália central"),
           ("Amazônia Central", "Amazônia central"), ("Suriname Central", "Suriname central")),
    "fr": (("Site Archéologique", "Site archéologique"), ("l’Ordre idéal", "l’ordre idéal")),
}
REVIEWED_TITLE_OVERRIDES = {
    "es": {
        "19": "Fasil Ghebi - región de Gondar",
        "111": "Parque nacional de las montañas de Bale",
        "180": "Parque histórico nacional – ciudadela, Sans Souci y Ramiers",
        "189": "Centro histórico de la ciudad de Olinda",
        "205": "Reservas de la Cordillera de Talamanca–La Amistad / parque nacional de la Amistad",
        "208": "Paisaje cultural y vestigios arqueológicos del valle de Bamiyán",
        "262": "Parque nacional marino de Sanganeb y parque nacional marino de la bahía de Dungonab y la isla de Mukkawar",
        "409": "Parque nacional de los volcanes de Hawái",
        "460": "Trinidad y valle de los Ingenios",
        "632": "Conjunto histórico, cultural y natural de las islas Solovetsky",
        "637": "Región de interés panorámico e histórico del valle de Jiuzhaigou",
        "638": "Región de interés panorámico e histórico de Huanglong",
        "640": "Región de interés panorámico e histórico de Wulingyuan",
        "653": "Parque natural de los arrecifes de Tubbataha",
        "659": "Brú na Bóinne – conjunto arqueológico del valle del Boyne",
        "665": "Real monasterio de Santa María de Guadalupe",
        "707": "Conjunto histórico del palacio del Potala en Lhasa",
        "743": "Parque arqueológico nacional de Tierradentro",
        "753": "Medina de Esauira (antigua Mogador)",
        "779": "Paisaje panorámico del monte Emei y Gran Buda de Leshan",
        "813": "Jardines clásicos de Suzhou",
        "826": "Portovenere, Cinque Terre y las islas (Palmaria, Tino y Tinetto)",
        "837": "Medina de Tetuán (antigua Titawin)",
        "856": "Los cuatro elevadores del Canal del Centro y sus alrededores, La Louvière y Le Roeulx (Hainault)",
        "865": "Lvov – conjunto del centro histórico",
        "866": "Sitios de arte rupestre prehistórico del valle del Côa y de Siega Verde",
        "886": "Parque nacional histórico y cultural de la antigua Merv",
        "892": "Costa del Descubrimiento - reservas de bosque atlántico",
        "893": "Bosque atlántico - reserva del sudeste",
        "914": "Parque del humedal de iSimangaliso – parque nacional Maputo",
        "951": "Parque nacional de Phong Nha-Ke Bang y parque nacional de Hin Nam No",
        "1007": "Áreas protegidas de la región floral de El Cabo",
        "1014": "Patrimonio arqueológico del conjunto de cuevas del parque nacional de Niah",
        "1024": "Ciudades del barroco tardío del valle de Noto (sudeste de Sicilia)",
        "1035": "Zonas protegidas del Cerrado – parques nacionales de Chapada dos Veadeiros y las Emas",
        "1061": "Antigua ciudad maya y bosques tropicales protegidos de Calakmul, Campeche",
        "1083": "Zonas protegidas del parque de los Tres Ríos Paralelos de Yunnan",
        "1101": "Parque arqueológico de Champaner-Pavagadh",
        "1107": "Ruta del incienso – ciudades del desierto del Neguev",
        "1121": "El paisaje cultural del café de Colombia",
        "1137": "Sitio arqueológico de Kernavė (reserva cultural de Kernavė)",
        "1147": "Ecosistema y paisaje cultural arcaico de Lopé-Okanda",
        "1181": "Le Havre – ciudad reconstruida por Auguste Perret",
        "1186": "Uadi Al Hitan (el valle de las ballenas)",
        "1253": "Gamzigrado-Romuliana – palacio de Galerio",
        "1299": "Parque natural de los Pilares del Lena",
        "1310": "Cidade Velha, centro histórico de Ribeira Grande",
        "1371": "El paisaje cultural de la Serra de Tramuntana",
        "1376": "El centro histórico de Bridgetown y su guarnición militar",
        "1406": "Gran parque nacional del Himalaya",
        "1433": "El lugar de nacimiento de Jesús: iglesia de la Natividad y ruta de peregrinación en Belén",
        "1471": "Necrópolis de Bet She’arim – sitio histórico de la renovación judía",
        "1492": "Palestina: tierra de olivares y viñas – paisaje cultural del sur de Jerusalén, Battir (Palestina)",
        "1549": "Centro histórico de Sheki con el palacio del Kan",
        "1573": "Real Obra de Mafra – palacio, basílica, convento, jardín del ‘Cerco’ y parque de caza real de la Tapada",
        "1627": "Sitios del patrimonio cultural del antiguo Khuttal",
        "1681": "Museo y sitio de la memoria ESMA - ex centro clandestino de detención, tortura y exterminio",
        "1685": "Bosques de tugai de la reserva natural de Tigrovaya Balka",
    },
    "pt": {
        "4": "Sítio histórico nacional de L’Anse aux Meadows",
        "83": "Palácio e parque de Versalhes",
        "84": "Vézelay, igreja e colina",
        "87": "Tebas antiga e sua necrópole",
        "94": "Arte rupestre do vale Camonica",
        "97": "Núcleo histórico de Split com o palácio de Diocleciano",
        "111": "Parque nacional das montanhas Bale",
        "125": "Região natural e histórico-cultural de Kotor",
        "144": "Ruínas de Kilwa Kisiwani e ruínas de Songo Mnara",
        "180": "Parque nacional histórico",
        "186": "Grupo de ilhas Lord Howe",
        "187": "Catedral de Santa Maria e igreja de São Miguel em Hildesheim",
        "189": "Centro histórico da cidade de Olinda",
        "204": "Havana antiga e seu sistema de fortificações",
        "205": "Reservas da Cordilheira de Talamanca-La Amistad / parque nacional La Amistad",
        "206": "Zona central da cidade de Angra do Heroísmo nos Açores",
        "208": "Paisagem cultural e vestígios arqueológicos do vale de Bamiyan",
        "219": "Reserva natural de Srebarna",
        "241": "Conjunto monumental de Hampi",
        "249": "Conjunto monumental de Mahabalipuram",
        "258": "Golfo do Porto: Calanche de Piana, Golfo de Girolata e reserva de Scandola",
        "262": "Parque nacional marinho de Sanganeb e parque nacional marinho da Baía de Dungonab e da ilha Mukkawar",
        "266": "Fortaleza e sítio histórico de San Juan em Porto Rico",
        "274": "Santuário histórico de Machu Picchu",
        "309": "Conjunto arquitetônico, paisagístico e urbanístico: centro histórico da cidade de Salvador",
        "318": "Mosteiro e sítio do Escorial",
        "335": "Parques nacionais de Nanda Devi e do vale das Flores",
        "347": "Santiago de Compostela (cidade velha)",
        "351": "Igrejas pintadas na região de Troodos",
        "365": "Monumento nacional das ruínas de Khami",
        "367": "Monumentos românicos, catedral de São Pedro e igreja de Nossa Senhora, Trier",
        "374": "Castelos-fortes e fortificações do rei Eduardo I no antigo principado de Gwynedd",
        "411": "Cidade pré-hispânica e parque nacional de Palenque",
        "412": "Centro histórico da cidade do México e Xochimilco",
        "426": "Palácio de Westminster, Abadia de Westminster e igreja de Santa Margarida",
        "460": "Trinidad e o vale dos Engenhos",
        "494": "Reserva natural integral do Tsingy de Bemaraha",
        "496": "Catedral de Canterbury, Abadia de Santo Agostinho e igreja de São Martinho",
        "527": "Kyiv: catedral de Santa Sofia e edifícios monásticos associados, Lavra das Grutas de Kyiv",
        "535": "Igreja da Colegiada, castelo e centro histórico de Quedlinburg",
        "573": "Reserva natural de Aïr e Ténéré",
        "582": "Rauma antiga",
        "584": "Igreja antiga de Petäjävesi",
        "590": "Complexo de florestas de Dong Phayayen-Khao Yai",
        "659": "Conjunto arqueológico do vale do Boyne",
        "670": "Os Sassi e o parque das igrejas rupestres de Matera",
        "688": "Monumentos históricos da antiga Quioto",
        "702": "Primeiros mosteiros do século XVI nas encostas do Popocatépetl",
        "705": "Conjunto das edificações antigas nas montanhas de Wudang",
        "707": "Conjunto histórico do palácio de Potala, Lhasa",
        "732": "Kutná Hora: centro histórico com a igreja de Santa Bárbara e a catedral de Nossa Senhora em Sedlec",
        "743": "Parque arqueológico nacional de Tierradentro",
        "744": "Parque arqueológico de San Agustín",
        "747": "Bairro histórico da cidade de Colônia do Sacramento",
        "755": "Centro histórico do Porto, ponte Luís I e mosteiro da Serra do Pilar",
        "800": "Parque nacional e floresta natural do Monte Quénia",
        "826": "Portovenere, Cinque Terre e as ilhas (Palmaria, Tino e Tinetto)",
        "850": "Uádi Qadisha (vale sagrado) e a floresta dos cedros de Deus (Horsh Arz el-Rab)",
        "870": "Monumentos históricos da antiga Nara",
        "886": "Parque histórico e cultural estatal da antiga Merv",
        "940": "Centro histórico da cidade de Paramaribo",
        "942": "Centro histórico (Chora) com o mosteiro de São João o Teólogo e a caverna do Apocalipse na ilha de Patmos",
        "960": "Mosteiro de Geghard e o alto vale do Azat",
        "980": "Complexo arquitetônico e histórico do Kremlin de Kazan",
        "1016": "Centro histórico da cidade de Arequipa",
        "1017": "Reserva natural do Suriname Central",
        "1023": "Sistema natural da reserva da ilha Wrangel",
        "1030": "Moinhos do vale do Derwent",
        "1055": "Antiga cidade de Lamu",
        "1081": "Paisagem cultural do vale de Orkhon",
        "1101": "Parque arqueológico de Champaner-Pavagadh",
        "1135": "Capitais e túmulos do antigo reino de Koguryo",
        "1137": "Sítio arqueológico de Kernavė (reserva cultural de Kernavė)",
        "1170": "Centro histórico da cidade de Yaroslavl",
        "1186": "Uádi Al-Hitan (vale das baleias)",
        "1196": "Complexo arquitetônico, residencial e cultural da família Radziwill em Nesvizh",
        "1253": "Gamzigrad-Romuliana, palácio de Galério",
        "1274": "Cidade protetora de San Miguel e santuário de Jesús Nazareno de Atotonilco",
        "1315": "Sistema hidráulico histórico de Shushtar",
        "1325": "Área protegida das ilhas Fénix",
        "1345": "Conjunto do Khānegāh e do santuário do Xeque Safi al-Din",
        "1352": "Cavernas pré-históricas de Yagul e Mitla no vale central de Oaxaca",
        "1393": "Reserva natural Nahal Me'arot",
        "1396": "Património arqueológico do vale de Lenggong",
        "1495": "Sítios cristãos escondidos na região de Nagasaki",
        "1549": "Centro histórico de Şəki com o palácio do Khan",
        "1568": "Paisagem arqueológica sassânida da região de Fars",
        "1663": "Parque arqueológico nacional Tak’alik Ab’aj",
        "1685": "Reserva natural Tigrovaya Balka",
        "1687": "Jericó antiga / Tell es-Sultan",
        "1744": "Sítios pré-históricos do vale de Khorramabad",
        "1751": "Refúgio nacional de vida selvagem de Okefenokee",
    },
}
# Editorial corrections must extend, not replace, earlier reviewed titles.
REVIEWED_TITLE_OVERRIDES.setdefault("pl", {}).update({
    "31": "Auschwitz-Birkenau – niemiecki nazistowski obóz koncentracyjny i zagłady (1940–1945)",
    "275": "Misje jezuickie Guaranów: San Ignacio Miní, Santa Ana, Nuestra Señora de Loreto i Santa María Mayor (Argentyna), ruiny São Miguel das Missões (Brazylia)",
    "544": "Pogost w Kiży",
    "567": "Tiwanaku: duchowe i polityczne centrum kultury Tiwanaku",
    "632": "Zespół kulturowo-historyczny Wysp Sołowieckich",
    "657": "Zespół architektoniczny Ławry Troicko-Siergijewskiej w Siergijew Posadzie",
    "758": "Tysiącletnie opactwo benedyktyńskie Pannonhalma i jego otoczenie przyrodnicze",
    "773": "Pireneje – Mont Perdu/Monte Perdido",
    "782": "Giełda Jedwabiu w Walencji",
    "809": "Zespół biskupi bazyliki Eufrazjana w historycznym centrum Poreču",
    "815": "Hospicjum Cabañas w Guadalajarze",
    "832": "Willa rzymska del Casale",
    "856": "Cztery podnośnie statków na Kanale Centralnym i ich otoczenie, La Louvière i Le Roeulx (Hainaut)",
    "881": "Świątynia Nieba: cesarski ołtarz ofiarny w Pekinie",
    "899": "Polder Beemster",
    "936": "Jaskinia Rąk, Río Pinturas",
    "1025": "Willa d’Este w Tivoli",
    "1077": "Tacht-e Solejman",
    "1113": "Tulou w Fujianie",
    "1115": "Laguny Nowej Kaledonii: różnorodność raf i związane z nimi ekosystemy",
    "1138": "Park Narodowy Coiba i jego specjalna strefa ochrony morskiej",
    "1153": "Causses i Sewenny – śródziemnomorski krajobraz kulturowy rolnictwa i pasterstwa",
    "1192": "Kalat al-Bahrajn – starożytny port i stolica Dilmunu",
    "1196": "Zespół architektoniczny, rezydencjonalny i kulturowy Radziwiłłów w Nieświeżu",
    "1199": "Kunia Urgencz",
    "1328": "Centralna część cesarskiej cytadeli Thăng Long w Hanoi",
    "1351": "Królewska droga w głąb lądu (Camino Real de Tierra Adentro)",
    "1407": "Kraj Bassari: krajobrazy kulturowe ludów Bassari, Fula i Bedik",
    "1414": "Tienszan w Sinciangu",
    "1426": "Jaskinia z malowidłami w Pont d’Arc, znana jako jaskinia Chauveta-Pont d’Arc, Ardèche",
    "1433": "Miejsce narodzin Jezusa: bazylika Narodzenia Pańskiego i szlak pielgrzymkowy w Betlejem",
    "1440": "Wielka góra Burkan Kałdun i otaczający ją święty krajobraz",
    "1471": "Nekropolia Bet Sze’arim – świadectwo odrodzenia żydowskiego",
    "1481": "Ahwar południowego Iraku: ostoja różnorodności biologicznej i reliktowy krajobraz miast Mezopotamii",
    "1502": "Stanowisko archeologiczne Nalanda Mahavihara w Nalandzie, Bihar",
    "1509": "Shennongjia w prowincji Hubei",
    "1519": "Afrodyzja",
    "1571": "Wzgórza prosecco w Conegliano i Valdobbiadene",
    "1578": "Krajobraz kulturowy Risco Caído i świętych gór Gran Canarii",
    "1604": "Park Narodowy Vatnajökull – dynamiczna przyroda ognia i lodu",
    "1640": "Dżerba: świadectwo modelu osadnictwa na wyspie",
    "1667": "Koh Ker: stanowisko archeologiczne starożytnej Lingapury lub Chok Gargyar",
})
REVIEWED_TITLE_OVERRIDES.setdefault("de", {}).update({
    "31": "Auschwitz-Birkenau – deutsches nationalsozialistisches Konzentrations- und Vernichtungslager (1940–1945)",
    "275": "Jesuitenmissionen der Guaraní: San Ignacio Miní, Santa Ana, Nuestra Señora de Loreto und Santa María Mayor (Argentinien), Ruinen von São Miguel das Missões (Brasilien)",
    "620": "Levoča, Zipser Burg und zugehörige Kulturdenkmäler",
    "632": "Kulturhistorisches Ensemble der Solowezki-Inseln",
    "688": "Historische Denkmäler des alten Kyōto (Kyōto, Uji und Ōtsu)",
    "758": "Tausendjährige Benediktinerabtei Pannonhalma und ihre natürliche Umgebung",
    "809": "Bischöflicher Komplex der Euphrasius-Basilika im historischen Zentrum von Poreč",
    "815": "Hospicio Cabañas in Guadalajara",
    "856": "Die vier Schiffshebewerke am Canal du Centre und ihre Umgebung, La Louvière und Le Roeulx (Hainaut)",
    "881": "Himmelstempel: kaiserlicher Opferaltar in Peking",
    "884": "Drei Burgen, Wehrmauer und Befestigungsanlagen von Bellinzona",
    "899": "Beemster-Polder",
    "936": "Cueva de las Manos (Höhle der Hände), Río Pinturas",
    "986": "Universitätsstadt Caracas",
    "1014": "Archäologisches Erbe des Höhlenkomplexes im Niah-Nationalpark",
    "1035": "Schutzgebiete des Cerrado: Nationalparks Chapada dos Veadeiros und Emas",
    "1100": "Rio de Janeiro: Carioca-Landschaften zwischen Bergen und Meer",
    "1113": "Tulou in Fujian",
    "1115": "Lagunen Neukaledoniens: Riffvielfalt und zugehörige Ökosysteme",
    "1137": "Archäologische Stätte Kernavė (Kulturreservat Kernavė)",
    "1138": "Nationalpark Coiba und seine besondere Meeresschutzzone",
    "1153": "Causses und Cevennen: mediterrane agropastorale Kulturlandschaft",
    "1192": "Qal’at al-Bahrain – antiker Hafen und Hauptstadt von Dilmun",
    "1196": "Architektur-, Residenz- und Kulturkomplex der Familie Radziwiłł in Njaswisch",
    "1223": "Melaka und George Town, historische Städte an der Straße von Malakka",
    "1273": "Holzkirchen im slowakischen Teil der Karpaten",
    "1343": "Kulturstätten von Al Ain (Hafit, Hili, Bidaa Bint Saud und Oasengebiete)",
    "1349": "Amsterdamer Grachtengürtel des 17. Jahrhunderts innerhalb der Singelgracht",
    "1370": "Höhlen von Maresha und Bet Guvrin im judäischen Tiefland als Mikrokosmos des Landes der Höhlen",
    "1393": "Stätten der menschlichen Evolution am Karmel: Höhlen von Nahal Me’arot / Wadi el-Mughara",
    "1407": "Bassari-Land: Kulturlandschaften der Bassari, Fula und Bedik",
    "1426": "Ausgeschmückte Höhle von Pont d’Arc, bekannt als Chauvet-Pont-d’Arc-Höhle, Ardèche",
    "1433": "Geburtsstätte Jesu: Geburtskirche und Pilgerweg in Bethlehem",
    "1440": "Großer Burchan Chaldun und seine umgebende heilige Landschaft",
    "1471": "Nekropole von Bet Sche’arim: Zeugnis jüdischer Erneuerung",
    "1481": "Al-Ahwar im Südirak: Rückzugsgebiet der biologischen Vielfalt und Reliktlandschaft mesopotamischer Städte",
    "1502": "Archäologische Stätte Nalanda Mahavihara in Nalanda, Bihar",
    "1511": "Mbanza Kongo, Überreste der Hauptstadt des ehemaligen Königreichs Kongo",
    "1571": "Prosecco-Hügel von Conegliano und Valdobbiadene",
    "1573": "Königlicher Gebäudekomplex von Mafra – Palast, Basilika, Kloster, Cerco-Garten und Jagdpark (Tapada)",
    "1604": "Vatnajökull-Nationalpark – dynamische Natur aus Feuer und Eis",
    "1657": "Vulkane und Wälder des Mont Pelée und der Pitons im Norden Martiniques",
    "1662": "Antike Stadt Si Thep und ihre zugehörigen Dvaravati-Denkmäler",
    "1681": "ESMA-Museum und Gedenkstätte – ehemaliges geheimes Haft-, Folter- und Vernichtungszentrum",
    "1726": "Schlösser König Ludwigs II. von Bayern: Neuschwanstein, Linderhof, Schachen und Herrenchiemsee",
})
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({
    "119": "Tombuctu",
    "180": "Parque nacional histórico – Citadelle, Sans Souci e Ramiers",
    "250": "Grandes templos vivos de Chola",
    "275": "Missões jesuíticas dos guaranis: San Ignacio Miní, Santa Ana, Nuestra Señora de Loreto e Santa María Mayor (Argentina), ruínas de São Miguel das Missões (Brasil)",
    "304": "Parques das Montanhas Rochosas canadenses",
    "368": "Florestas tropicais de Gondwana da Austrália",
    "372": "Parque de Studley Royal, incluindo as ruínas da abadia de Fountains",
    "481": "Vat Phou e antigos assentamentos associados na paisagem cultural de Champasak",
    "632": "Conjunto cultural e histórico das ilhas Solovetsky",
    "657": "Conjunto arquitetônico da Lavra da Trindade e São Sérgio em Sergiev Posad",
    "659": "Brú na Bóinne – conjunto arqueológico da curva do rio Boyne",
    "690": "Igreja de peregrinação de São João Nepomuceno",
    "758": "Abadia beneditina milenar de Pannonhalma e seu ambiente natural",
    "773": "Pirenéus – Monte Perdido",
    "782": "Lonja da Seda de Valência",
    "800": "Parque nacional e floresta natural do monte Quênia",
    "809": "Complexo episcopal da basílica Eufrasiana no centro histórico de Poreč",
    "832": "Vila romana del Casale",
    "856": "Os quatro elevadores do Canal do Centro e seus arredores, La Louvière e Le Roeulx (Hainaut)",
    "877": "Ilhas subantárticas da Nova Zelândia",
    "881": "Templo do Céu: altar imperial de sacrifícios em Pequim",
    "887": "Antiga área agrícola de Kuk",
    "899": "Pôlder de Beemster",
    "936": "Caverna das Mãos, Río Pinturas",
    "1025": "Villa d’Este, Tivoli",
    "1100": "Rio de Janeiro: paisagens cariocas entre a montanha e o mar",
    "1115": "Lagoas da Nova Caledônia: diversidade de recifes e ecossistemas associados",
    "1153": "Causses e Cévennes, paisagem cultural agropastoril mediterrânea",
    "1167": "Patrimônio das florestas tropicais úmidas de Sumatra",
    "1179": "Área tectônica suíça de Sardona",
    "1192": "Qal’at al-Bahrain – antigo porto e capital de Dilmun",
    "1211": "Gênova: Le Strade Nuove e o sistema dos Palazzi dei Rolli",
    "1213": "Santuários do panda-gigante em Sichuan – Wolong, monte Siguniang e montanhas Jiajin",
    "1250": "Campus central da Cidade Universitária da Universidade Nacional Autônoma do México",
    "1257": "Florestas tropicais úmidas de Atsinanana",
    "1262": "Conjuntos monásticos armênios no Irã",
    "1306": "Sítios das colônias penais australianas",
    "1313": "Patrimônio do mercúrio: Almadén e Idrija",
    "1325": "Área protegida das ilhas Fênix",
    "1349": "Área do anel de canais de Amsterdã do século XVII dentro do Singelgracht",
    "1351": "Caminho Real de Tierra Adentro",
    "1393": "Sítios da evolução humana no monte Carmelo: cavernas de Nahal Me’arot / Wadi el-Mughara",
    "1396": "Patrimônio arqueológico do vale de Lenggong",
    "1407": "País Bassari: paisagens culturais dos Bassari, Fula e Bedik",
    "1414": "Tian Shan de Xinjiang",
    "1426": "Caverna ornamentada de Pont d’Arc, conhecida como caverna Chauvet-Pont d’Arc, Ardèche",
    "1431": "Ecossistemas costeiros e marinhos do arquipélago dos Bijagós – Omatí Minhô",
    "1433": "Local de nascimento de Jesus: igreja da Natividade e rota de peregrinação, Belém",
    "1441": "Fábrica Van Nelle",
    "1490": "Tien Shan ocidental",
    "1502": "Sítio arqueológico de Nalanda Mahavihara em Nalanda, Bihar",
    "1509": "Shennongjia em Hubei",
    "1511": "Mbanza Kongo, vestígios da capital do antigo reino do Congo",
    "1525": "Catedral e mosteiro da Assunção da cidade-ilha de Sviyazhsk",
    "1571": "Colinas do Prosecco de Conegliano e Valdobbiadene",
    "1573": "Real Edifício de Mafra – palácio, basílica, convento, jardim do Cerco e parque de caça (Tapada)",
    "1597": "Parque provincial Writing-on-Stone / Áísínai’pi",
    "1604": "Parque nacional de Vatnajökull – natureza dinâmica de fogo e gelo",
    "1627": "Sítios do patrimônio cultural do antigo Khuttal",
    "1656": "Patrimônio judaico-medieval de Erfurt",
    "1662": "Antiga cidade de Si Thep e seus monumentos Dvaravati associados",
    "1681": "Museu e sítio de memória ESMA – antigo centro clandestino de detenção, tortura e extermínio",
    "1750": "Roças de São Tomé e Príncipe: sistema agrícola colonial e migração forçada",
})
REVIEWED_TITLE_OVERRIDES.setdefault("es", {}).update({
    "623": "Minas de Rammelsberg, ciudad histórica de Goslar y sistema de gestión hidráulica del Alto Harz",
    "1413": "Parque de montaña Wilhelmshöhe",
})
REVIEWED_TITLE_OVERRIDES.setdefault("fr", {}).update({
    "936": "Grotte des Mains, Río Pinturas",
})
REVIEWED_TITLE_OVERRIDES.setdefault("it", {}).update({
    "93": "Chiesa e convento domenicano di Santa Maria delle Grazie con l’Ultima Cena di Leonardo da Vinci",
    "203": "Dalle grandi saline di Salins-les-Bains alle saline reali di Arc-et-Senans: produzione del sale in vasche aperte",
    "275": "Missioni gesuitiche dei Guaraní: San Ignacio Miní, Santa Ana, Nuestra Señora de Loreto e Santa María Mayor (Argentina), rovine di São Miguel das Missões (Brasile)",
    "549": "Reggia di Caserta del XVIII secolo con il parco, l’acquedotto di Vanvitelli e il complesso di San Leucio",
    "881": "Tempio del Cielo: altare sacrificale imperiale a Pechino",
    "1137": "Sito archeologico di Kernavė (riserva culturale di Kernavė)",
    "1194": "Paesaggio culturale della provincia di Bali: il sistema subak come manifestazione della filosofia Tri Hita Karana",
    "1213": "Santuari del panda gigante del Sichuan – Wolong, monte Siguniang e monti Jiajin",
    "1321": "Opera architettonica di Le Corbusier, contributo eccezionale al Movimento moderno",
    "1349": "Area dell’anello dei canali di Amsterdam del XVII secolo all’interno del Singelgracht",
    "1426": "Grotta decorata di Pont d’Arc, nota come grotta Chauvet-Pont d’Arc, Ardèche",
    "1471": "Necropoli di Bet She’arim: testimonianza del rinnovamento ebraico",
    "1534": "Valle di Tehuacán-Cuicatlán: habitat originario della Mesoamerica",
    "1618": "Paseo del Prado e Buen Retiro, paesaggio delle arti e delle scienze",
    "1643": "Opere di Jože Plečnik a Lubiana – progettazione urbana a misura d’uomo",
    "1681": "Museo e luogo della memoria ESMA – ex centro clandestino di detenzione, tortura e sterminio",
    "1714": "Asse centrale di Pechino: complesso di edifici che esprime l’ordine ideale della capitale cinese",
    "1730": "Tradizione funeraria nella preistoria della Sardegna – le domus de janas",
    "1748": "Siti cambogiani della memoria: da centri di repressione a luoghi di pace e riflessione",
    "1758": "Fossili di pesci ossei del Limfjord occidentale – evoluzione e adattamento climatico all’inizio dell’Eocene",
    "1766": "Architettura modernista di Tashkent: modernità e tradizione in Asia centrale",
})

REVIEWED_TITLE_OVERRIDES.setdefault("pl", {}).update({
    "434": "Stanowiska archeologiczne Bat, Al-Chutm i Al-Ajn",
    "689": "As-Salt – miejsce tolerancji i miejskiej gościnności",
    "867": "Parowa stacja pomp D.F. Wouda (Woudagemaal)",
    "880": "Pałac Letni – cesarski ogród w Pekinie",
    "922": "Studnia schodkowa królowej Rani ki vav w Patanie, Gudźarat",
    "1145": "Petroglify krajobrazu archeologicznego Tanbały",
    "1446": "Miejsce chrztu „Betania za Jordanem” (Al-Maghtas)",
    "1475": "Masyw Ennedi: krajobraz przyrodniczy i kulturowy",
    "1563": "Oaza Al-Ahsa – rozwijający się krajobraz kulturowy",
})
REVIEWED_TITLE_OVERRIDES.setdefault("de", {}).update({
    "703": "Sommerresidenz und umliegende Tempel von Chengde",
    "867": "Dampfpumpwerk D.F. Wouda (Woudagemaal)",
    "886": "Staatlicher historischer und kultureller Park „Antikes Merw“",
    "1145": "Felszeichnungen der archäologischen Landschaft von Tamgaly",
    "1246": "Silbermine Iwami Ginzan und ihre Kulturlandschaft",
    "1446": "Taufstätte „Bethanien jenseits des Jordan“ (Al-Maghtas)",
    "1642": "Kŭmgangsan – Diamantberg vom Meer aus",
    "1711": "Moidams – Grabhügelsystem der Ahom-Dynastie",
    "1730": "Bestattungstradition im prähistorischen Sardinien – die Domus de Janas",
})
REVIEWED_TITLE_OVERRIDES.setdefault("es", {}).update({
    "1213": "Santuarios del panda gigante de Sichuan: Wolong, monte Siguniang y montañas Jiajin",
    "1541": "Kulangsu, asentamiento internacional histórico",
})
REVIEWED_TITLE_OVERRIDES.setdefault("it", {}).update({
    "689": "As-Salt – luogo di tolleranza e ospitalità urbana",
    "884": "Tre castelli, muraglia difensiva e bastioni del borgo di Bellinzona",
    "1563": "Oasi di Al-Ahsa, paesaggio culturale in evoluzione",
    "1604": "Parco nazionale del Vatnajökull – natura dinamica di fuoco e ghiaccio",
    "1638": "Deserto di Badain Jaran – torri di sabbia e laghi",
    "1661": "Kaunas modernista: architettura dell’ottimismo, 1919-1939",
})
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({
    "880": "Palácio de Verão, jardim imperial em Pequim",
    "922": "Rani ki vav (poço escalonado da rainha) em Patan, Gujarat",
    "1145": "Petroglifos da paisagem arqueológica de Tamgaly",
    "1446": "Local do batismo «Betânia além do Jordão» (Al-Maghtas)",
    "1563": "Oásis de Al-Ahsa, paisagem cultural em evolução",
    "1570": "Templo Kakatiya Rudreshwara (Ramappa), Telangana",
    "1587": "Sítios de jarros megalíticos em Xiengkhuang – Planície dos Jarros",
})


REVIEWED_TITLE_OVERRIDES.setdefault("pl", {})["1293"] = "Stanowisko archeologiczne Hegra (Al-Hidżr / Madain Salih)"
REVIEWED_TITLE_OVERRIDES.setdefault("de", {})["1293"] = "Archäologische Stätte Hegra (al-Hijr / Madain Salih)"
REVIEWED_TITLE_OVERRIDES.setdefault("es", {})["1293"] = "Sitio arqueológico de Hegra (al-Hijr / Madain Salih)"
REVIEWED_TITLE_OVERRIDES.setdefault("it", {})["1293"] = "Sito archeologico di Hegra (al-Hijr / Madain Salih)"
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {})["1293"] = "Sítio arqueológico de Hegra (al-Hijr / Madain Salih)"


REVIEWED_TITLE_OVERRIDES.setdefault("es", {}).update({"630":"K’gari"})
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({"630":"K’gari","1145":"Petroglifos da paisagem arqueológica de Tanbaly"})
REVIEWED_TITLE_OVERRIDES.setdefault("de", {}).update({"1145":"Felszeichnungen der archäologischen Landschaft von Tanbaly"})


# UNESCO decisions 46 COM 8B.1 and 47 COM 8B.3.
REVIEWED_TITLE_OVERRIDES.setdefault("de", {}).update({"914":"iSimangaliso-Feuchtgebiet – Maputo-Nationalpark","1528":"Talayotisches Menorca"})
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({"914":"Parque de áreas úmidas de iSimangaliso – parque nacional de Maputo"})


REVIEWED_TITLE_OVERRIDES.setdefault("pl", {}).update({
    "638": "Obszar krajobrazowy i historyczny Huanglong",
    "743": "Narodowy park archeologiczny Tierradentro",
    "865": "Lwów – zespół historycznego centrum",
    "886": "Państwowy park historyczno-kulturowy „Starożytny Merw”",
    "1027": "Obszar górniczy Wielkiej Góry Miedzianej w Falun",
    "1096": "Białe Miasto w Tel Awiwie – modernizm",
    "1178": "Saletrzane zakłady przemysłowe Humberstone i Santa Laura",
    "1252": "Tadżycki Park Narodowy (góry Pamiru)",
    "1587": "Megalitowe stanowiska dzbanów w Xiengkhuang – Równina Dzbanów",
    "1610": "Dziedzictwo górnictwa węgla Ombilin w Sawahlunto",
    "1712": "Krajobraz kulturowy obszaru archeologicznego Al-Faw",
})

REVIEWED_TITLE_OVERRIDES.setdefault("de", {}).update({
    "637": "Landschafts- und historische Stätte des Jiuzhaigou-Tals",
    "638": "Landschafts- und historische Stätte Huanglong",
    "1096": "Weiße Stadt von Tel Aviv – die Moderne",
    "1111": "Kulturlandschaft der Honghe-Hani-Reisterrassen",
    "1475": "Ennedi-Massiv: Natur- und Kulturlandschaft",
    "1563": "Oase Al-Ahsa – eine sich entwickelnde Kulturlandschaft",
    "1570": "Kakatiya-Rudreshwara-Tempel (Ramappa), Telangana",
    "1587": "Megalithische Krugstätten in Xiengkhuang – Ebene der Steinkrüge",
    "1610": "Steinkohlebergbauerbe Ombilin in Sawahlunto",
    "1638": "Badain-Jaran-Wüste – Sandtürme und Seen",
    "1720": "Historische Stadt und archäologische Stätte Gedi",
})

REVIEWED_TITLE_OVERRIDES.setdefault("it", {}).update({
    "688": "Monumenti storici dell’antica Kyoto (città di Kyoto, Uji e Otsu)",
    "1096": "Città bianca di Tel Aviv – il Movimento moderno",
    "1593": "Gruppo di kofun di Mozu-Furuichi: tombe a tumulo dell’antico Giappone",
})

REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({
    "637": "Área de interesse paisagístico e histórico do vale de Jiuzhaigou",
    "638": "Área de interesse paisagístico e histórico de Huanglong",
    "1035": "Áreas protegidas do Cerrado: parques nacionais da Chapada dos Veadeiros e das Emas",
    "1096": "Cidade branca de Tel Aviv – o Movimento moderno",
    "1471": "Necrópole de Bet She’arim: marco da renovação judaica",
    "1610": "Patrimônio da mineração de carvão de Ombilin em Sawahlunto",
    "1638": "Deserto de Badain Jaran – torres de areia e lagos",
})


# Distinct official park names in Argentina and Brazil.
REVIEWED_TITLE_OVERRIDES.setdefault("es", {}).update({"355":"Parque nacional do Iguaçu"})
REVIEWED_TITLE_OVERRIDES.setdefault("pt", {}).update({"303":"Parque nacional del Iguazú"})


def normalize_locale_capitalization(locale, value, site_id):
    """Apply generic case corrections, then authoritative reviewed record titles."""
    for old, new in LOCALE_CASE_REPLACEMENTS.get(locale, ()):
        value = value.replace(old, new)
    return REVIEWED_TITLE_OVERRIDES.get(locale, {}).get(site_id, value)


def has_encoding_corruption(value):
    if value is None:
        return False
    return bool(re.search(r"(?:í¡|í¨|Ã.|Â.|â€™|â€“|â€œ|ï¿|�|\u00ad)", str(value)))


def one_line(value):
    if value is None:
        return ""
    # UNESCO decision 44 COM 8B.3: repair malformed online transcription.
    cleaned = str(value).replace("Madā ͐ in Ṣāliḥ", "Madâin Sâlih").replace("\u00ad", "")
    return unicodedata.normalize("NFC", " ".join(cleaned.split()))


def is_genuine_legacy_translation(value, english):
    """Reject legacy labels that are partial, malformed, or contain corrupted encoding."""
    if not value or value == english or has_encoding_corruption(value):
        return False

    # These are English grammatical connectors and generic title phrases. A
    # localized label containing them is likely a half-translated Wikidata
    # label, not a fully localized UNESCO name. Pure proper names are unaffected.
    english_fragments = (
        r"\b(?:and|the|of|with|from|including|its)\b",
        r"\b(?:national park|national historic site|historic centre|historic center|"
        r"archaeological site|old city|old town|ancient city|bird sanctuary|world heritage site)\b",
        r"\b(?:greater accra|upper svaneti|cocos island|rock islands|chongoni rock-art area|"
        r"chaco culture|maritime greenwich|south west new zealand|central sikhote-alin|"
        r"niah caves|kenozero lake|mammoth cave|aldabra atoll|east rennell|wadden sea|saloum delta|china danxia|uvs nuur basin|chief roi mata's domain|joggins fossil cliffs|sangha trinational)\b",
    )
    return not any(re.search(pattern, value, flags=re.IGNORECASE) for pattern in english_fragments)


def translate_title_fallback(locale, english):
    """Translate only simple, exact UNESCO title templates; leave complex names intact."""
    def simple_place_name(value):
        # Never translate a fragment of a compound title. This prevents output
        # such as "Historic Centre of X and Y" becoming a half-English hybrid.
        return bool(value) and not re.search(
            r"\b(?:the|and|of|with|from|to|including|its|in|at|on)\b|[,;:()\[\]/–—]",
            value,
            flags=re.IGNORECASE,
        )

    rules = {
        "pl": [
            (r"^(.+) National Park$", lambda m: f"Park Narodowy {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^National Park of (.+)$", lambda m: f"Park Narodowy {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Centre of (.+)$", lambda m: f"Historyczne centrum {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Center of (.+)$", lambda m: f"Historyczne centrum {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic City of (.+)$", lambda m: f"Historyczne miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ancient City of (.+)$", lambda m: f"Starożytne miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old City of (.+)$", lambda m: f"Stare Miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old Town of (.+)$", lambda m: f"Stare Miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^City of (.+)$", lambda m: f"Miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Island of (.+)$", lambda m: f"Wyspa {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Lower Valley of the ([A-ZÀ-ÖØ-Þ][A-Za-zÀ-ÖØ-öø-ÿ'’-]*)$", lambda m: f"Dolna Dolina {m.group(1)}"),
            (r"^Lower Valley of (.+)$", lambda m: f"Dolna Dolina {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Valley of (.+)$", lambda m: f"Dolina {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Site of (.+)$", lambda m: f"Stanowisko archeologiczne {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Town of (.+)$", lambda m: f"Historyczne miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Town of (.+)$", lambda m: f"Miasto {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Fortress of (.+)$", lambda m: f"Twierdza {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Group of Monuments at (.+)$", lambda m: f"Zespół zabytków w {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Ensemble of (.+)$", lambda m: f"Zespół archeologiczny {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ruins of (.+)$", lambda m: f"Ruiny {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Megalithic Temples of (.+)$", lambda m: f"Świątynie megalityczne {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Natural and Cultural Heritage of the (.+) region$", lambda m: f"Dziedzictwo przyrodnicze i kulturowe regionu {m.group(1)}" if simple_place_name(m.group(1)) else None),
        ],
        "de": [
            (r"^(.+) National Park$", lambda m: f"Nationalpark {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^National Park of (.+)$", lambda m: f"Nationalpark {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Centre of (.+)$", lambda m: f"Historisches Zentrum von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Center of (.+)$", lambda m: f"Historisches Zentrum von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic City of (.+)$", lambda m: f"Historische Stadt {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ancient City of (.+)$", lambda m: f"Antike Stadt {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old City of (.+)$", lambda m: f"Altstadt von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old Town of (.+)$", lambda m: f"Altstadt von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^City of (.+)$", lambda m: f"Stadt {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Island of (.+)$", lambda m: f"Insel {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Lower Valley of the ([A-ZÀ-ÖØ-Þ][A-Za-zÀ-ÖØ-öø-ÿ'’-]*)$", lambda m: f"Unteres Tal des {m.group(1)}"),
            (r"^Lower Valley of (.+)$", lambda m: f"Unteres Tal des {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Valley of (.+)$", lambda m: f"Tal des {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Site of (.+)$", lambda m: f"Archäologische Stätte von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Town of (.+)$", lambda m: f"Historische Stadt {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Town of (.+)$", lambda m: f"Stadt {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Fortress of (.+)$", lambda m: f"Festung {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Group of Monuments at (.+)$", lambda m: f"Denkmalgruppe von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Ensemble of (.+)$", lambda m: f"Archäologisches Ensemble von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ruins of (.+)$", lambda m: f"Ruinen von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Megalithic Temples of (.+)$", lambda m: f"Megalithische Tempel von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Cultural Landscape of (.+)$", lambda m: f"Kulturlandschaft von {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Natural and Cultural Heritage of the (.+) region$", lambda m: f"Natur- und Kulturerbe der Region {m.group(1)}" if simple_place_name(m.group(1)) else None),
        ],
        "pt": [
            (r"^(.+) National Park$", lambda m: f"Parque Nacional de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^National Park of (.+)$", lambda m: f"Parque Nacional de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Centre of (.+)$", lambda m: f"Centro histórico de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Center of (.+)$", lambda m: f"Centro histórico de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic City of (.+)$", lambda m: f"Cidade histórica de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ancient City of (.+)$", lambda m: f"Cidade antiga de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old City of (.+)$", lambda m: f"Cidade antiga de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Old Town of (.+)$", lambda m: f"Cidade antiga de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^City of (.+)$", lambda m: f"Cidade de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Island of (.+)$", lambda m: f"Ilha de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Lower Valley of the ([A-ZÀ-ÖØ-Þ][A-Za-zÀ-ÖØ-öø-ÿ'’-]*)$", lambda m: f"Vale inferior do {m.group(1)}"),
            (r"^Lower Valley of (.+)$", lambda m: f"Vale inferior do {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Valley of (.+)$", lambda m: f"Vale de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Site of (.+)$", lambda m: f"Sítio arqueológico de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Historic Town of (.+)$", lambda m: f"Cidade histórica de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Town of (.+)$", lambda m: f"Cidade de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Fortress of (.+)$", lambda m: f"Fortaleza de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Group of Monuments at (.+)$", lambda m: f"Conjunto de monumentos em {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Archaeological Ensemble of (.+)$", lambda m: f"Conjunto arqueológico de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Ruins of (.+)$", lambda m: f"Ruínas de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Megalithic Temples of (.+)$", lambda m: f"Templos megalíticos de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Cultural Landscape of (.+)$", lambda m: f"Paisagem cultural de {m.group(1)}" if simple_place_name(m.group(1)) else None),
            (r"^Natural and Cultural Heritage of the (.+) region$", lambda m: f"Patrimônio natural e cultural da região de {m.group(1)}" if simple_place_name(m.group(1)) else None),
        ],
    }
    for pattern, render in rules.get(locale, []):
        match = re.fullmatch(pattern, english, flags=re.IGNORECASE)
        if match:
            translated = render(match)
            if translated:
                return one_line(translated)
    return english

def load_iso_maps():
    payload = json.loads(ISO_FILE.read_text(encoding="utf-8"))
    iso2_to_iso3 = {}
    iso3_codes = set()
    for territory in payload.get("territories", []):
        alpha2 = str(territory.get("isoAlpha2", "")).upper()
        alpha3 = str(territory.get("isoAlpha3", "")).upper()
        if alpha2 and alpha3:
            iso2_to_iso3[alpha2] = alpha3
        if alpha3:
            iso3_codes.add(alpha3)
    if not iso3_codes:
        raise ValueError("Tripventory ISO territory catalogue is empty")
    return iso2_to_iso3, iso3_codes


def read_tsv(path):
    if not path.exists():
        return []
    lines = path.read_text(encoding="utf-8").splitlines()
    data = [line for line in lines if line and not line.startswith("#")]
    if not data:
        return []
    header = data[0].split("\t")
    return [dict(zip(header, row.split("\t"))) for row in data[1:]]


def read_properties(path):
    result = {}
    if not path.exists():
        return result
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        match = re.fullmatch(r"unesco\.([0-9]+)\.name", key)
        if match:
            result[match.group(1)] = one_line(value)
    return result


def parse_list(value):
    if value is None:
        return []
    if isinstance(value, list):
        return value
    if isinstance(value, tuple):
        return list(value)
    if isinstance(value, str):
        text = value.strip()
        if not text:
            return []
        try:
            decoded = json.loads(text)
            if isinstance(decoded, list):
                return decoded
        except json.JSONDecodeError:
            pass
        return [part for part in re.split(r"[,;|]", text) if part.strip()]
    return []


def mirror_index(cache_dir):
    cache_path = cache_dir / "unesco-cc-mirror.json" if cache_dir else None
    try:
        payload = read_json_cache(cache_path, MIRROR_URL)
    except Exception as exc:  # noqa: BLE001 - official DataHub remains authoritative
        print(f"Optional Unesco.cc enrichment unavailable: {exc}", file=sys.stderr)
        return {}
    items = payload.get("beni", []) if isinstance(payload, dict) else []
    result = {}
    for item in items:
        site_id = str(item.get("id", "")).strip()
        if site_id.isdigit():
            result[site_id] = item
    return result


def country_codes(record, mirror_record, old_codes, iso2_to_iso3, valid_iso3):
    candidates = parse_list(record.get("iso_codes"))
    if not candidates and mirror_record:
        candidates = parse_list(mirror_record.get("stati_iso"))
    if not candidates and old_codes:
        candidates = old_codes.split("|")

    codes = set()
    for candidate in candidates:
        code = str(candidate).strip().upper()
        if not code:
            continue
        for token in re.findall(r"[A-Z]{2,3}", code):
            token = COUNTRY_ALIASES.get(token, token)
            if token in DISSOLVED_COUNTRY_CODES:
                continue
            normalized = iso2_to_iso3.get(token, token)
            if normalized in valid_iso3:
                codes.add(normalized)
    return sorted(codes)


def valid_point(latitude, longitude):
    try:
        lat = float(latitude)
        lon = float(longitude)
    except (TypeError, ValueError):
        return None
    if not (math.isfinite(lat) and math.isfinite(lon)):
        return None
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        return None
    return f"{lat:.5f}", f"{lon:.5f}"


def geo_point(record):
    point = record.get("geo_point_2d")
    if isinstance(point, dict):
        result = valid_point(point.get("lat"), point.get("lon"))
        if result:
            return result

    geo = record.get("coordinates")
    if isinstance(geo, dict):
        geometry = geo.get("geometry", geo)
        if isinstance(geometry, dict):
            for longitude, latitude in flatten_coordinates(geometry.get("coordinates")):
                result = valid_point(latitude, longitude)
                if result:
                    return result
    return None


def flatten_coordinates(value):
    if not isinstance(value, (list, tuple)):
        return
    if len(value) >= 2 and all(isinstance(part, (int, float)) for part in value[:2]):
        yield value[0], value[1]
        return
    for child in value:
        yield from flatten_coordinates(child)


def component_points(record, site_id, old_components):
    parsed = parse_list(record.get("components_list"))
    output = []
    seen = set()

    candidates = set()
    for component in parsed:
        if not isinstance(component, dict):
            continue
        point = valid_point(
            component.get("latitude", component.get("lat")),
            component.get("longitude", component.get("lon")),
        )
        if not point:
            continue
        candidates.add((
            one_line(component.get("ref")),
            one_line(component.get("name")),
            point[0],
            point[1],
        ))

    # Internal component references stay scoped to their parent UNESCO property.
    # The source reference is used only for stable ordering.
    for index, candidate in enumerate(sorted(candidates), start=1):
        component_ref = f"{site_id}-{index:03d}"
        if component_ref in seen:
            continue
        seen.add(component_ref)
        output.append((site_id, component_ref, candidate[2], candidate[3]))

    if not output:
        for component in old_components:
            if component.get("unesco_ref") == site_id:
                component_ref = component.get("component_ref", "")
                point = valid_point(component.get("latitude", ""), component.get("longitude", ""))
                if point and component_ref and component_ref not in seen:
                    seen.add(component_ref)
                    output.append((site_id, component_ref, point[0], point[1]))
    output = sorted(output, key=lambda row: component_sort_key(row[1]))
    # WHC lists Bosra as two components. Its current Area 1 point is
    # 32°31′09″ N, 36°29′03″ E; the pinned DataHub/fallback pair contained
    # a point about 1.53 km west of that location. Area 2 matches exactly.
    # Replace only the documented stale pair, preserving both internal IDs;
    # a different future source edition must not be silently overridden.
    # Source: https://whc.unesco.org/en/list/22/maps/ (accessed 2026-12-14).
    if site_id == "22" and output == [
        ("22", "22-001", "32.51694", "36.46806"),
        ("22", "22-002", "32.52043", "36.49125"),
    ]:
        output[0] = ("22", "22-001", "32.51917", "36.48417")
    # UNESCO 1567rev has 139 official component centre points (WHC/23/45.COM/8B,
    # pp. 150-154). DataHub may omit the component list. Keep the reviewed
    # fallback; never replace it with a partial list or renumber its identities.
    if site_id == "1567":
        expected_refs = {f"1567-{index:03d}" for index in range(1, 140)}
        if {row[1] for row in output} != expected_refs or len(output) != 139:
            raise ValueError("UNESCO 1567: incomplete official component inventory; review WHC source before updating")
        if candidates and {candidate[0] for candidate in candidates} != {
            f"1567rev-{index:03d}" for index in range(1, 140)
        }:
            raise ValueError("UNESCO 1567: changed upstream component identifiers; review crosswalk before updating")
    return output


def component_sort_key(component_ref):
    suffix = component_ref.rsplit("-", 1)[-1]
    numeric = int(suffix) if suffix.isdigit() else 0
    return numeric, component_ref


def verify_official_coverage(records, source_count, shipped_rows):
    """Compare identities, not merely counts. This check is read-only."""
    official = {row["id"] for row in records}
    shipped = [row["unesco_ref"] for row in shipped_rows]
    if len(official) != source_count or len(shipped) != len(set(shipped)):
        raise ValueError("Invalid source count or duplicate shipped UNESCO IDs")
    missing = sorted(official - set(shipped), key=int)
    extra = sorted(set(shipped) - official, key=int)
    if missing or extra:
        raise ValueError(f"UNESCO ID coverage differs: missing={missing}, extra={extra}")
    return len(official)


def verify_category_coverage(records, category_rows):
    """The separately reviewed WHC category edition must cover the exact DataHub IDs."""
    expected = {record["id"]: record.get("category") for record in records}
    invalid = [ref for ref, kind in expected.items() if kind not in {"CULTURAL", "NATURAL", "MIXED"}]
    if invalid:
        raise ValueError(f"Official UNESCO category missing or invalid: {invalid}")
    categories = {}
    for row in category_rows:
        ref = row.get("unesco_ref")
        kind = row.get("unesco_kind")
        if ref in categories or kind not in {"CULTURAL", "NATURAL", "MIXED"}:
            raise ValueError(f"Invalid or duplicate UNESCO category for {ref}: {kind}")
        categories[ref] = kind
    if categories.keys() != expected.keys():
        missing = sorted(expected.keys() - categories.keys(), key=int)
        extra = sorted(categories.keys() - expected.keys(), key=str)
        raise ValueError(f"UNESCO category edition needs review: missing={missing}, extra={extra}")
    mismatches = {ref: (categories[ref], kind) for ref, kind in expected.items() if categories[ref] != kind}
    if mismatches:
        raise ValueError(f"UNESCO official category differs (shipped, official): {mismatches}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cache-dir", type=Path, help="Reuse downloaded UNESCO DataHub and mirror JSON")
    parser.add_argument("--verify-only", action="store_true", help="Compare exact official IDs without modifying any catalogue files")
    args = parser.parse_args()
    cache_dir = args.cache_dir
    if cache_dir:
        cache_dir.mkdir(parents=True, exist_ok=True)

    records, source_count = fetch_official_records(cache_dir)
    verify_category_coverage(records, read_tsv(OUT / "unesco-kinds.tsv"))
    if args.verify_only:
        count = verify_official_coverage(records, source_count, read_tsv(OUT / "unesco-sites.tsv"))
        print(f"UNESCO exact official ID coverage: {count}/{source_count}; no missing, extra or duplicate IDs")
        return
    iso2_to_iso3, valid_iso3 = load_iso_maps()
    mirror = mirror_index(cache_dir)

    old_sites = {
        row["unesco_ref"]: row
        for row in read_tsv(OUT / "unesco-sites.tsv")
        if row.get("unesco_ref", "").isdigit()
    }
    old_components = read_tsv(OUT / "unesco-components.tsv")
    previous_names = {
        locale: read_properties(OUT / "unesco-i18n" / f"{locale}.properties")
        for locale in LOCALES
    }

    sites = []
    components = []
    locale_names = {locale: {} for locale in LOCALES}
    for record in records:
        site_id = record["id"]
        previous = old_sites.get(site_id, {})
        mirror_record = mirror.get(site_id, {})

        countries = country_codes(
            record, mirror_record, previous.get("country_codes", ""),
            iso2_to_iso3, valid_iso3,
        )
        geographic_override = GEOGRAPHIC_COUNTRY_OVERRIDES.get(site_id)
        if geographic_override is not None:
            unknown_overrides = set(geographic_override).difference(valid_iso3 | GEOGRAPHIC_NON_ISO_KEYS)
            if unknown_overrides:
                raise ValueError(
                    f"UNESCO property {site_id} has unknown geographic ISO overrides: "
                    f"{sorted(unknown_overrides)}"
                )
            countries = list(geographic_override)
        if not countries:
            raise ValueError(
                f"UNESCO property {site_id} has no geographic ISO alpha-3 country mapping; "
                "add a documented location-based override instead of writing a blank country"
            )
        locator = geo_point(record)
        if not locator and mirror_record:
            locator = valid_point(mirror_record.get("latitudine"), mirror_record.get("longitudine"))

        site_components = component_points(record, site_id, old_components)
        components.extend(site_components)

        sites.append({
            "unesco_ref": site_id,
            "wikidata_id": previous.get("wikidata_id", ""),
            "latitude": locator[0] if locator else "",
            "longitude": locator[1] if locator else "",
            "country_codes": "|".join(countries),
            "city_geonames_id": previous.get("city_geonames_id", ""),
            "component_count": str(len(site_components)),
        })

        old_english = previous_names["en"].get(site_id, "")
        english = record.get("name_en") or mirror_record.get("nome_ufficiale") or old_english
        if not english:
            english = f"UNESCO World Heritage Site (ID {site_id})"
        english = one_line(english)

        source_labels = {
            "fr": record.get("name_fr"),
            "es": record.get("name_es"),
            "it": mirror_record.get("nome_italiano", ""),
        }
        for locale in LOCALES:
            old_value = previous_names[locale].get(site_id, "")
            if has_encoding_corruption(old_value):
                old_value = ""
            old_is_translation = is_genuine_legacy_translation(old_value, english)
            source_label = one_line(source_labels.get(locale, ""))
            if has_encoding_corruption(source_label):
                source_label = ""
            curated_label = LOCALE_OVERRIDES.get(locale, {}).get(site_id)
            if locale == "en":
                label = english
            elif curated_label:
                label = curated_label
            elif source_label and source_label != english:
                # Official UNESCO French/Spanish labels and the licensed Italian
                # mirror outrank stale labels inherited from Wikidata.
                label = source_label
            elif old_is_translation:
                label = old_value
            else:
                label = source_label or translate_title_fallback(locale, english)
            locale_names[locale][site_id] = one_line(normalize_locale_capitalization(locale, label, site_id)) or english

    refs = {row["unesco_ref"] for row in sites}
    if len(refs) != source_count:
        raise ValueError(f"Generated {len(refs)} unique site IDs, expected {source_count}")
    if len(components) != len({row[1] for row in components}):
        raise ValueError("Component references are not globally unique; refusing to write an ambiguous manifest")
    if any(row[0] not in refs for row in components):
        raise ValueError("Component references include an unknown UNESCO property")

    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "unesco-i18n").mkdir(exist_ok=True)
    site_header = (
        "unesco_ref", "wikidata_id", "latitude", "longitude",
        "country_codes", "city_geonames_id", "component_count",
    )
    site_lines = [
        "# UNESCO World Heritage List generated from UNESCO DataHub dataset whc001. Do not hand-edit.",
        "# UNESCO DataHub CC BY-SA 4.0; Wikidata and Unesco.cc are enrichment sources only.",
        "\t".join(site_header),
    ]
    for row in sorted(sites, key=lambda item: int(item["unesco_ref"])):
        site_lines.append("\t".join(row[column] for column in site_header))
    (OUT / "unesco-sites.tsv").write_text("\n".join(site_lines) + "\n", encoding="utf-8")

    component_lines = [
        "# UNESCO component points from whc001, with documented WHC map corrections; Wikidata points are retained only as a fallback.",
        "unesco_ref\tcomponent_ref\tlatitude\tlongitude",
    ]
    component_lines.extend("\t".join(row) for row in sorted(
        components, key=lambda item: (int(item[0]), component_sort_key(item[1]))
    ))
    (OUT / "unesco-components.tsv").write_text("\n".join(component_lines) + "\n", encoding="utf-8")

    for locale in LOCALES:
        output = [
            f"unesco.{site_id}.name={locale_names[locale][site_id].replace(chr(92), chr(92) * 2)}"
            for site_id in sorted(refs, key=int)
        ]
        (OUT / "unesco-i18n" / f"{locale}.properties").write_text(
            "\n".join(output) + "\n", encoding="utf-8"
        )

    source_metadata = [
        "dataset_id=whc001",
        "dataset_name=World Heritage List",
        "publisher=UNESCO",
        "source_url=https://data.unesco.org/explore/assets/whc001/",
        "license=CC BY-SA 4.0",
        "attribution=UNESCO World Heritage Centre via UNESCO DataHub",
        "enrichment_sources=Wikidata CC0; Unesco.cc CC BY-SA 4.0 (geographic and Italian-name fields)",
        "translation_sources=UNESCO DataHub (English/French/Spanish); Unesco.cc (Italian); Wikidata (Polish/German/Portuguese); curated corrections",
        "title_template_fallbacks=conservative exact-title patterns for Polish/German/Portuguese; unmatched titles retain English",
        "locale_quality_policy=reject half-translated legacy labels; preserve full official English when no reliable localized name exists",
        "curated_locale_overrides=" + ",".join(
            f"{locale}:{len(LOCALE_OVERRIDES[locale])}" for locale in ("pl", "de", "es", "fr", "it", "pt")
        ),
        "reviewed_title_overrides=" + ",".join(
            f"{locale}:{len(REVIEWED_TITLE_OVERRIDES.get(locale, {}))}" for locale in ("pl", "de", "es", "fr", "it", "pt")
        ),
        "locale_capitalization_overrides=es:58,pt:92",
        "geographic_country_overrides=" + ",".join(
            f"{ref}:{'|'.join(codes)}" for ref, codes in sorted(GEOGRAPHIC_COUNTRY_OVERRIDES.items(), key=lambda item: int(item[0]))
        ),
        f"record_count={source_count}",
        f"official_record_count={source_count}",
        "catalogue_status=complete",
    ]
    (OUT / "unesco-source.properties").write_text(
        "\n".join(source_metadata) + "\n", encoding="utf-8"
    )

    missing_points = sum(not row["latitude"] for row in sites)
    missing_countries = sum(not row["country_codes"] for row in sites)
    transboundary = sum("|" in row["country_codes"] for row in sites)
    missing_wikidata = sum(not row["wikidata_id"] for row in sites)
    print(
        f"official_properties={len(sites)} components={len(components)} "
        f"transboundary={transboundary} no_coordinates={missing_points} "
        f"no_country={missing_countries} no_wikidata_mapping={missing_wikidata} "
        f"mirror_records={len(mirror)}"
    )


if __name__ == "__main__":
    main()
