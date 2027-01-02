package io.tripventory.compose.timelinefilm

/** One picture as the encoder gave it, in the order of decoding. Times are in frames. */
internal class Mp4Sample(val size: Int, val shown: Int, val key: Boolean)

/** One encoded sample for every exact display-frame index, even if decode order differs. */
internal fun validMp4Samples(samples: List<Mp4Sample>, expectedCount: Int, avcC: ByteArray?): Boolean {
    if (expectedCount <= 0 || samples.size != expectedCount || !samples.first().key ||
        avcC == null || avcC.size <= 6) return false
    val seen = BooleanArray(expectedCount)
    for (sample in samples) {
        if (sample.size <= 0 || sample.shown !in seen.indices || seen[sample.shown]) return false
        seen[sample.shown] = true
    }
    return true
}

/** Colour numbers of ITU-T H.273, as the encoder reports them. */
internal class Mp4Colour(val primaries: Int, val transfer: Int, val matrix: Int, val full: Boolean) {
    companion object { val BT709 = Mp4Colour(1, 1, 1, false) }
}

/**
 * The head of an MP4 with one silent H.264 track. It stands before the pictures, so the file plays while it loads. The pictures
 * themselves never pass through here. There is no date, device, place or title in it: those boxes are not written at all.
 */
internal object Mp4Header {
    fun build(width: Int, height: Int, fps: Int, samples: List<Mp4Sample>, avcC: ByteArray, colour: Mp4Colour?): ByteArray {
        require(validMp4Samples(samples, samples.size, avcC)) { "Invalid MP4 frame coverage" }
        val tick = TIMESCALE / fps
        val length = samples.size * tick
        // Some encoders hand over pictures out of order. Everything then shifts by the longest wait and an edit takes the shift back.
        val wait = samples.withIndex().maxOf { (i, s) -> i - s.shown }.coerceAtLeast(0)
        val moved = samples.withIndex().any { (i, s) -> s.shown != i }
        val ftyp = box("ftyp") { text("isom"); int(0x200); text("isom"); text("iso2"); text("avc1"); text("mp41") }

        fun moov(offset: Int): ByteArray = box("moov") {
            add(box("mvhd") { int(0); int(0); int(0); int(TIMESCALE); int(length); int(0x10000); short(0x100); zero(10); matrix(); zero(24); int(2) })
            add(box("trak") {
                add(box("tkhd") { int(3); int(0); int(0); int(1); int(0); int(length); zero(8); short(0); short(0); short(0); short(0); matrix(); int(width shl 16); int(height shl 16) })
                if (moved) add(box("edts") { add(box("elst") { int(0); int(1); int(length); int(wait * tick); int(0x10000) }) })
                add(box("mdia") {
                    add(box("mdhd") { int(0); int(0); int(0); int(TIMESCALE); int(length); short(0x55C4); short(0) })
                    add(box("hdlr") { int(0); int(0); text("vide"); zero(12); text("VideoHandler"); zero(1) })
                    add(box("minf") {
                        add(box("vmhd") { int(1); zero(8) })
                        add(box("dinf") { add(box("dref") { int(0); int(1); add(box("url ") { int(1) }) }) })
                        add(box("stbl") {
                            add(box("stsd") {
                                int(0); int(1)
                                add(box("avc1") {
                                    zero(6); short(1); zero(16); short(width); short(height); int(0x480000); int(0x480000); int(0); short(1); zero(32); short(24); short(0xFFFF)
                                    add(box("avcC") { add(avcC) })
                                    if (colour != null) add(box("colr") { text("nclx"); short(colour.primaries); short(colour.transfer); short(colour.matrix); byte(if (colour.full) 0x80 else 0) })
                                    add(box("pasp") { int(1); int(1) })
                                })
                            })
                            add(box("stts") { int(0); int(1); int(samples.size); int(tick) })
                            if (moved) add(box("ctts") { int(0); int(samples.size); samples.forEachIndexed { i, s -> int(1); int((s.shown + wait - i) * tick) } })
                            if (samples.any { !it.key }) add(box("stss") { int(0); int(samples.count { it.key }); samples.forEachIndexed { i, s -> if (s.key) int(i + 1) } })
                            // Everything is one piece of data, so the table of pieces has one row.
                            add(box("stsc") { int(0); int(1); int(1); int(samples.size); int(1) })
                            add(box("stsz") { int(0); int(0); int(samples.size); samples.forEach { int(it.size) } })
                            add(box("stco") { int(0); int(1); int(offset) })
                        })
                    })
                })
            })
        }
        val data = samples.sumOf { it.size.toLong() } + 8
        require(data < 0xFFFF_0000L) { "Too long for one piece" }
        val start = ftyp.size + moov(0).size + 8
        return ftyp + moov(start) + Out().apply { int(data.toInt()); text("mdat") }.bytes()
    }

    private const val TIMESCALE = 90_000

    private fun box(name: String, body: Out.() -> Unit): ByteArray {
        val inner = Out().apply(body).bytes()
        return Out().apply { int(inner.size + 8); text(name); add(inner) }.bytes()
    }

    private class Out {
        private var data = ByteArray(256)
        private var size = 0
        private fun room(n: Int) { if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n)) }
        fun byte(v: Int) { room(1); data[size++] = v.toByte() }
        fun short(v: Int) { byte(v ushr 8); byte(v) }
        fun int(v: Int) { short(v ushr 16); short(v) }
        fun zero(n: Int) { repeat(n) { byte(0) } }
        fun text(v: String) { for (c in v) byte(c.code) }
        fun add(v: ByteArray) { room(v.size); v.copyInto(data, size); size += v.size }
        fun matrix() { int(0x10000); zero(12); int(0x10000); zero(12); int(0x40000000) }
        fun bytes() = data.copyOf(size)
    }
}
