package com.depthshift.wallpaper

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import kotlin.math.atan2
import kotlin.math.sqrt

open class ParallaxWallpaperService : WallpaperService() {

    protected open val isDedicatedLockService: Boolean = false

    override fun onCreateEngine(): Engine {
        return ParallaxEngine()
    }

    inner class ParallaxEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private var renderer: ParallaxRenderer? = null
        private var sensorManager: SensorManager? = null
        private var keyguardManager: KeyguardManager? = null
        private var powerManager: PowerManager? = null
        private var activeSensor: Sensor? = null
        private var activeSensorType: Int = Sensor.TYPE_ROTATION_VECTOR
        private lateinit var prefs: WallpaperPrefs

        private var isSystemReceiverRegistered = false
        private var isAppReceiverRegistered = false
        private var isSensorRegistered = false
        private var isEngineVisible = false
        private var pendingUnlockSwitch = false
        private var awaitingUnlockAfterScreenOff = false
        private var lastUnlockAdvanceElapsedMs = 0L
        private var lastLockAdvanceElapsedMs = 0L

        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)
        private var hasBaseline = false
        private var baselinePitch = 0f
        private var baselineRoll = 0f
        private var filteredTiltX = 0f
        private var filteredTiltY = 0f
        private var touchOffsetX = 0f
        private var touchOffsetY = 0f
        private var lastTouchX = 0f
        private var lastTouchY = 0f

        // System-only broadcasts (protected OS intents: SCREEN_OFF, SCREEN_ON, USER_PRESENT)
        private val systemScreenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                try {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            awaitingUnlockAfterScreenOff = true
                            // Advance Lock Screen wallpaper right when the screen turns off
                            if (prefs.isAutoSwitchLockEnabled() && !isStrictlyHomeEngine()) {
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastLockAdvanceElapsedMs >= 1200L) {
                                    lastLockAdvanceElapsedMs = now
                                    loadWallpaperForRole(
                                        forLock = true,
                                        advance = true,
                                        triggerEntrance = true
                                    )
                                }
                            }
                        }

                        Intent.ACTION_SCREEN_ON -> {
                            if (keyguardManager?.isKeyguardLocked == true) {
                                // Ensure Lock Screen shows its latest Lock wallpaper
                                if (isStrictlyLockEngine() || isSharedHomeAndLockEngine()) {
                                    loadWallpaperForRole(
                                        forLock = true,
                                        advance = false,
                                        triggerEntrance = true
                                    )
                                }
                            } else if (awaitingUnlockAfterScreenOff) {
                                // Devices with "None" lock screen security don't fire USER_PRESENT
                                awaitingUnlockAfterScreenOff = false
                                handleDeviceUnlocked()
                            }
                        }

                        Intent.ACTION_USER_PRESENT -> {
                            awaitingUnlockAfterScreenOff = false
                            handleDeviceUnlocked()
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        // Package-private control broadcasts from our app UI
        private val appControlReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                try {
                    when (intent?.action) {
                        ACTION_TEST_NEXT_WALLPAPER -> {
                            val target = intent.getIntExtra(EXTRA_TARGET_SCREEN, WallpaperPrefs.TARGET_BOTH)
                            if (matchesTarget(target)) {
                                pendingUnlockSwitch = false
                                syncEffectSettings()
                                loadWallpaperForRole(
                                    forLock = resolveCurrentRoleIsLock(),
                                    advance = true,
                                    triggerEntrance = true
                                )
                            }
                        }

                        ACTION_PREVIEW_WALLPAPER -> {
                            val target = intent.getIntExtra(EXTRA_TARGET_SCREEN, WallpaperPrefs.TARGET_BOTH)
                            val targetId = intent.getStringExtra(EXTRA_WALLPAPER_ID)
                            if (!targetId.isNullOrBlank() && matchesTarget(target)) {
                                pendingUnlockSwitch = false
                                syncEffectSettings()
                                loadSpecificWallpaper(targetId)
                            }
                        }

                        ACTION_CONFIG_CHANGED -> {
                            syncEffectSettings()
                            loadWallpaperForRole(
                                forLock = resolveCurrentRoleIsLock(),
                                advance = false,
                                triggerEntrance = false
                            )
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            try {
                setTouchEventsEnabled(true)
                prefs = WallpaperPrefs(this@ParallaxWallpaperService)
                sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager

                val rot = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                val grav = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                activeSensor = rot ?: grav ?: accel
                activeSensorType = activeSensor?.type ?: Sensor.TYPE_ROTATION_VECTOR

                val view = WallpaperGLSurfaceView(this@ParallaxWallpaperService)
                val r = ParallaxRenderer(this@ParallaxWallpaperService)
                r.setOnVideoCompletedListener {
                    if (isEngineVisible && prefs.isAutoNextOnCompleteEnabled()) {
                        val beforeId = r.getCurrentWallpaperId()
                        loadWallpaperForRole(
                            forLock = resolveCurrentRoleIsLock(),
                            advance = true,
                            triggerEntrance = true
                        )
                        // If only 1 wallpaper is in the queue, restart it seamlessly instead of stalling
                        val afterId = if (resolveCurrentRoleIsLock()) prefs.getLockWallpaperId() else prefs.getHomeWallpaperId()
                        if (beforeId != null && beforeId == afterId) {
                            r.playBoomFromStart()
                        }
                    }
                }
                view.setEGLContextClientVersion(2)
                view.preserveEGLContextOnPause = true
                view.setRenderer(r)
                view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

                glSurfaceView = view
                renderer = r

                syncEffectSettings()
                registerReceivers()
                loadWallpaperForRole(
                    forLock = resolveCurrentRoleIsLock(),
                    advance = false,
                    triggerEntrance = true
                )
            } catch (_: Throwable) {
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isEngineVisible = visible
            try {
                if (visible) {
                    hasBaseline = false
                    glSurfaceView?.onResume()
                    registerSensors()

                    val isLockedNow = keyguardManager?.isKeyguardLocked == true
                    if (awaitingUnlockAfterScreenOff && !isLockedNow) {
                        awaitingUnlockAfterScreenOff = false
                        handleDeviceUnlocked()
                        return
                    }

                    if (pendingUnlockSwitch && !isLockedNow) {
                        pendingUnlockSwitch = false
                        advanceOnUnlockNow()
                        return
                    }

                    // Ensure engine always displays the currently selected Home/Lock wallpaper
                    val shouldShowLock = resolveCurrentRoleIsLock()
                    val all = WallpaperRepository.loadAllWallpapers(this@ParallaxWallpaperService, prefs)
                    val expected = prefs.selectWallpaperForScreen(all, forLockScreen = shouldShowLock, advance = false)
                    if (expected != null && expected.id != renderer?.getCurrentWallpaperId()) {
                        renderer?.queueWallpaper(expected, triggerEntrance = true)
                    } else {
                        renderer?.playBoomFromStart()
                    }
                } else {
                    if (powerManager?.isInteractive == false) {
                        awaitingUnlockAfterScreenOff = true
                    }
                    unregisterSensors()
                    renderer?.pauseVideo()
                    glSurfaceView?.onPause()
                }
            } catch (_: Throwable) {
            }
        }

        override fun onDestroy() {
            try {
                unregisterSensors()
                unregisterReceivers()
                renderer?.release()
                glSurfaceView?.onEngineDestroy()
            } catch (_: Throwable) {
            } finally {
                glSurfaceView = null
                renderer = null
                super.onDestroy()
            }
        }

        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            try {
                loadWallpaperForRole(
                    forLock = resolveCurrentRoleIsLock(),
                    advance = false,
                    triggerEntrance = false
                )
            } catch (_: Throwable) {
            }
        }

        private fun isStrictlyLockEngine(): Boolean {
            if (isDedicatedLockService) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val flags = wallpaperFlags
                if (flags == WallpaperManager.FLAG_LOCK) return true
            }
            return false
        }

        private fun isStrictlyHomeEngine(): Boolean {
            if (isDedicatedLockService) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val flags = wallpaperFlags
                if (flags == WallpaperManager.FLAG_SYSTEM) return true
            }
            return false
        }

        private fun isSharedHomeAndLockEngine(): Boolean {
            return !isStrictlyLockEngine() && !isStrictlyHomeEngine()
        }

        private fun resolveCurrentRoleIsLock(): Boolean {
            if (isStrictlyLockEngine()) return true
            if (isStrictlyHomeEngine()) return false
            return keyguardManager?.isKeyguardLocked == true
        }

        private fun matchesTarget(target: Int): Boolean {
            return when (target) {
                WallpaperPrefs.TARGET_BOTH -> true
                WallpaperPrefs.TARGET_LOCK -> isStrictlyLockEngine() || (isSharedHomeAndLockEngine() && keyguardManager?.isKeyguardLocked == true)
                WallpaperPrefs.TARGET_HOME -> !isStrictlyLockEngine()
                else -> true
            }
        }

        private fun shouldThisEngineAutoSwitchOnUnlock(): Boolean {
            if (!prefs.isAutoSwitchEnabled()) return false
            return when (prefs.getAutoSwitchTarget()) {
                WallpaperPrefs.TARGET_BOTH -> true
                WallpaperPrefs.TARGET_LOCK -> isStrictlyLockEngine()
                else -> !isStrictlyLockEngine() // Default TARGET_HOME switches Home cleanly without messing up Lock
            }
        }

        private fun handleDeviceUnlocked() {
            val shouldAdvance = shouldThisEngineAutoSwitchOnUnlock()
            if (shouldAdvance) {
                if (isEngineVisible) {
                    pendingUnlockSwitch = false
                    advanceOnUnlockNow()
                } else {
                    pendingUnlockSwitch = true
                }
            } else {
                // Even when Auto-Switch is off, if shared engine had Lock wallpaper up, restore Home wallpaper on unlock
                if (isSharedHomeAndLockEngine() && prefs.hasSeparateHomeAndLock()) {
                    loadWallpaperForRole(forLock = false, advance = false, triggerEntrance = true)
                } else if (isEngineVisible) {
                    renderer?.playBoomFromStart()
                }
            }
        }

        private fun advanceOnUnlockNow() {
            val now = SystemClock.elapsedRealtime()
            // 1.3s debounce so USER_PRESENT + visibility transition never double-advance
            if (now - lastUnlockAdvanceElapsedMs < 1300L) {
                renderer?.playBoomFromStart()
                return
            }
            lastUnlockAdvanceElapsedMs = now
            val forLock = isStrictlyLockEngine()
            loadWallpaperForRole(forLock = forLock, advance = true, triggerEntrance = true)
        }

        override fun onTouchEvent(event: MotionEvent?) {
            if (event == null) return
            try {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchX = event.x
                        lastTouchY = event.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.x - lastTouchX) / 420f
                        val dy = (event.y - lastTouchY) / 420f
                        lastTouchX = event.x
                        lastTouchY = event.y
                        touchOffsetX = (touchOffsetX + dx).coerceIn(-0.65f, 0.65f)
                        touchOffsetY = (touchOffsetY + dy).coerceIn(-0.65f, 0.65f)
                        renderer?.setTilt(
                            (filteredTiltX + touchOffsetX).coerceIn(-1f, 1f),
                            (filteredTiltY + touchOffsetY).coerceIn(-1f, 1f)
                        )
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        touchOffsetX *= 0.35f
                        touchOffsetY *= 0.35f
                    }
                }
            } catch (_: Throwable) {
            }
            super.onTouchEvent(event)
        }

        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || event.sensor.type != activeSensorType) return
            try {
                val pitch: Float
                val roll: Float
                if (activeSensorType == Sensor.TYPE_ROTATION_VECTOR) {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    pitch = orientationAngles[1]
                    roll = orientationAngles[2]
                } else {
                    val ax = event.values[0]
                    val ay = event.values[1]
                    val az = event.values[2]
                    val norm = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(0.001f)
                    roll = atan2(-ax, az)
                    pitch = atan2(ay, norm)
                }

                if (!hasBaseline) {
                    baselinePitch = pitch
                    baselineRoll = roll
                    hasBaseline = true
                }

                baselinePitch += (pitch - baselinePitch) * 0.0012f
                baselineRoll += (roll - baselineRoll) * 0.0012f

                val rawX = ((roll - baselineRoll) / MAX_TILT_RADIANS).coerceIn(-1f, 1f)
                val rawY = ((pitch - baselinePitch) / MAX_TILT_RADIANS).coerceIn(-1f, 1f)

                filteredTiltX += LOW_PASS_ALPHA * (rawX - filteredTiltX)
                filteredTiltY += LOW_PASS_ALPHA * (rawY - filteredTiltY)

                touchOffsetX *= 0.94f
                touchOffsetY *= 0.94f

                renderer?.setTilt(
                    (filteredTiltX + touchOffsetX).coerceIn(-1f, 1f),
                    (filteredTiltY + touchOffsetY).coerceIn(-1f, 1f)
                )
            } catch (_: Throwable) {
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        }

        private fun syncEffectSettings() {
            try {
                renderer?.updateEffectSettings(
                    intensity = prefs.getParallaxIntensity(),
                    style = prefs.getEntranceStyle(),
                    particles = prefs.isParticlesEnabled(),
                    autoNextOnEnd = prefs.isAutoNextOnCompleteEnabled()
                )
            } catch (_: Throwable) {
            }
        }

        private fun loadSpecificWallpaper(wallpaperId: String) {
            try {
                val all = WallpaperRepository.loadAllWallpapers(this@ParallaxWallpaperService, prefs)
                val target = all.firstOrNull { it.id == wallpaperId } ?: return
                renderer?.queueWallpaper(target, triggerEntrance = true)
            } catch (_: Throwable) {
            }
        }

        private fun loadWallpaperForRole(forLock: Boolean, advance: Boolean, triggerEntrance: Boolean) {
            try {
                val all = WallpaperRepository.loadAllWallpapers(this@ParallaxWallpaperService, prefs)
                val selected = prefs.selectWallpaperForScreen(all, forLockScreen = forLock, advance = advance)
                renderer?.queueWallpaper(selected, triggerEntrance = triggerEntrance)
            } catch (_: Throwable) {
            }
        }

        private fun registerSensors() {
            if (isSensorRegistered) return
            try {
                val sm = sensorManager ?: return
                val sensor = activeSensor ?: return
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
                isSensorRegistered = true
            } catch (_: Throwable) {
            }
        }

        private fun unregisterSensors() {
            if (!isSensorRegistered) return
            try {
                sensorManager?.unregisterListener(this)
            } catch (_: Throwable) {
            } finally {
                isSensorRegistered = false
            }
        }

        private fun registerReceivers() {
            if (!isSystemReceiverRegistered) {
                try {
                    val sysFilter = IntentFilter().apply {
                        addAction(Intent.ACTION_USER_PRESENT)
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        // Protected OS-only actions; RECEIVER_EXPORTED ensures OEM Android 13/14+ never drops USER_PRESENT
                        registerReceiver(systemScreenReceiver, sysFilter, Context.RECEIVER_EXPORTED)
                    } else {
                        @Suppress("UnspecifiedRegisterReceiverFlag")
                        registerReceiver(systemScreenReceiver, sysFilter)
                    }
                    isSystemReceiverRegistered = true
                } catch (_: Throwable) {
                }
            }

            if (!isAppReceiverRegistered) {
                try {
                    val appFilter = IntentFilter().apply {
                        addAction(ACTION_TEST_NEXT_WALLPAPER)
                        addAction(ACTION_PREVIEW_WALLPAPER)
                        addAction(ACTION_CONFIG_CHANGED)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        registerReceiver(appControlReceiver, appFilter, Context.RECEIVER_NOT_EXPORTED)
                    } else {
                        @Suppress("UnspecifiedRegisterReceiverFlag")
                        registerReceiver(appControlReceiver, appFilter)
                    }
                    isAppReceiverRegistered = true
                } catch (_: Throwable) {
                }
            }
        }

        private fun unregisterReceivers() {
            if (isSystemReceiverRegistered) {
                try {
                    unregisterReceiver(systemScreenReceiver)
                } catch (_: Throwable) {
                } finally {
                    isSystemReceiverRegistered = false
                }
            }
            if (isAppReceiverRegistered) {
                try {
                    unregisterReceiver(appControlReceiver)
                } catch (_: Throwable) {
                } finally {
                    isAppReceiverRegistered = false
                }
            }
        }

        private inner class WallpaperGLSurfaceView(context: Context) : GLSurfaceView(context) {
            override fun getHolder(): SurfaceHolder {
                return this@ParallaxEngine.surfaceHolder
            }

            fun onEngineDestroy() {
                try {
                    super.onDetachedFromWindow()
                } catch (_: Throwable) {
                }
            }
        }
    }

    companion object {
        const val ACTION_TEST_NEXT_WALLPAPER = "com.depthshift.wallpaper.ACTION_TEST_NEXT_WALLPAPER"
        const val ACTION_PREVIEW_WALLPAPER = "com.depthshift.wallpaper.ACTION_PREVIEW_WALLPAPER"
        const val ACTION_CONFIG_CHANGED = "com.depthshift.wallpaper.ACTION_CONFIG_CHANGED"
        const val EXTRA_WALLPAPER_ID = "extra_wallpaper_id"
        const val EXTRA_TARGET_SCREEN = "extra_target_screen"

        private const val MAX_TILT_RADIANS = 0.35f
        private const val LOW_PASS_ALPHA = 0.18f
    }
}
