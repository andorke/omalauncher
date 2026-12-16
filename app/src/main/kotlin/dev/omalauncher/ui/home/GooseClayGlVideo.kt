package dev.omalauncher.ui.home

import android.content.Context
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs

private const val CLAY_VERTEX_SHADER = """
attribute vec2 aPos;
attribute vec2 aUv;
varying vec2 vUv;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vUv = aUv;
}
"""

private const val CLAY_FRAGMENT_SHADER = """
#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uTex0;
uniform samplerExternalOES uTex1;
uniform mat4 uMat0;
uniform mat4 uMat1;
uniform float uAlpha0;
uniform float uAlpha1;
uniform float uInset;
varying vec2 vUv;
vec4 stackedUv(mat4 mtx) {
    float cy = clamp(vUv.y, uInset, 1.0 - uInset);
    vec2 rgb = (mtx * vec4(vUv.x, 0.5 + cy * 0.5, 0.0, 1.0)).xy;
    vec2 mask = (mtx * vec4(vUv.x, cy * 0.5, 0.0, 1.0)).xy;
    return vec4(rgb, mask);
}
vec4 premultiply(vec3 rgb, float mask) {
    float a = smoothstep(0.035, 0.965, mask);
    return vec4(rgb * a, a);
}
void main() {
    vec4 c = vec4(0.0);
    if (uAlpha0 > 0.004) {
        vec4 uv = stackedUv(uMat0);
        c += premultiply(texture2D(uTex0, uv.xy).rgb, texture2D(uTex0, uv.zw).r) * uAlpha0;
    }
    if (uAlpha1 > 0.004) {
        vec4 uv = stackedUv(uMat1);
        c += premultiply(texture2D(uTex1, uv.xy).rgb, texture2D(uTex1, uv.zw).r) * uAlpha1;
    }
    gl_FragColor = clamp(c, 0.0, 1.0);
}
"""

private class ClayGlPipeline(
    surface: SurfaceTexture,
    private val deckCount: Int,
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var aPos = -1
    private var aUv = -1
    private var uTex0 = -1
    private var uTex1 = -1
    private var uMat0 = -1
    private var uMat1 = -1
    private var uAlpha0 = -1
    private var uAlpha1 = -1
    private var uInset = -1
    private val quadBuf: FloatBuffer
    val texIds = IntArray(2)
    val surfaceTextures = arrayOfNulls<SurfaceTexture>(2)
    val surfaces = arrayOfNulls<Surface>(2)
    val matrices = Array(2) { FloatArray(16).also { Matrix.setIdentityM(it, 0) } }

    init {
        val verts = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )
        quadBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        quadBuf.put(verts).position(0)

        try {
            initialize(surface)
        } catch (failure: Throwable) {
            release()
            throw failure
        }
    }

    private fun initialize(surface: SurfaceTexture) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(eglDisplay, version, 0, version, 1))
        val cfgAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numCfg = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, configs, 0, 1, numCfg, 0) && numCfg[0] > 0)
        val cfg = checkNotNull(configs[0])
        val ctxAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT)
        val surfAttrs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surface, surfAttrs, 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE)
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext))

        program = buildProgram(CLAY_VERTEX_SHADER, CLAY_FRAGMENT_SHADER)
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aUv = GLES20.glGetAttribLocation(program, "aUv")
        uTex0 = GLES20.glGetUniformLocation(program, "uTex0")
        uTex1 = GLES20.glGetUniformLocation(program, "uTex1")
        uMat0 = GLES20.glGetUniformLocation(program, "uMat0")
        uMat1 = GLES20.glGetUniformLocation(program, "uMat1")
        uAlpha0 = GLES20.glGetUniformLocation(program, "uAlpha0")
        uAlpha1 = GLES20.glGetUniformLocation(program, "uAlpha1")
        uInset = GLES20.glGetUniformLocation(program, "uInset")

        GLES20.glGenTextures(2, texIds, 0)
        for (i in 0 until 2) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texIds[i])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            if (i < deckCount) {
                val st = SurfaceTexture(texIds[i])
                surfaceTextures[i] = st
                surfaces[i] = Surface(st)
            }
        }
    }

    fun updateDeckTexture(idx: Int) {
        val st = surfaceTextures[idx] ?: return
        st.updateTexImage()
        st.getTransformMatrix(matrices[idx])
    }

    fun draw(width: Int, height: Int, alpha0: Float, alpha1: Float): Boolean {
        if (width <= 0 || height <= 0 || eglSurface == EGL14.EGL_NO_SURFACE || eglDisplay == EGL14.EGL_NO_DISPLAY) {
            return false
        }
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (alpha0 > 0.004f || alpha1 > 0.004f) {
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texIds[0])
            GLES20.glUniform1i(uTex0, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texIds[1])
            GLES20.glUniform1i(uTex1, 1)
            GLES20.glUniformMatrix4fv(uMat0, 1, false, matrices[0], 0)
            GLES20.glUniformMatrix4fv(uMat1, 1, false, matrices[1], 0)
            GLES20.glUniform1f(uAlpha0, alpha0)
            GLES20.glUniform1f(uAlpha1, alpha1)
            GLES20.glUniform1f(uInset, 0.004f)
            quadBuf.position(0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadBuf)
            quadBuf.position(2)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quadBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aUv)
        }
        return EGL14.eglSwapBuffers(eglDisplay, eglSurface) && EGL14.eglGetError() == EGL14.EGL_SUCCESS
    }

    fun release() {
        val (surfs, sts) = releaseEglAndTakeSurfaces()
        for (i in 0 until 2) {
            runCatching { surfs[i]?.release() }
            runCatching { sts[i]?.release() }
        }
    }

    fun releaseEglAndTakeSurfaces(): Pair<Array<Surface?>, Array<SurfaceTexture?>> {
        val takenSurfs = surfaces.copyOf()
        val takenSts = surfaceTextures.copyOf()
        for (i in 0 until 2) {
            surfaces[i] = null
            surfaceTextures[i] = null
        }
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        if (texIds[0] != 0) GLES20.glDeleteTextures(2, texIds, 0)
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
        return takenSurfs to takenSts
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(p) }
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
        return s
    }
}

private class ClayDeckSlot {
    var generation: Int = 0
    var player: MediaPlayer? = null
    var clip: GooseClayClipId? = null
    var preparing: Boolean = false
    var acceptingFrames: Boolean = false
    var hasFrame: Boolean = false
    var frameDirty: Boolean = false
    var completed: Boolean = false
    var prewarming: Boolean = false
    var standbyReady: Boolean = false
    var standbySeekMs: Int = 0
    var openedAtMs: Long = 0L
    var retryCount: Int = 0
    var lastSpeed: Float = 1f
    var lastSeekAtMs: Long = 0L

    fun detachPlayer(resetRetries: Boolean = true): MediaPlayer? {
        generation++
        val p = player
        player = null
        clip = null
        preparing = false
        acceptingFrames = false
        hasFrame = false
        frameDirty = false
        completed = false
        prewarming = false
        standbyReady = false
        standbySeekMs = 0
        openedAtMs = 0L
        if (resetRetries) retryCount = 0
        lastSpeed = 1f
        return p
    }

    fun releasePlayer(resetRetries: Boolean = true) {
        val p = detachPlayer(resetRetries)
        if (p != null) {
            disposeMediaPlayer(p)
        }
    }
}

private fun disposeMediaPlayer(p: MediaPlayer) {
    runCatching { p.setOnCompletionListener(null) }
    runCatching { p.setOnErrorListener(null) }
    runCatching { p.setOnSeekCompleteListener(null) }
    runCatching { p.stop() }
    runCatching { p.release() }
}

private class ClayTileVideoController(
    context: Context,
    private val onFrameReadyMain: (Boolean) -> Unit,
    private val onFailedMain: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val appContext = context.applicationContext
    private val assets = appContext.assets
    private val mainHandler = Handler(appContext.mainLooper)
    private val glThread = HandlerThread("GooseClayTileGL").apply { start() }
    private val glHandler = Handler(glThread.looper)
    private val mediaIoThread = HandlerThread("GooseClayMediaIO").apply { start() }
    private val mediaIoHandler = Handler(mediaIoThread.looper)

    private var pipeline: ClayGlPipeline? = null
    private var ownedSurface: SurfaceTexture? = null
    private var viewW = 0
    private var viewH = 0
    private val slots = Array(2) { ClayDeckSlot() }
    private var activeSlot = 0
    private var crossfading = false
    private var crossfadeLoop = false
    private var crossfadeStartMs = 0L
    private var crossfadeWaitStartMs = 0L
    private var crossfadeDurationMs = 300L
    private var eglRecoveredOnce = false
    private var reportedFrameReady = false
    @Volatile private var released = false
    private var tickScheduled = false

    private var desiredTarget = GooseClayClipId.S00_IDLE
    private var desiredTrigger = 0
    private var desiredPortal: GooseClayClipId? = null
    private var desiredPortalPlaying = false
    private var desiredPortalRewinding = false
    private var desiredAnimate = true
    private var desiredActive = true
    private var audioLevelProvider: () -> Float = { 0f }
    private var portalProgressProvider: () -> Float = { 0f }
    private var lastAudioTuneAtMs = 0L

    private val tickRunnable = Runnable {
        tickScheduled = false
        onTick()
    }

    private fun releaseSlotAsync(slotIdx: Int, resetRetries: Boolean = true) {
        val p = slots[slotIdx].detachPlayer(resetRetries) ?: return
        mediaIoHandler.post { disposeMediaPlayer(p) }
    }

    private fun releasePipelineAsync() {
        val pipe = pipeline ?: return
        pipeline = null
        val (surfs, sts) = pipe.releaseEglAndTakeSurfaces()
        mediaIoHandler.post {
            for (i in 0 until 2) {
                runCatching { surfs[i]?.release() }
                runCatching { sts[i]?.release() }
            }
        }
    }

    private fun notifyFrameReady(ready: Boolean) {
        if (reportedFrameReady == ready) return
        reportedFrameReady = ready
        mainHandler.post { if (!released) onFrameReadyMain(ready) }
    }

    private fun failVideo() {
        glHandler.removeCallbacks(tickRunnable)
        tickScheduled = false
        releaseSlotAsync(0)
        releaseSlotAsync(1)
        crossfading = false
        crossfadeLoop = false
        crossfadeStartMs = 0L
        crossfadeWaitStartMs = 0L
        notifyFrameReady(false)
        mainHandler.post { if (!released) onFailedMain() }
    }

    fun updateParams(
        targetClip: GooseClayClipId,
        trigger: Int,
        portalClip: GooseClayClipId?,
        portalPlaying: Boolean,
        portalRewinding: Boolean,
        animate: Boolean,
        active: Boolean,
        audioProvider: () -> Float,
        portalProgress: () -> Float,
    ) {
        audioLevelProvider = audioProvider
        portalProgressProvider = portalProgress
        glHandler.post {
            if (released) return@post
            val prevPortal = desiredPortal
            val prevPortalPlaying = desiredPortalPlaying
            val prevActive = desiredActive
            val prevAnimate = desiredAnimate
            val prevTarget = desiredTarget
            val prevTrigger = desiredTrigger
            desiredTarget = targetClip
            desiredTrigger = trigger
            desiredPortal = portalClip
            desiredPortalPlaying = portalPlaying
            desiredPortalRewinding = portalRewinding
            desiredAnimate = animate
            desiredActive = active
            if (pipeline == null) return@post
            if (!active) {
                if (prevActive) {
                    glHandler.removeCallbacks(tickRunnable)
                    tickScheduled = false
                    releaseSlotAsync(0)
                    releaseSlotAsync(1)
                    crossfading = false
                    crossfadeLoop = false
                    crossfadeStartMs = 0L
                    crossfadeWaitStartMs = 0L
                }
                return@post
            }
            if (portalClip != prevPortal) {
                if (portalClip != null) {
                    startPortal(portalClip)
                } else {
                    val cur = slots[activeSlot]
                    if (shouldStartImmediatelyInsteadOfCrossfade(prevActive, cur.player != null, cur.hasFrame)) {
                        startImmediate(targetClip)
                    } else {
                        beginCrossfadeTo(targetClip, durationMs = 140L, isLoop = false)
                    }
                }
                scheduleTick(0L)
                return@post
            }
            if (portalClip != null && portalPlaying && !prevPortalPlaying && !portalRewinding) {
                val cur = slots[activeSlot]
                val mp = cur.player
                if (mp != null) {
                    cur.prewarming = false
                    cur.standbyReady = false
                    cur.acceptingFrames = true
                    if (!cur.hasFrame) cur.openedAtMs = SystemClock.uptimeMillis()
                    if (!runCatching { mp.isPlaying }.getOrDefault(false)) {
                        runCatching { mp.start() }
                        val speed = when (portalClip) {
                            GooseClayClipId.V2_IN -> 1.09f
                            GooseClayClipId.V3_OUT -> 1.275f
                            else -> 1f
                        }
                        applySpeed(cur, speed)
                    }
                } else if (!cur.preparing) {
                    startPortal(portalClip)
                }
                scheduleTick(0L)
                return@post
            }
            if (!prevActive || prevAnimate != animate) {
                if (portalClip != null) startPortal(portalClip) else startImmediate(targetClip)
                scheduleTick(0L)
                return@post
            }
            if (portalClip == null && (targetClip != prevTarget || trigger != prevTrigger)) {
                if (!animate) {
                    startImmediate(targetClip)
                } else {
                    requestTransitionTo(targetClip, forceReplay = trigger != prevTrigger && targetClip == prevTarget)
                }
            }
            scheduleTick(0L)
        }
    }

    fun release() {
        released = true
        glHandler.post {
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            releaseSlotAsync(0)
            releaseSlotAsync(1)
            crossfading = false
            crossfadeLoop = false
            crossfadeStartMs = 0L
            crossfadeWaitStartMs = 0L
            releasePipelineAsync()
            ownedSurface?.let { runCatching { it.release() } }
            ownedSurface = null
            notifyFrameReady(false)
            mediaIoHandler.post { mediaIoThread.quitSafely() }
            glThread.quitSafely()
        }
    }

    private fun initPipeline(surface: SurfaceTexture): Boolean {
        return try {
            releasePipelineAsync()
            val p = ClayGlPipeline(surface, deckCount = 2)
            pipeline = p
            for (i in 0 until 2) {
                p.surfaceTextures[i]?.setOnFrameAvailableListener({
                    val s = slots[i]
                    s.frameDirty = true
                    if (s.acceptingFrames) {
                        s.hasFrame = true
                        s.retryCount = 0
                        scheduleTick(0L)
                    }
                }, glHandler)
            }
            true
        } catch (error: Throwable) {
            android.util.Log.w("GooseClay", "Tile EGL", error)
            releasePipelineAsync()
            false
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        glHandler.post {
            if (released) {
                runCatching { surface.release() }
                return@post
            }
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            releaseSlotAsync(0)
            releaseSlotAsync(1)
            crossfading = false
            crossfadeLoop = false
            crossfadeStartMs = 0L
            crossfadeWaitStartMs = 0L
            val previous = ownedSurface
            if (previous != null && previous !== surface) {
                releasePipelineAsync()
                runCatching { previous.release() }
            }
            ownedSurface = surface
            viewW = width
            viewH = height
            eglRecoveredOnce = false
            notifyFrameReady(false)
            if (!initPipeline(surface)) {
                failVideo()
                return@post
            }
            if (desiredActive) {
                val portal = desiredPortal
                if (portal != null) startPortal(portal) else startImmediate(desiredTarget)
            }
            scheduleTick(0L)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        glHandler.post {
            viewW = width
            viewH = height
            scheduleTick(0L)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        glHandler.post {
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            releaseSlotAsync(0)
            releaseSlotAsync(1)
            crossfading = false
            crossfadeLoop = false
            crossfadeStartMs = 0L
            crossfadeWaitStartMs = 0L
            releasePipelineAsync()
            if (ownedSurface === surface) {
                ownedSurface = null
            }
            runCatching { surface.release() }
            notifyFrameReady(false)
        }
        return false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun startPortal(clip: GooseClayClipId, retryCount: Int = 0) {
        releaseSlotAsync(1 - activeSlot)
        crossfading = false
        crossfadeLoop = false
        crossfadeStartMs = 0L
        crossfadeWaitStartMs = 0L
        val speed = when (clip) {
            GooseClayClipId.V2_IN -> 1.09f
            GooseClayClipId.V3_OUT -> 1.275f
            else -> 1f
        }
        val spec = GooseClayCatalog.spec(clip)
        when {
            desiredPortalRewinding -> {
                val ms = (portalProgressProvider().coerceIn(0f, 1f) * spec.videoDurationMs).toInt()
                openClipIntoSlot(activeSlot, clip, loop = false, speed = 1f, startPausedAtMs = ms, prewarmOnly = true, seekMs = ms, retryCount = retryCount)
            }
            !desiredPortalPlaying -> {
                openClipIntoSlot(activeSlot, clip, loop = false, speed = speed, startPausedAtMs = 0, prewarmOnly = true, seekMs = 0, retryCount = retryCount)
            }
            else -> {
                openClipIntoSlot(activeSlot, clip, loop = false, speed = speed, startPausedAtMs = null, prewarmOnly = false, seekMs = 0, retryCount = retryCount)
            }
        }
    }

    private fun startImmediate(clip: GooseClayClipId, retryCount: Int = 0) {
        releaseSlotAsync(1 - activeSlot)
        crossfading = false
        crossfadeLoop = false
        crossfadeStartMs = 0L
        crossfadeWaitStartMs = 0L
        val spec = GooseClayCatalog.spec(clip)
        if (!desiredAnimate) {
            openClipIntoSlot(activeSlot, clip, loop = false, speed = 1f, startPausedAtMs = spec.videoStaticMs, prewarmOnly = false, seekMs = spec.videoStaticMs, retryCount = retryCount)
        } else {
            openClipIntoSlot(activeSlot, clip, loop = spec.kind == GooseClayClipKind.Idle, speed = 1f, startPausedAtMs = null, prewarmOnly = false, seekMs = 0, retryCount = retryCount)
        }
    }

    private fun requestTransitionTo(next: GooseClayClipId, forceReplay: Boolean = false) {
        val cur = slots[activeSlot]
        val curClip = cur.clip
        if (curClip == null || (cur.player == null && !cur.preparing)) {
            startImmediate(next)
            return
        }
        if (curClip == next && !forceReplay && !crossfading) return
        val incomingIdx = 1 - activeSlot
        val incoming = slots[incomingIdx]
        if (crossfading) {
            if (incoming.clip == next && !forceReplay) return
            if (next == curClip && !forceReplay && crossfadeStartMs == 0L) {
                releaseSlotAsync(incomingIdx)
                crossfading = false
                crossfadeLoop = false
                crossfadeWaitStartMs = 0L
                return
            }
            if (shouldDeferTargetChangeDuringCrossfade(crossfading = true, crossfadeStarted = crossfadeStartMs > 0L, incomingClip = incoming.clip, nextTarget = next)) {
                return
            }
            beginCrossfadeTo(next, durationMs = clayTransitionCrossfadeMs(curClip, next), isLoop = false)
            return
        }
        beginCrossfadeTo(next, durationMs = clayTransitionCrossfadeMs(curClip, next), isLoop = false)
    }

    private fun beginCrossfadeTo(next: GooseClayClipId, durationMs: Long, isLoop: Boolean, seekMs: Int = 0) {
        val cur = slots[activeSlot]
        if (shouldStartImmediatelyInsteadOfCrossfade(prevActive = true, activeHasPlayer = cur.player != null, activeHasFrame = cur.hasFrame)) {
            startImmediate(next)
            return
        }
        val incomingIdx = 1 - activeSlot
        val incoming = slots[incomingIdx]
        val spec = GooseClayCatalog.spec(next)
        if (incoming.clip == next && incoming.standbyReady && incoming.standbySeekMs == seekMs && incoming.player != null) {
            startPreparedStandbySlot(incomingIdx)
        } else if (incoming.clip != next || incoming.standbySeekMs != seekMs || (incoming.player == null && !incoming.preparing)) {
            openClipIntoSlot(
                slotIdx = incomingIdx,
                clip = next,
                loop = spec.kind == GooseClayClipKind.Idle,
                speed = 1f,
                startPausedAtMs = null,
                prewarmOnly = false,
                seekMs = seekMs,
            )
        } else if (incoming.prewarming && incoming.preparing) {
            incoming.prewarming = false
        }
        crossfading = true
        crossfadeLoop = isLoop
        crossfadeStartMs = 0L
        crossfadeWaitStartMs = SystemClock.uptimeMillis()
        crossfadeDurationMs = durationMs
        scheduleTick(0L)
    }

    private fun startPreparedStandbySlot(slotIdx: Int) {
        val slot = slots[slotIdx]
        val mp = slot.player ?: return
        val pipe = pipeline
        if (slot.frameDirty && pipe != null) {
            slot.frameDirty = false
            runCatching { pipe.updateDeckTexture(slotIdx) }
        }
        slot.prewarming = false
        slot.standbyReady = false
        slot.completed = false
        slot.hasFrame = false
        slot.acceptingFrames = true
        slot.openedAtMs = SystemClock.uptimeMillis()
        runCatching { mp.start() }
    }

    private fun rewindSlotToStandbyAsync(slotIdx: Int, seekMs: Int) {
        val slot = slots[slotIdx]
        val mp = slot.player ?: return
        val gen = slot.generation
        slot.acceptingFrames = false
        slot.hasFrame = false
        slot.completed = false
        slot.prewarming = true
        slot.standbyReady = false
        slot.standbySeekMs = seekMs
        mediaIoHandler.post {
            val ok =
                runCatching {
                    if (mp.isPlaying) mp.pause()
                    if (seekMs > 0) {
                        var delivered = false
                        val markReady = {
                            if (!delivered) {
                                delivered = true
                                runCatching { mp.setOnSeekCompleteListener(null) }
                                if (!released) {
                                    glHandler.post {
                                        if (!released && slots[slotIdx].generation == gen && slots[slotIdx].player === mp) {
                                            slots[slotIdx].standbyReady = true
                                            scheduleTick(0L)
                                        }
                                    }
                                }
                            }
                        }
                        mp.setOnSeekCompleteListener { mediaIoHandler.post { markReady() } }
                        mp.seekTo(seekMs.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC)
                        mediaIoHandler.postDelayed({ markReady() }, 350L)
                    } else {
                        glHandler.post {
                            if (!released && slots[slotIdx].generation == gen && slots[slotIdx].player === mp) {
                                slots[slotIdx].standbyReady = true
                                scheduleTick(0L)
                            }
                        }
                    }
                    true
                }.getOrDefault(false)
            if (!ok) {
                glHandler.post {
                    if (!released && slots[slotIdx].generation == gen && slots[slotIdx].player === mp) {
                        releaseSlotAsync(slotIdx)
                    }
                }
            }
        }
    }

    private fun openClipIntoSlot(
        slotIdx: Int,
        clip: GooseClayClipId,
        loop: Boolean,
        speed: Float,
        startPausedAtMs: Int?,
        prewarmOnly: Boolean,
        seekMs: Int = 0,
        retryCount: Int = 0,
    ) {
        val p = pipeline ?: return
        val surf = p.surfaces[slotIdx] ?: return
        releaseSlotAsync(slotIdx, resetRetries = false)
        val slot = slots[slotIdx]
        val gen = slot.generation
        slot.clip = clip
        slot.preparing = true
        slot.prewarming = prewarmOnly
        slot.standbyReady = false
        slot.standbySeekMs = seekMs
        slot.retryCount = retryCount
        slot.openedAtMs = SystemClock.uptimeMillis()
        val spec = GooseClayCatalog.spec(clip)
        mediaIoHandler.post {
            var mp: MediaPlayer? = null
            try {
                val created = MediaPlayer()
                mp = created
                assets.openFd(spec.assetPath).use { afd ->
                    created.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                created.setSurface(surf)
                created.setVolume(0f, 0f)
                created.isLooping = loop
                created.setOnCompletionListener {
                    glHandler.post {
                        if (!released && slots[slotIdx].generation == gen && slots[slotIdx].player === created) {
                            slots[slotIdx].completed = true
                            scheduleTick(0L)
                        }
                    }
                }
                created.setOnErrorListener { _, _, _ ->
                    glHandler.post {
                        if (!released && slots[slotIdx].generation == gen && slots[slotIdx].player === created) {
                            failVideo()
                        }
                    }
                    true
                }
                created.prepare()
                val deliverPrepared = {
                    glHandler.post {
                        onSlotPrepared(
                            slotIdx = slotIdx,
                            gen = gen,
                            mp = created,
                            speed = speed,
                            startPausedAtMs = startPausedAtMs,
                        )
                    }
                }
                if (seekMs > 0) {
                    var delivered = false
                    val finishSeek = {
                        if (!delivered) {
                            delivered = true
                            runCatching { created.setOnSeekCompleteListener(null) }
                            if (!released) {
                                deliverPrepared()
                            } else {
                                disposeMediaPlayer(created)
                            }
                        }
                    }
                    created.setOnSeekCompleteListener { mediaIoHandler.post { finishSeek() } }
                    val mode = if (startPausedAtMs != null && !prewarmOnly) MediaPlayer.SEEK_CLOSEST else MediaPlayer.SEEK_CLOSEST_SYNC
                    created.seekTo(seekMs.toLong(), mode)
                    mediaIoHandler.postDelayed({ finishSeek() }, 280L)
                } else {
                    deliverPrepared()
                }
            } catch (error: Throwable) {
                android.util.Log.w("GooseClay", "Tile media", error)
                mp?.let(::disposeMediaPlayer)
                glHandler.post {
                    if (!released && slots[slotIdx].generation == gen) {
                        failVideo()
                    }
                }
            }
        }
    }

    private fun onSlotPrepared(
        slotIdx: Int,
        gen: Int,
        mp: MediaPlayer,
        speed: Float,
        startPausedAtMs: Int?,
    ) {
        val pipe = pipeline
        val slot = slots[slotIdx]
        if (released || pipe == null || slot.generation != gen) {
            mediaIoHandler.post { disposeMediaPlayer(mp) }
            return
        }
        slot.player = mp
        slot.preparing = false
        slot.completed = false
        slot.lastSpeed = 1f
        if (slot.frameDirty) {
            slot.frameDirty = false
            runCatching { pipe.updateDeckTexture(slotIdx) }
        }
        slot.hasFrame = false
        when {
            slot.prewarming -> {
                slot.standbyReady = true
                slot.acceptingFrames = false
                if (desiredPortal != null && desiredPortalPlaying && !desiredPortalRewinding && slotIdx == activeSlot) {
                    startPreparedStandbySlot(slotIdx)
                    if (abs(speed - 1f) >= 0.05f) applySpeed(slot, speed)
                }
            }
            startPausedAtMs != null -> {
                slot.acceptingFrames = true
                runCatching { mp.start() }
                glHandler.postDelayed({
                    if (!released && slot.generation == gen && slot.player === mp && !desiredAnimate) {
                        runCatching { mp.pause() }
                    }
                }, 48L)
            }
            else -> {
                slot.acceptingFrames = true
                runCatching { mp.start() }
                if (abs(speed - 1f) >= 0.05f) {
                    applySpeed(slot, speed)
                }
            }
        }
        scheduleTick(0L)
    }

    private fun applySpeed(slot: ClayDeckSlot, speed: Float) {
        val mp = slot.player ?: return
        val clamped = speed.coerceIn(0.6f, 2.5f)
        if (abs(clamped - slot.lastSpeed) < 0.08f) return
        runCatching {
            mp.playbackParams = PlaybackParams().setSpeed(clamped)
            slot.lastSpeed = clamped
        }
    }

    private fun onTick() {
        if (released) return
        val pipe = pipeline ?: return
        if (!desiredActive) return

        for (i in 0 until 2) {
            if (slots[i].frameDirty) {
                slots[i].frameDirty = false
                runCatching { pipe.updateDeckTexture(i) }
            }
        }

        val now = SystemClock.uptimeMillis()
        val cur = slots[activeSlot]
        val incomingIdx = 1 - activeSlot
        val incoming = slots[incomingIdx]
        val portal = desiredPortal

        if (portal == null && cur.player == null && !cur.preparing && !crossfading) {
            startImmediate(desiredTarget)
            scheduleTick(120L)
            return
        }

        when (
            evaluateClayVideoWatchdog(
                active = desiredActive,
                prewarming = cur.prewarming,
                hasFrame = cur.hasFrame,
                openedAtMs = cur.openedAtMs,
                nowMs = now,
                retryCount = cur.retryCount,
                crossfading = crossfading,
                incomingHasFrame = incoming.hasFrame,
                crossfadeWaitStartMs = crossfadeWaitStartMs,
            )
        ) {
            ClayWatchdogAction.RetryOpen -> {
                val nextRetry = cur.retryCount + 1
                if (portal != null) startPortal(portal, retryCount = nextRetry)
                else startImmediate(cur.clip ?: desiredTarget, retryCount = nextRetry)
                scheduleTick(120L)
                return
            }
            ClayWatchdogAction.CancelStalledCrossfade -> {
                releaseSlotAsync(incomingIdx)
                crossfading = false
                crossfadeLoop = false
                crossfadeStartMs = 0L
                crossfadeWaitStartMs = 0L
            }
            ClayWatchdogAction.Fail -> {
                failVideo()
                return
            }
            ClayWatchdogAction.None -> Unit
        }

        if (portal != null) {
            val mp = cur.player
            val spec = GooseClayCatalog.spec(portal)
            if (mp != null) {
                when {
                    desiredPortalRewinding -> {
                        cur.acceptingFrames = true
                        if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                            runCatching { mp.pause() }
                        }
                        if (now - cur.lastSeekAtMs >= 28L) {
                            val targetMs = (portalProgressProvider().coerceIn(0f, 1f) * spec.videoDurationMs).toLong()
                            runCatching { mp.seekTo(targetMs, MediaPlayer.SEEK_CLOSEST_SYNC) }
                            cur.lastSeekAtMs = now
                        }
                    }
                    desiredPortalPlaying -> {
                        cur.acceptingFrames = true
                        if (!runCatching { mp.isPlaying }.getOrDefault(false) && !cur.completed) {
                            runCatching { mp.start() }
                        }
                    }
                    else -> {
                        if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                            runCatching { mp.pause() }
                        }
                    }
                }
            }
            val visiblePortal = desiredPortalPlaying || desiredPortalRewinding
            val a0 = if (visiblePortal && activeSlot == 0 && cur.hasFrame) 1f else 0f
            val a1 = if (visiblePortal && activeSlot == 1 && cur.hasFrame) 1f else 0f
            drawAndVerifySwap(pipe, a0, a1)
            if (desiredPortalRewinding) {
                scheduleTick(28L)
            } else if (!cur.hasFrame && !cur.prewarming) {
                scheduleTick(120L)
            }
            return
        }

        if (!desiredAnimate) {
            val a0 = if (activeSlot == 0 && cur.hasFrame) 1f else 0f
            val a1 = if (activeSlot == 1 && cur.hasFrame) 1f else 0f
            drawAndVerifySwap(pipe, a0, a1)
            if (!cur.hasFrame && !cur.prewarming) scheduleTick(120L)
            return
        }

        val curClip = cur.clip
        val curPlayer = cur.player
        if (curClip != null && curPlayer != null) {
            val spec = GooseClayCatalog.spec(curClip)
            val pos = runCatching { curPlayer.currentPosition }.getOrDefault(0)
            if (curClip != desiredTarget && !crossfading) {
                val isDoneOneShot = spec.kind == GooseClayClipKind.OneShot
                val finishedDoneReturnedToIdle =
                    curClip == GooseClayClipId.S00_IDLE &&
                        (desiredTarget == GooseClayClipId.R05_DONE || desiredTarget == GooseClayClipId.R06_ERROR)
                if (!isDoneOneShot && !finishedDoneReturnedToIdle) {
                    requestTransitionTo(desiredTarget)
                } else if (isDoneOneShot && desiredTarget != GooseClayClipId.S00_IDLE) {
                    requestTransitionTo(desiredTarget)
                }
            }
            when {
                spec.kind == GooseClayClipKind.Idle -> {
                    if (cur.completed) {
                        cur.completed = false
                        val restarted = runCatching {
                            cur.player?.seekTo(0L, MediaPlayer.SEEK_CLOSEST_SYNC)
                            cur.player?.start()
                            true
                        }.getOrDefault(false)
                        if (!restarted) {
                            startImmediate(GooseClayClipId.S00_IDLE)
                            scheduleTick(120L)
                            return
                        }
                    }
                }
                spec.kind == GooseClayClipKind.OneShot -> {
                    val remaining = spec.videoDurationMs - pos
                    val next = if (desiredTarget != curClip) desiredTarget else GooseClayClipId.S00_IDLE
                    if (!crossfading && remaining <= CLAY_ONESHOT_PREWARM_LEAD_MS && remaining > CLAY_ONESHOT_CROSSFADE_LEAD_MS) {
                        if (incoming.clip != next && !incoming.preparing) {
                            openClipIntoSlot(
                                slotIdx = incomingIdx,
                                clip = next,
                                loop = GooseClayCatalog.spec(next).kind == GooseClayClipKind.Idle,
                                speed = 1f,
                                startPausedAtMs = null,
                                prewarmOnly = true,
                                seekMs = 0,
                            )
                        }
                    }
                    if (!crossfading && (remaining <= CLAY_ONESHOT_CROSSFADE_LEAD_MS || cur.completed)) {
                        beginCrossfadeTo(next, durationMs = clayTransitionCrossfadeMs(curClip, next), isLoop = false)
                    }
                }
                spec.pingPong -> {
                    val wrapMs = spec.videoLoopWrapMs.coerceAtMost(spec.videoOutroStartMs)
                    if (!crossfading && curClip == desiredTarget) {
                        if (pos >= wrapMs - CLAY_LOOP_PREWARM_LEAD_MS && pos < wrapMs - CLAY_LOOP_HANDOFF_LEAD_MS) {
                            if (incoming.clip != curClip && !incoming.preparing) {
                                openClipIntoSlot(
                                    slotIdx = incomingIdx,
                                    clip = curClip,
                                    loop = false,
                                    speed = 1f,
                                    startPausedAtMs = null,
                                    prewarmOnly = true,
                                    seekMs = spec.videoLoopStartMs,
                                )
                            }
                        } else if (pos >= wrapMs - CLAY_LOOP_HANDOFF_LEAD_MS) {
                            if (incoming.clip == curClip && incoming.standbyReady && incoming.standbySeekMs == spec.videoLoopStartMs && incoming.player != null) {
                                beginCrossfadeTo(curClip, durationMs = CLAY_LOOP_CROSSFADE_MS, isLoop = true, seekMs = spec.videoLoopStartMs)
                            } else if ((pos >= wrapMs - CLAY_LOOP_SEEK_FALLBACK_LEAD_MS || cur.completed) && now - cur.lastSeekAtMs >= 160L) {
                                cur.completed = false
                                runCatching {
                                    curPlayer.seekTo(spec.videoLoopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC)
                                    if (!curPlayer.isPlaying) curPlayer.start()
                                }
                                cur.lastSeekAtMs = now
                            }
                        }
                    }
                    if (curClip == GooseClayClipId.R04_VOICE && now - lastAudioTuneAtMs >= 180L) {
                        val level = audioLevelProvider().coerceIn(0f, 1f)
                        val quantized = ((0.85f + level * 0.70f) * 6f).toInt() / 6f
                        applySpeed(cur, quantized)
                        lastAudioTuneAtMs = now
                    }
                }
            }
        }

        var alphaActive = if (cur.hasFrame) 1f else 0f
        var alphaIncoming = 0f
        if (crossfading) {
            if (incoming.hasFrame) {
                if (crossfadeStartMs == 0L) crossfadeStartMs = now
                val elapsed = (now - crossfadeStartMs).coerceAtLeast(0L)
                val eased = smoothstepCrossfade(elapsed, crossfadeDurationMs)
                alphaActive = (1f - eased).coerceIn(0f, 1f)
                alphaIncoming = eased
                if (elapsed >= crossfadeDurationMs) {
                    val exitingSlotIdx = activeSlot
                    val exitingClip = cur.clip
                    val promotedClip = incoming.clip
                    val wasLoop = crossfadeLoop
                    activeSlot = incomingIdx
                    crossfading = false
                    crossfadeLoop = false
                    crossfadeStartMs = 0L
                    crossfadeWaitStartMs = 0L
                    alphaActive = 1f
                    alphaIncoming = 0f
                    if (shouldReuseStandbyLoopSlot(exitingClip, promotedClip, desiredTarget, wasLoop) && promotedClip != null) {
                        rewindSlotToStandbyAsync(exitingSlotIdx, GooseClayCatalog.spec(promotedClip).videoLoopStartMs)
                    } else {
                        releaseSlotAsync(exitingSlotIdx)
                    }
                    if (promotedClip != null && promotedClip != desiredTarget) {
                        val isDoneOneShot = desiredTarget == GooseClayClipId.R05_DONE || desiredTarget == GooseClayClipId.R06_ERROR
                        if (!(promotedClip == GooseClayClipId.S00_IDLE && isDoneOneShot)) {
                            requestTransitionTo(desiredTarget)
                        }
                    }
                }
            }
        }

        val a0 = if (activeSlot == 0) alphaActive else alphaIncoming
        val a1 = if (activeSlot == 1) alphaActive else alphaIncoming
        if (!drawAndVerifySwap(pipe, a0, a1)) return

        if (!cur.hasFrame && !cur.prewarming) {
            scheduleTick(120L)
        } else if (crossfading) {
            scheduleTick(16L)
        } else if (curClip != null && curClip != GooseClayClipId.S00_IDLE) {
            scheduleTick(16L)
        }
    }

    private fun drawAndVerifySwap(pipe: ClayGlPipeline, a0: Float, a1: Float): Boolean {
        if (viewW <= 0 || viewH <= 0) return true
        val hasVisibleFrame = a0 > 0.004f || a1 > 0.004f
        if (!hasVisibleFrame && reportedFrameReady && desiredPortal == null) {
            return true
        }
        val swapped = pipe.draw(viewW, viewH, a0, a1)
        if (!swapped) {
            val surf = ownedSurface
            if (!eglRecoveredOnce && surf != null && initPipeline(surf)) {
                eglRecoveredOnce = true
                notifyFrameReady(false)
                val portal = desiredPortal
                if (portal != null) startPortal(portal) else startImmediate(desiredTarget)
                scheduleTick(120L)
                return false
            }
            failVideo()
            return false
        }
        if (hasVisibleFrame) {
            notifyFrameReady(true)
        }
        return true
    }

    private fun scheduleTick(delayMs: Long) {
        if (released) return
        if (delayMs == 0L) {
            if (tickScheduled) {
                glHandler.removeCallbacks(tickRunnable)
            }
            tickScheduled = true
            glHandler.post(tickRunnable)
        } else if (!tickScheduled) {
            tickScheduled = true
            glHandler.postDelayed(tickRunnable, delayMs)
        }
    }
}

private class ClayStageVideoController(
    context: Context,
    private val clip: GooseClayClipId,
    private val onFailedMain: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val appContext = context.applicationContext
    private val assets = appContext.assets
    private val mainHandler = Handler(appContext.mainLooper)
    private val glThread = HandlerThread("GooseClayStageGL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var pipeline: ClayGlPipeline? = null
    private var ownedSurface: SurfaceTexture? = null
    private var viewW = 0
    private var viewH = 0
    private val slot = ClayDeckSlot()
    private var prepared = false
    private var prewarmingFirstFrame = false
    @Volatile private var released = false
    private var tickScheduled = false

    private var desiredPlaying = false
    private var desiredRewinding = false
    private var positionMsProvider: () -> Int = { 0 }
    private var alphaProvider: () -> Float = { 1f }
    private var lastDriftCheckMs = 0L

    private val tickRunnable = Runnable {
        tickScheduled = false
        onTick()
    }

    fun updateParams(
        playing: Boolean,
        rewinding: Boolean,
        positionMs: () -> Int,
        alpha: () -> Float,
    ) {
        positionMsProvider = positionMs
        alphaProvider = alpha
        glHandler.post {
            if (released) return@post
            desiredPlaying = playing
            desiredRewinding = rewinding
            scheduleTick(0L)
        }
    }

    fun release() {
        released = true
        glHandler.post {
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            slot.releasePlayer()
            pipeline?.release()
            pipeline = null
            ownedSurface?.let { runCatching { it.release() } }
            ownedSurface = null
            glThread.quitSafely()
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        glHandler.post {
            if (released) {
                runCatching { surface.release() }
                return@post
            }
            val previous = ownedSurface
            if (previous != null && previous !== surface) {
                pipeline?.release()
                pipeline = null
                runCatching { previous.release() }
            }
            ownedSurface = surface
            viewW = width
            viewH = height
            try {
                val p = ClayGlPipeline(surface, deckCount = 1)
                pipeline = p
                p.surfaceTextures[0]?.setOnFrameAvailableListener({
                    slot.frameDirty = true
                    slot.hasFrame = true
                    if (prewarmingFirstFrame && !desiredPlaying && !desiredRewinding) {
                        prewarmingFirstFrame = false
                        val mp = slot.player
                        if (mp != null) {
                            runCatching { mp.pause() }
                            runCatching { mp.seekTo(0L, MediaPlayer.SEEK_CLOSEST) }
                        }
                    }
                    scheduleTick(0L)
                }, glHandler)
                preparePlayer()
                scheduleTick(0L)
            } catch (error: Throwable) {
                android.util.Log.w("GooseClay", "Stage EGL", error)
                mainHandler.post { if (!released) onFailedMain() }
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        glHandler.post {
            viewW = width
            viewH = height
            scheduleTick(0L)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        glHandler.post {
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            slot.releasePlayer()
            prepared = false
            pipeline?.release()
            pipeline = null
            if (ownedSurface === surface) {
                ownedSurface = null
            }
            runCatching { surface.release() }
        }
        return false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun preparePlayer() {
        val p = pipeline ?: return
        val surf = p.surfaces[0] ?: return
        slot.releasePlayer()
        prepared = false
        val spec = GooseClayCatalog.spec(clip)
        try {
            val mp = MediaPlayer()
            assets.openFd(spec.assetPath).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(surf)
            mp.setVolume(0f, 0f)
            mp.isLooping = false
            mp.setOnCompletionListener {
                glHandler.post {
                    if (slot.player === mp) {
                        slot.completed = true
                        scheduleTick(0L)
                    }
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                glHandler.post {
                    if (slot.player === mp) {
                        slot.releasePlayer()
                        mainHandler.post { if (!released) onFailedMain() }
                    }
                }
                true
            }
            mp.prepare()
            slot.player = mp
            slot.clip = clip
            prepared = true
            if (!desiredPlaying && !desiredRewinding) {
                prewarmingFirstFrame = true
                runCatching { mp.start() }
            }
        } catch (error: Throwable) {
            android.util.Log.w("GooseClay", "Stage media", error)
            slot.releasePlayer()
            mainHandler.post { if (!released) onFailedMain() }
        }
    }

    private fun onTick() {
        if (released) return
        val pipe = pipeline ?: return
        if (slot.frameDirty) {
            slot.frameDirty = false
            runCatching { pipe.updateDeckTexture(0) }
        }
        val mp = slot.player
        val now = SystemClock.uptimeMillis()
        val alpha = alphaProvider().coerceIn(0f, 1f)
        if (mp != null && prepared) {
            val targetMs = positionMsProvider().coerceIn(0, GooseClayCatalog.spec(clip).videoDurationMs)
            when {
                desiredRewinding -> {
                    if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                        runCatching { mp.pause() }
                    }
                    if (now - slot.lastSeekAtMs >= 28L) {
                        runCatching { mp.seekTo(targetMs.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC) }
                        slot.lastSeekAtMs = now
                    }
                }
                desiredPlaying && alpha > 0.01f -> {
                    val playingNow = runCatching { mp.isPlaying }.getOrDefault(false)
                    if (!playingNow && !slot.completed) {
                        if (targetMs > 40) {
                            runCatching { mp.seekTo(targetMs.toLong(), MediaPlayer.SEEK_CLOSEST) }
                        }
                        runCatching { mp.start() }
                        lastDriftCheckMs = now
                    } else if (playingNow && now - lastDriftCheckMs >= 160L) {
                        val curPos = runCatching { mp.currentPosition }.getOrDefault(targetMs)
                        if (abs(curPos - targetMs) > 95) {
                            runCatching { mp.seekTo(targetMs.toLong(), MediaPlayer.SEEK_CLOSEST) }
                        }
                        lastDriftCheckMs = now
                    }
                }
                else -> {
                    if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                        runCatching { mp.pause() }
                    }
                }
            }
        }
        val drawAlpha = if (slot.hasFrame && (desiredPlaying || desiredRewinding)) alpha else 0f
        if (viewW > 0 && viewH > 0 && !pipe.draw(viewW, viewH, drawAlpha, 0f)) {
            mainHandler.post { if (!released) onFailedMain() }
            return
        }
        if (desiredRewinding) {
            scheduleTick(28L)
        } else if (desiredPlaying || alpha > 0.01f) {
            scheduleTick(16L)
        }
    }

    private fun scheduleTick(delayMs: Long) {
        if (released) return
        if (delayMs == 0L) {
            if (tickScheduled) glHandler.removeCallbacks(tickRunnable)
            tickScheduled = true
            glHandler.post(tickRunnable)
        } else if (!tickScheduled) {
            tickScheduled = true
            glHandler.postDelayed(tickRunnable, delayMs)
        }
    }
}

@Composable
internal fun GooseClayTileVideo(
    targetClip: GooseClayClipId,
    clipTrigger: Int,
    portalClip: GooseClayClipId?,
    portalPlaying: Boolean,
    portalRewinding: Boolean,
    portalProgressProvider: () -> Float,
    animate: Boolean,
    active: Boolean,
    audioLevelProvider: () -> Float,
    onFrameReady: (Boolean) -> Unit = {},
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestFrameReady by rememberUpdatedState(onFrameReady)
    val latestFailed by rememberUpdatedState(onFailed)
    val latestAudio by rememberUpdatedState(audioLevelProvider)
    val latestPortalProgress by rememberUpdatedState(portalProgressProvider)
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = remember(context) {
        ClayTileVideoController(
            context = context,
            onFrameReadyMain = { latestFrameReady(it) },
            onFailedMain = { latestFailed() },
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.22f)
                    }
                }
                surfaceTextureListener = controller
            }
        },
        update = {
            controller.updateParams(
                targetClip = targetClip,
                trigger = clipTrigger,
                portalClip = portalClip,
                portalPlaying = portalPlaying,
                portalRewinding = portalRewinding,
                animate = animate,
                active = active,
                audioProvider = { latestAudio() },
                portalProgress = { latestPortalProgress() },
            )
        },
    )
}

@Composable
internal fun GooseClayStageVideo(
    clip: GooseClayClipId,
    playing: Boolean,
    rewinding: Boolean,
    positionMsProvider: () -> Int,
    alphaProvider: () -> Float,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestFailed by rememberUpdatedState(onFailed)
    val latestPos by rememberUpdatedState(positionMsProvider)
    val latestAlpha by rememberUpdatedState(alphaProvider)
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = remember(context, clip) {
        ClayStageVideoController(
            context = context,
            clip = clip,
            onFailedMain = { latestFailed() },
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = controller
            }
        },
        update = {
            controller.updateParams(
                playing = playing,
                rewinding = rewinding,
                positionMs = { latestPos() },
                alpha = { latestAlpha() },
            )
        },
    )
}
