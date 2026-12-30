package io.tripventory.publicweb.catalogue

import io.tripventory.shared.resources.Utf8Properties
import org.springframework.stereotype.Component

enum class PublicLocale(val code: String, val pathPrefix: String, val ogLocale: String) {
    EN("en", "", "en_US"),
    PL("pl", "/pl", "pl_PL");

    companion object {
        fun fromCode(code: String?): PublicLocale =
            if (code.equals("pl", ignoreCase = true)) PL else EN
    }
}

@Component
class PublicWebI18n {
    private val bundles: Map<PublicLocale, Map<String, String>> = PublicLocale.entries.associateWith { locale ->
        val path = "/public-web/i18n/${locale.code}.properties"
        val stream = javaClass.getResourceAsStream(path)
            ?: error("Missing public-web i18n bundle: $path")
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        Utf8Properties.parseStrict(text)
    }

    fun get(locale: PublicLocale, key: String, vararg args: Any): String {
        val raw = bundles[locale]?.get(key)
            ?: bundles[PublicLocale.EN]?.get(key)
            ?: key
        if (args.isEmpty()) return raw
        var out = raw
        args.forEachIndexed { idx, value ->
            out = out.replace("{$idx}", value.toString())
        }
        return out
    }

    fun hasKey(locale: PublicLocale, key: String): Boolean = bundles[locale]?.containsKey(key) == true

    fun allKeys(locale: PublicLocale): Set<String> = bundles[locale]?.keys ?: emptySet()

    fun jsBundle(locale: PublicLocale): Map<String, String> {
        val en = bundles[PublicLocale.EN].orEmpty()
        val target = bundles[locale].orEmpty()
        return en.keys.filter { it.startsWith("js.") }
            .associateWith { key -> target[key] ?: en[key] ?: key }
    }
}
