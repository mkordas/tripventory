# Destination Score v1.0 Calibration Report

Formula: `0.45 * S + 0.30 * B + 0.15 * D + 0.10 * V` with single-icon floor `min = S - 1.0` when `S >= 9.5` and `B >= 9.0`.

Calibration anchors: **54** diverse destinations.

| Key | Destination | S | B | D | V | Raw | Final | Floor? | Signature |
|---|---|---:|---:|---:|---:|---:|---:|:---:|---|
| `USA` | United States | 9.9 | 9.5 | 9.7 | 9.8 | 9.74 | **9.74** | — | Grand Canyon & Southwest national park loop |
| `IND` | India | 9.8 | 9.5 | 9.7 | 9.8 | 9.70 | **9.70** | — | Taj Mahal Agra sunrise & Jaipur forts |
| `CHN` | China | 9.8 | 9.5 | 9.8 | 9.6 | 9.69 | **9.69** | — | Great Wall Mutianyu & Zhangjiajie spires |
| `ITA` | Italy | 9.7 | 9.5 | 9.9 | 9.8 | 9.68 | **9.68** | — | Rome, Florence & Dolomites limestone peaks |
| `FRA` | France | 9.7 | 9.5 | 9.8 | 9.6 | 9.64 | **9.64** | — | Mont-Saint-Michel, Paris & Chamonix |
| `JPN` | Japan | 9.8 | 9.5 | 9.6 | 9.4 | 9.64 | **9.64** | — | Kyoto historic temples & Fushimi Inari dawn |
| `PER` | Peru | 9.8 | 9.5 | 9.2 | 9.1 | 9.55 | **9.55** | — | Machu Picchu & Sacred Valley |
| `AUS` | Australia | 9.7 | 9.4 | 9.4 | 9.5 | 9.54 | **9.54** | — | Great Barrier Reef & Uluru sunrise |
| `ESP` | Spain | 9.6 | 9.3 | 9.6 | 9.5 | 9.50 | **9.50** | — | Alhambra Granada & Sagrada Família |
| `ARG` | Argentina | 9.7 | 9.5 | 9.1 | 9.0 | 9.48 | **9.48** | — | Perito Moreno Glacier & El Chaltén |
| `NZL` | New Zealand | 9.7 | 9.5 | 9.2 | 8.8 | 9.47 | **9.47** | — | Milford Sound & Aoraki alpine spine |
| `BRA` | Brazil | 9.7 | 9.4 | 9.1 | 9.2 | 9.47 | **9.47** | — | Rio granite bays & Iguaçu Falls |
| `CHL` | Chile | 9.7 | 9.4 | 9.0 | 9.2 | 9.46 | **9.46** | — | Torres del Paine & Atacama salt flats |
| `TUR` | Türkiye | 9.6 | 9.3 | 9.3 | 9.4 | 9.45 | **9.45** | — | Istanbul & Cappadocia sunrise valleys |
| `CAN` | Canada | 9.7 | 9.4 | 9.0 | 9.0 | 9.44 | **9.44** | — | Banff & Jasper Icefields Parkway |
| `EGY` | Egypt | 9.8 | 9.5 | 8.9 | 8.0 | 9.39 | **9.39** | — | Giza, Luxor & Abu Simbel temples |
| `NOR` | Norway | 9.7 | 9.5 | 9.0 | 8.3 | 9.39 | **9.39** | — | Geirangerfjord & Lofoten ridge line |
| `CHE` | Switzerland | 9.7 | 9.5 | 9.0 | 8.2 | 9.38 | **9.38** | — | Matterhorn Zermatt & Jungfrau ridges |
| `ISL` | Iceland | 9.7 | 9.4 | 8.9 | 8.6 | 9.38 | **9.38** | — | Jökulsárlón & South Coast basalt arc |
| `NPL` | Nepal | 9.8 | 9.5 | 8.7 | 8.0 | 9.37 | **9.37** | — | Everest / Annapurna Himalaya & Bhaktapur |
| `GRC` | Greece | 9.6 | 9.2 | 9.2 | 9.0 | 9.36 | **9.36** | — | Acropolis, Meteora & Santorini caldera |
| `MEX` | Mexico | 9.5 | 9.2 | 9.2 | 9.3 | 9.35 | **9.35** | — | Chichén Itzá, Teotihuacán & Oaxaca |
| `IDN` | Indonesia | 9.5 | 9.2 | 9.2 | 9.2 | 9.34 | **9.34** | — | Borobudur, Mount Bromo & Komodo islands |
| `TZA` | Tanzania | 9.7 | 9.4 | 8.6 | 8.4 | 9.31 | **9.31** | — | Serengeti & Ngorongoro crater |
| `ZAF` | South Africa | 9.5 | 9.2 | 8.9 | 9.2 | 9.29 | **9.29** | — | Cape Peninsula & Kruger National Park |
| `JOR` | Jordan | 9.7 | 9.4 | 8.2 | 8.0 | 9.21 | **9.21** | — | Petra Treasury & Wadi Rum desert night |
| `VNM` | Vietnam | 9.4 | 9.1 | 8.9 | 9.0 | 9.20 | **9.20** | — | Ha Long / Bai Tu Long karst bay & Hoi An |
| `THA` | Thailand | 9.3 | 9.0 | 9.1 | 9.1 | 9.16 | **9.16** | — | Andaman karst islands & Grand Palace |
| `GBR` | United Kingdom | 9.2 | 9.0 | 9.0 | 9.2 | 9.11 | **9.11** | — | Scottish Highlands & London museums |
| `NAM` | Namibia | 9.6 | 9.2 | 8.2 | 7.4 | 9.05 | **9.05** | — | Sossusvlei & Deadvlei dawn dunes |
| `MAR` | Morocco | 9.2 | 8.9 | 8.9 | 8.8 | 9.03 | **9.03** | — | Fes medina, Marrakech & Sahara Erg Chebbi |
| `PRT` | Portugal | 9.2 | 8.9 | 8.8 | 8.7 | 9.00 | **9.00** | — | Sintra palaces & Azores volcanic lakes |
| `ATA` | Antarctica | 9.9 | 9.6 | 7.6 | 5.2 | 8.99 | **8.99** | — | Lemaire Channel & Antarctic Peninsula landings |
| `HRV` | Croatia | 9.2 | 8.9 | 8.6 | 8.4 | 8.94 | **8.94** | — | Dubrovnik walls & Plitvice Lakes |
| `DEU` | Germany | 8.9 | 8.7 | 9.1 | 9.0 | 8.88 | **8.88** | — | Neuschwanstein & Berlin Museum Island |
| `OMN` | Oman | 9.2 | 8.9 | 8.4 | 8.1 | 8.88 | **8.88** | — | Wadi Shab, Jabal Shams & Wahiba Sands |
| `KOR` | South Korea | 9.1 | 8.8 | 8.6 | 8.5 | 8.88 | **8.88** | — | Gyeongbokgung, Gyeongju & Jeju volcanic coast |
| `AUT` | Austria | 9.0 | 8.8 | 8.8 | 8.5 | 8.86 | **8.86** | — | Hallstatt & Vienna imperial palaces |
| `ISR` | Israel | 9.2 | 8.9 | 8.0 | 8.2 | 8.83 | **8.83** | — | Jerusalem Old City & Masada sunrise |
| `GEO` | Georgia | 9.1 | 8.8 | 8.4 | 8.2 | 8.81 | **8.81** | — | Kazbegi Gergeti Church & Svaneti towers |
| `POL` | Poland | 8.9 | 8.6 | 8.8 | 8.5 | 8.76 | **8.76** | — | Kraków Old Town & Wieliczka Salt Mine |
| `CZE` | Czechia | 8.9 | 8.7 | 8.6 | 8.4 | 8.74 | **8.74** | — | Prague Old Town & Český Krumlov |
| `ARE` | United Arab Emirates | 9.1 | 8.8 | 7.9 | 8.1 | 8.73 | **8.73** | — | Sheikh Zayed Mosque & Burj Khalifa |
| `SWE` | Sweden | 8.8 | 8.5 | 8.4 | 8.3 | 8.60 | **8.60** | — | Stockholm archipelago & Abisko Lapland |
| `VAT` | Vatican City | 9.6 | 9.3 | 4.0 | 3.2 | 8.03 | **8.60** | Yes | St. Peter's Basilica & Sistine Chapel |
| `SGP` | Singapore | 8.9 | 8.7 | 7.6 | 7.8 | 8.54 | **8.54** | — | Gardens by the Bay & Marina Bay nightfall |
| `MMR` | Myanmar | 9.1 | 8.7 | 7.6 | 6.8 | 8.53 | **8.53** | — | Bagan sunrise plain (check current advisory) |
| `NLD` | Netherlands | 8.6 | 8.4 | 8.3 | 8.2 | 8.46 | **8.46** | — | Amsterdam canal ring & Rijksmuseum |
| `FJI` | Fiji | 8.6 | 8.2 | 6.9 | 6.5 | 8.02 | **8.02** | — | Yasawa & Mamanuca coral lagoons |
| `AND` | Andorra | 8.0 | 7.8 | 5.2 | 4.9 | 7.21 | **7.21** | — | Tristaina glacial lakes & valley passes |
| `KIR` | Kiribati | 7.9 | 7.6 | 5.2 | 4.4 | 7.05 | **7.05** | — | Outer atolls & Kiritimati lagoon |
| `SMR` | San Marino | 8.1 | 7.9 | 4.0 | 3.8 | 7.00 | **7.00** | — | Guaita & Cesta towers at sunset |
| `LIE` | Liechtenstein | 7.4 | 7.2 | 4.0 | 3.8 | 6.47 | **6.47** | — | Vaduz Castle & Malbun alpine ridge |
| `MCO` | Monaco | 7.3 | 7.2 | 3.8 | 4.1 | 6.42 | **6.42** | — | Prince's Palace & Monte-Carlo harbour |
