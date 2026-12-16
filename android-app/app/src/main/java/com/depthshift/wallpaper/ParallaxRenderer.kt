package com.depthshift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class ParallaxRenderer(private val context: Context) : GLSurfaceView.Renderer {

    private val quadVertices: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
    )

    private val bitmapTexCoords: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )
    )

    private val videoTexCoords: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    private var bgProgram = 0
    private var fgProgram = 0
    private var videoProgram = 0
    private var particleProgram = 0

    private var baseTexId = 0
    private var depthTexId = 0
    private var fgTexId = 0
    private var videoTexId = 0

    private var hasBaseTex = false
    private var hasDepthTex = false
    private var hasFgTex = false
    private var isVideoMode = false

    @Volatile
    private var hasDecodedFirstVideoFrame = false

    private var baseWidth = 720
    private var baseHeight = 1280
    private var fgWidth = 720
    private var fgHeight = 1600
    private var videoWidth = 720
    private var videoHeight = 1280

    private var surfaceWidth = 1080
    private var surfaceHeight = 2400

    @Volatile
    private var targetTiltX = 0f

    @Volatile
    private var targetTiltY = 0f

    private var smoothTiltX = 0f
    private var smoothTiltY = 0f

    @Volatile
    private var entranceStartMs = 0L

    @Volatile
    private var engineStartMs = SystemClock.uptimeMillis()

    @Volatile
    private var parallaxIntensity = 0.8f

    @Volatile
    private var entranceStyle = WallpaperPrefs.ENTRANCE_ZOOM_BURST

    @Volatile
    private var particlesEnabled = false

    @Volatile
    private var autoNextOnComplete = false

    @Volatile
    private var onVideoCompletedListener: (() -> Unit)? = null

    @Volatile
    private var currentWallpaper: WallpaperItem? = null

    @Volatile
    private var pendingWallpaper: WallpaperItem? = null

    @Volatile
    private var pendingTriggerEntrance = false

    @Volatile
    private var isSurfaceReady = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var exoPlayer: ExoPlayer? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    private val videoTexMatrix = FloatArray(16)

    @Volatile
    private var videoSessionId = 0L

    private val pendingVideoFrames = AtomicInteger(0)

    @Volatile
    private var lastFrameTimestampMs = 0L

    @Volatile
    private var videoPausedByVisibility = false

    private var recoveryAttempts = 0
    private var completionFiredForItemId: String? = null

    fun getCurrentWallpaperId(): String? = currentWallpaper?.id

    fun setOnVideoCompletedListener(listener: (() -> Unit)?) {
        onVideoCompletedListener = listener
    }

    fun setTilt(x: Float, y: Float) {
        targetTiltX = x.coerceIn(-1f, 1f)
        targetTiltY = y.coerceIn(-1f, 1f)
    }

    fun updateEffectSettings(
        intensity: Float,
        style: Int,
        particles: Boolean,
        autoNextOnEnd: Boolean = false
    ) {
        parallaxIntensity = intensity.coerceIn(0f, 2.0f)
        entranceStyle = style
        particlesEnabled = particles
        autoNextOnComplete = autoNextOnEnd
        mainHandler.post {
            try {
                exoPlayer?.repeatMode = if (autoNextOnEnd) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            } catch (_: Exception) {
            }
        }
    }

    fun triggerEntranceAnimation() {
        entranceStartMs = SystemClock.uptimeMillis()
    }

    fun queueWallpaper(item: WallpaperItem?, triggerEntrance: Boolean) {
        currentWallpaper = item
        pendingWallpaper = item
        pendingTriggerEntrance = triggerEntrance
    }

    fun pauseVideo() {
        videoPausedByVisibility = true
        mainHandler.post {
            try {
                exoPlayer?.pause()
            } catch (_: Exception) {
            }
        }
    }

    fun resumeVideo() {
        videoPausedByVisibility = false
        mainHandler.post {
            ensurePlayerRunningOnMain(restartFromZero = false)
        }
        scheduleFrozenDecoderWatchdog(restartFromZero = false)
    }

    fun playBoomFromStart() {
        videoPausedByVisibility = false
        triggerEntranceAnimation()
        mainHandler.post {
            ensurePlayerRunningOnMain(restartFromZero = true)
        }
        scheduleFrozenDecoderWatchdog(restartFromZero = true)
    }

    private fun scheduleFrozenDecoderWatchdog(restartFromZero: Boolean) {
        val scheduledSession = videoSessionId
        mainHandler.postDelayed({
            if (videoPausedByVisibility) return@postDelayed
            ensurePlayerRunningOnMain(restartFromZero = false)
            val item = currentWallpaper ?: return@postDelayed
            if (!item.isVideo || !isSurfaceReady || pendingWallpaper != null) return@postDelayed
            val now = SystemClock.uptimeMillis()
            if (scheduledSession == videoSessionId && now - lastFrameTimestampMs > 1400L) {
                pendingWallpaper = item
                pendingTriggerEntrance = restartFromZero
            }
        }, 1200L)
    }

    private fun ensurePlayerRunningOnMain(restartFromZero: Boolean) {
        try {
            val item = currentWallpaper ?: return
            if (!item.isVideo) return

            val player = exoPlayer
            if (player == null) {
                if (pendingWallpaper == null && isSurfaceReady) {
                    pendingWallpaper = item
                    pendingTriggerEntrance = restartFromZero
                }
                return
            }

            player.repeatMode = if (autoNextOnComplete) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            when (player.playbackState) {
                Player.STATE_IDLE -> {
                    player.prepare()
                    if (restartFromZero) player.seekTo(0)
                }
                Player.STATE_ENDED -> {
                    player.seekTo(0)
                }
                else -> {
                    if (restartFromZero) {
                        player.seekTo(0)
                    }
                }
            }
            player.playWhenReady = true
            if (!player.isPlaying) {
                player.play()
            }
        } catch (_: Throwable) {
            currentWallpaper?.let { item ->
                pendingWallpaper = item
                pendingTriggerEntrance = false
            }
        }
    }

    fun release() {
        releaseVideoPlayer()
        try {
            val ids = intArrayOf(baseTexId, depthTexId, fgTexId, videoTexId).filter { it != 0 }.toIntArray()
            if (ids.isNotEmpty()) {
                GLES20.glDeleteTextures(ids.size, ids, 0)
            }
        } catch (_: Exception) {
        }
        baseTexId = 0
        depthTexId = 0
        fgTexId = 0
        videoTexId = 0
        hasBaseTex = false
        hasDepthTex = false
        hasFgTex = false
        isVideoMode = false
        hasDecodedFirstVideoFrame = false
        isSurfaceReady = false
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        try {
            releaseVideoPlayer()

            GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)

            baseTexId = 0
            depthTexId = 0
            fgTexId = 0
            videoTexId = 0
            hasBaseTex = false
            hasDepthTex = false
            hasFgTex = false
            isVideoMode = false
            hasDecodedFirstVideoFrame = false

            bgProgram = createProgram(COMMON_VERTEX_SHADER, BG_DEPTH_FRAGMENT_SHADER)
            fgProgram = createProgram(COMMON_VERTEX_SHADER, FG_PARALLAX_FRAGMENT_SHADER)
            videoProgram = createProgram(COMMON_VERTEX_SHADER, VIDEO_FRAGMENT_SHADER)
            particleProgram = createProgram(COMMON_VERTEX_SHADER, PARTICLE_FRAGMENT_SHADER)

            isSurfaceReady = true
            engineStartMs = SystemClock.uptimeMillis()
            if (pendingWallpaper == null && currentWallpaper != null) {
                pendingWallpaper = currentWallpaper
            }
            triggerEntranceAnimation()
        } catch (_: Throwable) {
            isSurfaceReady = false
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        try {
            surfaceWidth = width.coerceAtLeast(1)
            surfaceHeight = height.coerceAtLeast(1)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        } catch (_: Throwable) {
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        try {
            GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            if (!isSurfaceReady) return

            val toLoad = pendingWallpaper
            if (toLoad != null) {
                val doAnim = pendingTriggerEntrance
                pendingWallpaper = null
                pendingTriggerEntrance = false
                loadWallpaperOnGlThread(toLoad, doAnim)
            }

            smoothTiltX += (targetTiltX - smoothTiltX) * 0.14f
            smoothTiltY += (targetTiltY - smoothTiltY) * 0.14f

            val elapsed = (SystemClock.uptimeMillis() - entranceStartMs).coerceAtLeast(0L)
            val t = (elapsed.toFloat() / ENTRANCE_DURATION_MS).coerceIn(0f, 1f)
            val inv = 1f - t
            val eased = 1f - inv * inv * inv

            if (isVideoMode && videoProgram != 0 && videoTexId != 0) {
                drawVideoFrame(eased)
            } else if (hasBaseTex && bgProgram != 0 && baseTexId != 0) {
                drawDepthBackground(eased)
                if (hasFgTex && fgProgram != 0 && fgTexId != 0) {
                    drawForegroundCutout(eased)
                }
            }

            if (particlesEnabled && particleProgram != 0) {
                drawAmbientParticles()
            }
        } catch (_: Throwable) {
        }
    }

    private fun drawDepthBackground(eased: Float) {
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(bgProgram)

        val posLoc = GLES20.glGetAttribLocation(bgProgram, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(bgProgram, "aTexCoord")

        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadVertices)

        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, bitmapTexCoords)

        val uvScale = computeCenterCropUvScale(baseWidth, baseHeight)
        val effEased = if (entranceStyle == WallpaperPrefs.ENTRANCE_NONE) 1f else eased
        val bgZoom = 1.10f + (0.05f * parallaxIntensity) + (1f - effEased) * 0.04f
        val bgAlpha = 0.85f + 0.15f * effEased

        GLES20.glUniform2f(GLES20.glGetUniformLocation(bgProgram, "uTilt"), smoothTiltX, smoothTiltY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(bgProgram, "uUvScale"), uvScale[0], uvScale[1])
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(bgProgram, "uParallaxStrength"),
            BG_PARALLAX_STRENGTH * parallaxIntensity
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProgram, "uZoom"), bgZoom)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProgram, "uHasDepth"), if (hasDepthTex) 1.0f else 0.0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(bgProgram, "uAlpha"), bgAlpha)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, baseTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProgram, "uBaseTex"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasDepthTex) depthTexId else baseTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProgram, "uDepthTex"), 1)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
    }

    private fun drawForegroundCutout(eased: Float) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(fgProgram)

        val posLoc = GLES20.glGetAttribLocation(fgProgram, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(fgProgram, "aTexCoord")

        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadVertices)

        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, bitmapTexCoords)

        val uvScale = computeCenterCropUvScale(fgWidth, fgHeight)
        var slideX = 0f
        var slideY = 0f
        var animScale = 1f
        var animAlpha = 1f
        when (entranceStyle) {
            WallpaperPrefs.ENTRANCE_SLIDE_UP -> {
                slideY = -(1f - eased) * 0.16f
                animScale = 0.90f + 0.10f * eased
                animAlpha = eased
            }
            WallpaperPrefs.ENTRANCE_ZOOM_BURST -> {
                animScale = 0.78f + 0.22f * eased
                animAlpha = eased
            }
            WallpaperPrefs.ENTRANCE_SLIDE_SIDE -> {
                slideX = -(1f - eased) * 0.22f
                animScale = 0.92f + 0.08f * eased
                animAlpha = eased
            }
            else -> {
            }
        }
        val fgZoom = (1.06f + 0.03f * parallaxIntensity) * animScale

        GLES20.glUniform2f(GLES20.glGetUniformLocation(fgProgram, "uTilt"), smoothTiltX, smoothTiltY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(fgProgram, "uUvScale"), uvScale[0], uvScale[1])
        GLES20.glUniform2f(GLES20.glGetUniformLocation(fgProgram, "uSlideOffset"), slideX, slideY)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(fgProgram, "uParallaxStrength"),
            FG_PARALLAX_STRENGTH * parallaxIntensity
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(fgProgram, "uZoom"), fgZoom)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(fgProgram, "uAlpha"), animAlpha)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fgTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(fgProgram, "uFgTex"), 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawVideoFrame(eased: Float): Boolean {
        val st = surfaceTexture ?: return false
        if (pendingVideoFrames.getAndSet(0) > 0) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(videoTexMatrix)
                hasDecodedFirstVideoFrame = true
                lastFrameTimestampMs = SystemClock.uptimeMillis()
            } catch (_: Exception) {
            }
        }

        if (!hasDecodedFirstVideoFrame) {
            return false
        }

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(videoProgram)

        val posLoc = GLES20.glGetAttribLocation(videoProgram, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(videoProgram, "aTexCoord")

        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadVertices)

        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, videoTexCoords)

        var slideX = 0f
        var slideY = 0f
        var boomZoom = 1f
        var boomAlpha = 1f
        when (entranceStyle) {
            WallpaperPrefs.ENTRANCE_ZOOM_BURST -> {
                boomZoom = 0.86f + 0.14f * eased
                boomAlpha = 0.72f + 0.28f * eased
            }
            WallpaperPrefs.ENTRANCE_SLIDE_UP -> {
                slideY = -(1f - eased) * 0.08f
                boomZoom = 0.94f + 0.06f * eased
                boomAlpha = 0.78f + 0.22f * eased
            }
            WallpaperPrefs.ENTRANCE_SLIDE_SIDE -> {
                slideX = -(1f - eased) * 0.08f
                boomZoom = 0.94f + 0.06f * eased
                boomAlpha = 0.78f + 0.22f * eased
            }
            else -> {
            }
        }

        val uvScale = computeCenterCropUvScale(videoWidth, videoHeight)
        val totalZoom = (1.04f + 0.03f * parallaxIntensity) * boomZoom

        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(videoProgram, "uTexMatrix"), 1, false, videoTexMatrix, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uUvScale"), uvScale[0], uvScale[1])
        GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uTilt"), smoothTiltX, smoothTiltY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uSlideOffset"), slideX, slideY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uZoom"), totalZoom)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(videoProgram, "uParallaxStrength"),
            VIDEO_PARALLAX_STRENGTH * parallaxIntensity
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uAlpha"), boomAlpha)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideoTex"), 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
        return true
    }

    private fun drawAmbientParticles() {
        try {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
            GLES20.glUseProgram(particleProgram)

            val posLoc = GLES20.glGetAttribLocation(particleProgram, "aPosition")
            val texLoc = GLES20.glGetAttribLocation(particleProgram, "aTexCoord")

            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadVertices)

            GLES20.glEnableVertexAttribArray(texLoc)
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, bitmapTexCoords)

            val timeSec = ((SystemClock.uptimeMillis() - engineStartMs) % 600_000L) / 1000f
            val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat().coerceAtLeast(1f)

            GLES20.glUniform1f(GLES20.glGetUniformLocation(particleProgram, "uTime"), timeSec)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(particleProgram, "uAspect"), aspect)
            GLES20.glUniform2f(
                GLES20.glGetUniformLocation(particleProgram, "uTilt"),
                smoothTiltX * parallaxIntensity,
                smoothTiltY * parallaxIntensity
            )

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(posLoc)
            GLES20.glDisableVertexAttribArray(texLoc)
            GLES20.glDisable(GLES20.GL_BLEND)
        } catch (_: Throwable) {
        }
    }

    private fun loadWallpaperOnGlThread(item: WallpaperItem, triggerEntrance: Boolean) {
        try {
            hasDepthTex = false
            hasFgTex = false

            if (item.isVideo) {
                // Fast, non-blocking GL transition: never decode bitmaps or tear down warm ExoPlayer!
                setupOrReuseVideoOnGlThread(item)
                if (triggerEntrance) {
                    triggerEntranceAnimation()
                }
                return
            }

            releaseVideoPlayer()
            isVideoMode = false

            val baseBmp: Bitmap? = when (item.mediaType) {
                MediaType.BUNDLED_IMAGE -> WallpaperRepository.decodeAssetBitmap(context, item.basePath)
                MediaType.CUSTOM_IMAGE -> WallpaperRepository.decodeUriBitmap(context, item.basePath)
                MediaType.REMOTE_IMAGE -> WallpaperRepository.decodeRemoteBitmap(item.basePath)
                else -> null
            }

            if (baseBmp != null) {
                baseWidth = baseBmp.width.coerceAtLeast(1)
                baseHeight = baseBmp.height.coerceAtLeast(1)
                baseTexId = uploadTexture2D(baseTexId, baseBmp)
                hasBaseTex = baseTexId != 0
                baseBmp.recycle()
            } else {
                hasBaseTex = false
            }

            val depthPath = item.depthPath
            if (depthPath != null) {
                val depthBmp = WallpaperRepository.decodeAssetBitmap(context, depthPath, maxDim = 1200)
                if (depthBmp != null) {
                    depthTexId = uploadTexture2D(depthTexId, depthBmp)
                    hasDepthTex = depthTexId != 0
                    depthBmp.recycle()
                }
            }

            val fgPath = item.foregroundPath
            if (fgPath != null) {
                val fgBmp = WallpaperRepository.decodeAssetBitmap(context, fgPath, maxDim = 1600)
                if (fgBmp != null) {
                    fgWidth = fgBmp.width.coerceAtLeast(1)
                    fgHeight = fgBmp.height.coerceAtLeast(1)
                    fgTexId = uploadTexture2D(fgTexId, fgBmp)
                    hasFgTex = fgTexId != 0
                    fgBmp.recycle()
                }
            }

            if (triggerEntrance) {
                triggerEntranceAnimation()
            }
        } catch (_: Throwable) {
            hasBaseTex = false
            hasDepthTex = false
            hasFgTex = false
            isVideoMode = false
        }
    }

    private fun setupOrReuseVideoOnGlThread(item: WallpaperItem) {
        try {
            if (videoTexId == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                videoTexId = ids[0]
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            }

            if (surfaceTexture == null) {
                val st = SurfaceTexture(videoTexId).apply {
                    setOnFrameAvailableListener({
                        pendingVideoFrames.incrementAndGet()
                    }, mainHandler)
                }
                surfaceTexture = st
                videoSurface = Surface(st)
                android.opengl.Matrix.setIdentityM(videoTexMatrix, 0)
            }

            val session = ++videoSessionId
            val surf = videoSurface ?: return
            recoveryAttempts = 0
            completionFiredForItemId = null
            isVideoMode = true

            mainHandler.post {
                if (session != videoSessionId) return@post
                try {
                    val existing = exoPlayer
                    if (existing != null) {
                        // Reuse the warm ExoPlayer & MediaCodec pipeline for near-instant, lag-free switching
                        existing.repeatMode = if (autoNextOnComplete) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                        existing.setMediaItem(ExoCacheProvider.mediaItemFor(item))
                        existing.prepare()
                        existing.seekTo(0)
                        existing.playWhenReady = !videoPausedByVisibility
                        return@post
                    }

                    val player = ExoCacheProvider.buildPlayerFor(context, item).apply {
                        repeatMode = if (autoNextOnComplete) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                        volume = 0f
                        setVideoSurface(surf)
                        addListener(object : Player.Listener {
                            override fun onVideoSizeChanged(videoSize: VideoSize) {
                                if (videoSize.width > 0 && videoSize.height > 0) {
                                    this@ParallaxRenderer.videoWidth = videoSize.width
                                    this@ParallaxRenderer.videoHeight = videoSize.height
                                }
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_ENDED) {
                                    val activeItem = currentWallpaper
                                    if (autoNextOnComplete && activeItem != null && completionFiredForItemId != activeItem.id) {
                                        completionFiredForItemId = activeItem.id
                                        val listener = onVideoCompletedListener
                                        if (listener != null) {
                                            mainHandler.post {
                                                try {
                                                    listener.invoke()
                                                } catch (_: Throwable) {
                                                    seekTo(0)
                                                    playWhenReady = !videoPausedByVisibility
                                                }
                                            }
                                            return
                                        }
                                    }
                                    seekTo(0)
                                    playWhenReady = !videoPausedByVisibility
                                }
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                if (recoveryAttempts < 2) {
                                    recoveryAttempts++
                                    mainHandler.postDelayed({
                                        try {
                                            prepare()
                                            seekTo(0)
                                            playWhenReady = !videoPausedByVisibility
                                        } catch (_: Throwable) {
                                            recoverOrAdvanceAfterError()
                                        }
                                    }, 250L)
                                } else {
                                    recoverOrAdvanceAfterError()
                                }
                            }
                        })
                        setMediaItem(ExoCacheProvider.mediaItemFor(item))
                        prepare()
                        seekTo(0)
                        playWhenReady = !videoPausedByVisibility
                    }
                    exoPlayer = player
                } catch (_: Throwable) {
                    isVideoMode = false
                }
            }
        } catch (_: Throwable) {
            releaseVideoPlayer()
            isVideoMode = false
        }
    }

    private fun recoverOrAdvanceAfterError() {
        try {
            exoPlayer?.setVideoSurface(null)
            exoPlayer?.stop()
            exoPlayer?.release()
        } catch (_: Exception) {
        }
        exoPlayer = null
        val listener = onVideoCompletedListener
        if (autoNextOnComplete && listener != null) {
            mainHandler.post {
                try {
                    listener.invoke()
                } catch (_: Throwable) {
                }
            }
        } else {
            currentWallpaper?.let { item ->
                pendingWallpaper = item
                pendingTriggerEntrance = false
            }
        }
    }

    private fun releaseVideoPlayer() {
        videoSessionId++
        pendingVideoFrames.set(0)
        hasDecodedFirstVideoFrame = false
        val oldPlayer = exoPlayer
        val oldSurf = videoSurface
        val oldSt = surfaceTexture
        exoPlayer = null
        videoSurface = null
        surfaceTexture = null

        mainHandler.post {
            try {
                oldPlayer?.setVideoSurface(null)
                oldPlayer?.stop()
                oldPlayer?.release()
            } catch (_: Exception) {
            }
            try {
                oldSurf?.release()
            } catch (_: Exception) {
            }
            try {
                oldSt?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun uploadTexture2D(existingId: Int, bitmap: Bitmap): Int {
        return try {
            val texId = if (existingId != 0) {
                existingId
            } else {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            texId
        } catch (_: Throwable) {
            0
        }
    }

    private fun computeCenterCropUvScale(texW: Int, texH: Int): FloatArray {
        val viewAspect = surfaceWidth.toFloat() / surfaceHeight.toFloat().coerceAtLeast(1f)
        val texAspect = texW.toFloat() / texH.toFloat().coerceAtLeast(1f)
        return if (viewAspect > texAspect) {
            floatArrayOf(1.0f, texAspect / viewAspect)
        } else {
            floatArrayOf(viewAspect / texAspect, 1.0f)
        }
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        if (vertexShader == 0 || fragmentShader == 0) return 0

        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }

    companion object {
        private const val ENTRANCE_DURATION_MS = 500f
        private const val BG_PARALLAX_STRENGTH = 0.052f
        private const val FG_PARALLAX_STRENGTH = 0.115f
        private const val VIDEO_PARALLAX_STRENGTH = 0.028f

        private const val COMMON_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                vTexCoord = aTexCoord;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """

        private const val BG_DEPTH_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uBaseTex;
            uniform sampler2D uDepthTex;
            uniform vec2 uTilt;
            uniform vec2 uUvScale;
            uniform float uParallaxStrength;
            uniform float uZoom;
            uniform float uHasDepth;
            uniform float uAlpha;

            void main() {
                vec2 cropUv = (vTexCoord - 0.5) * uUvScale / uZoom + 0.5;
                float depth = uHasDepth > 0.5 ? texture2D(uDepthTex, cropUv).r : 0.5;
                vec2 offset = (depth - 0.5) * uTilt * uParallaxStrength;
                vec2 displacedUv = clamp(cropUv + offset, 0.002, 0.998);
                vec4 color = texture2D(uBaseTex, displacedUv);
                gl_FragColor = vec4(color.rgb * uAlpha, 1.0);
            }
        """

        private const val FG_PARALLAX_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uFgTex;
            uniform vec2 uTilt;
            uniform vec2 uUvScale;
            uniform vec2 uSlideOffset;
            uniform float uParallaxStrength;
            uniform float uZoom;
            uniform float uAlpha;

            void main() {
                vec2 shifted = vTexCoord + uSlideOffset;
                vec2 cropUv = (shifted - 0.5) * uUvScale / uZoom + 0.5;
                vec2 displacedUv = cropUv + (uTilt * uParallaxStrength);
                if (displacedUv.x < 0.0 || displacedUv.x > 1.0 || displacedUv.y < 0.0 || displacedUv.y > 1.0) {
                    discard;
                }
                vec4 fg = texture2D(uFgTex, displacedUv);
                vec2 shadowUv = clamp(displacedUv - (uTilt * uParallaxStrength * 0.35) + vec2(0.0, 0.012), 0.0, 1.0);
                float shadowAlpha = texture2D(uFgTex, shadowUv).a * 0.38 * (1.0 - fg.a);
                vec3 finalRgb = mix(vec3(0.0, 0.0, 0.0), fg.rgb, fg.a);
                float finalA = clamp(fg.a + shadowAlpha, 0.0, 1.0) * uAlpha;
                gl_FragColor = vec4(finalRgb, finalA);
            }
        """

        private const val VIDEO_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uVideoTex;
            uniform mat4 uTexMatrix;
            uniform vec2 uUvScale;
            uniform vec2 uTilt;
            uniform vec2 uSlideOffset;
            uniform float uZoom;
            uniform float uParallaxStrength;
            uniform float uAlpha;

            void main() {
                vec2 shifted = vTexCoord + uSlideOffset;
                vec2 cropUv = (shifted - 0.5) * uUvScale / uZoom + 0.5;
                vec2 parallaxUv = clamp(cropUv + uTilt * uParallaxStrength, 0.002, 0.998);
                vec2 transformed = (uTexMatrix * vec4(parallaxUv, 0.0, 1.0)).xy;
                vec4 color = texture2D(uVideoTex, transformed);
                gl_FragColor = vec4(color.rgb * uAlpha, 1.0);
            }
        """

        private const val PARTICLE_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform float uTime;
            uniform float uAspect;
            uniform vec2 uTilt;

            float hash21(vec2 p) {
                p = fract(p * vec2(234.34, 435.345));
                p += dot(p, p + 34.23);
                return fract(p.x * p.y);
            }

            float particleLayer(vec2 uv, float scale, float speed, float parallax) {
                vec2 p = uv * scale;
                p.y += uTime * speed;
                p += uTilt * parallax;
                vec2 id = floor(p);
                vec2 gv = fract(p) - 0.5;
                float rnd = hash21(id);
                if (rnd < 0.78) return 0.0;
                vec2 offset = vec2(hash21(id + 11.7) - 0.5, hash21(id + 29.3) - 0.5) * 0.62;
                float d = length(gv - offset);
                float glow = smoothstep(0.15, 0.01, d);
                return glow;
            }

            void main() {
                vec2 uv = vTexCoord;
                uv.x *= uAspect;
                float dust = particleLayer(uv, 5.5, 0.08, 0.35);
                vec3 cyan = vec3(0.0, 0.90, 1.0);
                gl_FragColor = vec4(cyan * dust * 0.55, clamp(dust * 0.40, 0.0, 0.5));
            }
        """
    }
}
