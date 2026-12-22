package io.tripventory.compose.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual fun platformStoryAudioSupported(): Boolean = true

actual fun createPlatformStoryAudioSession(): StoryAudioSession = WasmStoryAudioSession()

/**
 * Web/Wasm long-session chunked audio recorder (≥ 30 min, §7).
 * Uses `MediaRecorder` codec negotiation (`audio/webm;codecs=opus` → `audio/mp4` → `audio/ogg;codecs=opus`)
 * and `AudioContext`/`AnalyserNode` real RMS amplitude.
 */
internal class WasmStoryAudioSession : StoryAudioSession {
    private val _state = MutableStateFlow(StoryRecordingState.IDLE)
    override val state: StateFlow<StoryRecordingState> = _state
    private val _elapsed = MutableStateFlow(0)
    override val elapsedSeconds: StateFlow<Int> = _elapsed
    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude
    private val _error = MutableStateFlow<StoryRecorderError?>(null)
    override val error: StateFlow<StoryRecorderError?> = _error
    private val _notice = MutableStateFlow<String?>(null)
    override val backgroundNotice: StateFlow<String?> = _notice

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        _error.value = null
        _notice.value = null
        _elapsed.value = 0
        browserStoryStart(
            initialChunkIndex = initialChunkIndex.coerceAtLeast(0),
            onReady = { ok, errCode ->
                if (ok) {
                    _state.value = StoryRecordingState.RECORDING
                    onStarted(true)
                } else {
                    _error.value = when (errCode) {
                        "CODEC" -> StoryRecorderError.UNSUPPORTED_CODEC
                        "DENIED" -> StoryRecorderError.PERMISSION_DENIED
                        else -> StoryRecorderError.UNAVAILABLE
                    }
                    onStarted(false)
                }
            },
            onAmplitude = { level -> _amplitude.value = level.coerceIn(0f, 1f) },
            onTick = { secs -> _elapsed.value = secs },
            onSegment = { index, mime, base64, duration ->
                if (base64.isNotEmpty()) onChunk(StoryAudioChunk(index, mime, base64, duration))
            },
            onBackgroundNotice = { msg -> if (msg.isNotEmpty()) _notice.value = msg }
        )
    }

    override fun pause() {
        if (_state.value != StoryRecordingState.RECORDING) return
        browserStoryPause()
        _amplitude.value = 0f
        _state.value = StoryRecordingState.PAUSED
    }

    override fun resume() {
        if (_state.value != StoryRecordingState.PAUSED) return
        browserStoryResume()
        _state.value = StoryRecordingState.RECORDING
    }

    override fun finish(onComplete: () -> Unit) {
        _amplitude.value = 0f
        browserStoryFinish {
            _state.value = StoryRecordingState.STOPPED
            onComplete()
        }
    }

    override fun discard() {
        browserStoryDiscard()
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
    }

    override fun clearForAccountSwitch() = discard()
}

private fun browserStoryStart(
    initialChunkIndex: Int,
    onReady: (Boolean, String) -> Unit,
    onAmplitude: (Float) -> Unit,
    onTick: (Int) -> Unit,
    onSegment: (Int, String, String, Int) -> Unit,
    onBackgroundNotice: (String) -> Unit
): Unit = js("""(() => {
    if (typeof MediaRecorder === 'undefined' || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        onReady(false, 'UNAVAILABLE');
        return;
    }
    const candidates = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/ogg;codecs=opus', 'audio/webm'];
    let chosenMime = '';
    for (const c of candidates) {
        if (typeof MediaRecorder.isTypeSupported !== 'function' || MediaRecorder.isTypeSupported(c)) { chosenMime = c; break; }
    }
    if (!chosenMime) { onReady(false, 'CODEC'); return; }
    navigator.mediaDevices.getUserMedia({ audio: true }).then((stream) => {
        const audioCtx = new (globalThis.AudioContext || globalThis.webkitAudioContext)();
        const source = audioCtx.createMediaStreamSource(stream);
        const analyser = audioCtx.createAnalyser();
        analyser.fftSize = 256;
        source.connect(analyser);
        const data = new Uint8Array(analyser.frequencyBinCount);
        const rec = new MediaRecorder(stream, { mimeType: chosenMime, audioBitsPerSecond: 32000 });
        let chunkIdx = Math.max(0, initialChunkIndex | 0);
        let elapsed = 0;
        let segStart = 0;
        let paused = false;
        let pendingReads = 0;
        let finishWaiter = null;
        let discarded = false;
        const maybeNotifyDone = () => {
            if (finishWaiter && pendingReads === 0) {
                const cb = finishWaiter;
                finishWaiter = null;
                cb();
            }
        };
        const emitBlob = (blob, dur) => {
            if (discarded || !blob || !blob.size) return;
            const assignedIdx = chunkIdx++;
            pendingReads += 1;
            const reader = new FileReader();
            const finishRead = () => {
                pendingReads = Math.max(0, pendingReads - 1);
                maybeNotifyDone();
            };
            reader.onloadend = () => {
                if (!discarded) {
                    const res = String(reader.result || '');
                    const comma = res.indexOf(',');
                    const b64 = comma >= 0 ? res.slice(comma + 1) : '';
                    if (b64) onSegment(assignedIdx, rec.mimeType || chosenMime, b64, Math.max(1, dur));
                }
                finishRead();
            };
            reader.onerror = finishRead;
            reader.readAsDataURL(blob);
        };
        rec.ondataavailable = (e) => {
            if (!discarded && e.data && e.data.size) {
                const dur = Math.max(1, elapsed - segStart);
                segStart = elapsed;
                emitBlob(e.data, dur);
            }
        };
        const ampTimer = setInterval(() => {
            if (paused) { onAmplitude(0); return; }
            analyser.getByteTimeDomainData(data);
            let sum = 0;
            for (let i = 0; i < data.length; i++) {
                const v = (data[i] - 128) / 128.0;
                sum += v * v;
            }
            const rms = Math.sqrt(sum / data.length);
            onAmplitude(Math.min(1, rms * 3.0));
        }, 100);
        const clockTimer = setInterval(() => {
            if (paused) return;
            elapsed += 1;
            onTick(elapsed);
            if (elapsed >= 1800) {
                const s = globalThis.__tvStoryRec;
                if (s && s.rec.state === 'recording') s.rec.stop();
            }
        }, 1000);
        const onVis = () => {
            if (document.hidden && !paused) onBackgroundNotice('Keep this tab open while recording; your saved segments stay safe.');
        };
        document.addEventListener('visibilitychange', onVis);
        rec.start(30000);
        globalThis.__tvStoryRec = {
            rec, stream, audioCtx, ampTimer, clockTimer, onVis,
            setPaused: (p) => { paused = p; },
            markDiscarded: () => { discarded = true; finishWaiter = null; },
            waitPendingReads: (cb) => {
                if (pendingReads === 0) { cb(); } else { finishWaiter = cb; }
            }
        };
        onReady(true, '');
    }).catch((err) => {
        const name = err && err.name ? String(err.name) : '';
        onReady(false, name === 'NotAllowedError' ? 'DENIED' : 'UNAVAILABLE');
    });
})()""")

private fun browserStoryPause(): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    if (!s) return;
    s.setPaused(true);
    try { if (s.rec.state === 'recording') s.rec.pause(); } catch (_) {}
})()""")

private fun browserStoryResume(): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    if (!s) return;
    s.setPaused(false);
    try { if (s.rec.state === 'paused') s.rec.resume(); } catch (_) {}
})()""")

private fun browserStoryFinish(done: () -> Unit): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    globalThis.__tvStoryRec = null;
    if (!s) { done(); return; }
    clearInterval(s.ampTimer);
    clearInterval(s.clockTimer);
    document.removeEventListener('visibilitychange', s.onVis);
    const cleanup = () => {
        s.waitPendingReads(() => {
            try { s.stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
            try { s.audioCtx.close(); } catch (_) {}
            done();
        });
    };
    if (s.rec.state !== 'inactive') {
        s.rec.onstop = () => cleanup();
        try { s.rec.stop(); } catch (_) { cleanup(); }
    } else {
        cleanup();
    }
})()""")

private fun browserStoryDiscard(): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    globalThis.__tvStoryRec = null;
    if (!s) return;
    s.markDiscarded();
    clearInterval(s.ampTimer);
    clearInterval(s.clockTimer);
    document.removeEventListener('visibilitychange', s.onVis);
    try { s.rec.ondataavailable = null; if (s.rec.state !== 'inactive') s.rec.stop(); } catch (_) {}
    try { s.stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
    try { s.audioCtx.close(); } catch (_) {}
})()""")
