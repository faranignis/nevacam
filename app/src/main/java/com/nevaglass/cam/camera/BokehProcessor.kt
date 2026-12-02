package com.nevaglass.cam.camera

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.max

/**
 * Efek bokeh real-time (OpenGL ES 2) yang dipasang ke preview dan perekaman video:
 * frame kamera -> versi kecil -> blur cakram -> digabung dengan frame tajam memakai mask fokus.
 */
class BokehProcessor(private val focus: FocusState, private val tracker: SubjectTracker) : SurfaceProcessor {
    private val thread = HandlerThread("bokeh-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    val executor = Executor { handler.post(it) }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private val outputs = LinkedHashMap<SurfaceOutput, EGLSurface>()
    private var inputs = 0
    private var released = false
    private var destroyed = false
    private var failed = false

    private var down = 0
    private var blur = 0
    private var disk = 0
    private var compose = 0
    private var maskTex = 0
    private var hasMask = false
    private var analyzing = false
    private var lastAnalysis = 0L

    // Pengaman kecerahan: hasil akhir diukur terhadap frame asli dan digandakan bila lebih gelap (bug GPU tertentu).
    private var sourceLuma = -1f
    private var lastLumaCheck = 0L
    private var gain = 1f

    private var fbW = 0
    private var fbH = 0
    private val fbo = IntArray(2)
    private val fboTex = IntArray(2)

    // Nilai teranimasi: perpindahan fokus mulus (rack focus).
    private var cx = 0.5f
    private var cy = 0.45f
    private var rx = 0.28f
    private var ry = 0.24f
    private var power = 0f
    private var invert = 0f

    private val quad = floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uvs = floats(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    init {
        handler.post {
            runCatching { initGl() }.onFailure { failed = true; Log.e(TAG, "GL gagal", it) }
        }
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (failed || released) { request.willNotProvideSurface(); return }
        inputs++
        val tex = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val size = request.resolution
        val st = SurfaceTexture(tex).apply { setDefaultBufferSize(size.width, size.height) }
        val surface = Surface(st)
        val stMatrix = FloatArray(16)
        st.setOnFrameAvailableListener({
            if (!destroyed) {
                runCatching {
                    EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
                    st.updateTexImage()
                    st.getTransformMatrix(stMatrix)
                    draw(tex, st.timestamp, stMatrix, size.width, size.height)
                }.onFailure { Log.w(TAG, "frame dilewati", it) }
            }
        }, handler)
        request.provideSurface(surface, executor) {
            st.setOnFrameAvailableListener(null)
            st.release()
            surface.release()
            if (!destroyed) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            inputs--
            maybeDestroy()
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        if (failed || released) { surfaceOutput.close(); return }
        val surface = surfaceOutput.getSurface(executor) {
            outputs.remove(surfaceOutput)?.let { egl ->
                if (!destroyed) {
                    EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
                    EGL14.eglDestroySurface(display, egl)
                }
            }
            surfaceOutput.close()
            maybeDestroy()
        }
        val egl = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (egl == null || egl == EGL14.EGL_NO_SURFACE) surfaceOutput.close() else outputs[surfaceOutput] = egl
    }

    fun release() {
        handler.post { released = true; maybeDestroy() }
    }

    private fun maybeDestroy() {
        if (!released || destroyed || inputs > 0) return
        destroyed = true
        outputs.forEach { (o, s) -> EGL14.eglDestroySurface(display, s); o.close() }
        outputs.clear()
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, pbuffer)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
        thread.quitSafely()
    }

    private fun initGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1))
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0)
        config = configs[0]
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        pbuffer = EGL14.eglCreatePbufferSurface(display, config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context))
        down = program(Shaders.VERTEX, Shaders.DOWN)
        blur = program(Shaders.VERTEX_PLAIN, Shaders.BLUR)
        disk = program(Shaders.VERTEX_PLAIN, Shaders.DISK)
        compose = program(Shaders.VERTEX_COMPOSE, Shaders.COMPOSE)
        maskTex = newTexture(GLES20.GL_TEXTURE_2D)
    }

    private fun draw(tex: Int, timestamp: Long, st: FloatArray, bufW: Int, bufH: Int) {
        // Bila matriks kamera memutar 90 derajat, lebar dan tinggi bertukar.
        val swapped = kotlin.math.abs(st[0]) < 0.5f
        val w = if (swapped) bufH else bufW
        val h = if (swapped) bufW else bufH
        val scale = 480f / max(w, h)
        ensureFbo(max(1, (w * scale).toInt()), max(1, (h * scale).toInt()))

        val ease = 0.14f
        cx += (focus.x - cx) * ease
        cy += (focus.y - cy) * ease
        rx += (focus.rx - rx) * ease
        ry += (focus.ry - ry) * ease
        power += (focus.strength - power) * ease
        invert += ((if (focus.background) 1f else 0f) - invert) * ease

        // 1) Versi kecil dari frame kamera.
        target(fbo[0])
        GLES20.glUseProgram(down)
        bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex, down, "uTex")
        matrix(down, "uTexMatrix", st)
        quad(down)
        val now = System.currentTimeMillis()
        if (now - lastLumaCheck > 400) sourceLuma = meanLuma()
        if (!analyzing && now - lastAnalysis > 110) {
            lastAnalysis = now
            analyze()
        }

        // 2) Haluskan sedikit, lalu blur cakram yang mengabaikan piksel subjek.
        val radius = power * 0.036f * max(fbW, fbH)
        blurPass(fboTex[0], fbo[1], radius / 10f / fbW, 0f)
        blurPass(fboTex[1], fbo[0], 0f, radius / 10f / fbH)
        target(fbo[1])
        GLES20.glUseProgram(disk)
        bind(0, GLES20.GL_TEXTURE_2D, fboTex[0], disk, "uTex")
        uniform(disk, "uStep", radius / fbW, radius / fbH)
        focusUniforms(disk)
        quad(disk)

        val inverse = FloatArray(16)
        Matrix.invertM(inverse, 0, st, 0)
        if (now - lastLumaCheck > 400) {
            lastLumaCheck = now
            // Gambar hasil akhir ke framebuffer kecil, ukur kecerahannya, lalu bandingkan dengan frame asli.
            target(fbo[0])
            GLES20.glUseProgram(compose)
            bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex, compose, "uTex")
            bind(1, GLES20.GL_TEXTURE_2D, fboTex[1], compose, "uBlur")
            matrix(compose, "uTexMatrix", st)
            matrix(compose, "uInverse", inverse)
            focusUniforms(compose)
            uniform(compose, "uPower", power)
            uniform(compose, "uGain", 1f)
            quad(compose)
            val out = meanLuma()
            val want = if (out > 0.02f && sourceLuma > 0.05f) (sourceLuma / out).coerceIn(1f, 3f) else 1f
            gain += (want - gain) * 0.5f
            if (gain > 1.15f) Log.w(TAG, "hasil lebih gelap dari sumber, gain=$gain")
        }

        // 3) Gabungkan ke setiap output (preview dan encoder video).
        val out = FloatArray(16)
        for ((output, surface) in outputs) {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) continue
            output.updateTransformMatrix(out, st)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, output.size.width, output.size.height)
            GLES20.glUseProgram(compose)
            bind(0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex, compose, "uTex")
            bind(1, GLES20.GL_TEXTURE_2D, fboTex[1], compose, "uBlur")
            matrix(compose, "uTexMatrix", out)
            matrix(compose, "uInverse", inverse)
            focusUniforms(compose)
            uniform(compose, "uPower", power)
            uniform(compose, "uGain", gain)
            quad(compose)
            EGLExt.eglPresentationTimeANDROID(display, surface, timestamp)
            EGL14.eglSwapBuffers(display, surface)
        }
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
    }

    /** Rata-rata kecerahan (0..1) dari framebuffer yang sedang aktif, sampel jarang. */
    private fun meanLuma(): Float {
        val buf = ByteBuffer.allocateDirect(fbW * fbH * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, fbW, fbH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        var sum = 0L
        var n = 0
        var i = 0
        while (i + 2 < buf.capacity()) {
            sum += (buf.get(i).toInt() and 0xff) * 3 + (buf.get(i + 1).toInt() and 0xff) * 6 + (buf.get(i + 2).toInt() and 0xff)
            n++
            i += 4 * 37
        }
        return if (n == 0) 0f else sum / (n * 10f * 255f)
    }

    private fun focusUniforms(p: Int) {
        bind(2, GLES20.GL_TEXTURE_2D, maskTex, p, "uMask")
        uniform(p, "uCenter", cx, cy)
        uniform(p, "uRadius", rx, ry)
        uniform(p, "uInvert", invert)
        uniform(p, "uUseMask", if (hasMask) 1f else 0f)
    }

    private fun analyze() {
        analyzing = true
        val buf = ByteBuffer.allocateDirect(fbW * fbH * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, fbW, fbH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val raw = Bitmap.createBitmap(fbW, fbH, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buf)
        mainHandler.post {
            // glReadPixels mulai dari baris bawah, jadi dibalik dulu agar tegak.
            val flip = android.graphics.Matrix().apply { postScale(1f, -1f) }
            val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, flip, false)
            tracker.analyze(upright, { mask, w, h -> handler.post { uploadMask(mask, w, h) } }) {
                handler.post { analyzing = false }
            }
        }
    }

    private fun uploadMask(mask: ByteBuffer, w: Int, h: Int) {
        if (destroyed) return
        hasMask = w > 0 && h > 0
        if (!hasMask) return
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0,
            GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, mask)
    }

    private fun ensureFbo(w: Int, h: Int) {
        if (w == fbW && h == fbH) return
        if (fbW != 0) {
            GLES20.glDeleteFramebuffers(2, fbo, 0)
            GLES20.glDeleteTextures(2, fboTex, 0)
        }
        fbW = w
        fbH = h
        GLES20.glGenFramebuffers(2, fbo, 0)
        for (i in 0..1) {
            fboTex[i] = newTexture(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex[i], 0)
        }
    }

    private fun target(framebuffer: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
        GLES20.glViewport(0, 0, fbW, fbH)
    }

    private fun blurPass(source: Int, destination: Int, dx: Float, dy: Float) {
        target(destination)
        GLES20.glUseProgram(blur)
        bind(0, GLES20.GL_TEXTURE_2D, source, blur, "uTex")
        uniform(blur, "uStep", dx, dy)
        quad(blur)
    }

    private fun bind(unit: Int, type: Int, texture: Int, program: Int, name: String) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(type, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, name), unit)
    }

    private fun matrix(p: Int, name: String, m: FloatArray) =
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, name), 1, false, m, 0)

    private fun uniform(p: Int, name: String, v: Float) = GLES20.glUniform1f(GLES20.glGetUniformLocation(p, name), v)
    private fun uniform(p: Int, name: String, a: Float, b: Float) = GLES20.glUniform2f(GLES20.glGetUniformLocation(p, name), a, b)

    private fun quad(p: Int) {
        val pos = GLES20.glGetAttribLocation(p, "aPos")
        val uv = GLES20.glGetAttribLocation(p, "aUv")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, uvs)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun newTexture(type: Int): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(type, t[0])
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(type, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return t[0]
    }

    private fun program(vertex: String, fragment: String): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(p) }
        return p
    }

    private fun floats(a: FloatArray) =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private companion object { const val TAG = "NevaBokeh" }
}

class BokehEffect(targets: Int, processor: BokehProcessor) :
    CameraEffect(targets, processor.executor, processor, { t -> Log.e("NevaBokeh", "efek gagal", t) })
