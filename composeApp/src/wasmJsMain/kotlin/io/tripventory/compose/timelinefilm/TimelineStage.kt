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

/**
 * A canvas of its own beside the one of the page. A graphics card smooths every edge with samples, which leaves almost nothing
 * to the processor. Null without a real card: where the browser only imitates one, Skia is faster on the processor.
 */
@JsFun("""(GL, width, height) => {
  try {
    if (typeof OffscreenCanvas !== 'function') return null;
    const canvas = new OffscreenCanvas(width, height);
    const handle = GL.createContext(canvas, { alpha: false, depth: false, stencil: true, antialias: true, premultipliedAlpha: true, preserveDrawingBuffer: false,
      powerPreference: 'high-performance', failIfMajorPerformanceCaveat: true, majorVersion: 2, minorVersion: 0, enableExtensionsByDefault: true });
    if (!handle) return null;
    const gl = GL.contexts[handle].GLctx;
    // Some browsers hand out an imitated card in spite of the refusal above. Its name tells; it is read here and goes nowhere.
    const info = gl.getExtension('WEBGL_debug_renderer_info');
    if (/swiftshader|llvmpipe|softpipe|software|basic render/i.test(String(gl.getParameter(info ? info.UNMASKED_RENDERER_WEBGL : gl.RENDERER)))) { GL.deleteContext(handle); return null; }
    return { GL, canvas, handle, gl, samples: gl.getParameter(gl.SAMPLES), stencil: gl.getParameter(gl.STENCIL_BITS), page: 0 };
  } catch (e) { return null; }
}""")
private external fun openStage(gl: JsAny, width: Int, height: Int): JsAny?

/**
 * Turns the canvas into the three planes of a video: BT.709 in the usual limited range, colour at half the size. Left to
 * themselves, browsers write anything from BT.601 to full range, and a player that ignores the label shows it washed out.
 */
@JsFun("""(source, width, height) => {
  const canvas = new OffscreenCanvas(width / 4, height * 3 / 2);
  const gl = canvas.getContext('webgl2', { alpha: true, antialias: false, depth: false, premultipliedAlpha: false });
  if (!gl) return null;
  const shader = (kind, text) => { const s = gl.createShader(kind); gl.shaderSource(s, text); gl.compileShader(s); return s; };
  const program = gl.createProgram();
  gl.attachShader(program, shader(gl.VERTEX_SHADER, `#version 300 es
    void main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }`));
  gl.attachShader(program, shader(gl.FRAGMENT_SHADER, `#version 300 es
    precision highp float; uniform highp sampler2D picture; uniform ivec2 size; out vec4 bytes;
    vec3 at(int x, int y) { return texelFetch(picture, ivec2(x, y), 0).rgb; }
    float luma(int x, int y) { return (16.0 + 219.0 * dot(at(x, y), vec3(0.2126, 0.7152, 0.0722))) / 255.0; }
    float chroma(int x, int y, bool red) {
      vec3 c = (at(x, y) + at(x + 1, y) + at(x, y + 1) + at(x + 1, y + 1)) / 4.0; float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
      return (128.0 + 224.0 * (red ? (c.r - l) / 1.5748 : (c.b - l) / 1.8556)) / 255.0;
    }
    void main() {
      ivec2 p = ivec2(gl_FragCoord.xy);
      if (p.y < size.y) { int x = p.x * 4; bytes = vec4(luma(x, p.y), luma(x + 1, p.y), luma(x + 2, p.y), luma(x + 3, p.y)); return; }
      int row = p.y - size.y, half_ = size.x / 2; bool red = row >= size.y / 4; if (red) row -= size.y / 4;
      int first = p.x * 4, line = row * 2; if (first >= half_) { first -= half_; line += 1; }
      bytes = vec4(chroma(first * 2, line * 2, red), chroma(first * 2 + 2, line * 2, red), chroma(first * 2 + 4, line * 2, red), chroma(first * 2 + 6, line * 2, red));
    }`));
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) return null;
  gl.useProgram(program); gl.uniform2i(gl.getUniformLocation(program, 'size'), width, height);
  gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
  for (const k of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER]) gl.texParameteri(gl.TEXTURE_2D, k, gl.NEAREST);
  for (const k of [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D, k, gl.CLAMP_TO_EDGE);
  gl.disable(gl.DITHER); gl.viewport(0, 0, width / 4, height * 3 / 2);
  const planes = new Uint8Array(width * height * 3 / 2);
  return { gl, planes, read: () => {
    if (gl.isContextLost()) throw new Error('Lost');
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, source);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    gl.readPixels(0, 0, width / 4, height * 3 / 2, gl.RGBA, gl.UNSIGNED_BYTE, planes);
    return planes;
  }, close: () => { const e = gl.getExtension('WEBGL_lose_context'); if (e) e.loseContext(); } };
}""")
private external fun openPlanes(canvas: JsAny, width: Int, height: Int): JsAny?

@JsFun("(p) => p.read()")
private external fun readPlanes(planes: JsAny): JsAny

@JsFun("(p) => p.close()")
private external fun closePlanes(planes: JsAny)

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

/** Paints pictures of the film on the graphics card and hands them over in the colours of a video. */
internal class TimelineStage private constructor(private val stage: JsAny, private val planes: JsAny, private val context: DirectContext, private val target: BackendRenderTarget, private val surface: Surface) {
    private val canvas = surface.canvas.asComposeCanvas()

    /** [take] gets the planes of the picture and must be done with them when it returns; the next picture uses them again. */
    fun paint(draw: (Canvas) -> Unit, take: (JsAny) -> Unit) {
        enter(stage)
        try { draw(canvas); context.flush(); take(readPlanes(planes)) } finally { leave(stage) }
    }

    fun close() {
        try { enter(stage) } catch (_: Throwable) { }
        try { surface.close(); target.close(); context.close() } catch (_: Throwable) { } finally { leave(stage) }
        closePlanes(planes); closeStage(stage)
    }

    companion object {
        fun open(width: Int, height: Int): TimelineStage? {
            val stage = openStage(GL, width, height) ?: return null
            val planes = openPlanes(canvasOf(stage), width, height)
            if (planes == null) { closeStage(stage); return null }
            val made = try {
                enter(stage)
                val context = DirectContext.makeGL()
                val target = BackendRenderTarget.makeGL(width, height, samplesOf(stage), stencilOf(stage), 0, FramebufferFormat.GR_GL_RGBA8)
                Surface.makeFromBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT, SurfaceColorFormat.RGBA_8888, ColorSpace.sRGB)?.let { TimelineStage(stage, planes, context, target, it) }
            } catch (_: Throwable) { null } finally { leave(stage) }
            if (made == null) { closePlanes(planes); closeStage(stage) }
            return made
        }
    }
}
