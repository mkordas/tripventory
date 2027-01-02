#!/usr/bin/env python3
"""Generate the curated World Sets (TV-233) from the tables below.

Writes (all under backend/src/main/resources/catalogue/):
  sets/<set>.tsv              one row per place: slug, rank, category, countries, lat, lon, elevation, illustration_key
  sets/manifest.json          set code / id / TSV file / i18n key prefix
  sets-i18n/<lang>.properties place names (all 7 locales), set titles, descriptions (en + overrides)

Place names that are identical in a language are still written explicitly so `Utf8Properties.parseStrict`
completeness is checkable. Hand translations live in scripts/data/curated-nature-sets-i18n.json
(slug -> {name|description -> {lang -> text}}); inline `xx=Name` overrides below win over nothing and lose to that file.

Coordinates are rounded editorial points (an ATTRACTION is a single PRIMARY point), not survey data.
Unknown elevation stays empty (Tier E). Re-run:  python3 scripts/generate-curated-nature-sets.py
"""
import json
import pathlib
import re
import uuid

ROOT = pathlib.Path(__file__).resolve().parent.parent
CAT = ROOT / "backend/src/main/resources/catalogue"
LANGS = ["en", "pl", "de", "es", "fr", "it", "pt"]

# (file stem, collection code, display title, description)
SETS = [
    ("world-icons-250", "WORLD_ICONS_250", "World Icons",
     "The landmarks everyone knows: monuments, temples, palaces and natural wonders."),
    ("islands", "WORLD_ISLANDS", "Islands & Archipelagos",
     "Iconic islands and archipelagos, from tropical atolls to polar outposts."),
    ("national-parks", "WORLD_NATIONAL_PARKS", "National Parks & Nature Reserves",
     "Protected landscapes and wildlife reserves worth the journey."),
    ("peaks-volcanoes", "WORLD_PEAKS_VOLCANOES", "Peaks & Volcanoes",
     "Famous summits and volcanoes, from the Seven Summits to active craters."),
    ("waterfalls", "WORLD_WATERFALLS", "Waterfalls",
     "Thundering falls, from giant border cataracts to hidden jungle cascades."),
    ("caves", "WORLD_CAVES", "Caves",
     "Underground wonders: ice halls, crystal chambers and sea grottoes."),
    ("deserts", "WORLD_DESERTS", "Deserts",
     "The world's great deserts, hot and frozen."),
    ("rivers-longest-100", "WORLD_RIVERS_LONGEST_100", "100 Longest Rivers",
     "The hundred longest rivers on Earth. Being on the bank, sailing or swimming counts."),
    ("rivers-beautiful", "WORLD_RIVERS_BEAUTIFUL", "Beautiful & Famous Rivers",
     "Rivers loved for their scenery or their cities, whatever their length."),
    ("lakes-largest-100", "WORLD_LAKES_LARGEST_100", "100 Largest Lakes",
     "The hundred largest lakes and reservoirs by area. Being on the shore, sailing or swimming counts."),
    ("lakes-beautiful", "WORLD_LAKES_BEAUTIFUL", "Beautiful & Famous Lakes",
     "Lakes loved for their colour, setting or stories, whatever their size."),
]

# slug|CATEGORY|ISO3,ISO3|lat|lon|elevation_m|English name|English description[|xx=Name;yy=Name]
ICONS = """
machu-picchu|LANDMARK|PER|-13.1631|-72.545|2430|Machu Picchu|15th-century Inca citadel perched high on an Andean mountain ridge.
petra|LANDMARK|JOR|30.3285|35.4444||Petra|Nabataean archaeological city carved directly into rose-red sandstone cliffs.
taj-mahal|LANDMARK|IND|27.1751|78.0421||Taj Mahal|Ivory-white marble mausoleum on the southern bank of the Yamuna River.
angkor-wat|LANDMARK|KHM|13.4125|103.867||Angkor Wat|Monumental temple complex at the heart of the ancient Khmer capital.
colosseum|LANDMARK|ITA|41.8902|12.4922||Colosseum|Flavian amphitheatre in central Rome built from travertine limestone and tuff.
iguazu-falls|WATERFALL|ARG,BRA|-25.6953|-54.4367||Iguazú Falls|Vast semi-circular curtain of waterfalls spanning the Iguazú River gorge.
victoria-falls|WATERFALL|ZMB,ZWE|-17.9243|25.8572||Victoria Falls|Mighty Zambezi River cataract known locally as Mosi-oa-Tunya.
grand-canyon|CANYON|USA|36.1069|-112.1129||Grand Canyon|Steep-sided gorge carved by the Colorado River across northern Arizona.
great-wall|LANDMARK|CHN|40.4319|116.5704||Great Wall of China|Historic stone and earthen fortifications stretching across northern China.
sagrada-familia|LANDMARK|ESP|41.4036|2.1744||Sagrada Família|Antoni Gaudí's iconic modernist basilica rising above Barcelona.
acropolis|LANDMARK|GRC|37.9715|23.7257||Acropolis of Athens|Ancient citadel crowned by the Parthenon above modern Athens.
pyramids-giza|LANDMARK|EGY|29.9792|31.1342||Pyramids of Giza|Old Kingdom pyramids and the Sphinx on the Giza plateau.
matterhorn|PEAK|CHE,ITA|45.9766|7.6585|4478|Matterhorn|Pyramid-shaped Alpine peak straddling the Swiss-Italian border.
torres-del-paine|PARK|CHL|-50.9423|-73.4068||Torres del Paine|Granite towers, glaciers and lakes in Chilean Patagonia.
ha-long-bay|LANDMARK|VNM|20.9101|107.1839||Ha Long Bay|Emerald bay dotted with thousands of limestone karst islands.
eiffel-tower|LANDMARK|FRA|48.8584|2.2945||Eiffel Tower|Wrought-iron lattice tower on the Champ de Mars in Paris.|pl=Wieża Eiffla;de=Eiffelturm;es=Torre Eiffel;fr=Tour Eiffel;it=Torre Eiffel;pt=Torre Eiffel
big-ben|LANDMARK|GBR|51.5007|-0.1246||Big Ben and Palace of Westminster|The Palace of Westminster and its Elizabeth Tower, home of the famous Big Ben bell.|pl=Big Ben i Pałac Westminsterski;de=Big Ben und Westminster-Palast;es=Big Ben y Palacio de Westminster;fr=Big Ben et palais de Westminster;it=Big Ben e Palazzo di Westminster;pt=Big Ben e Palácio de Westminster
tower-of-london|LANDMARK|GBR|51.5081|-0.0759||Tower of London|Norman fortress on the Thames that houses the Crown Jewels.|pl=Tower Londyński;de=Tower von London;es=Torre de Londres;fr=Tour de Londres;it=Torre di Londra;pt=Torre de Londres
stonehenge|LANDMARK|GBR|51.1789|-1.8262||Stonehenge|Prehistoric ring of standing stones on Salisbury Plain.
louvre|LANDMARK|FRA|48.8606|2.3376||Louvre Museum|Former royal palace housing one of the world's great art museums.|pl=Luwr;de=Louvre;es=Museo del Louvre;fr=Musée du Louvre;it=Museo del Louvre;pt=Museu do Louvre
notre-dame-paris|LANDMARK|FRA|48.853|2.3499||Notre-Dame de Paris|Medieval Gothic cathedral on the Île de la Cité.|pl=Katedra Notre-Dame w Paryżu;de=Notre-Dame de Paris;es=Catedral de Notre Dame de París;fr=Cathédrale Notre-Dame de Paris;it=Cattedrale di Notre-Dame di Parigi;pt=Catedral de Notre-Dame de Paris
mont-saint-michel|LANDMARK|FRA|48.636|-1.5115||Mont-Saint-Michel|Tidal-island abbey rising from the bay on the Normandy coast.
versailles|LANDMARK|FRA|48.8049|2.1204||Palace of Versailles|Opulent royal palace and gardens of the French court.|pl=Pałac wersalski;de=Schloss Versailles;es=Palacio de Versalles;fr=Château de Versailles;it=Reggia di Versailles;pt=Palácio de Versalhes
brandenburg-gate|LANDMARK|DEU|52.5163|13.3777||Brandenburg Gate|Neoclassical triumphal arch and symbol of Berlin.|pl=Brama Brandenburska;de=Brandenburger Tor;es=Puerta de Brandeburgo;fr=Porte de Brandebourg;it=Porta di Brandeburgo;pt=Portão de Brandemburgo
neuschwanstein|LANDMARK|DEU|47.5576|10.7498||Neuschwanstein Castle|Fairy-tale 19th-century castle in the Bavarian Alps.|pl=Zamek Neuschwanstein;de=Schloss Neuschwanstein;es=Castillo de Neuschwanstein;fr=Château de Neuschwanstein;it=Castello di Neuschwanstein;pt=Castelo de Neuschwanstein
cologne-cathedral|LANDMARK|DEU|50.9413|6.9583||Cologne Cathedral|Gothic twin-spired cathedral dominating the Rhine skyline.|pl=Katedra w Kolonii;de=Kölner Dom;es=Catedral de Colonia;fr=Cathédrale de Cologne;it=Duomo di Colonia;pt=Catedral de Colônia
st-peters-basilica|LANDMARK|VAT|41.9022|12.4539||St. Peter's Basilica|Renaissance basilica and heart of the Vatican.|pl=Bazylika św. Piotra;de=Petersdom;es=Basílica de San Pedro;fr=Basilique Saint-Pierre;it=Basilica di San Pietro;pt=Basílica de São Pedro
leaning-tower-pisa|LANDMARK|ITA|43.723|10.3966||Leaning Tower of Pisa|Free-standing bell tower famous for its tilt.|pl=Krzywa Wieża w Pizie;de=Schiefer Turm von Pisa;es=Torre inclinada de Pisa;fr=Tour penchée de Pise;it=Torre pendente di Pisa;pt=Torre inclinada de Pisa
trevi-fountain|LANDMARK|ITA|41.9009|12.4833||Trevi Fountain|Baroque fountain where visitors toss coins over their shoulders.|pl=Fontanna di Trevi;de=Trevi-Brunnen;es=Fontana de Trevi;fr=Fontaine de Trevi;it=Fontana di Trevi;pt=Fontana de Trevi
pompeii|LANDMARK|ITA|40.7508|14.4869||Pompeii|Roman city preserved under volcanic ash from Vesuvius.|pl=Pompeje;de=Pompeji;es=Pompeya;fr=Pompéi;it=Pompei;pt=Pompeia
doges-palace|LANDMARK|ITA|45.4337|12.3403||Doge's Palace|Venetian Gothic palace beside St. Mark's Square.|pl=Pałac Dożów;de=Dogenpalast;es=Palacio Ducal;fr=Palais des Doges;it=Palazzo Ducale;pt=Palácio Ducal
duomo-florence|LANDMARK|ITA|43.7731|11.256||Florence Cathedral|Brunelleschi's red-domed cathedral in the heart of Florence.|pl=Katedra Santa Maria del Fiore;de=Dom von Florenz;es=Catedral de Florencia;fr=Cathédrale de Florence;it=Duomo di Firenze;pt=Catedral de Florença
alhambra|LANDMARK|ESP|37.176|-3.5881||Alhambra|Moorish palace-fortress above Granada.|pl=Alhambra;de=Alhambra;es=La Alhambra;fr=Alhambra;it=Alhambra;pt=Alhambra
park-guell|LANDMARK|ESP|41.4145|2.1527||Park Güell|Gaudí's mosaic-strewn hilltop garden in Barcelona.
mezquita-cordoba|LANDMARK|ESP|37.8789|-4.7794||Mosque-Cathedral of Córdoba|Forest of horseshoe arches inside a former grand mosque.|pl=Wielki Meczet w Kordobie;de=Mezquita von Córdoba;es=Mezquita-Catedral de Córdoba;fr=Mosquée-cathédrale de Cordoue;it=Moschea-Cattedrale di Cordova;pt=Mesquita-Catedral de Córdoba
belem-tower|LANDMARK|PRT|38.6916|-9.2160||Belém Tower|Manueline fortified tower guarding the Tagus estuary.|pl=Wieża Belém;de=Turm von Belém;es=Torre de Belém;fr=Tour de Belém;it=Torre di Belém;pt=Torre de Belém
pena-palace|LANDMARK|PRT|38.7876|-9.3906||Pena Palace|Colourful Romanticist palace on a hill above Sintra.|pl=Pałac Pena;de=Palácio da Pena;es=Palacio da Pena;fr=Palais de Pena;it=Palazzo della Pena;pt=Palácio da Pena
hagia-sophia|LANDMARK|TUR|41.0086|28.9802||Hagia Sophia|Byzantine domed monument turned mosque in Istanbul.|pl=Hagia Sophia;de=Hagia Sophia;es=Santa Sofía;fr=Sainte-Sophie;it=Santa Sofia;pt=Santa Sofia
blue-mosque|LANDMARK|TUR|41.0054|28.9768||Blue Mosque|Six-minaret Ottoman mosque lined with blue İznik tiles.|pl=Błękitny Meczet;de=Blaue Moschee;es=Mezquita Azul;fr=Mosquée bleue;it=Moschea Blu;pt=Mesquita Azul
ephesus|LANDMARK|TUR|37.9395|27.3417||Ephesus|Ruins of a great Greek and Roman port city.|pl=Efez;de=Ephesos;es=Éfeso;fr=Éphèse;it=Efeso;pt=Éfeso
cappadocia-fairy-chimneys|LANDMARK|TUR|38.6431|34.8289||Cappadocia Fairy Chimneys|Tufa spires and cave dwellings above the Göreme valley.|pl=Kominy wróżek w Kapadocji;de=Feenkamine Kappadokiens;es=Chimeneas de hadas de Capadocia;fr=Cheminées de fées de Cappadoce;it=Camini delle fate della Cappadocia;pt=Chaminés de fadas da Capadócia
kremlin-red-square|LANDMARK|RUS|55.7539|37.6208||Red Square and the Kremlin|Moscow's central square with St. Basil's Cathedral and the Kremlin.|pl=Plac Czerwony i Kreml;de=Roter Platz und Kreml;es=Plaza Roja y Kremlin;fr=Place Rouge et Kremlin;it=Piazza Rossa e Cremlino;pt=Praça Vermelha e Kremlin
hermitage-winter-palace|LANDMARK|RUS|59.9398|30.3146||Winter Palace and Hermitage|Baroque palace of the tsars housing a vast art museum.|pl=Pałac Zimowy i Ermitaż;de=Winterpalais und Eremitage;es=Palacio de Invierno y Ermitage;fr=Palais d'Hiver et Ermitage;it=Palazzo d'Inverno e Ermitage;pt=Palácio de Inverno e Hermitage
prague-castle|LANDMARK|CZE|50.0911|14.4016||Prague Castle|Historic castle complex overlooking the Vltava River.|pl=Zamek Praski;de=Prager Burg;es=Castillo de Praga;fr=Château de Prague;it=Castello di Praga;pt=Castelo de Praga
charles-bridge|LANDMARK|CZE|50.0865|14.4114||Charles Bridge|Statue-lined medieval stone bridge across the Vltava.|pl=Most Karola;de=Karlsbrücke;es=Puente de Carlos;fr=Pont Charles;it=Ponte Carlo;pt=Ponte Carlos
wawel-castle|LANDMARK|POL|50.054|19.9354||Wawel Castle|Royal hilltop castle and cathedral in Kraków.|pl=Zamek Królewski na Wawelu;de=Wawel;es=Castillo de Wawel;fr=Château du Wawel;it=Castello del Wawel;pt=Castelo de Wawel
wieliczka-salt-mine|LANDMARK|POL|49.9833|20.0561||Wieliczka Salt Mine|Centuries-old salt mine with carved chapels underground.|pl=Kopalnia soli w Wieliczce;de=Salzbergwerk Wieliczka;es=Mina de sal de Wieliczka;fr=Mine de sel de Wieliczka;it=Miniera di sale di Wieliczka;pt=Mina de sal de Wieliczka
auschwitz-birkenau|LANDMARK|POL|50.0343|19.2098||Auschwitz-Birkenau Memorial|Memorial and museum on the site of the Nazi camp.|pl=Auschwitz-Birkenau;de=Auschwitz-Birkenau;es=Auschwitz-Birkenau;fr=Auschwitz-Birkenau;it=Auschwitz-Birkenau;pt=Auschwitz-Birkenau
schonbrunn|LANDMARK|AUT|48.1845|16.3122||Schönbrunn Palace|Habsburg summer palace with baroque gardens in Vienna.|pl=Pałac Schönbrunn;de=Schloss Schönbrunn;es=Palacio de Schönbrunn;fr=Château de Schönbrunn;it=Palazzo di Schönbrunn;pt=Palácio de Schönbrunn
buda-castle|LANDMARK|HUN|47.4962|19.0396||Buda Castle|Historic royal palace complex overlooking the Danube.|pl=Zamek Królewski w Budzie;de=Burgpalast Buda;es=Castillo de Buda;fr=Château de Buda;it=Castello di Buda;pt=Castelo de Buda
hungarian-parliament|LANDMARK|HUN|47.5071|19.0456||Hungarian Parliament Building|Neo-Gothic parliament on the bank of the Danube.|pl=Parlament Węgier;de=Ungarisches Parlament;es=Parlamento húngaro;fr=Parlement hongrois;it=Parlamento ungherese;pt=Parlamento húngaro
dubrovnik-old-town|LANDMARK|HRV|42.6403|18.1100||Dubrovnik Old Town|Walled Adriatic port city of terracotta roofs.|pl=Stare Miasto w Dubrowniku;de=Altstadt von Dubrovnik;es=Casco antiguo de Dubrovnik;fr=Vieille ville de Dubrovnik;it=Città vecchia di Dubrovnik;pt=Cidade Velha de Dubrovnik
meteora|LANDMARK|GRC|39.7217|21.6306||Meteora Monasteries|Monasteries built atop towering sandstone pillars.|pl=Meteory;de=Meteora-Klöster;es=Monasterios de Meteora;fr=Monastères des Météores;it=Monasteri di Meteora;pt=Mosteiros de Meteora
santorini-oia|LANDMARK|GRC|36.4618|25.3753||Oia, Santorini|Whitewashed clifftop village above the caldera.|pl=Oia na Santorini;de=Oia auf Santorin;es=Oia, Santorini;fr=Oia, Santorin;it=Oia, Santorini;pt=Oia, Santorini
abu-simbel|LANDMARK|EGY|22.3372|31.6258||Abu Simbel|Rock temples of Ramesses II beside Lake Nasser.|pl=Abu Simbel;de=Abu Simbel;es=Abu Simbel;fr=Abou Simbel;it=Abu Simbel;pt=Abu Simbel
karnak-luxor|LANDMARK|EGY|25.7188|32.6573||Karnak and Luxor Temples|Vast temple complexes along the Nile at ancient Thebes.|pl=Karnak i Luksor;de=Karnak und Luxor;es=Karnak y Luxor;fr=Karnak et Louxor;it=Karnak e Luxor;pt=Karnak e Luxor
valley-of-the-kings|LANDMARK|EGY|25.7402|32.6014||Valley of the Kings|Royal tombs of New Kingdom pharaohs.|pl=Dolina Królów;de=Tal der Könige;es=Valle de los Reyes;fr=Vallée des Rois;it=Valle dei Re;pt=Vale dos Reis
masada|LANDMARK|ISR|31.3157|35.3536||Masada|Hilltop fortress overlooking the Dead Sea.
western-wall-jerusalem|LANDMARK|ISR|31.7767|35.2345||Western Wall and Old City of Jerusalem|Sacred site in the heart of Jerusalem's walled Old City.|pl=Ściana Płaczu i Stare Miasto w Jerozolimie;de=Klagemauer und Altstadt von Jerusalem;es=Muro de las Lamentaciones y Ciudad Vieja de Jerusalén;fr=Mur des Lamentations et vieille ville de Jérusalem;it=Muro del Pianto e città vecchia di Gerusalemme;pt=Muro das Lamentações e Cidade Velha de Jerusalém
burj-khalifa|LANDMARK|ARE|25.1972|55.2744||Burj Khalifa|The world's tallest building, soaring above Dubai.
sheikh-zayed-mosque|LANDMARK|ARE|24.4128|54.4747||Sheikh Zayed Grand Mosque|White-marble mosque with more than eighty domes in Abu Dhabi.|pl=Wielki Meczet Szejka Zajida;de=Scheich-Zayid-Moschee;es=Gran Mezquita Sheikh Zayed;fr=Grande Mosquée Cheikh Zayed;it=Grande Moschea Sceicco Zayed;pt=Grande Mesquita Sheikh Zayed
petronas-towers|LANDMARK|MYS|3.1579|101.7116||Petronas Towers|Twin skyscrapers joined by a sky bridge in Kuala Lumpur.|pl=Petronas Towers;de=Petronas Towers;es=Torres Petronas;fr=Tours Petronas;it=Torri Petronas;pt=Torres Petronas
marina-bay-sands|LANDMARK|SGP|1.2834|103.8607||Marina Bay Sands|Resort with a rooftop ship-shaped sky park above Singapore Bay.
gardens-by-the-bay|LANDMARK|SGP|1.2816|103.8636||Gardens by the Bay|Futuristic Supertree Grove and conservatories in Singapore.|pl=Gardens by the Bay;de=Gardens by the Bay;es=Gardens by the Bay;fr=Gardens by the Bay;it=Gardens by the Bay;pt=Gardens by the Bay
grand-palace-bangkok|LANDMARK|THA|13.75|100.4913||Grand Palace, Bangkok|Gilded royal palace complex beside the Chao Phraya River.|pl=Wielki Pałac w Bangkoku;de=Königspalast Bangkok;es=Gran Palacio de Bangkok;fr=Grand Palais de Bangkok;it=Grande Palazzo di Bangkok;pt=Grande Palácio de Banguecoque
wat-arun|LANDMARK|THA|13.7437|100.4889||Wat Arun|Riverside Temple of Dawn with a porcelain-clad prang.
borobudur|LANDMARK|IDN|-7.6079|110.2038||Borobudur|Ninth-century Buddhist temple mandala in central Java.
prambanan|LANDMARK|IDN|-7.752|110.4914||Prambanan|Towering Hindu temple compound near Yogyakarta.
bagan-temples|LANDMARK|MMR|21.1717|94.8585||Bagan Temples|Plain scattered with thousands of ancient pagodas.|pl=Świątynie Baganu;de=Tempel von Bagan;es=Templos de Bagan;fr=Temples de Bagan;it=Templi di Bagan;pt=Templos de Bagan
shwedagon-pagoda|LANDMARK|MMR|16.7983|96.1497||Shwedagon Pagoda|Golden stupa dominating the Yangon skyline.|pl=Pagoda Szwedagon;de=Shwedagon-Pagode;es=Pagoda Shwedagon;fr=Pagode Shwedagon;it=Pagoda Shwedagon;pt=Pagode Shwedagon
forbidden-city|LANDMARK|CHN|39.9163|116.3972||Forbidden City|Imperial palace complex at the centre of Beijing.|pl=Zakazane Miasto;de=Verbotene Stadt;es=Ciudad Prohibida;fr=Cité interdite;it=Città Proibita;pt=Cidade Proibida
terracotta-army|LANDMARK|CHN|34.3841|109.2785||Terracotta Army|Thousands of life-size clay warriors guarding the first emperor.|pl=Terakotowa Armia;de=Terrakotta-Armee;es=Ejército de terracota;fr=Armée de terre cuite;it=Esercito di terracotta;pt=Exército de Terracota
potala-palace|LANDMARK|CHN|29.6578|91.1175||Potala Palace|Tibetan palace-fortress high above Lhasa.|pl=Pałac Potala;de=Potala-Palast;es=Palacio de Potala;fr=Palais du Potala;it=Palazzo del Potala;pt=Palácio de Potala
bund-shanghai|LANDMARK|CHN|31.2400|121.4900||The Bund, Shanghai|Colonial-era waterfront facing the Pudong skyline.|pl=Bund w Szanghaju;de=Bund in Shanghai;es=El Bund de Shanghái;fr=Le Bund de Shanghai;it=Il Bund di Shanghai;pt=O Bund de Xangai
fushimi-inari|LANDMARK|JPN|34.9671|135.7727||Fushimi Inari Shrine|Thousands of vermilion torii gates winding up a sacred hill.|pl=Sanktuarium Fushimi Inari;de=Fushimi-Inari-Schrein;es=Santuario Fushimi Inari;fr=Sanctuaire Fushimi Inari;it=Santuario Fushimi Inari;pt=Santuário Fushimi Inari
kinkaku-ji|LANDMARK|JPN|35.0394|135.7292||Kinkaku-ji, Golden Pavilion|Gold-leafed Zen temple mirrored in a pond in Kyoto.|pl=Kinkaku-ji, Złoty Pawilon;de=Kinkaku-ji, Goldener Pavillon;es=Kinkaku-ji, Pabellón Dorado;fr=Kinkaku-ji, Pavillon d'or;it=Kinkaku-ji, Padiglione d'oro;pt=Kinkaku-ji, Pavilhão Dourado
itsukushima-shrine|LANDMARK|JPN|34.2959|132.3198||Itsukushima Shrine|Shrine with a floating torii gate off Miyajima island.|pl=Sanktuarium Itsukushima;de=Itsukushima-Schrein;es=Santuario de Itsukushima;fr=Sanctuaire d'Itsukushima;it=Santuario di Itsukushima;pt=Santuário de Itsukushima
himeji-castle|LANDMARK|JPN|34.8394|134.6939||Himeji Castle|Brilliant white feudal castle and a masterpiece of Japanese fortification.|pl=Zamek Himeji;de=Burg Himeji;es=Castillo de Himeji;fr=Château de Himeji;it=Castello di Himeji;pt=Castelo de Himeji
senso-ji|LANDMARK|JPN|35.7148|139.7967||Sensō-ji|Tokyo's oldest temple, entered through the Kaminarimon gate.|pl=Sensō-ji;de=Sensō-ji;es=Sensō-ji;fr=Sensō-ji;it=Sensō-ji;pt=Sensō-ji
gyeongbokgung|LANDMARK|KOR|37.5796|126.9770||Gyeongbokgung Palace|Grand Joseon royal palace in Seoul.|pl=Pałac Gyeongbokgung;de=Gyeongbokgung-Palast;es=Palacio Gyeongbokgung;fr=Palais Gyeongbokgung;it=Palazzo Gyeongbokgung;pt=Palácio Gyeongbokgung
sydney-opera-house|LANDMARK|AUS|-33.8568|151.2153||Sydney Opera House|Sail-roofed performing arts centre on Sydney Harbour.|pl=Opera w Sydney;de=Sydney Opera House;es=Ópera de Sídney;fr=Opéra de Sydney;it=Opera House di Sydney;pt=Ópera de Sydney
sydney-harbour-bridge|LANDMARK|AUS|-33.8523|151.2108||Sydney Harbour Bridge|Steel arch bridge, nicknamed the Coathanger.|pl=Most Sydney Harbour Bridge;de=Sydney Harbour Bridge;es=Puente de la bahía de Sídney;fr=Sydney Harbour Bridge;it=Sydney Harbour Bridge;pt=Ponte da Baía de Sydney
uluru|LANDMARK|AUS|-25.3444|131.0369|863|Uluru|Sacred red sandstone monolith in Australia's Red Centre.|pl=Uluru;de=Uluru;es=Uluru;fr=Uluru;it=Uluru;pt=Uluru
great-barrier-reef|LANDMARK|AUS|-18.2871|147.6992||Great Barrier Reef|World's largest coral reef system off Queensland.|pl=Wielka Rafa Koralowa;de=Great Barrier Reef;es=Gran Barrera de Coral;fr=Grande Barrière de corail;it=Grande Barriera Corallina;pt=Grande Barreira de Corais
milford-sound|LANDMARK|NZL|-44.6414|167.8974||Milford Sound|Fiord of sheer cliffs and waterfalls in Fiordland.
hobbiton|LANDMARK|NZL|-37.8721|175.6833||Hobbiton Movie Set|Rolling farmland village built for the Middle-earth films.
statue-of-liberty|LANDMARK|USA|40.6892|-74.0445||Statue of Liberty|Copper statue welcoming arrivals to New York Harbor.|pl=Statua Wolności;de=Freiheitsstatue;es=Estatua de la Libertad;fr=Statue de la Liberté;it=Statua della Libertà;pt=Estátua da Liberdade
golden-gate-bridge|LANDMARK|USA|37.8199|-122.4783||Golden Gate Bridge|Orange suspension bridge across the San Francisco strait.|pl=Most Golden Gate;de=Golden Gate Bridge;es=Puente Golden Gate;fr=Pont du Golden Gate;it=Golden Gate Bridge;pt=Ponte Golden Gate
mount-rushmore|LANDMARK|USA|43.8791|-103.4591||Mount Rushmore|Presidential portraits carved into the Black Hills granite.|pl=Góra Rushmore;de=Mount Rushmore;es=Monte Rushmore;fr=Mont Rushmore;it=Monte Rushmore;pt=Monte Rushmore
times-square|LANDMARK|USA|40.758|-73.9855||Times Square|Neon-lit Manhattan crossroads.|pl=Times Square;de=Times Square;es=Times Square;fr=Times Square;it=Times Square;pt=Times Square
white-house|LANDMARK|USA|38.8977|-77.0365||The White House|Official residence of the U.S. president in Washington, D.C.|pl=Biały Dom;de=Weißes Haus;es=Casa Blanca;fr=Maison-Blanche;it=Casa Bianca;pt=Casa Branca
lincoln-memorial|LANDMARK|USA|38.8893|-77.0502||Lincoln Memorial|Neoclassical memorial at the end of the National Mall.|pl=Pomnik Lincolna;de=Lincoln Memorial;es=Monumento a Lincoln;fr=Mémorial Lincoln;it=Lincoln Memorial;pt=Memorial Lincoln
space-needle|LANDMARK|USA|47.6205|-122.3493||Space Needle|Observation tower and symbol of Seattle.|pl=Space Needle;de=Space Needle;es=Space Needle;fr=Space Needle;it=Space Needle;pt=Space Needle
hollywood-sign|LANDMARK|USA|34.1341|-118.3215||Hollywood Sign|Giant white letters on Mount Lee above Los Angeles.|pl=Napis Hollywood;de=Hollywood-Schriftzug;es=Letrero de Hollywood;fr=Panneau Hollywood;it=Scritta Hollywood;pt=Letreiro de Hollywood
alcatraz|LANDMARK|USA|37.8267|-122.423||Alcatraz Island|Former island prison in San Francisco Bay.|pl=Alcatraz;de=Alcatraz;es=Alcatraz;fr=Alcatraz;it=Alcatraz;pt=Alcatraz
cn-tower|LANDMARK|CAN|43.6426|-79.3871||CN Tower|Needle-like communications tower dominating Toronto.|pl=CN Tower;de=CN Tower;es=Torre CN;fr=Tour CN;it=CN Tower;pt=Torre CN
chichen-itza|LANDMARK|MEX|20.6843|-88.5678||Chichén Itzá|Maya city dominated by the stepped pyramid of Kukulcán.|pl=Chichén Itzá;de=Chichén Itzá;es=Chichén Itzá;fr=Chichén Itzá;it=Chichén Itzá;pt=Chichén Itzá
teotihuacan|LANDMARK|MEX|19.6925|-98.8438||Teotihuacan|Ancient city of the Pyramids of the Sun and Moon.|pl=Teotihuacán;de=Teotihuacán;es=Teotihuacán;fr=Teotihuacán;it=Teotihuacán;pt=Teotihuacán
tikal|LANDMARK|GTM|17.222|-89.6237||Tikal|Maya temple-pyramids rising from the Guatemalan rainforest.|pl=Tikal;de=Tikal;es=Tikal;fr=Tikal;it=Tikal;pt=Tikal
christ-the-redeemer|LANDMARK|BRA|-22.9519|-43.2105|710|Christ the Redeemer|Art Deco statue of Christ above Rio de Janeiro.|pl=Chrystus Odkupiciel;de=Christusstatue;es=Cristo Redentor;fr=Christ Rédempteur;it=Cristo Redentore;pt=Cristo Redentor
sugarloaf-mountain|PEAK|BRA|-22.9486|-43.1566|396|Sugarloaf Mountain|Granite peak with cable cars above Guanabara Bay.|pl=Głowa Cukru;de=Zuckerhut;es=Pan de Azúcar;fr=Pain de Sucre;it=Pan di Zucchero;pt=Pão de Açúcar
easter-island-moai|LANDMARK|CHL|-27.1258|-109.2869||Easter Island Moai|Monolithic statues of the Rapa Nui people.|pl=Moai z Wyspy Wielkanocnej;de=Moai der Osterinsel;es=Moáis de Isla de Pascua;fr=Moaï de l'île de Pâques;it=Moai dell'isola di Pasqua;pt=Moais da Ilha de Páscoa
salar-de-uyuni|LANDMARK|BOL|-20.1338|-67.4891||Salar de Uyuni|Earth's largest salt flat, a mirror in the wet season.|pl=Salar de Uyuni;de=Salar de Uyuni;es=Salar de Uyuni;fr=Salar d'Uyuni;it=Salar de Uyuni;pt=Salar de Uyuni
nazca-lines|LANDMARK|PER|-14.739|-75.13||Nazca Lines|Giant geoglyphs etched into the Peruvian desert.|pl=Linie z Nazca;de=Nazca-Linien;es=Líneas de Nazca;fr=Lignes de Nazca;it=Linee di Nazca;pt=Linhas de Nazca
lake-titicaca|LANDMARK|PER,BOL|-15.8402|-69.3|3812|Lake Titicaca|High-altitude lake shared by Peru and Bolivia.|pl=Jezioro Titicaca;de=Titicacasee;es=Lago Titicaca;fr=Lac Titicaca;it=Lago Titicaca;pt=Lago Titicaca
cartagena-old-town|LANDMARK|COL|10.4236|-75.5513||Cartagena Walled City|Colourful colonial port behind massive stone ramparts.|pl=Stare Miasto w Cartagenie;de=Altstadt von Cartagena;es=Ciudad amurallada de Cartagena;fr=Ville fortifiée de Carthagène;it=Città murata di Cartagena;pt=Cidade Murada de Cartagena
pyramids-of-meroe|LANDMARK|SDN|16.9386|33.7486||Pyramids of Meroë|Steep Nubian pyramids of the Kushite kings.|pl=Piramidy w Meroe;de=Pyramiden von Meroe;es=Pirámides de Meroe;fr=Pyramides de Méroé;it=Piramidi di Meroe;pt=Pirâmides de Méroe
lalibela|LANDMARK|ETH|12.0319|39.0472||Lalibela Rock Churches|Medieval churches hewn from solid volcanic rock.|pl=Kościoły skalne w Lalibeli;de=Felsenkirchen von Lalibela;es=Iglesias de Lalibela;fr=Églises de Lalibela;it=Chiese di Lalibela;pt=Igrejas de Lalibela
great-mosque-djenne|LANDMARK|MLI|13.9054|-4.5556||Great Mosque of Djenné|Largest mud-brick building on Earth.|pl=Wielki Meczet w Djenné;de=Große Moschee von Djenné;es=Gran Mezquita de Yenné;fr=Grande Mosquée de Djenné;it=Grande Moschea di Djenné;pt=Grande Mesquita de Djenné
table-mountain|PEAK|ZAF|-33.9628|18.4098|1086|Table Mountain|Flat-topped mountain overlooking Cape Town.|pl=Góra Stołowa;de=Tafelberg;es=Montaña de la Mesa;fr=Montagne de la Table;it=Montagna della Tavola;pt=Montanha da Mesa
robben-island|LANDMARK|ZAF|-33.8067|18.3667||Robben Island|Prison island where Nelson Mandela was held.|pl=Wyspa Robben;de=Robben Island;es=Isla Robben;fr=Robben Island;it=Robben Island;pt=Ilha Robben
hassan-ii-mosque|LANDMARK|MAR|33.6086|-7.6327||Hassan II Mosque|Oceanfront mosque in Casablanca with a soaring minaret and Moroccan craftsmanship.|pl=Meczet Hasana II;de=Hassan-II.-Moschee;es=Mezquita Hassan II;fr=Mosquée Hassan II;it=Moschea di Hassan II;pt=Mesquita Hassan II
jemaa-el-fnaa|LANDMARK|MAR|31.6258|-7.9891||Jemaa el-Fnaa|Marrakesh's bustling main square and night market.|pl=Plac Dżamaa al-Fina;de=Djemaa el-Fna;es=Plaza Jemaa el-Fna;fr=Place Jemaa el-Fna;it=Piazza Jemaa el-Fna;pt=Praça Jemaa el-Fna
carthage|LANDMARK|TUN|36.8528|10.3233||Ruins of Carthage|Punic and Roman remains beside the Gulf of Tunis.|pl=Ruiny Kartaginy;de=Ruinen von Karthago;es=Ruinas de Cartago;fr=Ruines de Carthage;it=Rovine di Cartagine;pt=Ruínas de Cartago
fatehpur-sikri|LANDMARK|IND|27.0940|77.6679||Fatehpur Sikri|Red sandstone Mughal capital abandoned after a few years.|pl=Fatehpur Sikri;de=Fatehpur Sikri;es=Fatehpur Sikri;fr=Fatehpur Sikri;it=Fatehpur Sikri;pt=Fatehpur Sikri
amber-fort|LANDMARK|IND|26.9855|75.8513||Amber Fort|Hilltop Rajput palace-fort near Jaipur.|pl=Fort Amber;de=Amber-Fort;es=Fuerte Amber;fr=Fort d'Amber;it=Forte Amber;pt=Forte Amber
golden-temple-amritsar|LANDMARK|IND|31.62|74.8765||Golden Temple, Amritsar|Gilded Sikh gurdwara ringed by a sacred pool.|pl=Złota Świątynia w Amritsarze;de=Goldener Tempel von Amritsar;es=Templo Dorado de Amritsar;fr=Temple d'Or d'Amritsar;it=Tempio d'Oro di Amritsar;pt=Templo Dourado de Amritsar
varanasi-ghats|LANDMARK|IND|25.3109|83.0107||Varanasi Ghats|Stepped riverbanks of the Ganges in one of the oldest cities.|pl=Ghaty w Waranasi;de=Ghats von Varanasi;es=Ghats de Benarés;fr=Ghats de Bénarès;it=Ghat di Varanasi;pt=Ghats de Varanasi
sigiriya|LANDMARK|LKA|7.957|80.7603|370|Sigiriya|Fifth-century rock fortress rising from the Sri Lankan jungle.|pl=Sigirija;de=Sigiriya;es=Sigiriya;fr=Sigirîya;it=Sigiriya;pt=Sigiriya
tiger-nest-monastery|LANDMARK|BTN|27.4917|89.3636|3120|Tiger's Nest Monastery|Cliffside Buddhist monastery above the Paro valley.|pl=Klasztor Tygrysie Gniazdo;de=Tigernest-Kloster;es=Monasterio del Nido del Tigre;fr=Monastère du Nid du Tigre;it=Monastero del Nido della Tigre;pt=Mosteiro do Ninho do Tigre
registan-samarkand|LANDMARK|UZB|39.6547|66.9758||Registan, Samarkand|Plaza framed by three tile-covered madrasas.|pl=Registan w Samarkandzie;de=Registan in Samarkand;es=Plaza Registán de Samarcanda;fr=Place du Registan de Samarcande;it=Registan di Samarcanda;pt=Praça Registan de Samarcanda
persepolis|LANDMARK|IRN|29.9352|52.8916||Persepolis|Ceremonial capital of the Achaemenid Persian Empire.|pl=Persepolis;de=Persepolis;es=Persépolis;fr=Persépolis;it=Persepoli;pt=Persépolis
dead-sea|LANDMARK|JOR,ISR,PSE|31.559|35.4732|-430|Dead Sea|Hypersaline lake whose shores lie far below sea level.|pl=Morze Martwe;de=Totes Meer;es=Mar Muerto;fr=Mer Morte;it=Mar Morto;pt=Mar Morto
wadi-rum|LANDMARK|JOR|29.5764|35.4209||Wadi Rum|Sandstone and granite desert valley known as the Valley of the Moon.|pl=Wadi Rum;de=Wadi Rum;es=Wadi Rum;fr=Wadi Rum;it=Wadi Rum;pt=Wadi Rum
ajanta-caves|LANDMARK|IND|20.5519|75.7033||Ajanta Caves|Rock-cut Buddhist cave temples with ancient murals.|pl=Jaskinie Adźanty;de=Ajanta-Höhlen;es=Cuevas de Ajanta;fr=Grottes d'Ajanta;it=Grotte di Ajanta;pt=Cavernas de Ajanta
""".strip().splitlines()

ISLANDS = """
santorini|ISLAND|GRC|36.3932|25.4615||Santorini|Volcanic Aegean island ringed by a flooded caldera.|pl=Santorini;de=Santorin;es=Santorini;fr=Santorin;it=Santorini;pt=Santorini
crete|ISLAND|GRC|35.2401|24.8093||Crete|Greece's largest island, cradle of the Minoan civilisation.|pl=Kreta;de=Kreta;es=Creta;fr=Crète;it=Creta;pt=Creta
sicily|ISLAND|ITA|37.5999|14.0154||Sicily|Mediterranean's largest island with Etna and Greek temples.|pl=Sycylia;de=Sizilien;es=Sicilia;fr=Sicile;it=Sicilia;pt=Sicília
sardinia|ISLAND|ITA|40.1209|9.0129||Sardinia|Granite coves, nuraghe towers and turquoise beaches.|pl=Sardynia;de=Sardinien;es=Cerdeña;fr=Sardaigne;it=Sardegna;pt=Sardenha
corsica|ISLAND|FRA|42.0396|9.0129||Corsica|Mountainous Mediterranean island of wild coastline.|pl=Korsyka;de=Korsika;es=Córcega;fr=Corse;it=Corsica;pt=Córsega
mallorca|ISLAND|ESP|39.6953|3.0176||Mallorca|Largest Balearic island of coves and Tramuntana peaks.|pl=Majorka;de=Mallorca;es=Mallorca;fr=Majorque;it=Maiorca;pt=Maiorca
tenerife|ISLAND|ESP|28.2916|-16.6291||Tenerife|Canary island crowned by the volcano Teide.|pl=Teneryfa;de=Teneriffa;es=Tenerife;fr=Ténérife;it=Tenerife;pt=Tenerife
madeira|ISLAND|PRT|32.7607|-16.9595||Madeira|Subtropical Atlantic island of levadas and flower gardens.|pl=Madera;de=Madeira;es=Madeira;fr=Madère;it=Madera;pt=Madeira
azores-sao-miguel|ISLAND|PRT|37.7412|-25.6756||São Miguel, Azores|Green volcanic island of crater lakes and hot springs.|pl=São Miguel, Azory;de=São Miguel, Azoren;es=São Miguel, Azores;fr=São Miguel, Açores;it=São Miguel, Azzorre;pt=São Miguel, Açores
malta|ISLAND|MLT|35.9375|14.3754||Malta|Limestone archipelago of fortified harbours and temples.
cyprus|ISLAND|CYP|35.1264|33.4299||Cyprus|Eastern Mediterranean island of ancient ruins and beaches.|pl=Cypr;de=Zypern;es=Chipre;fr=Chypre;it=Cipro;pt=Chipre
iceland|ISLAND|ISL|64.9631|-19.0208||Iceland|Volcanic island of glaciers, geysers and the northern lights.|pl=Islandia;de=Island;es=Islandia;fr=Islande;it=Islanda;pt=Islândia
faroe-islands|ISLAND|FRO|61.8926|-6.9118||Faroe Islands|Windswept North Atlantic archipelago of grass-roofed villages.|pl=Wyspy Owcze;de=Färöer;es=Islas Feroe;fr=Îles Féroé;it=Isole Fær Øer;pt=Ilhas Faroé
lofoten|ISLAND|NOR|68.2|13.9||Lofoten|Arctic archipelago of jagged peaks and red fishing huts.
svalbard|ISLAND|SJM|78.2232|15.6267||Svalbard|High-Arctic archipelago of glaciers, polar bears and midnight sun.|pl=Svalbard;de=Spitzbergen;es=Svalbard;fr=Svalbard;it=Svalbard;pt=Svalbard
greenland|ISLAND|GRL|72.0|-40.0||Greenland|World's largest island, mostly covered by an ice sheet.|pl=Grenlandia;de=Grönland;es=Groenlandia;fr=Groenland;it=Groenlandia;pt=Gronelândia
gotland|ISLAND|SWE|57.4684|18.4867||Gotland|Medieval Hanseatic town of Visby and limestone cliffs.
rugen|ISLAND|DEU|54.4167|13.4167||Rügen|Germany's largest island with chalk cliffs and seaside resorts.|pl=Rugia;de=Rügen;es=Rügen;fr=Rügen;it=Rügen;pt=Rügen
skye|ISLAND|GBR|57.2736|-6.2155||Isle of Skye|Scottish island of the Cuillin peaks and fairy pools.|pl=Wyspa Skye;de=Isle of Skye;es=Isla de Skye;fr=Île de Skye;it=Isola di Skye;pt=Ilha de Skye
bali|ISLAND|IDN|-8.4095|115.1889||Bali|Indonesian island of rice terraces, temples and surf.|pl=Bali;de=Bali;es=Bali;fr=Bali;it=Bali;pt=Bali
komodo|ISLAND|IDN|-8.5586|119.4883||Komodo Island|Home of the Komodo dragon.|pl=Wyspa Komodo;de=Komodo;es=Isla de Komodo;fr=Île de Komodo;it=Isola di Komodo;pt=Ilha de Komodo
phuket|ISLAND|THA|7.8804|98.3923||Phuket|Thailand's largest island of beaches and Andaman Sea bays.
koh-phi-phi|ISLAND|THA|7.7407|98.7784||Phi Phi Islands|Limestone islands with lagoons and sheer cliffs.|pl=Wyspy Phi Phi;de=Phi-Phi-Inseln;es=Islas Phi Phi;fr=Îles Phi Phi;it=Isole Phi Phi;pt=Ilhas Phi Phi
palawan|ISLAND|PHL|9.8349|118.7384||Palawan|Philippine island of hidden lagoons and underground river.
borneo|ISLAND|IDN,MYS,BRN|0.9619|114.5548||Borneo|Rainforest island shared by three countries, home of orangutans.|pl=Borneo;de=Borneo;es=Borneo;fr=Bornéo;it=Borneo;pt=Bornéu
sri-lanka|ISLAND|LKA|7.8731|80.7718||Sri Lanka|Teardrop island of tea hills, ruins and coastal beaches.|pl=Sri Lanka;de=Sri Lanka;es=Sri Lanka;fr=Sri Lanka;it=Sri Lanka;pt=Sri Lanka
maldives-male-atoll|ISLAND|MDV|4.1755|73.5093||Maldives|Chain of low coral atolls and overwater villas in the Indian Ocean.|pl=Malediwy;de=Malediven;es=Maldivas;fr=Maldives;it=Maldive;pt=Maldivas
zanzibar|ISLAND|TZA|-6.1659|39.2026||Zanzibar|Spice island with Stone Town and white-sand beaches.
madagascar|ISLAND|MDG|-18.7669|46.8691||Madagascar|Fourth-largest island, with species found nowhere else.|pl=Madagaskar;de=Madagaskar;es=Madagascar;fr=Madagascar;it=Madagascar;pt=Madagáscar
mauritius|ISLAND|MUS|-20.3484|57.5522||Mauritius|Indian Ocean island of lagoons and volcanic peaks.|pl=Mauritius;de=Mauritius;es=Mauricio;fr=Maurice;it=Mauritius;pt=Maurício
seychelles-la-digue|ISLAND|SYC|-4.3639|55.8394||La Digue, Seychelles|Granite boulders and pink-sand beaches.|pl=La Digue, Seszele;de=La Digue, Seychellen;es=La Digue, Seychelles;fr=La Digue, Seychelles;it=La Digue, Seychelles;pt=La Digue, Seicheles
bora-bora|ISLAND|PYF|-16.5004|-151.7415||Bora Bora|Volcanic lagoon island ringed by a coral reef.
tahiti|ISLAND|PYF|-17.6509|-149.4260||Tahiti|Largest island of French Polynesia.|pl=Tahiti;de=Tahiti;es=Tahití;fr=Tahiti;it=Tahiti;pt=Taiti
hawaii-big-island|ISLAND|USA|19.5429|-155.6659||Hawai'i Island|Volcanic Big Island of Mauna Kea and Kīlauea.|pl=Hawaje (Wyspa Hawaiʻi);de=Hawaiʻi (Big Island);es=Isla de Hawái;fr=Île d'Hawaï;it=Isola di Hawaii;pt=Ilha do Havaí
oahu|ISLAND|USA|21.4389|-158.0001||Oʻahu|Hawaiian island home to Honolulu and Waikīkī.
galapagos-santa-cruz|ISLAND|ECU|-0.6254|-90.3481||Galápagos Islands|Volcanic archipelago of Darwin's finches and giant tortoises.|pl=Wyspy Galapagos;de=Galápagos-Inseln;es=Islas Galápagos;fr=Îles Galápagos;it=Isole Galápagos;pt=Ilhas Galápagos
easter-island|ISLAND|CHL|-27.1127|-109.3497||Easter Island|Remote Pacific island of the Rapa Nui and their moai.|pl=Wyspa Wielkanocna;de=Osterinsel;es=Isla de Pascua;fr=Île de Pâques;it=Isola di Pasqua;pt=Ilha de Páscoa
tierra-del-fuego|ISLAND|ARG,CHL|-54.0|-68.5||Tierra del Fuego|Southernmost inhabited archipelago at the edge of the Americas.|pl=Ziemia Ognista;de=Feuerland;es=Tierra del Fuego;fr=Terre de Feu;it=Terra del Fuoco;pt=Terra do Fogo
cuba|ISLAND|CUB|21.5218|-77.7812||Cuba|Largest Caribbean island of colonial towns and tobacco valleys.|pl=Kuba
jamaica|ISLAND|JAM|18.1096|-77.2975||Jamaica|Caribbean island of reggae, blue mountains and waterfalls.|pl=Jamajka;de=Jamaika;es=Jamaica;fr=Jamaïque;it=Giamaica;pt=Jamaica
saint-lucia|ISLAND|LCA|13.9094|-60.9789||Saint Lucia|Volcanic island crowned by the twin Pitons.|pl=Saint Lucia;de=St. Lucia;es=Santa Lucía;fr=Sainte-Lucie;it=Santa Lucia;pt=Santa Lúcia
newfoundland|ISLAND|CAN|48.9|-56.0||Newfoundland|Rugged North Atlantic island of icebergs and Viking sites.|pl=Nowa Fundlandia;de=Neufundland;es=Terranova;fr=Terre-Neuve;it=Terranova;pt=Terra Nova
hokkaido|ISLAND|JPN|43.2203|142.8635||Hokkaido|Japan's northern island of powder snow and volcanic parks.|pl=Hokkaido;de=Hokkaidō;es=Hokkaido;fr=Hokkaido;it=Hokkaido;pt=Hokkaido
okinawa|ISLAND|JPN|26.5013|127.9454||Okinawa|Subtropical Ryukyu island of coral reefs and castles.
jeju|ISLAND|KOR|33.4996|126.5312||Jeju|Volcanic Korean island with Hallasan and lava tubes.
tasmania|ISLAND|AUS|-42.0409|146.8087||Tasmania|Island state of wilderness, Cradle Mountain and Bruny.|pl=Tasmania;de=Tasmanien;es=Tasmania;fr=Tasmanie;it=Tasmania;pt=Tasmânia
south-island-nz|ISLAND|NZL|-43.7|170.9||South Island, New Zealand|Southern Alps, glaciers and fiords.|pl=Wyspa Południowa (Nowa Zelandia);de=Südinsel (Neuseeland);es=Isla Sur (Nueva Zelanda);fr=Île du Sud (Nouvelle-Zélande);it=Isola del Sud (Nuova Zelanda);pt=Ilha Sul (Nova Zelândia)
fiji-viti-levu|ISLAND|FJI|-17.7134|178.065||Viti Levu|Main island of Fiji with highlands and coral coast.
tonga-tongatapu|ISLAND|TON|-21.1789|-175.1982||Tongatapu|Low coral island that is the kingdom of Tonga's heart.
""".strip().splitlines()

PARKS = """
yellowstone|PARK|USA|44.428|-110.5885||Yellowstone National Park|World's first national park of geysers, hot springs and bison.|pl=Park Narodowy Yellowstone;de=Yellowstone-Nationalpark;es=Parque nacional de Yellowstone;fr=Parc national de Yellowstone;it=Parco nazionale di Yellowstone;pt=Parque Nacional de Yellowstone
yosemite|PARK|USA|37.8651|-119.5383||Yosemite National Park|Granite cliffs, giant sequoias and waterfalls in the Sierra Nevada.|pl=Park Narodowy Yosemite;de=Yosemite-Nationalpark;es=Parque nacional de Yosemite;fr=Parc national de Yosemite;it=Parco nazionale di Yosemite;pt=Parque Nacional de Yosemite
zion|PARK|USA|37.2982|-113.0263||Zion National Park|Sandstone canyon of Angels Landing and the Narrows.|pl=Park Narodowy Zion;de=Zion-Nationalpark;es=Parque nacional de Zion;fr=Parc national de Zion;it=Parco nazionale di Zion;pt=Parque Nacional de Zion
glacier-national-park|PARK|USA|48.7596|-113.787||Glacier National Park|Alpine peaks and lakes on the Montana-Canada border.|pl=Park Narodowy Glacier;de=Glacier-Nationalpark;es=Parque nacional Glacier;fr=Parc national des Glaciers;it=Parco nazionale Glacier;pt=Parque Nacional Glacier
everglades|PARK|USA|25.2866|-80.8987||Everglades National Park|Subtropical wetland of alligators and mangroves.|pl=Park Narodowy Everglades;de=Everglades-Nationalpark;es=Parque nacional de los Everglades;fr=Parc national des Everglades;it=Parco nazionale delle Everglades;pt=Parque Nacional de Everglades
denali-national-park|PARK|USA|63.1148|-151.1926||Denali National Park|Vast Alaskan wilderness around North America's tallest peak.|pl=Park Narodowy Denali;de=Denali-Nationalpark;es=Parque nacional Denali;fr=Parc national Denali;it=Parco nazionale del Denali;pt=Parque Nacional Denali
arches|PARK|USA|38.7331|-109.5925||Arches National Park|More than 2,000 natural sandstone arches in Utah.|pl=Park Narodowy Arches;de=Arches-Nationalpark;es=Parque nacional Arches;fr=Parc national des Arches;it=Parco nazionale degli Archi;pt=Parque Nacional Arches
banff|PARK|CAN|51.4968|-115.9281||Banff National Park|Canada's oldest national park in the Rocky Mountains.|pl=Park Narodowy Banff;de=Banff-Nationalpark;es=Parque nacional Banff;fr=Parc national Banff;it=Parco nazionale di Banff;pt=Parque Nacional Banff
jasper|PARK|CAN|52.8734|-117.9543||Jasper National Park|Rocky Mountain park of glaciers and wildlife.|pl=Park Narodowy Jasper;de=Jasper-Nationalpark;es=Parque nacional Jasper;fr=Parc national Jasper;it=Parco nazionale di Jasper;pt=Parque Nacional Jasper
serengeti|PARK|TZA|-2.3333|34.8333||Serengeti National Park|Endless plains famed for the great wildebeest migration.|pl=Park Narodowy Serengeti;de=Serengeti-Nationalpark;es=Parque nacional del Serengueti;fr=Parc national du Serengeti;it=Parco nazionale del Serengeti;pt=Parque Nacional do Serengeti
ngorongoro|PARK|TZA|-3.1618|35.5878||Ngorongoro Crater|Volcanic caldera teeming with wildlife.|pl=Krater Ngorongoro;de=Ngorongoro-Krater;es=Cráter del Ngorongoro;fr=Cratère du Ngorongoro;it=Cratere di Ngorongoro;pt=Cratera de Ngorongoro
masai-mara|PARK|KEN|-1.4061|35.0||Maasai Mara National Reserve|Kenyan savanna reserve of lions and the Mara River crossings.|pl=Rezerwat Masai Mara;de=Masai Mara;es=Reserva nacional de Masái Mara;fr=Réserve nationale du Masai Mara;it=Riserva nazionale del Masai Mara;pt=Reserva Nacional Masai Mara
kruger|PARK|ZAF|-23.9884|31.5547||Kruger National Park|South Africa's flagship Big Five safari park.|pl=Park Narodowy Krugera;de=Krüger-Nationalpark;es=Parque nacional Kruger;fr=Parc national Kruger;it=Parco nazionale Kruger;pt=Parque Nacional Kruger
etosha|PARK|NAM|-18.8556|16.3294||Etosha National Park|Namibian park around a vast salt pan with waterhole wildlife.|pl=Park Narodowy Etosha;de=Etosha-Nationalpark;es=Parque nacional de Etosha;fr=Parc national d'Etosha;it=Parco nazionale di Etosha;pt=Parque Nacional de Etosha
chobe|PARK|BWA|-18.7|25.1667||Chobe National Park|Botswana park of enormous elephant herds along the Chobe River.|pl=Park Narodowy Chobe;de=Chobe-Nationalpark;es=Parque nacional de Chobe;fr=Parc national de Chobé;it=Parco nazionale del Chobe;pt=Parque Nacional de Chobe
okavango-delta|PARK|BWA|-19.2833|22.9||Okavango Delta|Inland delta that floods into a wildlife oasis.|pl=Delta Okawango;de=Okavangodelta;es=Delta del Okavango;fr=Delta de l'Okavango;it=Delta dell'Okavango;pt=Delta do Okavango
virunga|PARK|COD|-1.4833|29.4||Virunga National Park|Africa's oldest park, home to mountain gorillas and volcanoes.|pl=Park Narodowy Wirunga;de=Virunga-Nationalpark;es=Parque nacional de Virunga;fr=Parc national des Virunga;it=Parco nazionale del Virunga;pt=Parque Nacional de Virunga
bwindi|PARK|UGA|-1.0667|29.7||Bwindi Impenetrable National Park|Ancient rainforest sheltering mountain gorillas.|pl=Park Narodowy Bwindi;de=Bwindi-Nationalpark;es=Parque nacional impenetrable de Bwindi;fr=Parc national de Bwindi;it=Parco nazionale di Bwindi;pt=Parque Nacional de Bwindi
amboseli|PARK|KEN|-2.6527|37.2606||Amboseli National Park|Elephants beneath the snows of Kilimanjaro.|pl=Park Narodowy Amboseli;de=Amboseli-Nationalpark;es=Parque nacional de Amboseli;fr=Parc national d'Amboseli;it=Parco nazionale di Amboseli;pt=Parque Nacional de Amboseli
chitwan|PARK|NPL|27.5|84.3333||Chitwan National Park|Nepali jungle of rhinos, elephants and Bengal tigers.|pl=Park Narodowy Chitwan;de=Chitwan-Nationalpark;es=Parque nacional de Chitwan;fr=Parc national de Chitwan;it=Parco nazionale di Chitwan;pt=Parque Nacional de Chitwan
sagarmatha|PARK|NPL|27.9|86.7||Sagarmatha National Park|Himalayan park around Mount Everest and Sherpa villages.|pl=Park Narodowy Sagarmatha;de=Sagarmatha-Nationalpark;es=Parque nacional de Sagarmatha;fr=Parc national de Sagarmatha;it=Parco nazionale del Sagarmatha;pt=Parque Nacional de Sagarmatha
ranthambore|PARK|IND|26.0173|76.5026||Ranthambore National Park|Indian tiger reserve around a ruined fort.|pl=Park Narodowy Ranthambore;de=Ranthambore-Nationalpark;es=Parque nacional de Ranthambore;fr=Parc national de Ranthambore;it=Parco nazionale di Ranthambore;pt=Parque Nacional de Ranthambore
jim-corbett|PARK|IND|29.53|78.77||Jim Corbett National Park|India's oldest national park in the Himalayan foothills.|pl=Park Narodowy Jim Corbett;de=Jim-Corbett-Nationalpark;es=Parque nacional Jim Corbett;fr=Parc national Jim Corbett;it=Parco nazionale Jim Corbett;pt=Parque Nacional Jim Corbett
kakadu|PARK|AUS|-12.8|132.5||Kakadu National Park|Tropical wetlands and Aboriginal rock art in Australia's Top End.|pl=Park Narodowy Kakadu;de=Kakadu-Nationalpark;es=Parque nacional Kakadu;fr=Parc national de Kakadu;it=Parco nazionale di Kakadu;pt=Parque Nacional Kakadu
fiordland|PARK|NZL|-45.4167|167.7167||Fiordland National Park|Glacier-carved fiords and rainforest in New Zealand.|pl=Park Narodowy Fiordland;de=Fiordland-Nationalpark;es=Parque nacional de Fiordland;fr=Parc national du Fiordland;it=Parco nazionale del Fiordland;pt=Parque Nacional de Fiordland
tongariro|PARK|NZL|-39.2|175.6||Tongariro National Park|Volcanic landscape of Mount Ngauruhoe and emerald lakes.|pl=Park Narodowy Tongariro;de=Tongariro-Nationalpark;es=Parque nacional de Tongariro;fr=Parc national de Tongariro;it=Parco nazionale di Tongariro;pt=Parque Nacional de Tongariro
plitvice-lakes|PARK|HRV|44.8654|15.582||Plitvice Lakes National Park|Sixteen terraced lakes linked by waterfalls.|pl=Park Narodowy Jezior Plitwickich;de=Nationalpark Plitvicer Seen;es=Parque nacional de los Lagos de Plitvice;fr=Parc national des lacs de Plitvice;it=Parco nazionale dei Laghi di Plitvice;pt=Parque Nacional dos Lagos de Plitvice
triglav|PARK|SVN|46.3833|13.8333||Triglav National Park|Slovenia's Julian Alps park around Mount Triglav.|pl=Park Narodowy Triglav;de=Triglav-Nationalpark;es=Parque nacional del Triglav;fr=Parc national du Triglav;it=Parco nazionale del Triglav;pt=Parque Nacional de Triglav
tatra|PARK|POL,SVK|49.2333|19.9833||Tatra National Park|Highest range of the Carpathians shared by Poland and Slovakia.|pl=Tatrzański Park Narodowy;de=Tatra-Nationalpark;es=Parque nacional de los Tatras;fr=Parc national des Tatras;it=Parco nazionale dei Tatra;pt=Parque Nacional dos Tatras
bialowieza|PARK|POL,BLR|52.7|23.8667||Białowieża Forest|Primeval lowland forest and home of the European bison.|pl=Puszcza Białowieska;de=Białowieża-Urwald;es=Bosque de Białowieża;fr=Forêt de Białowieża;it=Foresta di Białowieża;pt=Floresta de Białowieża
swiss-national-park|PARK|CHE|46.6667|10.15||Swiss National Park|Switzerland's only national park, a wild Alpine reserve.|pl=Szwajcarski Park Narodowy;de=Schweizerischer Nationalpark;es=Parque nacional suizo;fr=Parc national suisse;it=Parco nazionale svizzero;pt=Parque Nacional Suíço
vatnajokull|PARK|ISL|64.4|-16.8||Vatnajökull National Park|Icelandic national park with Europe's largest ice cap by volume and surrounding volcanoes.|pl=Park Narodowy Vatnajökull;de=Vatnajökull-Nationalpark;es=Parque nacional de Vatnajökull;fr=Parc national du Vatnajökull;it=Parco nazionale del Vatnajökull;pt=Parque Nacional de Vatnajökull
""".strip().splitlines()

PEAKS = """
everest|PEAK|NPL,CHN|27.9881|86.925|8849|Mount Everest|Earth's highest mountain above sea level.|pl=Mount Everest;de=Mount Everest;es=Monte Everest;fr=Mont Everest;it=Monte Everest;pt=Monte Evereste
k2|PEAK|PAK,CHN|35.8825|76.5133|8611|K2|Second-highest mountain on Earth and a notoriously difficult climb.|pl=K2;de=K2;es=K2;fr=K2;it=K2;pt=K2
kangchenjunga|PEAK|NPL,IND|27.7025|88.1475|8586|Kangchenjunga|Third-highest mountain, on the Nepal-India border.|pl=Kanczendzonga;de=Kangchendzönga;es=Kanchenjunga;fr=Kangchenjunga;it=Kangchenjunga;pt=Kangchenjunga
lhotse|PEAK|NPL,CHN|27.9617|86.9333|8516|Lhotse|Fourth-highest mountain, adjacent to Everest.|pl=Lhotse;de=Lhotse;es=Lhotse;fr=Lhotse;it=Lhotse;pt=Lhotse
makalu|PEAK|NPL,CHN|27.8892|87.0883|8485|Makalu|Pyramid-shaped fifth-highest mountain.|pl=Makalu;de=Makalu;es=Makalu;fr=Makalu;it=Makalu;pt=Makalu
cho-oyu|PEAK|NPL,CHN|28.0942|86.6608|8188|Cho Oyu|Sixth-highest peak, the "Turquoise Goddess".|pl=Czo Oju;de=Cho Oyu;es=Cho Oyu;fr=Cho Oyu;it=Cho Oyu;pt=Cho Oyu
annapurna|PEAK|NPL|28.5961|83.8203|8091|Annapurna I|First eight-thousander ever climbed, in central Nepal.|pl=Annapurna;de=Annapurna;es=Annapurna;fr=Annapurna;it=Annapurna;pt=Annapurna
manaslu|PEAK|NPL|28.5497|84.5597|8163|Manaslu|Eighth-highest mountain, the "Mountain of the Spirit".|pl=Manaslu;de=Manaslu;es=Manaslu;fr=Manaslu;it=Manaslu;pt=Manaslu
nanga-parbat|PEAK|PAK|35.2372|74.5894|8126|Nanga Parbat|The "Killer Mountain" rising above the Indus.|pl=Nanga Parbat;de=Nanga Parbat;es=Nanga Parbat;fr=Nanga Parbat;it=Nanga Parbat;pt=Nanga Parbat
kilimanjaro|VOLCANO|TZA|-3.0674|37.3556|5895|Mount Kilimanjaro|Africa's highest mountain, a free-standing dormant volcano.|pl=Kilimandżaro;de=Kilimandscharo;es=Kilimanjaro;fr=Kilimandjaro;it=Kilimangiaro;pt=Quilimanjaro
mount-kenya|PEAK|KEN|-0.1521|37.3084|5199|Mount Kenya|Extinct volcano and Africa's second-highest peak.|pl=Góra Kenia;de=Mount Kenya;es=Monte Kenia;fr=Mont Kenya;it=Monte Kenya;pt=Monte Quénia
aconcagua|PEAK|ARG|-32.6532|-70.0109|6961|Aconcagua|Highest peak in the Americas and the Southern Hemisphere.|pl=Aconcagua;de=Aconcagua;es=Aconcagua;fr=Aconcagua;it=Aconcagua;pt=Aconcágua
denali|PEAK|USA|63.0692|-151.0070|6190|Denali|North America's highest peak, also known as Mount McKinley.|pl=Denali;de=Denali;es=Denali;fr=Denali;it=Denali;pt=Denali
mont-blanc|PEAK|FRA,ITA|45.8326|6.8652|4806|Mont Blanc|Highest peak in the Alps and Western Europe.|pl=Mont Blanc;de=Montblanc;es=Mont Blanc;fr=Mont Blanc;it=Monte Bianco;pt=Monte Branco
elbrus|PEAK|RUS|43.3518|42.4528|5642|Mount Elbrus|Highest peak in Europe, a dormant Caucasus volcano.|pl=Elbrus;de=Elbrus;es=Elbrús;fr=Elbrouz;it=Elbrus;pt=Elbrus
vinson-massif|PEAK|ATA|-78.5254|-85.6161|4892|Vinson Massif|Highest mountain in Antarctica.|pl=Masyw Vinsona;de=Mount Vinson;es=Macizo Vinson;fr=Massif Vinson;it=Massiccio Vinson;pt=Maciço Vinson
puncak-jaya|PEAK|IDN|-4.0833|137.1833|4884|Puncak Jaya|Highest peak in Oceania, in New Guinea's Carstensz range.|pl=Puncak Jaya;de=Puncak Jaya;es=Puncak Jaya;fr=Puncak Jaya;it=Puncak Jaya;pt=Puncak Jaya
mount-cook|PEAK|NZL|-43.5950|170.1418|3724|Aoraki / Mount Cook|New Zealand's highest mountain in the Southern Alps.|pl=Aoraki / Mount Cook;de=Aoraki/Mount Cook;es=Aoraki / Monte Cook;fr=Aoraki / Mont Cook;it=Aoraki / Monte Cook;pt=Aoraki / Monte Cook
matterhorn|PEAK|CHE,ITA|45.9766|7.6585|4478|Matterhorn|Pyramid-shaped Alpine peak straddling the Swiss-Italian border.|pl=Matterhorn;de=Matterhorn;es=Cervino;fr=Cervin;it=Cervino;pt=Matterhorn
eiger|PEAK|CHE|46.5775|8.0053|3967|Eiger|North Face giant of the Bernese Alps.|pl=Eiger;de=Eiger;es=Eiger;fr=Eiger;it=Eiger;pt=Eiger
jungfrau|PEAK|CHE|46.5369|7.9625|4158|Jungfrau|Alpine summit above Europe's highest railway station.|pl=Jungfrau;de=Jungfrau;es=Jungfrau;fr=Jungfrau;it=Jungfrau;pt=Jungfrau
grossglockner|PEAK|AUT|47.0742|12.6944|3798|Grossglockner|Austria's highest mountain.|pl=Grossglockner;de=Großglockner;es=Grossglockner;fr=Grossglockner;it=Grossglockner;pt=Grossglockner
gerlach|PEAK|SVK|49.1647|20.1325|2655|Gerlach Peak|Highest peak of the Tatras and the Carpathians.|pl=Gerlach;de=Gerlach;es=Gerlach;fr=Gerlach;it=Gerlach;pt=Gerlach
rysy|PEAK|POL,SVK|49.1794|20.088|2503|Rysy|Mountain with three summits, including Poland's highest point on the Slovak border.|pl=Rysy;de=Rysy;es=Rysy;fr=Rysy;it=Rysy;pt=Rysy
mount-olympus|PEAK|GRC|40.0856|22.3584|2918|Mount Olympus|Mythical home of the Greek gods and Greece's highest peak.|pl=Olimp;de=Olymp;es=Monte Olimpo;fr=Mont Olympe;it=Monte Olimpo;pt=Monte Olimpo
ben-nevis|PEAK|GBR|56.7969|-5.0036|1345|Ben Nevis|Highest mountain in the British Isles.|pl=Ben Nevis;de=Ben Nevis;es=Ben Nevis;fr=Ben Nevis;it=Ben Nevis;pt=Ben Nevis
fuji|VOLCANO|JPN|35.3608|138.7275|3776|Mount Fuji|Japan's sacred, symmetrical volcano.|pl=Fudżi;de=Fuji;es=Monte Fuji;fr=Mont Fuji;it=Monte Fuji;pt=Monte Fuji
mount-etna|VOLCANO|ITA|37.751|14.9934|3357|Mount Etna|Active volcano towering over the east coast of Sicily.|pl=Etna;de=Ätna;es=Etna;fr=Etna;it=Etna;pt=Etna
vesuvius|VOLCANO|ITA|40.8213|14.4263|1281|Mount Vesuvius|Volcano that buried Pompeii in 79 CE.|pl=Wezuwiusz;de=Vesuv;es=Vesubio;fr=Vésuve;it=Vesuvio;pt=Vesúvio
stromboli|VOLCANO|ITA|38.7893|15.2131|924|Stromboli|Almost continuously erupting island volcano.|pl=Stromboli;de=Stromboli;es=Estrómboli;fr=Stromboli;it=Stromboli;pt=Estrômboli
teide|VOLCANO|ESP|28.2723|-16.6425|3715|Teide|Spain's highest peak, a volcano on Tenerife.|pl=Teide;de=Teide;es=Teide;fr=Teide;it=Teide;pt=Teide
eyjafjallajokull|VOLCANO|ISL|63.6333|-19.6|1651|Eyjafjallajökull|Icelandic ice-capped volcano that halted flights in 2010.|pl=Eyjafjallajökull;de=Eyjafjallajökull;es=Eyjafjallajökull;fr=Eyjafjallajökull;it=Eyjafjallajökull;pt=Eyjafjallajökull
hekla|VOLCANO|ISL|63.9833|-19.7|1490|Hekla|Iceland's famously active "Gateway to Hell".|pl=Hekla;de=Hekla;es=Hekla;fr=Hekla;it=Hekla;pt=Hekla
mount-st-helens|VOLCANO|USA|46.1912|-122.1944|2539|Mount St. Helens|Washington volcano that erupted catastrophically in 1980.|pl=Mount St. Helens;de=Mount St. Helens;es=Monte Santa Helena;fr=Mont Saint Helens;it=Monte Sant'Elena;pt=Monte Santa Helena
mauna-kea|VOLCANO|USA|19.8206|-155.4681|4207|Mauna Kea|Hawaiian volcano, tallest mountain measured from its ocean base.|pl=Mauna Kea;de=Mauna Kea;es=Mauna Kea;fr=Mauna Kea;it=Mauna Kea;pt=Mauna Kea
kilauea|VOLCANO|USA|19.4069|-155.2834|1247|Kīlauea|One of the world's most active shield volcanoes.|pl=Kīlauea;de=Kīlauea;es=Kīlauea;fr=Kīlauea;it=Kīlauea;pt=Kīlauea
popocatepetl|VOLCANO|MEX|19.0225|-98.6278|5393|Popocatépetl|Smoking giant overlooking Mexico City.|pl=Popocatépetl;de=Popocatépetl;es=Popocatépetl;fr=Popocatépetl;it=Popocatépetl;pt=Popocatépetl
cotopaxi|VOLCANO|ECU|-0.6807|-78.4375|5897|Cotopaxi|Perfect-cone active volcano in the Ecuadorian Andes.|pl=Cotopaxi;de=Cotopaxi;es=Cotopaxi;fr=Cotopaxi;it=Cotopaxi;pt=Cotopaxi
mount-bromo|VOLCANO|IDN|-7.9425|112.953|2329|Mount Bromo|Smoking crater inside a vast sand sea in East Java.|pl=Bromo;de=Bromo;es=Monte Bromo;fr=Mont Bromo;it=Monte Bromo;pt=Monte Bromo
krakatoa|VOLCANO|IDN|-6.1021|105.4233|813|Krakatoa|Volcanic island famed for the cataclysmic 1883 eruption.|pl=Krakatau;de=Krakatau;es=Krakatoa;fr=Krakatoa;it=Krakatoa;pt=Krakatoa
mount-erebus|VOLCANO|ATA|-77.5283|167.1531|3794|Mount Erebus|Antarctica's southernmost active volcano with a lava lake.|pl=Erebus;de=Erebus;es=Monte Erebus;fr=Mont Erebus;it=Monte Erebus;pt=Monte Erebus
mount-ararat|VOLCANO|TUR|39.7022|44.2983|5137|Mount Ararat|Snow-capped volcano and traditional resting place of Noah's Ark.|pl=Ararat;de=Ararat;es=Monte Ararat;fr=Mont Ararat;it=Monte Ararat;pt=Monte Ararat
mount-sinai|PEAK|EGY|28.5392|33.9753|2285|Mount Sinai|Sacred Egyptian mountain of biblical tradition.|pl=Góra Synaj;de=Berg Sinai;es=Monte Sinaí;fr=Mont Sinaï;it=Monte Sinai;pt=Monte Sinai
mount-roraima|PEAK|VEN,BRA,GUY|5.1433|-60.7617|2810|Mount Roraima|Table-top mountain with 400-metre cliffs, the "Lost World".|pl=Roraima;de=Roraima;es=Monte Roraima;fr=Mont Roraima;it=Monte Roraima;pt=Monte Roraima
huayna-picchu|PEAK|PER|-13.1583|-72.5458|2720|Huayna Picchu|Steep peak rising behind Machu Picchu.|pl=Huayna Picchu;de=Huayna Picchu;es=Huayna Picchu;fr=Huayna Picchu;it=Huayna Picchu;pt=Huayna Picchu
fitz-roy|PEAK|ARG,CHL|-49.2715|-73.0431|3405|Fitz Roy|Granite needle of Patagonia's Southern Ice Field.|pl=Fitz Roy;de=Fitz Roy;es=Monte Fitz Roy;fr=Mont Fitz Roy;it=Monte Fitz Roy;pt=Monte Fitz Roy
mount-kosciuszko|PEAK|AUS|-36.4559|148.2636|2228|Mount Kosciuszko|Mainland Australia's highest peak.|pl=Góra Kościuszki;de=Mount Kosciuszko;es=Monte Kosciuszko;fr=Mont Kosciuszko;it=Monte Kosciuszko;pt=Monte Kosciuszko
mount-damavand|VOLCANO|IRN|35.9558|52.1097|5610|Mount Damavand|Iran's snow-capped dormant volcano, the highest peak in the Middle East.|pl=Demawend;de=Damavand;es=Damavand;fr=Damavand;it=Damavand;pt=Damavand
dhaulagiri|PEAK|NPL|28.6967|83.4942|8167|Dhaulagiri I|Seventh-highest mountain in the world, in Nepal's Dhaulagiri Himal.|pl=Dhaulagiri I;de=Dhaulagiri I;es=Dhaulagiri I;fr=Dhaulagiri I;it=Dhaulagiri I;pt=Dhaulagiri I
gasherbrum-i|PEAK|PAK,CHN|35.7242|76.6967|8080|Gasherbrum I|Karakoram eight-thousander also known as Hidden Peak.|pl=Gaszerbrum I;de=Gasherbrum I;es=Gasherbrum I;fr=Gasherbrum I;it=Gasherbrum I;pt=Gasherbrum I
broad-peak|PEAK|PAK,CHN|35.8108|76.5683|8051|Broad Peak|Karakoram eight-thousander with a long summit ridge.|pl=Broad Peak;de=Broad Peak;es=Broad Peak;fr=Broad Peak;it=Broad Peak;pt=Broad Peak
gasherbrum-ii|PEAK|PAK,CHN|35.7575|76.6542|8034|Gasherbrum II|Karakoram eight-thousander in the Gasherbrum massif.|pl=Gaszerbrum II;de=Gasherbrum II;es=Gasherbrum II;fr=Gasherbrum II;it=Gasherbrum II;pt=Gasherbrum II
shishapangma|PEAK|CHN|28.3525|85.7792|8027|Shishapangma|Lowest of the classic fourteen eight-thousanders, entirely in Tibet.|pl=Sziszapangma;de=Shishapangma;es=Shishapangma;fr=Shishapangma;it=Shishapangma;pt=Shishapangma
""".strip().splitlines()

WATERFALLS = """
iguazu-falls|WATERFALL|ARG,BRA|-25.6953|-54.4367||Iguazú Falls|Vast semi-circular curtain of waterfalls spanning the Iguazú River gorge.
victoria-falls|WATERFALL|ZMB,ZWE|-17.9243|25.8572||Victoria Falls|Mighty Zambezi River cataract known locally as Mosi-oa-Tunya.
niagara-falls|WATERFALL|CAN,USA|43.0962|-79.0377||Niagara Falls|Three great waterfalls on the US-Canada border.|pl=Wodospad Niagara;de=Niagarafälle;es=Cataratas del Niágara;fr=Chutes du Niagara;it=Cascate del Niagara;pt=Cataratas do Niágara
angel-falls|WATERFALL|VEN|5.9677|-62.5362||Angel Falls|World's tallest uninterrupted waterfall.|pl=Wodospad Angel;de=Salto Ángel;es=Salto Ángel;fr=Chutes Angel;it=Salto Angel;pt=Salto Ângelo
gullfoss|WATERFALL|ISL|64.3271|-20.1199||Gullfoss|Two-tiered "Golden Falls" on Iceland's Golden Circle.|pl=Gullfoss;de=Gullfoss;es=Gullfoss;fr=Gullfoss;it=Gullfoss;pt=Gullfoss
skogafoss|WATERFALL|ISL|63.5321|-19.5114||Skógafoss|Wide Icelandic waterfall with a rainbow in the spray.|pl=Skógafoss;de=Skógafoss;es=Skógafoss;fr=Skógafoss;it=Skógafoss;pt=Skógafoss
detian-falls|WATERFALL|CHN,VNM|22.8586|106.7219||Detian-Ban Gioc Falls|Transboundary tiered falls on the China-Vietnam border.|pl=Wodospady Detian-Ban Gioc;de=Detian-Ban-Gioc-Fälle;es=Cataratas de Detian-Ban Gioc;fr=Chutes de Detian-Ban Gioc;it=Cascate di Detian-Ban Gioc;pt=Cataratas de Detian-Ban Gioc
kuang-si|WATERFALL|LAO|19.7518|101.9879||Kuang Si Falls|Turquoise tiered pools near Luang Prabang.|pl=Wodospady Kuang Si;de=Kuang-Si-Wasserfälle;es=Cataratas Kuang Si;fr=Chutes de Kuang Si;it=Cascate Kuang Si;pt=Cataratas Kuang Si
jog-falls|WATERFALL|IND|14.2294|74.8126||Jog Falls|Tall plunge falls on the Sharavathi River.|pl=Wodospady Jog;de=Jog-Fälle;es=Cataratas Jog;fr=Chutes Jog;it=Cascate Jog;pt=Cataratas Jog
sutherland-falls|WATERFALL|NZL|-44.7727|167.7433||Sutherland Falls|Cascade in Fiordland reached by the Milford Track.|pl=Wodospad Sutherland;de=Sutherland-Fälle;es=Cataratas Sutherland;fr=Chutes Sutherland;it=Cascate Sutherland;pt=Cataratas Sutherland
yosemite-falls|WATERFALL|USA|37.7583|-119.5952||Yosemite Falls|Triple-tiered cascade in Yosemite Valley.|pl=Wodospad Yosemite;de=Yosemite-Fälle;es=Cataratas de Yosemite;fr=Chutes de Yosemite;it=Cascate dello Yosemite;pt=Cataratas de Yosemite
kaieteur-falls|WATERFALL|GUY|5.1747|-59.4811||Kaieteur Falls|Immense single-drop falls in the Guyanese rainforest.|pl=Wodospad Kaieteur;de=Kaieteur-Fälle;es=Cataratas Kaieteur;fr=Chutes Kaieteur;it=Cascate Kaieteur;pt=Cataratas Kaieteur
rhine-falls|WATERFALL|CHE|47.6779|8.6153||Rhine Falls|Europe's largest plain waterfall near Schaffhausen.|pl=Wodospad Renu;de=Rheinfall;es=Cataratas del Rin;fr=Chutes du Rhin;it=Cascate del Reno;pt=Cataratas do Reno
krka-falls|WATERFALL|HRV|43.8089|15.9726||Krka Waterfalls|Travertine cascades along the Krka river.|pl=Wodospady Krka;de=Krka-Wasserfälle;es=Cascadas de Krka;fr=Chutes de Krka;it=Cascate di Krka;pt=Cascatas de Krka
gocta|WATERFALL|PER|-6.0214|-77.8919||Gocta Falls|Cloud-forest waterfall long hidden from outsiders.|pl=Wodospad Gocta;de=Gocta-Wasserfall;es=Catarata de Gocta;fr=Chute de Gocta;it=Cascata di Gocta;pt=Cachoeira de Gocta
blue-nile-falls|WATERFALL|ETH|11.4883|37.5889||Blue Nile Falls|"Smoking Water" cataract in northern Ethiopia.|pl=Wodospad Nilu Błękitnego;de=Tis-Issat-Fälle;es=Cataratas del Nilo Azul;fr=Chutes du Nil Bleu;it=Cascate del Nilo Azzurro;pt=Cataratas do Nilo Azul
""".strip().splitlines()

CAVES = """
fingal-cave|CAVE|GBR|56.4328|-6.3394||Fingal's Cave|Basalt-columned sea cave on the island of Staffa.|pl=Jaskinia Fingala;de=Fingalshöhle;es=Cueva de Fingal;fr=Grotte de Fingal;it=Grotta di Fingal;pt=Gruta de Fingal
blue-grotto|CAVE|ITA|40.5604|14.2008||Blue Grotto, Capri|Sea cave lit by an eerie sapphire glow.|pl=Grota Błękitna;de=Blaue Grotte;es=Gruta Azul;fr=Grotte d'Azur;it=Grotta Azzurra;pt=Gruta Azul
postojna|CAVE|SVN|45.7826|14.2038||Postojna Cave|Slovenian karst cave system with a train ride inside.|pl=Jaskinia Postojna;de=Höhle von Postojna;es=Cueva de Postojna;fr=Grotte de Postojna;it=Grotte di Postumia;pt=Gruta de Postojna
waitomo|CAVE|NZL|-38.2606|175.1033||Waitomo Glowworm Caves|Limestone caves lit by thousands of glowworms.|pl=Jaskinie Waitomo;de=Waitomo-Höhlen;es=Cuevas de Waitomo;fr=Grottes de Waitomo;it=Grotte di Waitomo;pt=Cavernas de Waitomo
son-doong|CAVE|VNM|17.4586|106.2864||Sơn Đoòng Cave|One of the largest caves on Earth, with its own jungle.|pl=Jaskinia Sơn Đoòng;de=Son-Doong-Höhle;es=Cueva de Son Doong;fr=Grotte de Sơn Đoòng;it=Grotta di Sơn Đoòng;pt=Caverna Son Doong
carlsbad-caverns|CAVE|USA|32.1479|-104.5567||Carlsbad Caverns|Immense chambers decorated with stalactites in New Mexico.|pl=Jaskinie Carlsbad;de=Carlsbad-Höhlen;es=Cavernas de Carlsbad;fr=Cavernes de Carlsbad;it=Caverne di Carlsbad;pt=Cavernas de Carlsbad
mammoth-cave|CAVE|USA|37.1862|-86.1005||Mammoth Cave|World's longest known cave system, in Kentucky.|pl=Jaskinia Mamucia;de=Mammoth Cave;es=Cueva del Mamut;fr=Mammoth Cave;it=Mammoth Cave;pt=Caverna Mammoth
cave-of-crystals|CAVE|MEX|27.8514|-105.4983||Cave of the Crystals|Mine cave filled with giant selenite crystals.|pl=Jaskinia Kryształów;de=Kristallhöhle von Naica;es=Cueva de los Cristales;fr=Grotte des Cristaux;it=Grotta dei Cristalli;pt=Caverna dos Cristais
reed-flute-cave|CAVE|CHN|25.3139|110.2736||Reed Flute Cave|Illuminated limestone cave in Guilin.|pl=Jaskinia Fletu Trzcinowego;de=Schilfrohrflötenhöhle;es=Cueva de la Flauta de Caña;fr=Grotte de la flûte de roseau;it=Grotta del Flauto di Canna;pt=Caverna da Flauta de Junco
eisriesenwelt|CAVE|AUT|47.5058|13.1903||Eisriesenwelt|World's largest ice cave, in the Austrian Alps.|pl=Eisriesenwelt;de=Eisriesenwelt;es=Eisriesenwelt;fr=Eisriesenwelt;it=Eisriesenwelt;pt=Eisriesenwelt
skocjan-caves|CAVE|SVN|45.6633|13.9928||Škocjan Caves|Vast underground canyon of the Reka river.|pl=Jaskinie Szkocjańskie;de=Höhlen von Škocjan;es=Cuevas de Škocjan;fr=Grottes de Škocjan;it=Grotte di San Canziano;pt=Cavernas de Škocjan
dachstein-ice-cave|CAVE|AUT|47.5333|13.6167||Dachstein Giant Ice Cave|Frozen caverns beneath the Dachstein massif.|pl=Lodowa Jaskinia Dachstein;de=Dachstein-Rieseneishöhle;es=Cueva de hielo de Dachstein;fr=Grotte glacée de Dachstein;it=Grotta di ghiaccio del Dachstein;pt=Caverna de gelo de Dachstein
""".strip().splitlines()

DESERTS = """
sahara|DESERT|DZA,EGY,LBY,MAR,MRT,MLI,NER,TCD,SDN,TUN,ESH|23.4162|25.6628||Sahara|World's largest hot desert, spanning North Africa.|pl=Sahara;de=Sahara;es=Sáhara;fr=Sahara;it=Sahara;pt=Saara
namib|DESERT|AGO,NAM,ZAF|-24.7|15.2||Namib Desert|Coastal desert of towering red dunes and Sossusvlei.|pl=Pustynia Namib;de=Namib;es=Desierto del Namib;fr=Désert du Namib;it=Deserto del Namib;pt=Deserto do Namibe
atacama|DESERT|CHL|-24.5|-69.25|2400|Atacama Desert|Driest non-polar desert, with salt flats and star-filled skies.|pl=Pustynia Atakama;de=Atacama;es=Desierto de Atacama;fr=Désert d'Atacama;it=Deserto di Atacama;pt=Deserto do Atacama
gobi|DESERT|MNG,CHN|42.5|105.0||Gobi Desert|Cold desert steppe of Mongolia and northern China.|pl=Pustynia Gobi;de=Wüste Gobi;es=Desierto de Gobi;fr=Désert de Gobi;it=Deserto del Gobi;pt=Deserto de Gobi
kalahari|DESERT|BWA,NAM,ZAF|-23.0|22.0||Kalahari Desert|Semi-arid sand basin across southern Africa.|pl=Pustynia Kalahari;de=Kalahari;es=Desierto de Kalahari;fr=Désert du Kalahari;it=Deserto del Kalahari;pt=Deserto do Kalahari
arabian-rub-al-khali|DESERT|SAU,OMN,ARE,YEM|20.0|51.0||Rub' al Khali|The Empty Quarter, the largest continuous sand desert.|pl=Pustynia Rub al-Chali;de=Rub al-Chali;es=Rub al-Jali;fr=Rub al-Khali;it=Rub' al-Khali;pt=Rub al-Khali
thar|DESERT|IND,PAK|27.0|71.0||Thar Desert|Great Indian Desert of dunes and desert forts.|pl=Pustynia Thar;de=Thar;es=Desierto de Thar;fr=Désert du Thar;it=Deserto del Thar;pt=Deserto de Thar
taklamakan|DESERT|CHN|38.5|83.5||Taklamakan Desert|Vast dune sea within the Tarim Basin along the Silk Road.|pl=Takla Makan;de=Taklamakan;es=Taklamakán;fr=Taklamakan;it=Taklamakan;pt=Taklamakan
mojave|DESERT|USA|35.0|-115.5||Mojave Desert|Joshua trees and Death Valley in the American Southwest.|pl=Pustynia Mojave;de=Mojave-Wüste;es=Desierto de Mojave;fr=Désert des Mojaves;it=Deserto del Mojave;pt=Deserto de Mojave
death-valley|DESERT|USA|36.2298|-116.7674|-86|Death Valley|Hottest, driest, lowest national park in North America.|pl=Dolina Śmierci;de=Death Valley;es=Valle de la Muerte;fr=Vallée de la Mort;it=Valle della Morte;pt=Vale da Morte
sonoran|DESERT|USA,MEX|32.5|-112.0||Sonoran Desert|Saguaro-studded desert of Arizona and Mexico.|pl=Pustynia Sonora;de=Sonora-Wüste;es=Desierto de Sonora;fr=Désert de Sonora;it=Deserto di Sonora;pt=Deserto de Sonora
great-victoria-desert|DESERT|AUS|-29.5|127.0||Great Victoria Desert|Remote desert of southern Australia.|pl=Wielka Pustynia Wiktorii;de=Große Victoriawüste;es=Gran Desierto de Victoria;fr=Grand désert de Victoria;it=Grande Deserto Vittoria;pt=Grande Deserto de Vitória
wahiba-sands|DESERT|OMN|22.0|58.8||Wahiba Sands|Orange dunes shaped by the monsoon winds in Oman.|pl=Pustynia Wahiba;de=Wahiba-Sand;es=Arenas de Wahiba;fr=Désert de Wahiba;it=Deserto di Wahiba;pt=Areias de Wahiba
white-desert|DESERT|EGY|27.3|28.1||White Desert|Chalk rock formations shaped like mushrooms and icebergs.|pl=Pustynia Biała;de=Weiße Wüste;es=Desierto Blanco;fr=Désert blanc;it=Deserto Bianco;pt=Deserto Branco
danakil|DESERT|ETH|14.2417|40.3|-125|Danakil Depression|Colourful hot springs and salt flats in the Afar region.|pl=Depresja Danakilu;de=Danakil-Senke;es=Depresión de Danakil;fr=Dépression de Danakil;it=Depressione della Dancalia;pt=Depressão de Danakil
antarctic-polar-desert|DESERT|ATA|-82.0|0.0||Antarctic Polar Desert|Earth's largest desert, a frozen continent.|pl=Pustynia Antarktyczna;de=Antarktische Wüste;es=Desierto antártico;fr=Désert antarctique;it=Deserto antartico;pt=Deserto Antártico
sossusvlei|DESERT|NAM|-24.7333|15.4667||Sossusvlei Dunes|Rust-red dunes rising above a white clay pan.|pl=Wydmy Sossusvlei;de=Dünen von Sossusvlei;es=Dunas de Sossusvlei;fr=Dunes de Sossusvlei;it=Dune di Sossusvlei;pt=Dunas de Sossusvlei
""".strip().splitlines()

DATA = {"world-icons-250": ICONS, "islands": ISLANDS, "national-parks": PARKS,
        "peaks-volcanoes": PEAKS, "waterfalls": WATERFALLS, "caves": CAVES, "deserts": DESERTS}

SET_TEXT = {  # set title/description translations (en is the SETS table)
    "WORLD_ICONS_250": {
        "pl": "Ikony świata", "de": "Welt-Ikonen", "es": "Iconos del mundo", "fr": "Icônes du monde",
        "it": "Icone del mondo", "pt": "Ícones do mundo"},
    "WORLD_ISLANDS": {
        "pl": "Wyspy i archipelagi", "de": "Inseln und Archipele", "es": "Islas y archipiélagos", "fr": "Îles et archipels",
        "it": "Isole e arcipelaghi", "pt": "Ilhas e arquipélagos"},
    "WORLD_NATIONAL_PARKS": {
        "pl": "Parki narodowe i rezerwaty przyrody", "de": "Nationalparks und Naturschutzgebiete", "es": "Parques nacionales y reservas naturales", "fr": "Parcs nationaux et réserves naturelles",
        "it": "Parchi nazionali e riserve naturali", "pt": "Parques nacionais e reservas naturais"},
    "WORLD_PEAKS_VOLCANOES": {
        "pl": "Szczyty i wulkany", "de": "Gipfel und Vulkane", "es": "Cumbres y volcanes",
        "fr": "Sommets et volcans", "it": "Vette e vulcani", "pt": "Picos e vulcões"},
    "WORLD_WATERFALLS": {
        "pl": "Wodospady",
        "de": "Wasserfälle",
        "es": "Cascadas",
        "fr": "Cascades",
        "it": "Cascate",
        "pt": "Cachoeiras",
    },
    "WORLD_CAVES": {
        "pl": "Jaskinie",
        "de": "Höhlen",
        "es": "Cuevas",
        "fr": "Grottes",
        "it": "Grotte",
        "pt": "Cavernas",
    },
    "WORLD_DESERTS": {
        "pl": "Pustynie",
        "de": "Wüsten",
        "es": "Desiertos",
        "fr": "Déserts",
        "it": "Deserti",
        "pt": "Desertos",
    },
    "WORLD_RIVERS_LONGEST_100": {
        "pl": "100 najdłuższych rzek",
        "de": "Die 100 längsten Flüsse",
        "es": "Los 100 ríos más largos",
        "fr": "Les 100 plus longs fleuves",
        "it": "I 100 fiumi più lunghi",
        "pt": "Os 100 rios mais longos",
    },
    "WORLD_RIVERS_BEAUTIFUL": {
        "pl": "Piękne i słynne rzeki",
        "de": "Schöne und berühmte Flüsse",
        "es": "Ríos bellos y famosos",
        "fr": "Beaux fleuves célèbres",
        "it": "Fiumi belli e famosi",
        "pt": "Rios belos e famosos",
    },
    "WORLD_LAKES_LARGEST_100": {
        "pl": "100 największych jezior",
        "de": "Die 100 größten Seen",
        "es": "Los 100 lagos más grandes",
        "fr": "Les 100 plus grands lacs",
        "it": "I 100 laghi più grandi",
        "pt": "Os 100 maiores lagos",
    },
    "WORLD_LAKES_BEAUTIFUL": {
        "pl": "Piękne i słynne jeziora",
        "de": "Schöne und berühmte Seen",
        "es": "Lagos bellos y famosos",
        "fr": "Beaux lacs célèbres",
        "it": "Laghi belli e famosi",
        "pt": "Lagos belos e famosos",
    },
}

SET_DESCRIPTIONS = {
    "WORLD_ICONS_250": {
        "pl": "Miejsca, które zna cały świat: zabytki, świątynie, pałace i cuda natury.",
        "de": "Weltbekannte Sehenswürdigkeiten: Denkmäler, Tempel, Paläste und Naturwunder.",
        "es": "Lugares conocidos en todo el mundo: monumentos, templos, palacios y maravillas naturales.",
        "fr": "Des sites connus dans le monde entier : monuments, temples, palais et merveilles naturelles.",
        "it": "Luoghi conosciuti in tutto il mondo: monumenti, templi, palazzi e meraviglie naturali.",
        "pt": "Lugares conhecidos em todo o mundo: monumentos, templos, palácios e maravilhas naturais."
    },
    "WORLD_ISLANDS": {
        "pl": "Słynne wyspy i archipelagi, od tropikalnych atoli po polarne krańce świata.",
        "de": "Berühmte Inseln und Archipele, von tropischen Atollen bis in die Polarregionen.",
        "es": "Islas y archipiélagos emblemáticos, desde atolones tropicales hasta regiones polares.",
        "fr": "Des îles et archipels emblématiques, des atolls tropicaux aux régions polaires.",
        "it": "Isole e arcipelaghi iconici, dagli atolli tropicali alle regioni polari.",
        "pt": "Ilhas e arquipélagos emblemáticos, dos atóis tropicais às regiões polares."
    },
    "WORLD_NATIONAL_PARKS": {
        "pl": "Chronione krajobrazy i rezerwaty dzikiej przyrody warte podróży.",
        "de": "Geschützte Landschaften und Wildtierreservate, die eine Reise wert sind.",
        "es": "Paisajes protegidos y reservas de fauna que merecen un viaje.",
        "fr": "Des paysages protégés et des réserves de faune qui méritent le voyage.",
        "it": "Paesaggi protetti e riserve faunistiche che meritano un viaggio.",
        "pt": "Paisagens protegidas e reservas de vida selvagem que valem a viagem."
    },
    "WORLD_PEAKS_VOLCANOES": {
        "pl": "Słynne szczyty i wulkany, od Korony Ziemi po aktywne kratery.",
        "de": "Berühmte Gipfel und Vulkane, von den Seven Summits bis zu aktiven Kratern.",
        "es": "Cumbres y volcanes famosos, desde las Siete Cumbres hasta cráteres activos.",
        "fr": "Des sommets et volcans célèbres, des Sept Sommets aux cratères actifs.",
        "it": "Vette e vulcani famosi, dalle Seven Summits ai crateri attivi.",
        "pt": "Picos e vulcões famosos, dos Sete Cumes às crateras ativas."
    },
    "WORLD_WATERFALLS": {
        "pl": "Huczące wodospady: od wielkich kaskad na granicach po ukryte w dżungli.",
        "de": "Tosende Wasserfälle, von riesigen Katarakten an Grenzen bis zu versteckten Dschungelkaskaden.",
        "es": "Saltos estruendosos, de las grandes cataratas fronterizas a las cascadas ocultas en la selva.",
        "fr": "Des chutes grondantes, des géantes frontalières aux cascades cachées dans la jungle.",
        "it": "Cascate fragorose, dalle grandi cateratte di confine a quelle nascoste nella giungla.",
        "pt": "Quedas estrondosas, das grandes cataratas de fronteira às cascatas escondidas na selva.",
    },
    "WORLD_CAVES": {
        "pl": "Podziemne cuda: lodowe sale, kryształowe komory i morskie groty.",
        "de": "Unterirdische Wunder: Eishallen, Kristallkammern und Meeresgrotten.",
        "es": "Maravillas subterráneas: salas de hielo, cámaras de cristal y grutas marinas.",
        "fr": "Merveilles souterraines : salles de glace, chambres de cristal et grottes marines.",
        "it": "Meraviglie sotterranee: sale di ghiaccio, camere di cristallo e grotte marine.",
        "pt": "Maravilhas subterrâneas: salas de gelo, câmaras de cristal e grutas marinhas.",
    },
    "WORLD_DESERTS": {
        "pl": "Wielkie pustynie świata, gorące i lodowe.",
        "de": "Die großen Wüsten der Erde, heiß und eisig.",
        "es": "Los grandes desiertos del mundo, cálidos y helados.",
        "fr": "Les grands déserts du monde, brûlants et glacés.",
        "it": "I grandi deserti del mondo, caldi e ghiacciati.",
        "pt": "Os grandes desertos do mundo, quentes e gelados.",
    },
    "WORLD_RIVERS_LONGEST_100": {
        "pl": "Sto najdłuższych rzek Ziemi. Liczy się pobyt nad rzeką, rejs lub kąpiel.",
        "de": "Die hundert längsten Flüsse der Erde. Es zählt, wer am Ufer war, auf ihnen fuhr oder darin badete.",
        "es": "Los cien ríos más largos de la Tierra. Cuenta estar en la orilla, navegar o bañarse.",
        "fr": "Les cent plus longs fleuves et rivières de la Terre. Être sur la rive, naviguer ou se baigner compte.",
        "it": "I cento fiumi più lunghi della Terra. Conta essere sulla riva, navigarli o farci il bagno.",
        "pt": "Os cem rios mais longos da Terra. Conta estar na margem, navegar ou nadar.",
    },
    "WORLD_RIVERS_BEAUTIFUL": {
        "pl": "Rzeki słynne z krajobrazów i miast, bez względu na długość.",
        "de": "Flüsse, berühmt für ihre Landschaft oder ihre Städte, egal wie lang.",
        "es": "Ríos célebres por su paisaje o sus ciudades, sea cual sea su longitud.",
        "fr": "Des fleuves célèbres pour leurs paysages ou leurs villes, quelle que soit leur longueur.",
        "it": "Fiumi celebri per i paesaggi o le città, qualunque sia la lunghezza.",
        "pt": "Rios célebres pelas paisagens ou pelas cidades, seja qual for o comprimento.",
    },
    "WORLD_LAKES_LARGEST_100": {
        "pl": "Sto największych jezior i sztucznych zbiorników. Liczy się pobyt nad wodą, rejs lub kąpiel.",
        "de": "Die hundert größten Seen und Stauseen. Es zählt, wer am Ufer war, auf ihnen fuhr oder darin badete.",
        "es": "Los cien lagos y embalses más grandes. Cuenta estar en la orilla, navegar o bañarse.",
        "fr": "Les cent plus grands lacs et réservoirs. Être sur la rive, naviguer ou se baigner compte.",
        "it": "I cento laghi e bacini più grandi. Conta essere sulla riva, navigarli o farci il bagno.",
        "pt": "Os cem maiores lagos e albufeiras. Conta estar na margem, navegar ou nadar.",
    },
    "WORLD_LAKES_BEAUTIFUL": {
        "pl": "Jeziora słynne z barwy, położenia lub legend, bez względu na rozmiar.",
        "de": "Seen, berühmt für Farbe, Lage oder Legenden, egal wie groß.",
        "es": "Lagos célebres por su color, su entorno o sus leyendas, sea cual sea su tamaño.",
        "fr": "Des lacs célèbres pour leur couleur, leur cadre ou leurs légendes, quelle que soit leur taille.",
        "it": "Laghi celebri per il colore, il paesaggio o le leggende, qualunque sia la dimensione.",
        "pt": "Lagos célebres pela cor, pelo cenário ou pelas lendas, seja qual for o tamanho.",
    },
}

# Preserve historical illustration identities and explicitly bind newly authored curated assets.
# These had an approved drawing under their UNESCO key before they joined a set, and keep that key.
UNESCO_ILLUSTRATED = {"lake-baikal": "unesco-754", "west-lake": "unesco-1334"}
LEGACY_ILLUSTRATED = {"machu-picchu", "petra", "taj-mahal", "angkor-wat", "colosseum", "iguazu-falls", "victoria-falls",
                      "grand-canyon", "great-wall", "sagrada-familia", "acropolis", "pyramids-giza", "matterhorn",
                      "torres-del-paine", "ha-long-bay", "eiffel-tower"}

CATEGORIES = {"LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT",
              "CANYON", "CAPE", "RIVER", "LAKE"}


# Editorial World Icons expansion: select existing canonical places, never create duplicate entities.
# Keep this order stable; existing 125 ranks and all canonical slugs are preserved.
WORLD_ICON_NATURE_MEMBERS = (
    "santorini",
    "crete",
    "sicily",
    "sardinia",
    "corsica",
    "mallorca",
    "tenerife",
    "madeira",
    "azores-sao-miguel",
    "faroe-islands",
    "lofoten",
    "svalbard",
    "greenland",
    "skye",
    "bali",
    "komodo",
    "phuket",
    "koh-phi-phi",
    "palawan",
    "borneo",
    "maldives-male-atoll",
    "zanzibar",
    "madagascar",
    "seychelles-la-digue",
    "bora-bora",
    "tahiti",
    "hawaii-big-island",
    "oahu",
    "galapagos-santa-cruz",
    "easter-island",
    "tierra-del-fuego",
    "hokkaido",
    "jeju",
    "tasmania",
    "south-island-nz",
    "yellowstone",
    "yosemite",
    "zion",
    "glacier-national-park",
    "everglades",
    "denali-national-park",
    "arches",
    "banff",
    "jasper",
    "serengeti",
    "ngorongoro",
    "masai-mara",
    "kruger",
    "etosha",
    "chobe",
    "okavango-delta",
    "virunga",
    "bwindi",
    "amboseli",
    "sagarmatha",
    "kakadu",
    "fiordland",
    "tongariro",
    "plitvice-lakes",
    "triglav",
    "tatra",
    "bialowieza",
    "vatnajokull",
    "everest",
    "k2",
    "kangchenjunga",
    "annapurna",
    "kilimanjaro",
    "mount-kenya",
    "aconcagua",
    "denali",
    "mont-blanc",
    "elbrus",
    "vinson-massif",
    "puncak-jaya",
    "mount-cook",
    "eiger",
    "jungfrau",
    "grossglockner",
    "mount-olympus",
    "fuji",
    "mount-etna",
    "vesuvius",
    "stromboli",
    "teide",
    "eyjafjallajokull",
    "mount-st-helens",
    "mauna-kea",
    "kilauea",
    "cotopaxi",
    "mount-bromo",
    "mount-roraima",
    "fitz-roy",
    "niagara-falls",
    "angel-falls",
    "gullfoss",
    "skogafoss",
    "detian-falls",
    "kuang-si",
    "jog-falls",
    "sutherland-falls",
    "yosemite-falls",
    "kaieteur-falls",
    "rhine-falls",
    "krka-falls",
    "gocta",
    "blue-nile-falls",
    "fingal-cave",
    "blue-grotto",
    "postojna",
    "waitomo",
    "son-doong",
    "carlsbad-caverns",
    "mammoth-cave",
    "cave-of-crystals",
    "reed-flute-cave",
    "eisriesenwelt",
    "skocjan-caves",
    "sahara",
    "namib",
    "atacama",
    "gobi",
    "death-valley",
    "danakil",
    "sossusvlei",
)


def set_id(code: str) -> str:
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"tripventory:world-set:{code}"))


def parse(line: str):
    parts = line.split("|")
    slug, cat, countries, lat, lon, elev, name, desc = parts[:8]
    tr = dict(kv.split("=", 1) for kv in parts[8].split(";")) if len(parts) > 8 and parts[8] else {}
    if cat not in CATEGORIES:
        raise ValueError(f"{slug}: unsupported category {cat!r}")
    country_codes = countries.split(",")
    if not country_codes or any(not re.fullmatch(r"[A-Z]{3}", code) for code in country_codes):
        raise ValueError(f"{slug}: invalid ISO-3166-1 alpha-3 country list {countries!r}")
    if len(country_codes) != len(set(country_codes)):
        raise ValueError(f"{slug}: duplicate country code in {countries!r}")
    latitude, longitude = float(lat), float(lon)
    if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
        raise ValueError(f"{slug}: coordinate out of range")
    if elev:
        elevation = int(elev)
        if not -500 <= elevation <= 9000:
            raise ValueError(f"{slug}: elevation out of range: {elev}")
    return dict(slug=slug, cat=cat, countries=countries, lat=lat, lon=lon, elev=elev, name=name, desc=desc, tr=tr)


# Ranked members without a hand-written line get one factual sentence from their published size.
WATER_FACTS = {
    "RIVER": {"en": "About {n} km long, counted with its longest headstream.", "pl": "Około {n} km długości, licząc z najdłuższym źródłowym dopływem.",
              "de": "Rund {n} km lang, mit dem längsten Quellfluss gerechnet.", "es": "Unos {n} km de longitud, contando su afluente de cabecera más largo.",
              "fr": "Environ {n} km de long, avec son plus long cours supérieur.", "it": "Circa {n} km di lunghezza, contando il ramo sorgentifero più lungo.",
              "pt": "Cerca de {n} km de extensão, contando o curso superior mais longo."},
    "NATURAL": {"en": "Natural lake of about {n} km².", "pl": "Naturalne jezioro o powierzchni około {n} km².", "de": "Natürlicher See mit rund {n} km² Fläche.",
                "es": "Lago natural de unos {n} km².", "fr": "Lac naturel d'environ {n} km².", "it": "Lago naturale di circa {n} km².", "pt": "Lago natural com cerca de {n} km²."},
    "SALT": {"en": "Salt lake of about {n} km².", "pl": "Słone jezioro o powierzchni około {n} km².", "de": "Salzsee mit rund {n} km² Fläche.",
             "es": "Lago salado de unos {n} km².", "fr": "Lac salé d'environ {n} km².", "it": "Lago salato di circa {n} km².", "pt": "Lago salgado com cerca de {n} km²."},
    "VARIABLE": {"en": "Its size changes a lot with the seasons or years; about {n} km² when high.", "pl": "Jego wielkość mocno się zmienia; przy wysokim stanie wody około {n} km².",
                 "de": "Seine Größe schwankt stark; bei hohem Wasserstand rund {n} km².", "es": "Su tamaño cambia mucho; unos {n} km² con el nivel alto.",
                 "fr": "Sa taille varie beaucoup ; environ {n} km² en hautes eaux.", "it": "La sua estensione varia molto; circa {n} km² con acque alte.",
                 "pt": "O seu tamanho varia muito; cerca de {n} km² com o nível alto."},
    "RESERVOIR": {"en": "Man-made reservoir of about {n} km².", "pl": "Sztuczny zbiornik o powierzchni około {n} km².", "de": "Stausee mit rund {n} km² Fläche.",
                  "es": "Embalse artificial de unos {n} km².", "fr": "Lac artificiel d'environ {n} km².", "it": "Bacino artificiale di circa {n} km².", "pt": "Albufeira artificial com cerca de {n} km²."},
}
THOUSANDS = {"en": ",", "pl": "\u00a0", "de": ".", "es": "\u00a0", "fr": "\u202f", "it": ".", "pt": "\u00a0"}


def water_number(value, lang: str) -> str:
    """4-digit numbers stay unbroken except in English and German, as is usual in the other locales."""
    return str(value) if value < 10000 and lang not in ("en", "de") else f"{value:,}".replace(",", THOUSANDS[lang])


def water_line(slug: str, place: dict) -> str:
    """A rivers/lakes record as the shared pipe row; every locale is mandatory."""
    name = place["name"]
    missing = [lang for lang in LANGS if not name.get(lang)]
    if missing:
        raise ValueError(f"{slug}: missing water names for {missing}")
    translations = ";".join(f"{lang}={name[lang]}" for lang in LANGS[1:])
    description = water_description(slug, place, "en")
    return "|".join([slug, place["kind"], ",".join(place["countries"]), place["lat"], place["lon"], "",
                     name["en"], description, translations])


def water_description(slug: str, place: dict, lang: str) -> str:
    text = place.get("description", {}).get(lang)
    if text:
        return text
    size = place.get("km") if place["kind"] == "RIVER" else place.get("km2")
    if not size:
        raise ValueError(f"{slug}: a place without a hand-written description needs a size")
    fact = WATER_FACTS["RIVER" if place["kind"] == "RIVER" else place["water"]][lang]
    return fact.format(n=water_number(size, lang))


def main():
    water = json.loads((ROOT / "scripts/data/water-sets.json").read_text(encoding="utf8"))
    water_places = water["places"]
    overrides = json.loads((ROOT / "scripts/data/curated-nature-sets-i18n.json").read_text(encoding="utf8"))
    sets_dir = CAT / "sets"
    sets_dir.mkdir(parents=True, exist_ok=True)
    (CAT / "sets-i18n").mkdir(exist_ok=True)

    places = {}  # slug -> record (names/descriptions are global per slug)
    manifest = []
    for stem, code, title, description in SETS:
        if stem in water["sets"]:
            # A place another set already owns (Lake Titicaca, the Dead Sea) keeps that one record.
            rows = [places.get(slug) or parse(water_line(slug, water_places[slug])) for slug in water["sets"][stem]]
        else:
            rows = [parse(line) for line in DATA[stem]]
        lines = ["slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key"]
        seen = set()
        for rank, r in enumerate(rows, start=1):
            if r["slug"] in seen:
                raise ValueError(f"duplicate slug in {stem}: {r['slug']}")
            seen.add(r["slug"])
            prev = places.get(r["slug"])
            if prev:
                previous_facts = (prev["lat"], prev["lon"], prev["countries"], prev["cat"], prev["elev"])
                current_facts = (r["lat"], r["lon"], r["countries"], r["cat"], r["elev"])
                if previous_facts != current_facts:
                    raise ValueError(f"{r['slug']} has conflicting shared facts between sets")
            else:
                places[r["slug"]] = r
            lines.append("\t".join([r["slug"], str(rank), r["cat"], r["countries"].replace(",", "|"),
                                    r["lat"], r["lon"], r["elev"],
                                    UNESCO_ILLUSTRATED.get(r["slug"]) or (
                                        f"sight-{r['slug']}" if r["slug"] in LEGACY_ILLUSTRATED else "")]))
        (sets_dir / f"{stem}.tsv").write_text("\n".join(lines) + "\n", encoding="utf8")
        manifest.append({
            "code": code,
            "id": set_id(code),
            "file": f"sets/{stem}.tsv",
            "keyPrefix": f"set.{code}",
            "expectedCount": len(rows),
        })

    # Append membership only after building the original canonical dictionary. This preserves
    # the locale generation order and the exact coordinates, categories and identifiers.
    icons_file = sets_dir / "world-icons-250.tsv"
    icon_rows = icons_file.read_text(encoding="utf8").splitlines()
    icon_slugs = {line.split("\t")[0] for line in icon_rows[1:]}
    for slug in WORLD_ICON_NATURE_MEMBERS:
        if slug not in places or slug in icon_slugs:
            raise ValueError(f"Unknown or duplicate World Icons member: {slug}")
        r = places[slug]
        icon_rows.append("\t".join([slug, str(len(icon_rows)), r["cat"], r["countries"].replace(",", "|"),
                                    r["lat"], r["lon"], r["elev"],
                                    f"sight-{slug}" if slug in LEGACY_ILLUSTRATED else ""]))
        icon_slugs.add(slug)
    if len(icon_slugs) != 250:
        raise ValueError(f"World Icons must contain exactly 250 distinct members, found {len(icon_slugs)}")
    icons_file.write_text("\n".join(icon_rows) + "\n", encoding="utf8")
    next(item for item in manifest if item["code"] == "WORLD_ICONS_250")["expectedCount"] = len(icon_slugs)

    orphaned_overrides = sorted(set(overrides) - set(places))
    if orphaned_overrides:
        raise ValueError(f"Translation overrides reference unknown or removed slugs: {orphaned_overrides}")

    for slug, override in overrides.items():
        review = override.get("nameReview")
        if review is not None and review not in {"UNCHANGED_PROPER_NAME", "LOCALIZED_EXONYM"}:
            raise ValueError(f"{slug}: unsupported nameReview value {review!r}")

    (sets_dir / "manifest.json").write_text(
        json.dumps({"schemaVersion": 1, "reviewedAt": "2026-12-09", "source": "TRIPVENTORY_CURATED_SIGHT",
                    "sets": manifest}, indent=2) + "\n", encoding="utf8")

    for lang in LANGS:
        out = [f"# Tripventory World Sets localized copy ({lang}); parsed by Utf8Properties.parseStrict.",
               "# Every set title, place name and description is localized.", ""]
        out.append("# --- sets ---")
        for stem, code, title, description in SETS:
            t = title if lang == "en" else SET_TEXT[code][lang]
            out.append(f"set.{code}.name={t}")
            localized_description = description if lang == "en" else SET_DESCRIPTIONS[code][lang]
            out.append(f"set.{code}.description={localized_description}")
        out += ["", "# --- places ---"]
        for slug, r in places.items():
            ov = overrides.get(slug, {})
            name = ov.get("name", {}).get(lang) or (r["name"] if lang == "en" else r["tr"].get(lang))
            if not name:
                raise ValueError(
                    f"Missing reviewed {lang} name for '{slug}'. Add a translation or an explicit unchanged proper name to curated-nature-sets-i18n.json."
                )
            out.append(f"{slug}.name={name}")
            desc = ov.get("description", {}).get(lang) or (r["desc"] if lang == "en" else None)
            if not desc and slug in water_places:
                desc = water_description(slug, water_places[slug], lang)
            if not desc:
                raise ValueError(f"Missing {lang} description for {slug}")
            out.append(f"{slug}.description={desc}")
        # Preserve only explicitly declared sibling-generator keys. Never carry removed place keys
        # forward: doing so hides stale records and makes generated output non-reproducible.
        preserved_prefixes = (
            "set.world-capitals.",
            "set.world-top-cities-250.",
            "set.microstates.",
            "set.WORLD_UNESCO.",  # TV-294: hand-maintained UNESCO set labels
        )
        target = CAT / "sets-i18n" / f"{lang}.properties"
        generated_keys = {line.split("=", 1)[0] for line in out if "=" in line and not line.startswith("#")}
        preserved_lines = []
        if target.exists():
            for line in target.read_text(encoding="utf8").splitlines():
                if not line or line.startswith("#") or "=" not in line:
                    continue
                key = line.split("=", 1)[0]
                if key not in generated_keys and key.startswith(preserved_prefixes):
                    preserved_lines.append(line)
                    generated_keys.add(key)
        if preserved_lines:
            out += ["", "# Preserved World Sets labels from TV-231 and TV-294", *preserved_lines]
        target.write_text("\n".join(out) + "\n", encoding="utf8")
    print(f"{len(places)} places across {len(SETS)} sets")


if __name__ == "__main__":
    main()

