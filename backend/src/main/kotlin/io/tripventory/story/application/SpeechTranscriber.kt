package io.tripventory.story.application

/** Provider-independent speech-to-text port (§7). Transcription stays strictly separate from story interpretation. */
data class TranscriptionRequest(
    val mimeType: String,
    val audioBytes: ByteArray,
    val languageHint: String? = null
)

data class TranscriptionResult(
    val transcript: String,
    val provider: String,
    val model: String
)

class SpeechTranscriptionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Stateless adapter: must NEVER log audio bytes, transcripts, keys, or provider responses. */
interface SpeechTranscriber {
    val providerName: String
    val modelName: String
    fun transcribe(request: TranscriptionRequest): TranscriptionResult
}
