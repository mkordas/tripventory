package io.tripventory.compose

/** The web always offers the button; a browser without a recorder or a page that is not secure gets a clear message when tapped. */
actual fun platformVoiceInputSupported(): Boolean = true

actual fun platformStartVoiceInput(onStarted: (Boolean) -> Unit) = browserStartRecording(onStarted)

actual fun platformStopVoiceInput(onClip: (VoiceClip?) -> Unit) =
    browserStopRecording { mimeType, base64 -> onClip(if (base64.isEmpty()) null else VoiceClip(mimeType, base64)) }

/** Records with MediaRecorder; stops by itself after 45 s so the clip stays small. */
private fun browserStartRecording(onStarted: (Boolean) -> Unit): Unit = js("""(() => {
    if (typeof MediaRecorder === 'undefined' || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) { onStarted(false); return; }
    navigator.mediaDevices.getUserMedia({ audio: true }).then((stream) => {
        const chunks = [];
        const rec = new MediaRecorder(stream);
        rec.ondataavailable = (e) => { if (e.data && e.data.size) chunks.push(e.data); };
        const stopped = new Promise((resolve) => { rec.onstop = resolve; });
        rec.start();
        const timer = setTimeout(() => { try { if (rec.state !== 'inactive') rec.stop(); } catch (_) {} }, 45000);
        globalThis.__tvVoice = { rec, stream, chunks, stopped, timer };
        onStarted(true);
    }).catch(() => onStarted(false));
})()""")

/** Stops, decodes the recording and re-encodes it as 16 kHz mono 16-bit WAV, which the parser reads in every browser. */
private fun browserStopRecording(onClip: (String, String) -> Unit): Unit = js("""(() => {
    const v = globalThis.__tvVoice;
    globalThis.__tvVoice = null;
    if (!v) { onClip('', ''); return; }
    clearTimeout(v.timer);
    (async () => {
        try {
            if (v.rec.state !== 'inactive') v.rec.stop();
            await v.stopped;
            v.stream.getTracks().forEach((t) => t.stop());
            const blob = new Blob(v.chunks, { type: v.rec.mimeType || 'audio/webm' });
            if (!blob.size) { onClip('', ''); return; }
            const ctx = new (globalThis.AudioContext || globalThis.webkitAudioContext)();
            const decoded = await ctx.decodeAudioData(await blob.arrayBuffer());
            ctx.close();
            const rate = 16000;
            const offline = new OfflineAudioContext(1, Math.max(1, Math.ceil(decoded.duration * rate)), rate);
            const src = offline.createBufferSource();
            src.buffer = decoded;
            src.connect(offline.destination);
            src.start();
            const pcm = (await offline.startRendering()).getChannelData(0);
            const bytes = new Uint8Array(44 + pcm.length * 2);
            const view = new DataView(bytes.buffer);
            const text = (o, s) => { for (let i = 0; i < s.length; i++) view.setUint8(o + i, s.charCodeAt(i)); };
            text(0, 'RIFF'); view.setUint32(4, 36 + pcm.length * 2, true); text(8, 'WAVE'); text(12, 'fmt ');
            view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true);
            view.setUint32(24, rate, true); view.setUint32(28, rate * 2, true); view.setUint16(32, 2, true); view.setUint16(34, 16, true);
            text(36, 'data'); view.setUint32(40, pcm.length * 2, true);
            for (let i = 0; i < pcm.length; i++) {
                const s = Math.max(-1, Math.min(1, pcm[i]));
                view.setInt16(44 + i * 2, s < 0 ? s * 0x8000 : s * 0x7fff, true);
            }
            let binary = '';
            for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
            onClip('audio/wav', btoa(binary));
        } catch (_) {
            onClip('', '');
        }
    })();
})()""")
