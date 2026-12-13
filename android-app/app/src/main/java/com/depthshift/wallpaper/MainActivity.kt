package com.depthshift.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var prefs: WallpaperPrefs
    private lateinit var adapter: WallpaperAdapter

    private lateinit var pageGallery: View
    private lateinit var pageEffects: View
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var categoryChipScroll: View
    private lateinit var downloadsActionBar: View
    private lateinit var tvTabHeading: TextView
    private lateinit var tvTabSubheading: TextView
    private lateinit var chipGroupCategoryFilter: ChipGroup

    private lateinit var switchAnime: MaterialSwitch
    private lateinit var switchCars: MaterialSwitch
    private lateinit var switchClassic: MaterialSwitch
    private lateinit var switchNature: MaterialSwitch
    private lateinit var switchCustom: MaterialSwitch

    private lateinit var sliderParallaxIntensity: Slider
    private lateinit var tvIntensityValue: TextView
    private lateinit var chipGroupUnlockStyle: ChipGroup
    private lateinit var switchAutoUnlock: MaterialSwitch
    private lateinit var switchParticles: MaterialSwitch

    private lateinit var tvSelectionCount: TextView
    private lateinit var tvEmptyState: TextView
    private lateinit var rvWallpapers: RecyclerView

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

    private var currentTabId: Int = R.id.nav_home
    private var selectedCategoryFilter: String? = null

    private val pickCustomMediaLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            handlePickedMediaUris(uris)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = WallpaperPrefs(this)

        pageGallery = findViewById(R.id.pageGallery)
        pageEffects = findViewById(R.id.pageEffects)
        bottomNav = findViewById(R.id.bottomNav)
        categoryChipScroll = findViewById(R.id.categoryChipScroll)
        downloadsActionBar = findViewById(R.id.downloadsActionBar)
        tvTabHeading = findViewById(R.id.tvTabHeading)
        tvTabSubheading = findViewById(R.id.tvTabSubheading)
        chipGroupCategoryFilter = findViewById(R.id.chipGroupCategoryFilter)

        val btnSetWallpaperTop: MaterialButton = findViewById(R.id.btnSetWallpaperTop)
        val btnSetWallpaper: MaterialButton = findViewById(R.id.btnSetWallpaper)
        val btnTestNext: MaterialButton = findViewById(R.id.btnTestNext)
        val btnAddCustom: MaterialButton = findViewById(R.id.btnAddCustom)

        switchAnime = findViewById(R.id.switchAnime)
        switchCars = findViewById(R.id.switchCars)
        switchClassic = findViewById(R.id.switchClassic)
        switchNature = findViewById(R.id.switchNature)
        switchCustom = findViewById(R.id.switchCustom)

        sliderParallaxIntensity = findViewById(R.id.sliderParallaxIntensity)
        tvIntensityValue = findViewById(R.id.tvIntensityValue)
        chipGroupUnlockStyle = findViewById(R.id.chipGroupUnlockStyle)
        switchAutoUnlock = findViewById(R.id.switchAutoUnlock)
        switchParticles = findViewById(R.id.switchParticles)

        tvSelectionCount = findViewById(R.id.tvSelectionCount)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        rvWallpapers = findViewById(R.id.rvWallpapers)

        adapter = WallpaperAdapter(
            context = this,
            prefs = prefs,
            onOpenDetail = { item ->
                val detailIntent = Intent(this, WallpaperDetailActivity::class.java).apply {
                    putExtra(WallpaperDetailActivity.EXTRA_WALLPAPER_ID, item.id)
                }
                startActivity(detailIntent)
            },
            onToggleChanged = { item, enabled ->
                prefs.setWallpaperEnabled(item.id, enabled)
                updateSelectionCount()
                notifyWallpaperConfigChanged()
            },
            onRemoveCustom = { item ->
                prefs.removeCustomWallpaper(item.id)
                refreshCurrentTab()
                notifyWallpaperConfigChanged()
            },
            onPreviewNow = { item ->
                sendPreviewSpecificWallpaper(item)
            }
        )

        val gridLayoutManager = GridLayoutManager(this, 2).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    return if (adapter.isHeroPosition(position)) 2 else 1
                }
            }
        }
        rvWallpapers.layoutManager = gridLayoutManager
        rvWallpapers.adapter = adapter

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rot = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val grav = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        activeSensor = rot ?: grav ?: accel
        activeSensorType = activeSensor?.type ?: Sensor.TYPE_ROTATION_VECTOR

        setupCategoryFilterChips()
        setupEffectsControls()
        setupCategorySwitches()

        btnSetWallpaperTop.setOnClickListener { launchLiveWallpaperPicker() }
        btnSetWallpaper.setOnClickListener { launchLiveWallpaperPicker() }
        btnTestNext.setOnClickListener { sendTestNextBroadcast() }

        btnAddCustom.setOnClickListener {
            try {
                pickCustomMediaLauncher.launch(arrayOf("image/*", "video/mp4"))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }

        bottomNav.setOnItemSelectedListener { item ->
            currentTabId = item.itemId
            refreshCurrentTab()
            true
        }

        refreshCurrentTab()
        loadDynamicRemoteFeedAsync()
    }

    override fun onResume() {
        super.onResume()
        hasBaseline = false
        refreshCurrentTab()
        adapter.resumeAllPreviews()
        try {
            val sm = sensorManager
            val sensor = activeSensor
            if (sm != null && sensor != null) {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onPause() {
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Throwable) {
        }
        adapter.pauseAllPreviews()
        super.onPause()
    }

    override fun onDestroy() {
        uiScope.cancel()
        adapter.release()
        super.onDestroy()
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
            baselinePitch += (pitch - baselinePitch) * 0.002f
            baselineRoll += (roll - baselineRoll) * 0.002f

            val rawX = ((roll - baselineRoll) / 0.35f).coerceIn(-1f, 1f)
            val rawY = ((pitch - baselinePitch) / 0.35f).coerceIn(-1f, 1f)
            filteredTiltX += 0.16f * (rawX - filteredTiltX)
            filteredTiltY += 0.16f * (rawY - filteredTiltY)

            adapter.applyTilt(filteredTiltX, filteredTiltY)
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
    }

    private fun loadDynamicRemoteFeedAsync() {
        uiScope.launch {
            val remoteItems = withContext(Dispatchers.IO) {
                DynamicFeedLoader.fetchDynamicRemoteItems()
            }
            if (remoteItems.isNotEmpty()) {
                refreshCurrentTab()
            }
        }
    }

    private fun setupCategoryFilterChips() {
        chipGroupCategoryFilter.check(R.id.chipCatAll)
        chipGroupCategoryFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipCatAll
            selectedCategoryFilter = when (id) {
                R.id.chipCatAnime -> WallpaperItem.CAT_ANIME
                R.id.chipCatCars -> WallpaperItem.CAT_CARS
                R.id.chipCatClassic -> WallpaperItem.CAT_CLASSIC
                R.id.chipCatNature -> WallpaperItem.CAT_NATURE
                R.id.chipCatCustom -> WallpaperItem.CAT_CUSTOM
                else -> null
            }
            refreshCurrentTab()
        }
    }

    private fun refreshCurrentTab() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        updateSelectionCount(all)

        if (currentTabId == R.id.nav_effects) {
            adapter.pauseAllPreviews()
            pageGallery.visibility = View.GONE
            pageEffects.visibility = View.VISIBLE
            return
        }

        pageGallery.visibility = View.VISIBLE
        pageEffects.visibility = View.GONE

        var heroItem: WallpaperItem? = null
        val displayed: List<WallpaperItem> = when (currentTabId) {
            R.id.nav_new -> {
                tvTabHeading.setText(R.string.new_tab_title)
                tvTabSubheading.setText(R.string.new_tab_subtitle)
                tvTabSubheading.visibility = View.VISIBLE
                categoryChipScroll.visibility = View.GONE
                downloadsActionBar.visibility = View.GONE
                all.sortedByDescending {
                    (if (it.isFeatured) 4 else 0) + (if (it.isVideo) 2 else 0)
                }
            }

            R.id.nav_downloads -> {
                tvTabHeading.setText(R.string.downloads_title)
                tvTabSubheading.setText(R.string.downloads_subtitle)
                tvTabSubheading.visibility = View.VISIBLE
                categoryChipScroll.visibility = View.GONE
                downloadsActionBar.visibility = View.VISIBLE
                all.filter { prefs.isWallpaperEnabled(it.id) || it.category == WallpaperItem.CAT_CUSTOM }
            }

            else -> {
                tvTabHeading.setText(R.string.app_subtitle)
                tvTabSubheading.visibility = View.GONE
                categoryChipScroll.visibility = View.VISIBLE
                downloadsActionBar.visibility = View.GONE
                val cat = selectedCategoryFilter
                val filtered = if (cat == null) all else all.filter { it.category == cat }
                if (filtered.size > 1) {
                    val chosenHero = filtered.firstOrNull { it.isFeatured } ?: filtered.first()
                    heroItem = chosenHero
                    filtered.filterNot { it.id == chosenHero.id }
                } else {
                    filtered
                }
            }
        }

        adapter.submitWallpapers(heroItem, displayed)
        val totalShown = displayed.size + (if (heroItem != null) 1 else 0)
        tvEmptyState.visibility = if (totalShown == 0) View.VISIBLE else View.GONE
    }

    private fun setupEffectsControls() {
        val initialPercent = (prefs.getParallaxIntensity() * 100f).roundToInt().coerceIn(0, 200)
        val snappedPercent = (initialPercent / 10) * 10
        sliderParallaxIntensity.value = snappedPercent.toFloat()
        tvIntensityValue.text = "${snappedPercent}%"

        sliderParallaxIntensity.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            tvIntensityValue.text = "${pct}%"
            if (fromUser) {
                prefs.setParallaxIntensity(pct / 100f)
                notifyWallpaperConfigChanged()
            }
        }

        val checkedChipId = when (prefs.getEntranceStyle()) {
            WallpaperPrefs.ENTRANCE_SLIDE_UP -> R.id.chipStyleSlideUp
            WallpaperPrefs.ENTRANCE_SLIDE_SIDE -> R.id.chipStyleSlideSide
            WallpaperPrefs.ENTRANCE_NONE -> R.id.chipStyleNone
            else -> R.id.chipStyleZoomBurst
        }
        chipGroupUnlockStyle.check(checkedChipId)
        chipGroupUnlockStyle.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val style = when (id) {
                R.id.chipStyleZoomBurst -> WallpaperPrefs.ENTRANCE_ZOOM_BURST
                R.id.chipStyleSlideSide -> WallpaperPrefs.ENTRANCE_SLIDE_SIDE
                R.id.chipStyleNone -> WallpaperPrefs.ENTRANCE_NONE
                else -> WallpaperPrefs.ENTRANCE_SLIDE_UP
            }
            prefs.setEntranceStyle(style)
            notifyWallpaperConfigChanged()
        }

        switchAutoUnlock.isChecked = prefs.isAutoSwitchEnabled()
        switchAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchEnabled(isChecked)
            notifyWallpaperConfigChanged()
        }

        switchParticles.isChecked = prefs.isParticlesEnabled()
        switchParticles.setOnCheckedChangeListener { _, isChecked ->
            prefs.setParticlesEnabled(isChecked)
            notifyWallpaperConfigChanged()
        }
    }

    private fun setupCategorySwitches() {
        bindCategorySwitch(switchAnime, WallpaperItem.CAT_ANIME)
        bindCategorySwitch(switchCars, WallpaperItem.CAT_CARS)
        bindCategorySwitch(switchClassic, WallpaperItem.CAT_CLASSIC)
        bindCategorySwitch(switchNature, WallpaperItem.CAT_NATURE)
        bindCategorySwitch(switchCustom, WallpaperItem.CAT_CUSTOM)
    }

    private fun bindCategorySwitch(sw: MaterialSwitch, category: String) {
        sw.setOnCheckedChangeListener(null)
        sw.isChecked = prefs.isCategoryEnabled(category)
        sw.setOnCheckedChangeListener { _, isChecked ->
            prefs.setCategoryEnabled(category, isChecked)
            updateSelectionCount()
            notifyWallpaperConfigChanged()
        }
    }

    private fun updateSelectionCount(allItems: List<WallpaperItem>? = null) {
        val all = allItems ?: WallpaperRepository.loadAllWallpapers(this, prefs)
        val activeCount = prefs.getEligibleWallpapers(all).size
        tvSelectionCount.text = "$activeCount active in 4D rotation"
    }

    private fun launchLiveWallpaperPicker() {
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, ParallaxWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sendTestNextBroadcast() {
        try {
            val intent = Intent(ParallaxWallpaperService.ACTION_TEST_NEXT_WALLPAPER).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
            Toast.makeText(this, R.string.toast_next_triggered, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }

    private fun sendPreviewSpecificWallpaper(item: WallpaperItem) {
        try {
            val intent = Intent(ParallaxWallpaperService.ACTION_PREVIEW_WALLPAPER).apply {
                setPackage(packageName)
                putExtra(ParallaxWallpaperService.EXTRA_WALLPAPER_ID, item.id)
            }
            sendBroadcast(intent)
            Toast.makeText(this, getString(R.string.toast_applied_now, item.title), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }

    private fun notifyWallpaperConfigChanged() {
        try {
            val intent = Intent(ParallaxWallpaperService.ACTION_CONFIG_CHANGED).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (_: Exception) {
        }
    }

    private fun handlePickedMediaUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        var addedCount = 0

        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }

            try {
                val mime = contentResolver.getType(uri).orEmpty().lowercase()
                val name = resolveDisplayName(uri)
                val isVideo = mime.startsWith("video/") || name.endsWith(".mp4", ignoreCase = true)
                prefs.addCustomWallpaper(
                    uriString = uri.toString(),
                    title = name.substringBeforeLast('.').ifBlank { if (isVideo) "Custom Video" else "Custom Photo" },
                    isVideo = isVideo
                )
                addedCount++
            } catch (_: Exception) {
            }
        }

        if (addedCount > 0) {
            prefs.setCategoryEnabled(WallpaperItem.CAT_CUSTOM, true)
            switchCustom.isChecked = true
            refreshCurrentTab()
            notifyWallpaperConfigChanged()
            Toast.makeText(
                this,
                getString(R.string.toast_custom_added, addedCount),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else ""
                    } else {
                        ""
                    }
                }.orEmpty().ifBlank { uri.lastPathSegment ?: "Custom Media" }
        } catch (_: Exception) {
            uri.lastPathSegment ?: "Custom Media"
        }
    }
}
