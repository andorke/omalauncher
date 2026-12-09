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
vec4 sampleStacked(samplerExternalOES tex, mat4 mtx, vec2 uv) {
    float cy = clamp(uv.y, uInset, 1.0 - uInset);
    vec2 uvRgb = (mtx * vec4(uv.x, 0.5 + cy * 0.5, 0.0, 1.0)).xy;
    vec2 uvA = (mtx * vec4(uv.x, cy * 0.5, 0.0, 1.0)).xy;
    vec3 rgb = texture2D(tex, uvRgb).rgb;
    float a = smoothstep(0.035, 0.965, texture2D(tex, uvA).r);
    return vec4(rgb * a, a);
}
void main() {
    vec4 c = vec4(0.0);
    if (uAlpha0 > 0.004) {
        c += sampleStacked(uTex0, uMat0, vUv) * uAlpha0;
    }
    if (uAlpha1 > 0.004) {
        c += sampleStacked(uTex1, uMat1, vUv) * uAlpha1;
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
        for (i in 0 until 2) {
            runCatching { surfaces[i]?.release() }
            runCatching { surfaceTextures[i]?.release() }
            surfaces[i] = null
            surfaceTextures[i] = null
        }
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        GLES20.glDeleteTextures(2, texIds, 0)
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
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
        check(ok[0] != 0)
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0)
        return s
    }
}

private class ClayDeckSlot {
    var player: MediaPlayer? = null
    var clip: GooseClayClipId? = null
    var hasFrame: Boolean = false
    var frameDirty: Boolean = false
    var completed: Boolean = false
    var inOutro: Boolean = false
    var prewarming: Boolean = false
    var openedAtMs: Long = 0L
    var retryCount: Int = 0
    var lastSpeed: Float = 1f
    var lastSeekAtMs: Long = 0L

    fun releasePlayer(resetRetries: Boolean = true) {
        val p = player
        player = null
        clip = null
        hasFrame = false
        frameDirty = false
        completed = false
        inOutro = false
        prewarming = false
        openedAtMs = 0L
        if (resetRetries) retryCount = 0
        lastSpeed = 1f
        if (p != null) {
            runCatching { p.setOnCompletionListener(null) }
            runCatching { p.setOnErrorListener(null) }
            runCatching { p.stop() }
            runCatching { p.release() }
        }
    }
}

private class ClayTileVideoController(
    context: Context,
    private val onPopMain: () -> Unit,
    private val onFrameReadyMain: (Boolean) -> Unit,
    private val onFailedMain: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val appContext = context.applicationContext
    private val assets = appContext.assets
    private val mainHandler = Handler(appContext.mainLooper)
    private val glThread = HandlerThread("GooseClayTileGL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var pipeline: ClayGlPipeline? = null
    private var ownedSurface: SurfaceTexture? = null
    private var viewW = 0
    private var viewH = 0
    private val slots = Array(2) { ClayDeckSlot() }
    private var activeSlot = 0
    private var crossfading = false
    private var crossfadeStartMs = 0L
    private var crossfadeWaitStartMs = 0L
    private var crossfadeDurationMs = 200L
    private var eglRecoveredOnce = false
    private var reportedFrameReady = false
    private var released = false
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

    private fun notifyFrameReady(ready: Boolean) {
        if (reportedFrameReady == ready) return
        reportedFrameReady = ready
        mainHandler.post { onFrameReadyMain(ready) }
    }

    private fun failVideo() {
        glHandler.removeCallbacks(tickRunnable)
        tickScheduled = false
        slots[0].releasePlayer()
        slots[1].releasePlayer()
        crossfading = false
        crossfadeWaitStartMs = 0L
        notifyFrameReady(false)
        mainHandler.post(onFailedMain)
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
                    slots[0].releasePlayer()
                    slots[1].releasePlayer()
                    crossfading = false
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
                        beginCrossfadeTo(targetClip, durationMs = 60L, pop = false)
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
                } else {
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
                    requestTransitionTo(targetClip)
                }
            }
            scheduleTick(0L)
        }
    }

    fun release() {
        glHandler.post {
            released = true
            glHandler.removeCallbacks(tickRunnable)
            tickScheduled = false
            slots[0].releasePlayer()
            slots[1].releasePlayer()
            crossfading = false
            crossfadeWaitStartMs = 0L
            pipeline?.release()
            pipeline = null
            ownedSurface?.let { runCatching { it.release() } }
            ownedSurface = null
            notifyFrameReady(false)
            glThread.quitSafely()
        }
    }

    private fun initPipeline(surface: SurfaceTexture): Boolean {
        return try {
            pipeline?.release()
            pipeline = null
            val p = ClayGlPipeline(surface, deckCount = 2)
            pipeline = p
            for (i in 0 until 2) {
                p.surfaceTextures[i]?.setOnFrameAvailableListener({
                    slots[i].frameDirty = true
                    slots[i].hasFrame = true
                    slots[i].retryCount = 0
                    scheduleTick(0L)
                }, glHandler)
            }
            true
        } catch (_: Throwable) {
            pipeline?.release()
            pipeline = null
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
            slots[0].releasePlayer()
            slots[1].releasePlayer()
            crossfading = false
            crossfadeWaitStartMs = 0L
            val previous = ownedSurface
            if (previous != null && previous !== surface) {
                pipeline?.release()
                pipeline = null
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
            slots[0].releasePlayer()
            slots[1].releasePlayer()
            crossfading = false
            crossfadeWaitStartMs = 0L
            pipeline?.release()
            pipeline = null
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
        val other = 1 - activeSlot
        slots[other].releasePlayer()
        crossfading = false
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
                openClipIntoSlot(activeSlot, clip, loop = false, speed = 1f, startPausedAtMs = ms, prewarmOnly = true, retryCount = retryCount)
            }
            !desiredPortalPlaying -> {
                openClipIntoSlot(activeSlot, clip, loop = false, speed = speed, startPausedAtMs = 0, prewarmOnly = true, retryCount = retryCount)
            }
            else -> {
                openClipIntoSlot(activeSlot, clip, loop = false, speed = speed, startPausedAtMs = null, prewarmOnly = false, retryCount = retryCount)
            }
        }
    }

    private fun startImmediate(clip: GooseClayClipId, retryCount: Int = 0) {
        val other = 1 - activeSlot
        slots[other].releasePlayer()
        crossfading = false
        crossfadeWaitStartMs = 0L
        val spec = GooseClayCatalog.spec(clip)
        if (!desiredAnimate) {
            openClipIntoSlot(activeSlot, clip, loop = false, speed = 1f, startPausedAtMs = spec.videoStaticMs, prewarmOnly = false, retryCount = retryCount)
        } else {
            openClipIntoSlot(activeSlot, clip, loop = spec.kind == GooseClayClipKind.Idle, speed = 1f, startPausedAtMs = null, prewarmOnly = false, retryCount = retryCount)
        }
    }

    private fun requestTransitionTo(next: GooseClayClipId) {
        val cur = slots[activeSlot]
        val curClip = cur.clip
        if (curClip == null || cur.player == null) {
            startImmediate(next)
            return
        }
        if (curClip == next && !cur.inOutro && !crossfading) return
        val curSpec = GooseClayCatalog.spec(curClip)
        if (curClip == GooseClayClipId.S00_IDLE) {
            beginCrossfadeTo(next, durationMs = 180L, pop = true)
            return
        }
        if (crossfading) {
            val nextSlot = slots[1 - activeSlot]
            if (nextSlot.clip != next) {
                crossfadeWaitStartMs = SystemClock.uptimeMillis()
                openClipIntoSlot(1 - activeSlot, next, loop = GooseClayCatalog.spec(next).kind == GooseClayClipKind.Idle, speed = 1f, startPausedAtMs = null, prewarmOnly = false)
            }
            return
        }
        if (!cur.inOutro) {
            cur.inOutro = true
            val p = cur.player
            if (p != null) {
                val pos = runCatching { p.currentPosition }.getOrDefault(0)
                val targetSeek = if (pos < curSpec.videoLoopStartMs && curSpec.videoLoopStartMs > 0) {
                    val introFrac = (pos.toFloat() / curSpec.videoLoopStartMs.toFloat()).coerceIn(0f, 1f)
                    val outroDur = (curSpec.videoDurationMs - curSpec.videoOutroStartMs).coerceAtLeast(1)
                    curSpec.videoOutroStartMs + ((1f - introFrac) * outroDur).toInt()
                } else {
                    curSpec.videoOutroStartMs
                }
                runCatching { p.seekTo(targetSeek.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC) }
                applySpeed(cur, 2.2f)
            }
        }
    }

    private fun beginCrossfadeTo(next: GooseClayClipId, durationMs: Long, pop: Boolean) {
        val cur = slots[activeSlot]
        if (shouldStartImmediatelyInsteadOfCrossfade(prevActive = true, activeHasPlayer = cur.player != null, activeHasFrame = cur.hasFrame)) {
            startImmediate(next)
            if (pop) mainHandler.post(onPopMain)
            return
        }
        val incomingIdx = 1 - activeSlot
        val spec = GooseClayCatalog.spec(next)
        if (slots[incomingIdx].clip != next || slots[incomingIdx].player == null) {
            openClipIntoSlot(incomingIdx, next, loop = spec.kind == GooseClayClipKind.Idle, speed = 1f, startPausedAtMs = null, prewarmOnly = false)
        }
        crossfading = true
        crossfadeStartMs = 0L
        crossfadeWaitStartMs = SystemClock.uptimeMillis()
        crossfadeDurationMs = durationMs
        if (pop) mainHandler.post(onPopMain)
    }

    private fun openClipIntoSlot(
        slotIdx: Int,
        clip: GooseClayClipId,
        loop: Boolean,
        speed: Float,
        startPausedAtMs: Int?,
        prewarmOnly: Boolean,
        retryCount: Int = 0,
    ) {
        val p = pipeline ?: return
        val surf = p.surfaces[slotIdx] ?: return
        val slot = slots[slotIdx]
        slot.releasePlayer(resetRetries = false)
        slot.retryCount = retryCount
        val spec = GooseClayCatalog.spec(clip)
        try {
            val mp = MediaPlayer()
            assets.openFd(spec.assetPath).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(surf)
            mp.setVolume(0f, 0f)
            mp.isLooping = loop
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
                        failVideo()
                    }
                }
                true
            }
            mp.prepare()
            slot.player = mp
            slot.clip = clip
            slot.completed = false
            slot.inOutro = false
            slot.prewarming = prewarmOnly
            slot.openedAtMs = SystemClock.uptimeMillis()
            slot.lastSpeed = 1f
            when {
                prewarmOnly -> {
                    val seekMs = (startPausedAtMs ?: 0).toLong()
                    if (seekMs > 0L) {
                        mp.seekTo(seekMs, MediaPlayer.SEEK_CLOSEST_SYNC)
                    }
                }
                startPausedAtMs != null -> {
                    mp.seekTo(startPausedAtMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                    mp.start()
                    glHandler.postDelayed({
                        if (slot.player === mp && !desiredAnimate) {
                            runCatching { mp.pause() }
                        }
                    }, 48L)
                }
                else -> {
                    mp.start()
                    if (abs(speed - 1f) >= 0.05f) {
                        applySpeed(slot, speed)
                    }
                }
            }
        } catch (_: Throwable) {
            failVideo()
        }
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

        if (portal == null && cur.player == null && !crossfading) {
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
                incoming.releasePlayer()
                crossfading = false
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
        if (curClip != null && cur.player != null) {
            val spec = GooseClayCatalog.spec(curClip)
            val pos = runCatching { cur.player!!.currentPosition }.getOrDefault(0)
            if (curClip != desiredTarget && !cur.inOutro && !crossfading && curClip != GooseClayClipId.S00_IDLE) {
                requestTransitionTo(desiredTarget)
            }
            when {
                cur.inOutro -> {
                    val remaining = spec.videoDurationMs - pos
                    if (!crossfading && (remaining <= 250 || cur.completed)) {
                        beginCrossfadeTo(desiredTarget, durationMs = 210L, pop = true)
                    }
                }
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
                    if (!crossfading && (remaining <= 220 || cur.completed)) {
                        val next = if (desiredTarget != curClip) desiredTarget else GooseClayClipId.S00_IDLE
                        beginCrossfadeTo(next, durationMs = 210L, pop = false)
                    }
                }
                spec.pingPong -> {
                    if (pos >= spec.videoLoopWrapMs - 28 && now - cur.lastSeekAtMs >= 160L) {
                        runCatching { cur.player!!.seekTo(spec.videoLoopStartMs.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC) }
                        cur.lastSeekAtMs = now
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
                val frac = ((now - crossfadeStartMs).toFloat() / crossfadeDurationMs.toFloat()).coerceIn(0f, 1f)
                alphaActive = (1f - frac).coerceIn(0f, 1f)
                alphaIncoming = frac
                if (frac >= 1f) {
                    cur.releasePlayer()
                    activeSlot = incomingIdx
                    crossfading = false
                    crossfadeWaitStartMs = 0L
                    alphaActive = 1f
                    alphaIncoming = 0f
                    val promotedClip = slots[activeSlot].clip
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
        } else if (crossfading || cur.inOutro) {
            scheduleTick(16L)
        } else if (curClip != null && curClip != GooseClayClipId.S00_IDLE) {
            scheduleTick(24L)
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
    private var released = false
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
        glHandler.post {
            released = true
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
            } catch (_: Throwable) {
                mainHandler.post(onFailedMain)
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
                        mainHandler.post(onFailedMain)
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
        } catch (_: Throwable) {
            slot.releasePlayer()
            mainHandler.post(onFailedMain)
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
            mainHandler.post(onFailedMain)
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
    onPop: () -> Unit,
    onFrameReady: (Boolean) -> Unit = {},
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestPop by rememberUpdatedState(onPop)
    val latestFrameReady by rememberUpdatedState(onFrameReady)
    val latestFailed by rememberUpdatedState(onFailed)
    val latestAudio by rememberUpdatedState(audioLevelProvider)
    val latestPortalProgress by rememberUpdatedState(portalProgressProvider)
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = remember(context) {
        ClayTileVideoController(
            context = context,
            onPopMain = { latestPop() },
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
