package com.depthshift.wallpaper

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
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

class ParallaxWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine {
        return ParallaxEngine()
    }

    inner class ParallaxEngine : Engine(), SensorEventListener {

        private var glSurfaceView: WallpaperGLSurfaceView? = null
        private var renderer: ParallaxRenderer? = null
        private var sensorManager: SensorManager? = null
        private var rotationSensor: Sensor? = null
        private lateinit var prefs: WallpaperPrefs

        private var isReceiverRegistered = false
        private var isSensorRegistered = false
        private var isEngineVisible = false
        private var pendingUnlockSwitch = false

        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)
        private var hasBaseline = false
        private var baselinePitch = 0f
        private var baselineRoll = 0f
        private var filteredTiltX = 0f
        private var filteredTiltY = 0f

        private val unlockAndControlReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                try {
                    when (intent?.action) {
                        Intent.ACTION_USER_PRESENT -> {
                            val shouldAdvance = prefs.isAutoSwitchEnabled()
                            if (isEngineVisible) {
                                pendingUnlockSwitch = false
                                if (shouldAdvance) {
                                    loadNextWallpaper(advance = true, triggerEntrance = true)
                                } else {
                                    renderer?.triggerEntranceAnimation()
                                }
                            } else {
                                pendingUnlockSwitch = shouldAdvance
                            }
                        }

                        ACTION_TEST_NEXT_WALLPAPER -> {
                            pendingUnlockSwitch = false
                            syncEffectSettings()
                            loadNextWallpaper(advance = true, triggerEntrance = true)
                        }

                        ACTION_PREVIEW_WALLPAPER -> {
                            pendingUnlockSwitch = false
                            syncEffectSettings()
                            val targetId = intent.getStringExtra(EXTRA_WALLPAPER_ID)
                            if (!targetId.isNullOrBlank()) {
                                loadSpecificWallpaper(targetId)
                            }
                        }

                        ACTION_CONFIG_CHANGED -> {
                            syncEffectSettings()
                            loadNextWallpaper(advance = false, triggerEntrance = false)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            try {
                prefs = WallpaperPrefs(this@ParallaxWallpaperService)
                sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

                val view = WallpaperGLSurfaceView(this@ParallaxWallpaperService)
                val r = ParallaxRenderer(this@ParallaxWallpaperService)
                view.setEGLContextClientVersion(2)
                view.preserveEGLContextOnPause = true
                view.setRenderer(r)
                view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

                glSurfaceView = view
                renderer = r

                syncEffectSettings()
                registerControlReceiver()
                loadNextWallpaper(advance = false, triggerEntrance = true)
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
                    if (pendingUnlockSwitch) {
                        pendingUnlockSwitch = false
                        loadNextWallpaper(advance = true, triggerEntrance = true)
                    } else {
                        renderer?.resumeVideo()
                        renderer?.triggerEntranceAnimation()
                    }
                } else {
                    // Near-zero battery drain when hidden or screen off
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
                unregisterControlReceiver()
                renderer?.release()
                glSurfaceView?.onEngineDestroy()
            } catch (_: Throwable) {
            } finally {
                glSurfaceView = null
                renderer = null
                super.onDestroy()
            }
        }

        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            try {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)

                val pitch = orientationAngles[1]
                val roll = orientationAngles[2]

                if (!hasBaseline) {
                    baselinePitch = pitch
                    baselineRoll = roll
                    hasBaseline = true
                }

                // Slowly recenter baseline to adapt to how the user holds their phone
                baselinePitch += (pitch - baselinePitch) * 0.008f
                baselineRoll += (roll - baselineRoll) * 0.008f

                val rawX = ((roll - baselineRoll) / MAX_TILT_RADIANS).coerceIn(-1f, 1f)
                val rawY = ((pitch - baselinePitch) / MAX_TILT_RADIANS).coerceIn(-1f, 1f)

                // Low-pass smoothing filter to eliminate sensor jitter
                filteredTiltX += LOW_PASS_ALPHA * (rawX - filteredTiltX)
                filteredTiltY += LOW_PASS_ALPHA * (rawY - filteredTiltY)

                renderer?.setTilt(filteredTiltX, filteredTiltY)
            } catch (_: Throwable) {
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            // No-op
        }

        private fun syncEffectSettings() {
            try {
                renderer?.updateEffectSettings(
                    intensity = prefs.getParallaxIntensity(),
                    style = prefs.getEntranceStyle(),
                    particles = prefs.isParticlesEnabled()
                )
            } catch (_: Throwable) {
            }
        }

        private fun loadSpecificWallpaper(wallpaperId: String) {
            try {
                val all = WallpaperRepository.loadAllWallpapers(this@ParallaxWallpaperService, prefs)
                val target = all.firstOrNull { it.id == wallpaperId } ?: return
                prefs.setLastShownId(target.id)
                renderer?.queueWallpaper(target, triggerEntrance = true)
            } catch (_: Throwable) {
            }
        }

        private fun loadNextWallpaper(advance: Boolean, triggerEntrance: Boolean) {
            try {
                val all = WallpaperRepository.loadAllWallpapers(this@ParallaxWallpaperService, prefs)
                val selected = prefs.selectWallpaper(all, advance = advance)
                renderer?.queueWallpaper(selected, triggerEntrance = triggerEntrance)
            } catch (_: Throwable) {
            }
        }

        private fun registerSensors() {
            if (isSensorRegistered) return
            try {
                val sm = sensorManager ?: return
                val sensor = rotationSensor ?: return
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

        private fun registerControlReceiver() {
            if (isReceiverRegistered) return
            try {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(ACTION_TEST_NEXT_WALLPAPER)
                    addAction(ACTION_PREVIEW_WALLPAPER)
                    addAction(ACTION_CONFIG_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(
                        unlockAndControlReceiver,
                        filter,
                        Context.RECEIVER_NOT_EXPORTED
                    )
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    registerReceiver(unlockAndControlReceiver, filter)
                }
                isReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }

        private fun unregisterControlReceiver() {
            if (!isReceiverRegistered) return
            try {
                unregisterReceiver(unlockAndControlReceiver)
            } catch (_: Throwable) {
            } finally {
                isReceiverRegistered = false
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

        private const val MAX_TILT_RADIANS = 0.55f
        private const val LOW_PASS_ALPHA = 0.14f
    }
}
