# Tripventory owner launcher

Skrypt do istniejącego Codespace „Tripventory Owner byAir” w mkordas/tripventory. Wymaga macOS z Pythonem 3.9 lub nowszym, zalogowanego gh ze scope codespace i przygotowanej maszyny z runtime-v3, JDK 21, PostgreSQL 18, PostGIS oraz prywatną bazą z katalogami w ~/.tv-owner/db. Nie tworzy drugiej maszyny. Dane użytkownika, kopie baz i klucze muszą pozostać poza repozytorium.

## Pomoc w terminalu

Wpisz `tripventory help` lub `tripventory --help`. Szczegóły polecenia znajdziesz przez `tripventory help rollback` albo `tripventory rollback --help`. W promptcie `Tripventory>` wystarczy `help` lub `help public`. Pomoc nie wykonuje operacji na GitHubie. W zaufanym klonie możesz też użyć `scripts/run-local-demo.sh --codespace help start`.

## Pierwsze uruchomienie

Po scaleniu użyj [bootstrapu z zaufanego klonu](../../docs/agent/LOCAL_NEXT.md). Jeżeli na Macu masz już zapisany import, nie musisz pobierać go ponownie. Przy pierwszym imporcie umieść prywatny plik Tripventory-byAir.json w Downloads albo podaj --byair z pełną ścieżką.

```bash
tripventory start
# lub z zaufanego klonu na Macu
scripts/run-local-demo.sh --codespace start
```

Polecenie tripventory start uruchamia skrypt z lokalnego origin/main i otwiera 8081 w przeglądarce przy interaktywnym uruchomieniu na Macu. Opcja --no-open pomija otwarcie. Domyślnie oba porty są prywatne. Wcześniejsza świadoma zgoda na public --full zapisana na tym Macu przywraca publiczny dostęp przy kolejnym starcie współdzielonej wersji. Aby wycofać zgodę, użyj unshare.

Jeśli Pęk kluczy nie ma wpisu, skopiuj pełne klucze RapidAPI i Gemini w odpowiedzi na ukryte pytania terminala. Limit AeroDataBox domyślnie wynosi 30 na godzinę. Skrypt zapisuje je w Pęku kluczy macOS i przekazuje do prywatnego backendu przez SSH. Zmiana kluczy przez start --reset-keys. Nowe wersje z main wykonują kod z dostępem do danych i kluczy. Używaj tylko z zaufanym repozytorium.

## Polecenia

| Polecenie po tripventory | Działanie |
| --- | --- |
| start lub update | Wznawia maszynę, pobiera najnowszy dostępny komplet CI z main, wykonuje backup i uruchamia obie wersje. |
| status | Pokazuje stan maszyny, SHA i identyfikatory kopii po pierwszym udanym wdrożeniu. |
| backup | Kopiuje obie bazy w formacie pg_dump custom. Sprawdza sumy SHA-256 na Macu. |
| rollback | Wraca do ostatniego zapamiętanego punktu sprzed zmiany wersji, z nową kopią bieżącego stanu. |
| rollback YYYYMMDD-HHMMSS | Odtwarza wskazaną kopię z maszyny. Czas identyfikatora to UTC. |
| diagnose | Wysyła przykładowy tekst o Paryżu i wyszukuje LH400. Może zużyć limit i utworzyć szkic. Wymaga działającego backendu. |
| stop | Zatrzymuje Codespace, pozostawia dane do końca retencji. |

Opcja --codespace NAZWA wybiera konkretną maszynę. Przy kolejnych uruchomieniach launcher korzysta z ostatniego udanego importu w ~/.tripventory/NAZWA/byair.json. Opcja --byair ŚCIEŻKA wczytuje nowszy kompletny plik. Format JSON zawiera rows i zones. Każdy wiersz ma numer lotu, IATA wylotu, IATA przylotu, dwa czasy ISO z przesunięciem UTC i status landed, landed_actual, scheduled albo cancelled. zones przypisuje kodom IATA strefy IANA. Dane pochodzą z jednorazowego eksportu. Skrypt nie łączy się z kontem byAir. Rekordy z samą datą pozostają w widoku historycznym. Istniejące wpisy są dopasowywane po numerze, trasie i lokalnej dacie wylotu. Różnice statusów wymagają przeglądu. Nie usuwaj lotów w aplikacji, jeśli nadal chcesz synchronizować ten sam zestaw.

## Wdrożenie i odtwarzanie

Port 8081 pozostaje prywatny. Po poleceniu public port 8082 jest publiczną bramą tylko do odczytu do osobnej aplikacji na 18082 i klastra 54330. Demo wymaga 10 lotów i 6 wizyt. W trybie demonstracyjnym klucze są dostępne tylko w procesie prywatnej aplikacji. Jeśli gh nie wykrywa 8082, dodaj w Ports w Codespace przez Forward a Port port 8082 jako Private i ponów start. Nie publikuj portu 8081. W trakcie zmiany wersji demo jest chwilowo niedostępne.

Przed restartem zatrzymywany jest zapis. Nowy build dostaje kopie baz z pg_restore i uruchamia migracje Flyway. Przy błędzie startu launcher próbuje wrócić do wcześniejszego buildu i baz. Przy starcie tego samego buildu zachowuje bieżące bazy i tworzy kopię przed importem. W razie potrzeby przywróć ją po ID. Rollback baz przywraca stan z chwili kopii, późniejsze zmiany pozostają w kopii sprzed rollbacku. Ponowne start lub update ponownie wybiera najnowszy dostępny komplet z CI.

Kopie z ~/.tv-launcher/backups na maszynie są pobierane do ~/.tripventory/NAZWA/backups na Macu po zakończeniu polecenia. Nie są szyfrowane przez skrypt. Zabezpiecz komputer i nie udostępniaj kopii. 0.dump to baza właściciela, 1.dump to baza demonstracyjna. Automatyczny rollback wymaga zachowanego katalogu wydania i kopii na tym samym Codespace. Po usunięciu maszyny ręczne odtwarzanie wymaga zgodnego buildu i dwóch nowych baz z PostGIS, oddzielnie przez pg_restore --exit-on-error --no-owner --dbname=NOWA_BAZA PLIK.dump. Sprawdzaj wolne miejsce, skrypt nie usuwa starych wydań, klonów baz ani kopii. Katalogów kopii i kluczy nie dodawaj do Git.

## Bezczynność i diagnostyka

Po starcie lub aktualizacji proces na Macu co 30 sekund sprawdza znaczniki interakcji w obu aplikacjach. Po 30 minutach bez interakcji wywołuje gh codespace stop. Ruch myszą, klawiatura i dotyk resetują licznik. Każdy odwiedzający demo może przedłużyć sesję. Aktywność w edytorze Codespace nie jest uwzględniana. Zamknięcie terminala nie wymaga zatrzymania launchera. Mac musi być wybudzony, zalogowany i online. W razie uśpienia lub niedostępności działa natywny timeout GitHuba. Monitor nie zmienia ustawień konta. Jeśli wyłączasz komputer, wykonaj stop.

Na Macu sprawdź ~/.tripventory/NAZWA/watch.log. Na maszynie sprawdź ~/.tv-launcher/build.log, owner.log, demo.log, gate.log, pliki *.failed.log oraz import-errors.json. Nie publikuj surowych logów ani dumpów. Testy lokalne uruchamia się przez python3 -m unittest -v. Testy używają testowych archiwów ZIP i symulacji GitHub Actions, API, bazy i procesów. Próbę integracyjną wykonuj na przeznaczonej do tego maszynie.

## Przerwy w połączeniu

Launcher ponawia zestawianie tunelu przy przejściowych błędach sieciowych, maksymalnie pięć prób z przerwami 5, 10, 20 i 40 sekund. Przed podmianą skryptu sprawdza jego SHA-256. Dane przekazuje dopiero po potwierdzeniu sesji. Zerwanie połączenia po starcie polecenia wymaga sprawdzenia statusu i logów. Skrypt nie powtarza automatycznie operacji o nieznanym wyniku.

## Gotowe wydania CI

Polecenia start i update nie uruchamiają Gradle. Mac potrzebuje dostępu do odczytu Actions dla repozytorium i do zarządzania Codespaces. Wybrany zostaje najnowszy przebieg ci.yml z push na main, z udanym zadaniem Build web E2E bundle oraz dostępnymi web-e2e-revision, web-e2e-wasm-dist i web-e2e-backend-jar. Inne zadania tego przebiegu mogą nadal trwać lub mieć błędy. Gdy najnowszy commit nie ma paczek, skrypt podaje SHA wcześniej opublikowanej wersji i numer przebiegu.

Mac pobiera archiwa przez gh api do ~/.tripventory/NAZWA/ci i przesyła brakujące ZIP-y do ~/.tv-launcher/archives. Pomijane są paczki zgodne z sumą SHA-256. Instalacja w ~/.tv-launcher/bundles sprawdza sumy, rewizję, zawartość JAR i wariant produkcyjny Wasm. Backend startuje przez java -jar. Poprzednie wydania z classpath są obsługiwane przy wznawianiu lub powrocie do kopii.

Jeśli wszystkie komplety wygasły, start próbuje wznowić ostatnie wdrożenie CI. Update zgłasza brak wydania. Aby pominąć wyszukiwanie w CI, użyj tripventory resume. Ta komenda korzysta z ostatniej zainstalowanej wersji lub pierwotnej aplikacji. Polecenie logs pokazuje ostatnią zapisaną wersję lub diagnostykę starszej kompilacji. Po wdrożeniu porównaj SHA i liczbę lotów w terminalu, sprawdź oba adresy oraz wykonaj test przywracania na kopii danych.

## Tylko publiczne demo

Uruchom tripventory public na Macu. Polecenie pobiera komplet z CI, uruchamia wyłącznie demo na osobnej bazie, bez wczytywania byAir i kluczy API. Nie zatrzymuje procesu właściciela. W razie braku przekierowania 8082 tworzy je przez gh codespace ports forward przed zmianą widoczności. Po zmianie pobiera stronę i listę 10 lotów bez poświadczeń. Przy nieudanej weryfikacji próbuje ponownie ustawić port jako prywatny. Przed wysłaniem linku sprawdź komunikat „Publiczne demo bez logowania”. Po zatrzymaniu całej maszyny link nie działa. Uruchom ponownie public, by wystartować samo demo, albo update dla obu wersji.


## Publiczna kopia z możliwością edycji

Polecenie tripventory public --full uruchamia obie aplikacje z artefaktów CI. Używaj go tylko wtedy, gdy zgadzasz się na publiczne ujawnienie wszystkich danych dostępnych w aplikacji, w tym przyszłych lotów. Każdy może przeglądać, kopiować, zmieniać i usuwać dane publicznej kopii oraz wykorzystywać limity usług. Wyłączenie portu nie cofa wcześniejszego pobrania danych. Nie ma osobnych kont gości.

Pierwsza publikacja wykonuje kopię zapasową, weryfikuje zestaw byAir w bazie prywatnej, kopiuje tę bazę do osobnego klastra i sprawdza obecność lotów również tam. Późniejsze start, update, resume i public --full zachowują niezależne edycje na 8082. Nowe zmiany prywatne nie są automatycznie kopiowane. Rollback przywraca tryb i dane z kopii. Klucze są przekazywane w środowisku backendów, poza paczką Wasm. Każdy backend liczy własny limit AeroDataBox. Wybrane publiczne żądania AI mają wspólny limit 30 na godzinę w pamięci procesu, co nie stanowi gwarancji maksymalnego kosztu. Ustaw limity u dostawców. Test gotowości konfiguracji nie sprawdza odpowiedzi zewnętrznych usług.

Polecenie tripventory unshare ustawia 8082 jako prywatny na działającej maszynie i zapamiętuje wyłączenie na tym Macu. Jeśli port był udostępniony organizacji, launcher cofa wcześniejszą zgodę na publikację anonimową na tym Macu. Ponowne udostępnienie kopii wymaga public --full. Przed zmianą wdrożenia launcher potwierdza, że port jest prywatny lub nie jest przekierowany. Ponowne udostępnienie wymaga public --full. Polecenie stop zatrzymuje cały Codespace. Samo public bez flagi uruchamia wyłącznie przykładowe dane bez edycji. Nie dodawaj kluczy, prywatnego JSON ani kopii baz do repozytorium.

## Naprawa zasobów publicznych

Polecenie tripventory repair aktualizuje tylko działającą bramę 8082. Wymaga działającego Codespace oraz backendu na 18082. Zachowuje bieżący tryb, bazy i widoczność portu. Sprawdza plik tłumaczeń Compose en.properties i odpowiedź tv-active.txt lokalnie oraz przez publiczny adres, jeśli port jest już publiczny. Gdy maszyna została zatrzymana, użyj public --full dla edytowalnej kopii lub public dla demo. Nie trzeba uruchamiać obu trybów.
