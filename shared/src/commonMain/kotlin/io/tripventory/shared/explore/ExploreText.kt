package io.tripventory.shared.explore

/** Keep the original localized options and order, even when the query omits accents. */
fun <T> filterExploreOptionsByQuery(
    options: List<T>,
    query: String,
    code: (T) -> String,
    label: (T) -> String,
): List<T> {
    val needle = ExploreText.fold(query.trim())
    if (needle.isEmpty()) return options
    return options.filter { ExploreText.fold(code(it)).contains(needle) || ExploreText.fold(label(it)).contains(needle) }
}

/** Shared deterministic Latin search folding; not a general transliterator. */
internal object ExploreText {
    // Common KMP Latin folding, including decomposed accents and non-decomposing letters.
    fun fold(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase()) {
            when (ch) {
                in '\u0300'..'\u036f', in '\u1ab0'..'\u1aff', in '\u1dc0'..'\u1dff' -> Unit
                'æ' -> sb.append("ae")
                'œ' -> sb.append("oe")
                'ß' -> sb.append("ss")
                'þ' -> sb.append("th")
                'à', 'á', 'â', 'ã', 'ä', 'å', 'ā', 'ă', 'ą', 'ǎ', 'ǟ', 'ǡ', 'ǻ', 'ȁ', 'ȃ', 'ȧ', 'ḁ', 'ạ', 'ả', 'ấ', 'ầ', 'ẩ', 'ẫ', 'ậ', 'ắ', 'ằ', 'ẳ', 'ẵ', 'ặ' -> sb.append('a')
                'ḃ', 'ḅ', 'ḇ' -> sb.append('b')
                'ç', 'ć', 'ĉ', 'ċ', 'č', 'ḉ' -> sb.append('c')
                'ď', 'ḋ', 'ḍ', 'ḏ', 'ḑ', 'ḓ', 'đ', 'ð' -> sb.append('d')
                'è', 'é', 'ê', 'ë', 'ē', 'ĕ', 'ė', 'ę', 'ě', 'ȅ', 'ȇ', 'ȩ', 'ḕ', 'ḗ', 'ḙ', 'ḛ', 'ḝ', 'ẹ', 'ẻ', 'ẽ', 'ế', 'ề', 'ể', 'ễ', 'ệ' -> sb.append('e')
                'ḟ' -> sb.append('f')
                'ĝ', 'ğ', 'ġ', 'ģ', 'ǧ', 'ǵ', 'ḡ' -> sb.append('g')
                'ĥ', 'ȟ', 'ḣ', 'ḥ', 'ḧ', 'ḩ', 'ḫ', 'ẖ', 'ħ' -> sb.append('h')
                'ì', 'í', 'î', 'ï', 'ĩ', 'ī', 'ĭ', 'į', 'ǐ', 'ȉ', 'ȋ', 'ḭ', 'ḯ', 'ỉ', 'ị', 'ı' -> sb.append('i')
                'ĵ', 'ǰ' -> sb.append('j')
                'ķ', 'ǩ', 'ḱ', 'ḳ', 'ḵ' -> sb.append('k')
                'ĺ', 'ļ', 'ľ', 'ḷ', 'ḹ', 'ḻ', 'ḽ', 'ł' -> sb.append('l')
                'ḿ', 'ṁ', 'ṃ' -> sb.append('m')
                'ñ', 'ń', 'ņ', 'ň', 'ǹ', 'ṅ', 'ṇ', 'ṉ', 'ṋ', 'ŋ' -> sb.append('n')
                'ò', 'ó', 'ô', 'õ', 'ö', 'ō', 'ŏ', 'ő', 'ơ', 'ǒ', 'ǫ', 'ǭ', 'ȍ', 'ȏ', 'ȫ', 'ȭ', 'ȯ', 'ȱ', 'ṍ', 'ṏ', 'ṑ', 'ṓ', 'ọ', 'ỏ', 'ố', 'ồ', 'ổ', 'ỗ', 'ộ', 'ớ', 'ờ', 'ở', 'ỡ', 'ợ', 'ø' -> sb.append('o')
                'ṕ', 'ṗ' -> sb.append('p')
                'ŕ', 'ŗ', 'ř', 'ȑ', 'ȓ', 'ṙ', 'ṛ', 'ṝ', 'ṟ' -> sb.append('r')
                'ś', 'ŝ', 'ş', 'š', 'ș', 'ṡ', 'ṣ', 'ṥ', 'ṧ', 'ṩ' -> sb.append('s')
                'ţ', 'ť', 'ț', 'ṫ', 'ṭ', 'ṯ', 'ṱ', 'ẗ', 'ŧ' -> sb.append('t')
                'ù', 'ú', 'û', 'ü', 'ũ', 'ū', 'ŭ', 'ů', 'ű', 'ų', 'ư', 'ǔ', 'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ȕ', 'ȗ', 'ṳ', 'ṵ', 'ṷ', 'ṹ', 'ṻ', 'ụ', 'ủ', 'ứ', 'ừ', 'ử', 'ữ', 'ự' -> sb.append('u')
                'ṽ', 'ṿ' -> sb.append('v')
                'ŵ', 'ẁ', 'ẃ', 'ẅ', 'ẇ', 'ẉ', 'ẘ' -> sb.append('w')
                'ẋ', 'ẍ' -> sb.append('x')
                'ý', 'ÿ', 'ŷ', 'ȳ', 'ẏ', 'ẙ', 'ỳ', 'ỵ', 'ỷ', 'ỹ' -> sb.append('y')
                'ź', 'ż', 'ž', 'ẑ', 'ẓ', 'ẕ' -> sb.append('z')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun tokenize(folded: String): List<String> {
        val tokens = ArrayList<String>()
        var start = -1
        for (i in folded.indices) {
            val c = folded[i]
            if (c.isLetterOrDigit()) {
                if (start < 0) start = i
            } else if (start >= 0) {
                tokens.add(folded.substring(start, i))
                start = -1
            }
        }
        if (start >= 0) tokens.add(folded.substring(start))
        return tokens
    }
}
