package io.tripventory.compose.globe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CUSTOM_FLAGS
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.countryFlagArtworkKey
import io.tripventory.compose.drawCustomFlag
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache

/** Flag of the country where a place lies: bundled artwork where the emoji does not exist or looks wrong, otherwise the emoji. */
@Immutable
internal data class GlobeFlag(val emoji: String?, val artwork: String?) {
    companion object {
        fun of(emoji: String?, countryKey: String?, assetKey: String?): GlobeFlag? {
            val artwork = countryFlagArtworkKey(countryKey, assetKey)?.takeIf { it in CUSTOM_FLAGS }
            return if (artwork == null && emoji == null) null else GlobeFlag(emoji, artwork)
        }
    }
}

/** Draws [flag] into [box]. [font] holds the bundled flag glyphs, so the picture is the same whatever emoji font the device has. */
internal fun DrawScope.drawGlobeFlag(flag: GlobeFlag, box: Rect, measurer: TextMeasurer, font: FontFamily, alpha: Float = 1f) {
    if (alpha <= 0f) return
    if (flag.artwork != null) {
        val clip = Path().apply { addRoundRect(RoundRect(box, CornerRadius(box.height * 0.16f))) }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(box, Paint().apply { this.alpha = alpha })
            clipPath(clip) { inset(box.left, box.top, size.width - box.right, size.height - box.bottom) { drawCustomFlag(flag.artwork) } }
            canvas.restore()
        }
        return
    }
    val size = box.width / GLYPH_WIDTH / density / fontScale
    val glyph = measurer.measure(flag.emoji ?: return, TextStyle(fontSize = size.sp, fontFamily = font), softWrap = false, density = this)
    drawText(glyph, topLeft = Offset(box.center.x - glyph.size.width / 2f, box.center.y - glyph.size.height / 2f), alpha = alpha)
}

/**
 * Flags by the English country name of the airport catalogue: from the country list on this device, otherwise from the
 * bundled names, so a new device has flags before its first list. Unknown countries have none.
 */
@Composable
internal fun rememberGlobeFlags(countries: Set<String>): Map<String, GlobeFlag> {
    val cache = LocalAccountReadCache.current?.second
    val flags by produceState(emptyMap(), cache, countries) {
        val listed = cancellableRunCatching { cache?.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()) }.getOrNull()?.countries.orEmpty()
        cancellableRunCatching { TerritoryNames.ensureLoaded("en") }
        value = globeFlags(countries, listed, TerritoryNames.allFor(UiLanguages.fromTag("en")))
    }
    return flags
}

internal fun globeFlags(countries: Set<String>, listed: List<CountryItemDto>, bundled: Map<String, String>): Map<String, GlobeFlag> {
    fun String.key() = trim().lowercase()
    val byName = bundled.entries.associate { (key, name) -> name.key() to GlobeFlag.of(isoFlagEmoji(key), key, null) } +
        listed.associate { it.name.key() to GlobeFlag.of(it.flagEmoji, it.mapKey, it.flagAssetKey) }.filterValues { it != null }
    return countries.mapNotNull { name -> byName[name.key()]?.let { name to it } }.toMap()
}

/** The flag emoji of an ISO 3166-1 alpha-3 code. Territories with a flag of their own but no ISO code have artwork instead. */
internal fun isoFlagEmoji(alpha3: String): String? = ISO_ALPHA2[alpha3]?.map { "\uD83C" + (0xDDE6 + (it - 'A')).toChar() }?.joinToString("")

/** ISO 3166-1: three letters of the alpha-3 code and two of the alpha-2 code. */
private val ISO_ALPHA2: Map<String, String> by lazy {
    """
        ABWAW AFGAF AGOAO AIAAI ALAAX ALBAL ANDAD AREAE ARGAR ARMAM ASMAS ATAAQ ATFTF ATGAG AUSAU AUTAT AZEAZ BDIBI BELBE BENBJ BESBQ BFABF BGDBD BGRBG
        BHRBH BHSBS BIHBA BLMBL BLRBY BLZBZ BMUBM BOLBO BRABR BRBBB BRNBN BTNBT BVTBV BWABW CAFCF CANCA CCKCC CHECH CHLCL CHNCN CIVCI CMRCM CODCD COGCG
        COKCK COLCO COMKM CPVCV CRICR CUBCU CUWCW CXRCX CYMKY CYPCY CZECZ DEUDE DJIDJ DMADM DNKDK DOMDO DZADZ ECUEC EGYEG ERIER ESHEH ESPES ESTEE ETHET
        FINFI FJIFJ FLKFK FRAFR FROFO FSMFM GABGA GBRGB GEOGE GGYGG GHAGH GIBGI GINGN GLPGP GMBGM GNBGW GNQGQ GRCGR GRDGD GRLGL GTMGT GUFGF GUMGU GUYGY
        HKGHK HMDHM HNDHN HRVHR HTIHT HUNHU IDNID IMNIM INDIN IOTIO IRLIE IRNIR IRQIQ ISLIS ISRIL ITAIT JAMJM JEYJE JORJO JPNJP KAZKZ KENKE KGZKG KHMKH
        KIRKI KNAKN KORKR KWTKW LAOLA LBNLB LBRLR LBYLY LCALC LIELI LKALK LSOLS LTULT LUXLU LVALV MACMO MAFMF MARMA MCOMC MDAMD MDGMG MDVMV MEXMX MHLMH
        MKDMK MLIML MLTMT MMRMM MNEME MNGMN MNPMP MOZMZ MRTMR MSRMS MTQMQ MUSMU MWIMW MYSMY MYTYT NAMNA NCLNC NERNE NFKNF NGANG NICNI NIUNU NLDNL NORNO
        NPLNP NRUNR NZLNZ OMNOM PAKPK PANPA PCNPN PERPE PHLPH PLWPW PNGPG POLPL PRIPR PRKKP PRTPT PRYPY PSEPS PYFPF QATQA REURE ROURO RUSRU RWARW SAUSA
        SDNSD SENSN SGPSG SGSGS SHNSH SJMSJ SLBSB SLESL SLVSV SMRSM SOMSO SPMPM SRBRS SSDSS STPST SURSR SVKSK SVNSI SWESE SWZSZ SXMSX SYCSC SYRSY TCATC
        TCDTD TGOTG THATH TJKTJ TKLTK TKMTM TLSTL TONTO TTOTT TUNTN TURTR TUVTV TWNTW TZATZ UGAUG UKRUA UMIUM URYUY USAUS UZBUZ VATVA VCTVC VENVE VGBVG
        VIRVI VNMVN VUTVU WLFWF WSMWS YEMYE ZAFZA ZMBZM ZWEZW
    """.trim().split(Regex("\\s+")).associate { it.take(3) to it.drop(3) }
}

/** Width of a flag glyph as a part of its font size. */
private const val GLYPH_WIDTH = 1.17f
