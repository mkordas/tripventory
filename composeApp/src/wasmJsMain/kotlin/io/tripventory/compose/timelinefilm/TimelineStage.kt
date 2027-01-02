package io.tripventory.compose.timelinefilm

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asComposeCanvas
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.FramebufferFormat
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin

/** A canvas of its own beside the one of the page, with as many samples for every edge as the card gives. Null without WebGL 2. */
@JsFun("""(GL, width, height) => {
  try {
    if (typeof OffscreenCanvas !== 'function') return null;
    const canvas = new OffscreenCanvas(width, height);
    const handle = GL.createContext(canvas, { alpha: false, depth: false, stencil: true, antialias: true, premultipliedAlpha: true, preserveDrawingBuffer: false,
      powerPreference: 'high-performance', majorVersion: 2, minorVersion: 0, enableExtensionsByDefault: true });
    if (!handle) return null;
    const gl = GL.contexts[handle].GLctx;
    return { GL, canvas, handle, gl, samples: gl.getParameter(gl.SAMPLES), stencil: gl.getParameter(gl.STENCIL_BITS), page: 0 };
  } catch (e) { return null; }
}""")
private external fun openStage(gl: JsAny, width: Int, height: Int): JsAny?

/** The page draws with the same Skia, so its own context is current again right after every picture. */
@JsFun("(s) => { s.page = s.GL.currentContext ? s.GL.currentContext.handle : 0; s.GL.makeContextCurrent(s.handle); if (s.gl.isContextLost()) throw new Error('Lost'); }")
private external fun enter(stage: JsAny)

@JsFun("(s) => { s.GL.makeContextCurrent(s.page); }")
private external fun leave(stage: JsAny)

@JsFun("(s) => { s.GL.deleteContext(s.handle); const e = s.gl.getExtension('WEBGL_lose_context'); if (e) e.loseContext(); s.canvas.width = 1; s.canvas.height = 1; }")
private external fun closeStage(stage: JsAny)

@JsFun("(s) => s.canvas")
private external fun canvasOf(stage: JsAny): JsAny

@JsFun("(s) => s.samples")
private external fun samplesOf(stage: JsAny): Int

@JsFun("(s) => s.stencil")
private external fun stencilOf(stage: JsAny): Int

/** Paints pictures of the film on the graphics card, where the encoder takes them without a copy through the memory of Skia. */
internal class TimelineStage private constructor(private val stage: JsAny, private val context: DirectContext, private val target: BackendRenderTarget, private val surface: Surface) {
    private val canvas = surface.canvas.asComposeCanvas()

    /** [take] must read the canvas before it returns; the browser clears it after this turn. */
    fun paint(draw: (Canvas) -> Unit, take: (JsAny) -> Unit) {
        enter(stage)
        try { draw(canvas); context.flush(); take(canvasOf(stage)) } finally { leave(stage) }
    }

    fun close() {
        try { enter(stage) } catch (_: Throwable) { }
        try { surface.close(); target.close(); context.close() } catch (_: Throwable) { } finally { leave(stage) }
        closeStage(stage)
    }

    companion object {
        fun open(width: Int, height: Int): TimelineStage? {
            val stage = openStage(GL, width, height) ?: return null
            val made = try {
                enter(stage)
                val context = DirectContext.makeGL()
                val target = BackendRenderTarget.makeGL(width, height, samplesOf(stage), stencilOf(stage), 0, FramebufferFormat.GR_GL_RGBA8)
                Surface.makeFromBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT, SurfaceColorFormat.RGBA_8888, ColorSpace.sRGB)?.let { TimelineStage(stage, context, target, it) }
            } catch (_: Throwable) { null } finally { leave(stage) }
            if (made == null) closeStage(stage)
            return made
        }
    }
}
