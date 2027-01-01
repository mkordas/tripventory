package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.platform.StoryAudioChunk
import io.tripventory.compose.platform.StoryAudioSession
import io.tripventory.compose.platform.VoicePlayer
import io.tripventory.compose.platform.createPlatformStoryAudioSession
import io.tripventory.compose.platform.createPlatformVoicePlayer
import io.tripventory.compose.platform.platformStoryAudioSupported
import io.tripventory.shared.offline.FOUNDER_VOICE_CACHE_KEY
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

@Serializable
internal data class FounderVoiceSegment(val mimeType: String, val base64: String)

@Serializable
internal data class FounderVoiceDraft(val seconds: Int, val segments: List<FounderVoiceSegment>)

/** Recordings of the signed-in account, on this device only. They are erased with the account's local data. */
internal class FounderVoiceStore(private val cache: OfflineReadCache?) {
    private val serializer = MapSerializer(String.serializer(), FounderVoiceDraft.serializer())
    private fun all(): Map<String, FounderVoiceDraft> = cache?.load(FOUNDER_VOICE_CACHE_KEY, serializer).orEmpty()

    fun read(key: String): FounderVoiceDraft? = all()[key]

    /** False when the recording was not kept. The ones saved before stay as they were. */
    fun write(key: String, draft: FounderVoiceDraft?): Boolean {
        val store = cache ?: return false
        val before = all()
        if (draft != null && key !in before && before.size >= KEPT) return false
        return store.save(FOUNDER_VOICE_CACHE_KEY, serializer, if (draft == null) before - key else before + (key to draft)) is LocalWriteResult.Stored
    }

    companion object {
        /** Browser storage is small, so a voice draft is a short reminder and only a few are kept. */
        const val KEPT = 3
        const val MAX_SECONDS = 90
    }
}

/** What a recording needs from the device. Tests replace it. */
internal class FounderVoiceTools(val supported: () -> Boolean, val session: (() -> Boolean) -> StoryAudioSession, val player: () -> VoicePlayer)

internal val LocalFounderVoice = staticCompositionLocalOf {
    FounderVoiceTools(::platformStoryAudioSupported, { createPlatformStoryAudioSession(it) }, ::createPlatformVoicePlayer)
}

/** Record a thought, listen to it and type it up. The recording never leaves the device and never becomes text by itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderVoice(draftKey: String, cache: OfflineReadCache?) {
    val tools = LocalFounderVoice.current
    val store = remember(cache) { FounderVoiceStore(cache) }
    var draft by remember(store, draftKey) { mutableStateOf(store.read(draftKey)) }
    if (cache == null || draft == null && !remember(tools) { tools.supported() }) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val present = remember(store, draftKey) { mutableStateOf(true) }
    val session = remember(store, draftKey, tools) { tools.session { present.value } }
    val player = remember(store, draftKey, tools) { tools.player() }
    val seconds by session.elapsedSeconds.collectAsState()
    val level by session.amplitude.collectAsState()
    val problem by session.error.collectAsState()
    var recording by remember(session) { mutableStateOf(false) }
    var playing by remember(session) { mutableStateOf(false) }
    var notice by remember(session) { mutableStateOf<String?>(null) }
    val heard = remember(session) { mutableListOf<StoryAudioChunk>() }
    DisposableEffect(session) { onDispose { present.value = false; session.clearForAccountSwitch(); player.stop() } }

    fun keep() {
        if (!recording) return
        val length = session.elapsedSeconds.value
        recording = false
        session.finish {
            if (!present.value) return@finish
            val next = FounderVoiceDraft(length, heard.sortedBy { it.chunkIndex }.map { FounderVoiceSegment(it.mimeType, it.base64Data) })
            if (next.segments.isNotEmpty() && store.write(draftKey, next)) draft = next else notice = UiTextFounder.VOICE_NOT_KEPT
        }
    }
    LaunchedEffect(seconds) { if (seconds >= FounderVoiceStore.MAX_SECONDS) keep() }
    fun play(from: Int) {
        val segment = draft?.segments?.getOrNull(from)
        if (segment == null) { playing = false; return }
        playing = true
        player.play(segment.mimeType, segment.base64) { finished -> if (finished) play(from + 1) else { playing = false; notice = UiTextFounder.VOICE_NOT_PLAYED } }
    }

    FounderGroup(strings.text(UiTextFounder.VOICE_TITLE), "founder-voice") {
        FounderNote(strings.text(UiTextFounder.VOICE_NOTE))
        val kept = draft
        if (recording) {
            LinearProgressIndicator(progress = { level }, color = MaterialTheme.colorScheme.tertiary)
            Button(onClick = { focus.clearFocus(force = true); keep() }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-voice-stop")) {
                Text(strings.text(UiTextFounder.VOICE_STOP, strings.integer(seconds.toLong()), strings.integer(FounderVoiceStore.MAX_SECONDS.toLong())))
            }
        } else if (kept == null) {
            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp).testTag("founder-voice-record"), onClick = {
                focus.clearFocus(force = true); notice = null; heard.clear()
                session.start({ heard += it }, { started -> recording = started; if (!started) notice = UiTextFounder.VOICE_NO_MICROPHONE })
            }) { Text(strings.text(UiTextFounder.VOICE_RECORD)) }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp).testTag("founder-voice-play"), onClick = {
                focus.clearFocus(force = true); notice = null
                if (playing) { player.stop(); playing = false } else play(0)
            }) { Text(if (playing) strings.text(UiTextFounder.VOICE_PAUSE) else strings.text(UiTextFounder.VOICE_PLAY, strings.integer(kept.seconds.toLong()))) }
            TextButton(modifier = Modifier.heightIn(min = 48.dp).testTag("founder-voice-delete"), onClick = {
                focus.clearFocus(force = true); player.stop(); playing = false
                if (store.write(draftKey, null)) draft = null
            }) { Text(strings.text(UiTextFounder.VOICE_DELETE), color = MaterialTheme.colorScheme.error) }
        }
        (notice ?: UiTextFounder.VOICE_NO_MICROPHONE.takeIf { recording && problem != null })?.let { ScreenStateNotice(strings.text(it), tag = "founder-voice-notice") }
    }
}
