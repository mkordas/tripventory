package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.PublicLocale

/** Public text only. No account information, request values or engineering notes. */
internal object PublicLegalPages {
    private const val VERSION = "2026-12-31"

    fun content(loc: PublicLocale, privacy: Boolean, email: String): String {
        val pl = loc == PublicLocale.PL
        val paragraphs = when {
            privacy && pl -> privacyPl
            privacy -> privacyEn
            pl -> termsPl
            else -> termsEn
        }
        val role = when {
            privacy && pl -> "Administrator danych"
            privacy -> "Data controller"
            pl -> "Usługodawca"
            else -> "Service provider"
        }
        val other = if (privacy) "/terms" else "/privacy"
        val otherTitle = when {
            privacy && pl -> "Regulamin"
            privacy -> "Terms of Service"
            pl -> "Polityka prywatności"
            else -> "Privacy Policy"
        }
        require(email.matches(Regex("[a-zA-Z0-9._+-]+@[a-zA-Z0-9.-]+")))
        return buildString {
            append("""<article class="prose card-surface"><p>$role · Michał Kordas · <a href="mailto:$email">$email</a></p>""")
            append("""<p><time datetime="$VERSION">$VERSION</time></p>""")
            for ((heading, body) in paragraphs) append("<h2>$heading</h2><p>$body</p>")
            append("""<p><a href="${loc.pathPrefix}$other">$otherTitle</a></p></article>""")
        }
    }

    private val privacyPl = listOf(
        "Korzystanie bez konta" to "Publiczny atlas działa bez logowania. Mapa odwiedzin i lista życzeń są zapisywane w przeglądarce. Możesz usunąć je w narzędziu lub wyczyścić dane witryny. Przy zapisie na koncie zatwierdzasz połączenie danych. Do obsługi żądań i ochrony serwisu przetwarzamy dane techniczne, w tym adres IP i język przeglądarki.",
        "Logowanie przez Google" to "Jeśli wybierzesz Google, używamy tokenu identyfikacyjnego, identyfikatora konta i danych profilu przekazanych przez Google do uwierzytelnienia i wyświetlania profilu. Adres e-mail nie jest kluczem konta. Sesję utrzymujemy za pomocą własnych tokenów i niezbędnych plików cookie. Samo logowanie nie daje nam dostępu do zawartości Gmaila.",
        "Twoje podróże" to "Przetwarzamy dodane przez Ciebie wizyty, loty, trasy, importy, kolekcje, ustawienia, projekty filmów i informacje o udostępnianiu. Po włączeniu nagrywania zapisujemy punkty GPS. Opcjonalny rok lub data urodzenia i bazy podróży pomagają interpretować relacje. Dane są synchronizowane z kontem, również po odzyskaniu połączenia.",
        "Cele i podstawy" to "Prowadzenie konta i realizacja wybranych funkcji służą wykonaniu umowy. Bezpieczeństwo i przeciwdziałanie nadużyciom są naszym prawnie uzasadnionym interesem. Gdy przetwarzanie opiera się na zgodzie, możesz ją wycofać w dowolnej chwili bez wpływu na wcześniejsze przetwarzanie. Brak danych niezbędnych do logowania uniemożliwia używanie konta.",
        "Linki i porównania" to "Osoby z linkiem mogą zobaczyć udostępniony zakres do czasu wygaśnięcia lub odwołania. Zaproszenie do porównania zawiera wybrane kraje i terytoria. Nie potwierdza wspólnej podróży. Zachowaj link do zarządzania zaproszeniem w swojej przeglądarce.",
        "Dostawcy i przekazywanie danych" to "Korzystamy z hostingu Google Cloud i logowania Google. Mapy CARTO wykorzystujące OpenStreetMap wysyłają do dostawcy żądania kafelków, w tym obszar mapy, adres IP i metadane HTTP. Open-Meteo otrzymuje współrzędne miejsca dla pogody. Usługi dostawców mogą obejmować przetwarzanie poza EOG. Informacje o stosowanych zabezpieczeniach uzyskasz u administratora.",
        "Opcjonalna analiza relacji" to "Włączona usługa tekstowa lub głosowa może wysłać przekazaną treść lub nagranie do Google Gemini albo skonfigurowanego dostawcy transkrypcji, np. OpenAI. Surowej daty urodzenia z profilu nie wysyłamy do modelu. Propozycje zatwierdzasz samodzielnie.",
        "Przechowywanie i usuwanie" to "Dane konta, w tym pozycje możliwe do przywrócenia, przechowujemy do ich trwałego usunięcia lub usunięcia konta. Tymczasowe szkice relacji są szyfrowane, wygasają najpóźniej po 7 dniach i są usuwane po zatwierdzeniu, odrzuceniu, wylogowaniu lub usunięciu konta. Dźwięk usuwamy po udanej transkrypcji.",
        "Twoje prawa" to "W ustawowym zakresie możesz żądać dostępu, sprostowania, usunięcia, ograniczenia i przeniesienia danych oraz wnieść sprzeciw. Skorzystaj z eksportu i usuwania konta lub napisz do administratora. Możesz złożyć skargę do organu nadzorczego, w Polsce do Prezesa UODO. Usługa jest przeznaczona dla osób od 16 lat.",
    )

    private val privacyEn = listOf(
        "Browsing without an account" to "The public atlas works without signing in. Your visited map and wish list stay in browser storage. Clear them in the tool or remove site data. Saving to an account requires confirmation before merging. We process technical information including IP address and browser language to serve requests and protect the service.",
        "Sign in with Google" to "When you choose Google, we use the ID token, account identifier and profile information shared by Google to authenticate you and display your profile. Email is not your account key. We use first-party tokens and necessary cookies to maintain your session. Signing in alone does not give us access to your Gmail contents.",
        "Travel records" to "We process the visits, flights, routes, imports, collections, settings, film projects and sharing choices you add. GPS points are recorded when you enable recording. Optional birth date or year and travel bases help interpret stories. Records sync to your account, including after offline use.",
        "Purposes and legal bases" to "We operate accounts and provide requested features to perform our contract with you. Security and abuse prevention are our legitimate interests. When processing relies on consent, you can withdraw it at any time without affecting prior processing. Account features require sign-in information.",
        "Links and comparisons" to "Anyone with a link can see the shared information until expiry or revocation. Comparison invitations contain selected countries and territories and do not establish that people travelled together. Keep the invitation management data in your browser.",
        "Providers and transfers" to "We use Google Cloud hosting and Google sign-in. CARTO maps based on OpenStreetMap request map tiles from the provider, including the map area, IP address and HTTP metadata. Open-Meteo receives place coordinates for weather. Providers may process information outside the EEA. Contact the controller for details about applicable safeguards.",
        "Optional story processing" to "When enabled, text and voice features may send submitted text or recordings to Google Gemini or a configured transcription provider such as OpenAI. We do not send your raw profile birth date to an AI model. You confirm suggested changes.",
        "Retention and deletion" to "Account records, including recoverable items, are kept until permanent deletion or account erasure. Temporary encrypted story drafts expire within seven days and are removed on confirmation, discard, sign-out or account erasure. Audio is deleted after successful transcription.",
        "Your rights" to "Subject to applicable law, you can request access, correction, erasure, restriction or portability and object to processing. Use account export and deletion or contact the controller. You may complain to a supervisory authority, including the President of the Personal Data Protection Office in Poland. The service is for people aged 16 and over.",
    )

    private val termsPl = listOf(
        "Usługa" to "Tripventory to atlas i dziennik podróży dla osób od 16 lat. Strony publiczne działają bez konta. Do synchronizacji potrzebujesz konta Google, połączenia z internetem i zgodnej aplikacji lub aktualnej przeglądarki z obsługą JavaScript i WebGL2.",
        "Zasady korzystania" to "Nie przesyłaj treści bezprawnych ani naruszających cudze prawa. Nie omijaj zabezpieczeń i limitów, nie nadużywaj API, nie pobieraj masowo kafelków map i nie usuwaj oznaczeń autorstwa. Poważne naruszenia mogą skutkować zawieszeniem dostępu. Wyjaśnienia i zastrzeżenia możesz przesłać na adres kontaktowy.",
        "Treści i licencje" to "Zachowujesz prawa do swoich treści. Zezwalasz na ich zapis, przetwarzanie, tworzenie kopii i wyświetlanie w zakresie potrzebnym do świadczenia usługi i wybranego udostępniania. Katalog, grafiki i oprogramowanie podlegają prawom odpowiednich uprawnionych. Warunki dotyczące otwartych danych znajdziesz na stronie <a href=\"/pl/about\">Źródła danych</a>.",
        "Usługi zewnętrzne" to "Logowanie Google, pogoda Open-Meteo, mapy CARTO i OpenStreetMap oraz opcjonalne usługi AI mogą podlegać warunkom dostawców. Sprawdź propozycje AI przed zatwierdzeniem. Tripventory nie jest biurem podróży, ubezpieczycielem ani systemem nawigacji. Weryfikuj dane przed podróżą.",
        "Dostęp i reklamacje" to "Prace techniczne mogą czasowo ograniczyć dostęp. Błędy i reklamacje zgłaszaj pocztą elektroniczną, opisując problem i podając kontakt do odpowiedzi. Możesz usunąć konto w ustawieniach. Sama bezczynność nie skutkuje usunięciem konta.",
        "Odpowiedzialność i prawo" to "Obowiązuje prawo polskie z zachowaniem bezwzględnie obowiązujących praw konsumenta. Odpowiedzialność i właściwość sądów określają obowiązujące przepisy.",
    )

    private val termsEn = listOf(
        "Service" to "Tripventory is a travel atlas and logbook for people aged 16 and over. Public pages work without an account. Sync requires a Google account, an internet connection and a compatible app or a current browser supporting JavaScript and WebGL2.",
        "Acceptable use" to "Do not submit unlawful or infringing content, bypass safeguards or quotas, abuse APIs, download map tiles in bulk or remove credits. Serious violations may lead to suspension. Send explanations or objections to the contact address.",
        "Content and licences" to "You keep rights to your content. You authorise storage, processing, backup and display as needed to provide the service and sharing you choose. The catalogue, artwork and software remain subject to their respective rights. See <a href=\"/about\">Data credits</a> for open data terms.",
        "Third parties" to "Google sign-in, Open-Meteo weather, CARTO and OpenStreetMap maps and optional AI services may have their own terms. Check AI suggestions before confirming. Tripventory is not a travel agency, insurer or navigation system. Verify information before travelling.",
        "Access and complaints" to "Maintenance may temporarily affect availability. Email complaints or issues with a description and a reply address. You may delete your account in settings. Inactivity alone does not cause account deletion.",
        "Liability and governing law" to "Polish law applies subject to mandatory consumer protections. Liability and court jurisdiction follow applicable law.",
    )
}
