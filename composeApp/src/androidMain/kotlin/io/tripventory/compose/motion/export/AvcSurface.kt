package io.tripventory.compose.motion.export

import android.graphics.Bitmap
import android.opengl.EGL14.*
import android.opengl.EGLExt
import android.opengl.GLES20.*
import android.opengl.GLUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** EGL and GL are thread-local. Create, submit and close on the same dedicated worker. */
internal class AvcSurface(private val input: Surface) : AutoCloseable {
    private val display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private var uploaded: Int? = null
    private val vertices = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        position(0)
    }

    fun prepare(width: Int, height: Int) {
        check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0))
        val attributes = intArrayOf(EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            0x3142, 1, EGL_NONE) // EGL_RECORDABLE_ANDROID
        val cfg = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        check(eglChooseConfig(display, attributes, 0, cfg, 0, 1, count, 0) && count[0] == 1)
        context = eglCreateContext(display, cfg[0], EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
        check(context != EGL_NO_CONTEXT)
        window = eglCreateWindowSurface(display, cfg[0], input, intArrayOf(EGL_NONE), 0)
        check(window != EGL_NO_SURFACE && eglMakeCurrent(display, window, window, context))
        val program = glCreateProgram()
        fun attach(type: Int, source: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, count, 0)
            check(count[0] == GL_TRUE)
            glAttachShader(program, shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """
            attribute vec2 pos;
            varying highp vec2 uv;
            void main() {
                gl_Position = vec4(pos, 0., 1.);
                uv = vec2(0.5 + pos.x * 0.5, 0.5 - pos.y * 0.5);
            }
        """.trimIndent())
        attach(GL_FRAGMENT_SHADER, """
            precision highp float;
            varying highp vec2 uv;
            uniform sampler2D frame;
            void main() { gl_FragColor = texture2D(frame, uv); }
        """.trimIndent())
        glLinkProgram(program)
        glGetProgramiv(program, GL_LINK_STATUS, count, 0)
        check(count[0] == GL_TRUE)
        glUseProgram(program)
        val pos = glGetAttribLocation(program, "pos")
        glVertexAttribPointer(pos, 2, GL_FLOAT, false, 0, vertices)
        glEnableVertexAttribArray(pos)
        glViewport(0, 0, width, height)
        glGenTextures(1, count, 0)
        glBindTexture(GL_TEXTURE_2D, count[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        check(glGetError() == GL_NO_ERROR)
    }

    fun submit(bitmap: Bitmap, index: Int, fps: Int) {
        if (uploaded != bitmap.generationId) {
            GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, bitmap)
            uploaded = bitmap.generationId
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        check(glGetError() == GL_NO_ERROR)
        check(EGLExt.eglPresentationTimeANDROID(display, window, motionPtsUs(index, fps) * 1000L))
        check(eglSwapBuffers(display, window))
    }

    override fun close() {
        try {
            if (display != EGL_NO_DISPLAY) {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
                if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
                if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
                eglReleaseThread()
                eglTerminate(display)
            }
        } finally { input.release() }
    }
}
