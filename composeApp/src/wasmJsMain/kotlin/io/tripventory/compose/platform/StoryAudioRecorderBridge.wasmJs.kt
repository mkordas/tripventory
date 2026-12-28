package io.tripventory.compose.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual fun platformStoryVoiceCapability(): StoryVoiceCapability =
    if (browserHasSupportedStoryRecorder()) StoryVoiceCapability.PERMISSION_NOT_REQUESTED
    else StoryVoiceCapability.UNSUPPORTED

actual fun platformStoryAudioSupported(): Boolean = platformStoryVoiceCapability().offersVoiceEntry

actual fun createPlatformStoryAudioSession(loginCurrent: () -> Boolean): StoryAudioSession = WasmStoryAudioSession(StoryAudioAdmission(loginCurrent))

private fun browserHasSupportedStoryRecorder(): Boolean = js("""(() => {
    try {
        if (typeof globalThis.isSecureContext === 'boolean' && !globalThis.isSecureContext) return false;
        if (typeof MediaRecorder === 'undefined' || !navigator || !navigator.mediaDevices ||
            typeof navigator.mediaDevices.getUserMedia !== 'function') return false;
        const candidates = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/ogg;codecs=opus', 'audio/webm'];
        if (typeof MediaRecorder.isTypeSupported !== 'function') return true;
        return candidates.some((c) => MediaRecorder.isTypeSupported(c));
    } catch (_) {
        return false;
    }
})()""")

/**
 * Web/Wasm long-session chunked audio recorder (≥ 30 min, §7).
 * Uses `MediaRecorder` codec negotiation (`audio/webm;codecs=opus` → `audio/mp4` → `audio/ogg;codecs=opus`)
 * and `AudioContext`/`AnalyserNode` real RMS amplitude.
 */
internal class WasmStoryAudioSession(private val admission: StoryAudioAdmission) : StoryAudioSession {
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
    private val _noticeCode = MutableStateFlow<StoryRecorderNotice?>(null)
    override val noticeCode: StateFlow<StoryRecorderNotice?> = _noticeCode

    private var sessionToken = 0

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        if (!admission.current()) { onStarted(false); return }
        val token = ++nextGlobalToken
        sessionToken = token
        browserStoryDiscard(token)
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
        _elapsed.value = 0
        browserStoryStart(
            token = token,
            loginCurrent = admission::current,
            initialChunkIndex = initialChunkIndex.coerceAtLeast(0),
            onReady = { ok, errCode ->
                if (token == sessionToken) {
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
                }
            },
            onAmplitude = { level ->
                if (token == sessionToken) _amplitude.value = level.coerceIn(0f, 1f)
            },
            onTick = { secs ->
                if (token == sessionToken) _elapsed.value = secs
            },
            onSegment = { index, mime, base64, duration ->
                if (token == sessionToken && base64.isNotEmpty()) {
                    onChunk(StoryAudioChunk(index, mime, base64, duration))
                }
            },
            onBackgroundNotice = {
                if (token == sessionToken) _noticeCode.value = StoryRecorderNotice.PAUSED_BACKGROUND
            },
            onRecorderError = { errCode ->
                if (token == sessionToken) {
                    _amplitude.value = 0f
                    _error.value = if (errCode == "INTERRUPTED") StoryRecorderError.INTERRUPTED else StoryRecorderError.UNAVAILABLE
                    if (_state.value == StoryRecordingState.RECORDING) {
                        _state.value = StoryRecordingState.PAUSED
                    }
                }
            },
            onLimitReached = {
                if (token == sessionToken) {
                    _amplitude.value = 0f
                    _noticeCode.value = StoryRecorderNotice.LIMIT_REACHED
                    _state.value = StoryRecordingState.STOPPED
                }
            }
        )
    }

    override fun pause() {
        if (_state.value != StoryRecordingState.RECORDING) return
        if (!admission.current()) { discard(); return }
        browserStoryPause(sessionToken)
        _amplitude.value = 0f
        _state.value = StoryRecordingState.PAUSED
    }

    override fun resume() {
        if (!admission.current()) { discard(); return }
        if (_state.value != StoryRecordingState.PAUSED) return
        if (browserStoryResume(sessionToken)) {
            _state.value = StoryRecordingState.RECORDING
        } else {
            _error.value = StoryRecorderError.INTERRUPTED
        }
    }

    override fun finish(onComplete: () -> Unit) {
        val token = sessionToken
        _amplitude.value = 0f
        if (!admission.current()) { discard(); onComplete(); return }
        browserStoryFinish(token) {
            if (token == sessionToken) {
                _state.value = StoryRecordingState.STOPPED
            }
            onComplete()
        }
    }

    override fun discard() {
        val retired = sessionToken
        val invalidated = ++nextGlobalToken
        sessionToken = invalidated
        browserStoryDiscardOwned(retired, invalidated)
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
    }

    override fun clearForAccountSwitch() = discard()

    companion object {
        private var nextGlobalToken = 1
    }
}

private fun browserStoryStart(
    token: Int,
    loginCurrent: () -> Boolean,
    initialChunkIndex: Int,
    onReady: (Boolean, String) -> Unit,
    onAmplitude: (Float) -> Unit,
    onTick: (Int) -> Unit,
    onSegment: (Int, String, String, Int) -> Unit,
    onBackgroundNotice: () -> Unit,
    onRecorderError: (String) -> Unit,
    onLimitReached: () -> Unit
): Unit = js("""(() => {
    globalThis.__tvStoryRecToken = token;
    const isCurrent = () => globalThis.__tvStoryRecToken === token && loginCurrent();
    if (!isCurrent()) return;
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
        if (!isCurrent()) {
            try { stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
            return;
        }
        let audioCtx;
        let analyser;
        let data;
        try {
            audioCtx = new (globalThis.AudioContext || globalThis.webkitAudioContext)();
            const source = audioCtx.createMediaStreamSource(stream);
            analyser = audioCtx.createAnalyser();
            analyser.fftSize = 256;
            source.connect(analyser);
            data = new Uint8Array(analyser.frequencyBinCount);
        } catch (_) {
            try { stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
            try { if (audioCtx) audioCtx.close(); } catch (_) {}
            onReady(false, 'UNAVAILABLE');
            return;
        }
        let chunkIdx = Math.max(0, initialChunkIndex | 0);
        let elapsed = 0;
        let segStart = 0;
        let paused = false;
        let finishing = false;
        let rotating = false;
        let errored = false;
        let discarded = false;
        let currentRec = null;
        let activeStops = 0;
        let pendingReads = 0;
        let finishWaiter = null;
        let ampTimer = null;
        let clockTimer = null;
        let onVis = null;

        const clearTimersAndListeners = () => {
            if (ampTimer !== null) { clearInterval(ampTimer); ampTimer = null; }
            if (clockTimer !== null) { clearInterval(clockTimer); clockTimer = null; }
            if (onVis !== null) { document.removeEventListener('visibilitychange', onVis); onVis = null; }
        };
        const releaseMedia = () => {
            clearTimersAndListeners();
            try { stream.getTracks().forEach((t) => t.stop()); } catch (_) {}
            try { audioCtx.close(); } catch (_) {}
        };
        const retireMedia = () => {
            if (discarded) return;
            discarded = true;
            finishing = true;
            rotating = false;
            finishWaiter = null;
            if (globalThis.__tvStoryRec && globalThis.__tvStoryRec.token === token) globalThis.__tvStoryRec = null;
            const r = currentRec;
            currentRec = null;
            try {
                if (r) {
                    r.ondataavailable = null;
                    r.onstop = null;
                    r.onerror = null;
                    if (r.state !== 'inactive') r.stop();
                }
            } catch (_) {}
            releaseMedia();
        };
        const liveOrRetire = () => {
            if (isCurrent()) return true;
            retireMedia();
            return false;
        };
        const maybeNotifyDone = () => {
            if (finishWaiter && activeStops === 0 && pendingReads === 0) {
                const cb = finishWaiter;
                finishWaiter = null;
                releaseMedia();
                cb();
            }
        };
        const emitBlob = (blob, mime, dur) => {
            if (discarded || !isCurrent() || !blob || !blob.size) return;
            const assignedIdx = chunkIdx++;
            pendingReads += 1;
            const reader = new FileReader();
            const finishRead = () => {
                pendingReads = Math.max(0, pendingReads - 1);
                maybeNotifyDone();
            };
            reader.onloadend = () => {
                if (!discarded && isCurrent()) {
                    const res = String(reader.result || '');
                    const comma = res.indexOf(',');
                    const b64 = comma >= 0 ? res.slice(comma + 1) : '';
                    if (b64) onSegment(assignedIdx, mime || chosenMime, b64, Math.max(1, dur));
                }
                finishRead();
            };
            reader.onerror = finishRead;
            reader.readAsDataURL(blob);
        };
        const failSession = (code) => {
            if (discarded || errored || finishing || !isCurrent()) return;
            errored = true;
            rotating = false;
            clearTimersAndListeners();
            if (globalThis.__tvStoryRec && globalThis.__tvStoryRec.token === token) {
                globalThis.__tvStoryRec = null;
            }
            const r = currentRec;
            currentRec = null;
            try { if (r && r.state !== 'inactive') r.stop(); } catch (_) {}
            releaseMedia();
            onRecorderError(code);
        };
        // Start a brand-new MediaRecorder per 30 s segment so every emitted chunk
        // is a self-contained container file with its own header (no headerless slices).
        const startSegment = () => {
            if (discarded || !liveOrRetire() || paused || finishing || errored) return false;
            let rec;
            try {
                rec = new MediaRecorder(stream, { mimeType: chosenMime, audioBitsPerSecond: 32000 });
            } catch (_) {
                return false;
            }
            const segmentChunks = [];
            const segmentMime = rec.mimeType || chosenMime;
            const segmentStart = elapsed;
            let segmentHandled = false;
            rec.ondataavailable = (e) => {
                if (!discarded && isCurrent() && e.data && e.data.size) {
                    segmentChunks.push(e.data);
                }
            };
            rec.onerror = () => {
                failSession('UNAVAILABLE');
            };
            rec.onstop = () => {
                if (segmentHandled) return;
                segmentHandled = true;
                if (!discarded && !errored && isCurrent() && segmentChunks.length > 0) {
                    const blob = new Blob(segmentChunks, { type: segmentMime });
                    const dur = Math.max(1, elapsed - segmentStart);
                    segStart = elapsed;
                    emitBlob(blob, segmentMime, dur);
                }
                activeStops = Math.max(0, activeStops - 1);
                if (!liveOrRetire()) return;
                if (rotating) {
                    rotating = false;
                    if (!discarded && isCurrent() && !paused && !finishing && !errored) {
                        if (!startSegment()) failSession('INTERRUPTED');
                    }
                } else if (!discarded && !finishing && !errored && !paused && isCurrent() && currentRec === rec) {
                    currentRec = null;
                    failSession('INTERRUPTED');
                }
                maybeNotifyDone();
            };
            try {
                if (!liveOrRetire()) return false;
                rec.start();
                currentRec = rec;
                return true;
            } catch (_) {
                return false;
            }
        };
        const stopSegment = (forRotate) => {
            const r = currentRec;
            if (!r || r.state === 'inactive') {
                if (!forRotate) maybeNotifyDone();
                return;
            }
            currentRec = null;
            activeStops += 1;
            if (forRotate) rotating = true;
            try {
                r.stop();
            } catch (_) {
                if (forRotate) rotating = false;
                activeStops = Math.max(0, activeStops - 1);
                maybeNotifyDone();
            }
        };
        const beginFinish = (cb) => {
            if (finishing) return;
            finishing = true;
            rotating = false;
            clearTimersAndListeners();
            if (globalThis.__tvStoryRec && globalThis.__tvStoryRec.token === token) {
                globalThis.__tvStoryRec = null;
            }
            finishWaiter = cb;
            stopSegment(false);
            maybeNotifyDone();
        };
        ampTimer = setInterval(() => {
            if (discarded || !liveOrRetire()) return;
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
        clockTimer = setInterval(() => {
            if (discarded || !liveOrRetire() || paused || finishing || errored) return;
            elapsed += 1;
            onTick(elapsed);
            if (elapsed >= 1800) {
                beginFinish(() => {
                    if (!discarded && isCurrent()) onLimitReached();
                });
                return;
            }
            if (elapsed - segStart >= 30 && !rotating && currentRec && currentRec.state === 'recording') {
                stopSegment(true);
            }
        }, 1000);
        onVis = () => {
            if (discarded || !liveOrRetire() || finishing || errored) return;
            if (document.hidden && !paused) onBackgroundNotice();
        };
        document.addEventListener('visibilitychange', onVis);
        if (!startSegment()) {
            releaseMedia();
            onReady(false, 'UNAVAILABLE');
            return;
        }
        globalThis.__tvStoryRec = {
            token,
            pause: () => {
                paused = true;
                try { if (currentRec && currentRec.state === 'recording') currentRec.pause(); } catch (_) {}
            },
            resume: () => {
                if (discarded || finishing || errored || !liveOrRetire()) return false;
                paused = false;
                if (currentRec && currentRec.state === 'paused') {
                    try { if (!liveOrRetire()) return false; currentRec.resume(); return true; } catch (_) { return false; }
                }
                if (currentRec && currentRec.state === 'recording') return true;
                if (rotating || activeStops > 0) return true;
                return startSegment();
            },
            finish: (cb) => beginFinish(cb),
            discard: retireMedia
        };
        onReady(true, '');
    }).catch((err) => {
        if (!isCurrent()) return;
        const name = err && err.name ? String(err.name) : '';
        onReady(false, name === 'NotAllowedError' ? 'DENIED' : 'UNAVAILABLE');
    });
})()""")

private fun browserStoryPause(token: Int): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    if (!s || s.token !== token) return;
    s.pause();
})()""")

private fun browserStoryResume(token: Int): Boolean = js("""(() => {
    const s = globalThis.__tvStoryRec;
    if (!s || s.token !== token) return false;
    return !!s.resume();
})()""")

private fun browserStoryFinish(token: Int, done: () -> Unit): Unit = js("""(() => {
    const s = globalThis.__tvStoryRec;
    if (!s || s.token !== token) { done(); return; }
    s.finish(done);
})()""")

private fun browserStoryDiscard(nextToken: Int): Unit = js("""(() => {
    globalThis.__tvStoryRecToken = nextToken;
    const s = globalThis.__tvStoryRec;
    globalThis.__tvStoryRec = null;
    if (!s) return;
    s.discard();
})()""")

private fun browserStoryDiscardOwned(ownerToken: Int, nextToken: Int): Unit = js("""(() => {
    if (globalThis.__tvStoryRecToken !== ownerToken) return;
    globalThis.__tvStoryRecToken = nextToken;
    const s = globalThis.__tvStoryRec;
    globalThis.__tvStoryRec = null;
    if (s) s.discard();
})()""")
