package io.tripventory.compose

/** Wraps raw little-endian 16-bit mono PCM in a canonical 44-byte WAV header (what the travel-text parser reads). */
object WavEncoding {
    const val SAMPLE_RATE_HZ = 16_000
    /** Longest clip a native recorder keeps, matching the web recorder. */
    const val MAX_CLIP_SECONDS = 45
    const val MAX_PCM_BYTES = SAMPLE_RATE_HZ * 2 * MAX_CLIP_SECONDS

    fun pcm16MonoWav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE_HZ): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun ascii(offset: Int, text: String) = text.forEachIndexed { i, c -> out[offset + i] = c.code.toByte() }
        fun int32(offset: Int, value: Int) { for (i in 0..3) out[offset + i] = (value ushr (8 * i)).toByte() }
        fun int16(offset: Int, value: Int) { for (i in 0..1) out[offset + i] = (value ushr (8 * i)).toByte() }
        ascii(0, "RIFF"); int32(4, 36 + pcm.size); ascii(8, "WAVE"); ascii(12, "fmt ")
        int32(16, 16); int16(20, 1); int16(22, 1); int32(24, sampleRate); int32(28, sampleRate * 2); int16(32, 2); int16(34, 16)
        ascii(36, "data"); int32(40, pcm.size)
        pcm.copyInto(out, 44)
        return out
    }
}
