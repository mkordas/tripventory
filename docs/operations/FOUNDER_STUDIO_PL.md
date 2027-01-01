# Studio założyciela: instrukcja dla Michała

Ten dokument opisuje jednorazowe włączenie Studia i codzienną pracę z tekstami.

## Jednorazowe włączenie

1. Zaloguj się do Tripventory swoim kontem Google.
2. Odczytaj identyfikator swojego konta (`app_user.id`) z bazy albo z pliku eksportu konta.
3. Ustaw na serwerze zmienną `TRIPVENTORY_MOTION_PRODUCTOWNER_USERIDS` na ten jeden identyfikator.
4. Uruchom usługę ponownie.
5. Otwórz `/app/#/michal/studio`.

Podaj dokładnie jeden identyfikator. Przy zerze lub dwóch Studio i wszystkie treści założyciela są wyłączone.
To samo konto zarządza projektami filmowymi Motion, więc ta zmiana otwiera też tamten ekran.

Jeśli identyfikator jest już ustawiony dla Motion, nie musisz nic robić.

## Pierwszy profil

1. W Studiu wybierz „Dodaj startową biografię”. Powstaną prywatne szkice po polsku i angielsku.
2. Przeczytaj oba szkice i popraw je. Polski nagłówek i zakończenie to propozycja tłumaczenia, a nie Twoje słowa.
3. Wybierz „Zatwierdź ten tekst”, a potem „Opublikuj teraz” albo późniejszy dzień.
4. Włącz liczby, które mają być widoczne: kraje, kontynenty, lotniska. Na początku wszystkie są ukryte.

Do chwili publikacji strona `/michal` zwraca 404, a landing nie pokazuje sekcji założyciela.

## Notatka o miejscu

1. Otwórz miejsce z kolejki „Odwiedzone, bez notatki” i wypełnij dowolne pola. Puste pola się nie pokażą.
2. Zapisz, zatwierdź i opublikuj.

Pola „Z własnych wrażeń” oraz etykiety o byciu na miejscu działają tylko wtedy, gdy wizyta jest w Twojej historii.
Usunięcie wizyty ukrywa je od razu.

Tekst zapisuje się na urządzeniu w trakcie pisania. Gdy ktoś zmienił go na innym urządzeniu, zobaczysz obie wersje.

## Ocena

Studio tylko pokazuje ocenę. Zmienia się ją w repozytorium według
[RATING_GUIDE.md](../research/top-1000/RATING_GUIDE.md). Studio podaje klucz miejsca, którego tam potrzebujesz.

## Sprawdzone informacje

Dodawaj tylko to, co sprawdziłeś: wartość, źródło, dzień sprawdzenia i dzień ważności. Po tym dniu informacja znika.
Studio pokazuje z wyprzedzeniem te, które wkrótce wygasną.

## Wycofanie treści

- Jeden tekst: „Wycofaj z publikacji”. Znika przy następnym odczycie.
- Wszystko: ustaw `TRIPVENTORY_FOUNDER_ENABLED=false` i uruchom usługę ponownie. Szkice zostają w bazie.

Plany, które użytkownicy już skopiowali, należą do nich i zostają.

## Czego nie publikować

Nie wpisuj adresów domowych, numerów rezerwacji, dokładnych dat, planów na przyszłość ani danych innych osób.
Nie pokazuj rozpoznawalnych dzieci. System nie sprawdza treści wpisanych ręcznie.
