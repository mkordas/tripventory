package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.resources.Utf8Properties

/** Strict, offline, versioned labels and methodology descriptions; no machine translation at render time. */
internal object PublicFactLabels {
    private val byLocale by lazy {
        MotionLimits.locales.associateWith { locale ->
            val resource = requireNotNull(javaClass.getResourceAsStream("/catalogue/motion-facts-i18n/$locale.properties"))
            Utf8Properties.parseStrict(resource.use { it.readBytes().decodeToString() })
        }.also { packs ->
            val keys = packs.getValue("en").keys
            require(packs.values.all { it.keys == keys && it.values.none(String::isBlank) })
        }
    }

    fun get(locale: String, key: String): String? = byLocale[locale]?.get(key)
}
