package com.depthshift.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.MotionEvent
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.atan2
import kotlin.math.sqrt

class WallpaperDetailActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var prefs: WallpaperPrefs
    private lateinit var glPreviewSurface: GLSurfaceView
    private lateinit var renderer: ParallaxRenderer

    private var sensorManager: SensorManager? = null
    private var activeSensor: Sensor? = null
    private var activeSensorType: Int = Sensor.TYPE_ROTATION_VECTOR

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

    private var currentItem: WallpaperItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_wallpaper_detail)

        prefs = WallpaperPrefs(this)
        val wallpaperId = intent.getStringExtra(EXTRA_WALLPAPER_ID)
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        val item = all.firstOrNull { it.id == wallpaperId } ?: all.firstOrNull()
        currentItem = item

        if (item == null) {
            finish()
            return
        }

        val tvDetailTitle: TextView = findViewById(R.id.tvDetailTitle)
        val tvDetailBadge: TextView = findViewById(R.id.tvDetailBadge)
        val btnBack: MaterialButton = findViewById(R.id.btnBack)
        val btnReplayAnim: MaterialButton = findViewById(R.id.btnReplayAnim)
        val btnApplyNow: MaterialButton = findViewById(R.id.btnApplyNow)
        val switchIncludeRotation: MaterialSwitch = findViewById(R.id.switchIncludeRotation)

        tvDetailTitle.text = item.title
        tvDetailBadge.text = when {
            item.mediaType == MediaType.CUSTOM_VIDEO -> "${item.category} • LIVE MP4"
            item.foregroundPath != null -> "${item.category} • 4D CUTOUT + DEPTH"
            item.depthPath != null -> "${item.category} • 3D AI DEPTH"
            else -> "${item.category} • HD"
        }

        glPreviewSurface = findViewById(R.id.glPreviewSurface)
        renderer = ParallaxRenderer(this).apply {
            updateEffectSettings(
                intensity = prefs.getParallaxIntensity(),
                style = prefs.getEntranceStyle(),
                particles = prefs.isParticlesEnabled()
            )
            queueWallpaper(item, triggerEntrance = true)
        }

        try {
            glPreviewSurface.setEGLContextClientVersion(2)
            glPreviewSurface.preserveEGLContextOnPause = true
            glPreviewSurface.setRenderer(renderer)
            glPreviewSurface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        } catch (_: Throwable) {
        }

        glPreviewSurface.setOnTouchListener { _, event ->
            handlePreviewTouch(event)
            true
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rot = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val grav = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        activeSensor = rot ?: grav ?: accel
        activeSensorType = activeSensor?.type ?: Sensor.TYPE_ROTATION_VECTOR

        btnBack.setOnClickListener { finish() }

        btnReplayAnim.setOnClickListener {
            renderer.triggerEntranceAnimation()
        }

        switchIncludeRotation.isChecked = prefs.isWallpaperEnabled(item.id)
        switchIncludeRotation.setOnCheckedChangeListener { _, isChecked ->
            prefs.setWallpaperEnabled(item.id, isChecked)
            sendConfigChangedBroadcast()
        }

        btnApplyNow.setOnClickListener {
            applyWallpaperNow(item)
        }
    }

    override fun onResume() {
        super.onResume()
        hasBaseline = false
        try {
            glPreviewSurface.onResume()
            renderer.resumeVideo()
            val sm = sensorManager
            val sensor = activeSensor
            if (sm != null && sensor != null) {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onPause() {
        try {
            sensorManager?.unregisterListener(this)
            renderer.pauseVideo()
            glPreviewSurface.onPause()
        } catch (_: Throwable) {
        }
        super.onPause()
    }

    override fun onDestroy() {
        try {
            renderer.release()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun handlePreviewTouch(event: MotionEvent) {
        try {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.x - lastTouchX) / 360f
                    val dy = (event.y - lastTouchY) / 360f
                    lastTouchX = event.x
                    lastTouchY = event.y
                    touchOffsetX = (touchOffsetX + dx).coerceIn(-0.85f, 0.85f)
                    touchOffsetY = (touchOffsetY + dy).coerceIn(-0.85f, 0.85f)
                    renderer.setTilt(
                        (filteredTiltX + touchOffsetX).coerceIn(-1f, 1f),
                        (filteredTiltY + touchOffsetY).coerceIn(-1f, 1f)
                    )
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchOffsetX *= 0.25f
                    touchOffsetY *= 0.25f
                }
            }
        } catch (_: Throwable) {
        }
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

            val rawX = ((roll - baselineRoll) / 0.35f).coerceIn(-1f, 1f)
            val rawY = ((pitch - baselinePitch) / 0.35f).coerceIn(-1f, 1f)

            filteredTiltX += 0.18f * (rawX - filteredTiltX)
            filteredTiltY += 0.18f * (rawY - filteredTiltY)

            touchOffsetX *= 0.94f
            touchOffsetY *= 0.94f

            renderer.setTilt(
                (filteredTiltX + touchOffsetX).coerceIn(-1f, 1f),
                (filteredTiltY + touchOffsetY).coerceIn(-1f, 1f)
            )
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun applyWallpaperNow(item: WallpaperItem) {
        prefs.setWallpaperEnabled(item.id, true)
        prefs.setCategoryEnabled(item.category, true)
        prefs.setLastShownId(item.id)

        try {
            val previewIntent = Intent(ParallaxWallpaperService.ACTION_PREVIEW_WALLPAPER).apply {
                setPackage(packageName)
                putExtra(ParallaxWallpaperService.EXTRA_WALLPAPER_ID, item.id)
            }
            sendBroadcast(previewIntent)
        } catch (_: Exception) {
        }

        try {
            val pickerIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@WallpaperDetailActivity, ParallaxWallpaperService::class.java)
                )
            }
            startActivity(pickerIntent)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                getString(R.string.toast_applied_now, item.title),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun sendConfigChangedBroadcast() {
        try {
            val intent = Intent(ParallaxWallpaperService.ACTION_CONFIG_CHANGED).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (_: Exception) {
        }
    }

    companion object {
        const val EXTRA_WALLPAPER_ID = "extra_wallpaper_id"
    }
}
