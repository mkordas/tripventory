package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import java.time.LocalDate

/** Parser for `catalogue/motion-public-facts.tsv`; invalid rows fail loudly so no fact silently disappears. */
object PublicFactCatalogue {
    private const val FILE = "motion-public-facts.tsv"
    val header = listOf(
        "subject", "attribute", "kind", "valueType", "n", "of", "unit", "scope", "label", "labelKey", "methodKey", "version",
        "sourceUrl", "sourceName", "asOf", "license", "credit", "timeSensitive", "approval",
        "verification", "rightsEvidenceUrl", "methodology", "reviewReference", "rightsApproved", "rightsNotes", "assetSha256",
    )

    fun parse(text: String): List<PublicFactRecord> {
        val lines = text.lineSequence().mapIndexed { i, l -> (i + 1) to l.trimEnd('\r') }
            .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList()
        require(lines.isNotEmpty()) { "Missing $FILE header" }
        require(lines.first().second.split('\t') == header) { "Unexpected $FILE header" }
        val seen = HashSet<String>()
        return lines.drop(1).map { (no, line) ->
            val c = line.split('\t')
            require(c.size == header.size) { "$FILE row $no: expected ${header.size} columns" }
            fun bad(what: String): Nothing = throw IllegalArgumentException("$FILE row $no: $what")
            val record = PublicFactRecord(
                subject = c[0].trim().ifEmpty { bad("missing subject") },
                attribute = c[1].trim().ifEmpty { bad("missing attribute") },
                kind = runCatching { MotionFactKind.valueOf(c[2].trim()) }.getOrElse { bad("bad kind") },
                valueType = runCatching { PublicFactValueType.valueOf(c[3].trim()) }.getOrElse { bad("bad valueType") },
                n = c[4].trim().takeIf { it.isNotEmpty() }?.let { it.toLongOrNull() ?: bad("bad n") },
                of = c[5].trim().takeIf { it.isNotEmpty() }?.let { it.toLongOrNull() ?: bad("bad of") },
                unit = c[6].trim().takeIf { it.isNotEmpty() },
                scope = runCatching { MotionFactScopeKind.valueOf(c[7].trim()) }.getOrElse { bad("bad scope") }
                    .also { if (it == MotionFactScopeKind.YEAR) bad("YEAR scope not allowed for public facts") },
                label = c[8].trim().ifEmpty { bad("missing label") },
                labelKey = c[9].trim(),
                methodKey = c[10].trim(),
                version = c[11].trim(),
                sourceUrl = c[12].trim(),
                sourceName = c[13].trim().ifEmpty { bad("missing sourceName") },
                asOf = runCatching { LocalDate.parse(c[14].trim()) }.getOrElse { bad("bad asOf") },
                license = c[15].trim(),
                credit = c[16].trim(),
                timeSensitive = when (c[17].trim()) { "true" -> true; "false" -> false; else -> bad("bad timeSensitive") },
                approval = runCatching { PublicFactApproval.valueOf(c[18].trim()) }.getOrElse { bad("bad approval") },
                verification = runCatching { PublicFactVerification.valueOf(c[19].trim()) }.getOrElse { bad("bad verification") },
                rightsEvidenceUrl = c[20].trim(),
                methodology = c[21].trim(),
                reviewReference = c[22].trim(),
                rightsApproved = when (c[23].trim()) { "true" -> true; "false" -> false; else -> bad("bad rightsApproved") },
                rightsNotes = c[24].trim(),
                assetSha256 = c[25].trim(),
            )
            require('|' !in record.subject && '|' !in record.attribute) { "$FILE row $no: invalid key" }
            require(record.hasValidValueShape()) { "$FILE row $no: inconsistent value columns" }
            require(seen.add(record.canonicalKey)) { "$FILE row $no: duplicate ${record.canonicalKey}" }
            record
        }
    }

    /** The shipped catalogue. */
    fun load(): List<PublicFactRecord> =
        parse(requireNotNull(PublicFactCatalogue::class.java.getResourceAsStream("/catalogue/$FILE")) { "Missing $FILE" }
            .use { it.readBytes().decodeToString() })
}
