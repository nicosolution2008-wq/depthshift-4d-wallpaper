package com.depthshift.wallpaper

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.FloatingActionButton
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
    private lateinit var profilePrefs: ProfilePrefs
    private lateinit var adapter: WallpaperAdapter
    private lateinit var ivTopProfileAvatar: ImageView

    private lateinit var pageGallery: View
    private lateinit var pageExplore: View
    private lateinit var pageUpload: View
    private lateinit var pageEffects: View
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var fabCenterUpload: FloatingActionButton
    private lateinit var tvPackAnimeCount: TextView
    private lateinit var tvPackCarsCount: TextView
    private lateinit var tvPackClassicCount: TextView
    private lateinit var tvPackNatureCount: TextView
    private var isUploadCenterActive = false
    private lateinit var categoryChipScroll: View
    private lateinit var downloadsActionBar: View
    private lateinit var tvTabHeading: TextView
    private lateinit var tvTabSubheading: TextView
    private lateinit var chipGroupCategoryFilter: ChipGroup

    private lateinit var tvUploadEmptyHint: TextView
    private lateinit var cardUploadResult: View
    private lateinit var tvUploadResultBadge: TextView
    private lateinit var tvUploadFileTitle: TextView
    private lateinit var tvUploadResultSummary: TextView
    private lateinit var tvUploadResultReason: TextView
    private lateinit var btnUploadConfirm: MaterialButton
    private var pendingUploadResult: QualityCheckResult? = null

    private lateinit var tvStudioHomeCurrent: TextView
    private lateinit var tvStudioLockCurrent: TextView
    private lateinit var tvStudioUnlockStatus: TextView
    private lateinit var tvLibraryQueueCount: TextView
    private lateinit var switchLibraryAutoUnlock: MaterialSwitch
    private lateinit var switchLibraryAutoLock: MaterialSwitch

    private lateinit var switchAnime: MaterialSwitch
    private lateinit var switchCars: MaterialSwitch
    private lateinit var switchClassic: MaterialSwitch
    private lateinit var switchNature: MaterialSwitch
    private lateinit var switchCustom: MaterialSwitch

    private lateinit var sliderParallaxIntensity: Slider
    private lateinit var tvIntensityValue: TextView
    private lateinit var chipGroupUnlockStyle: ChipGroup
    private lateinit var switchAutoUnlock: MaterialSwitch
    private lateinit var switchStudioAutoLock: MaterialSwitch
    private lateinit var switchStudioAutoNext: MaterialSwitch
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

    private val pickValidatedUploadLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runQualityCheckForUpload(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = WallpaperPrefs(this)
        profilePrefs = ProfilePrefs(this)

        if (!profilePrefs.isProfileCompleted()) {
            startActivity(
                Intent(this, ProfileActivity::class.java).apply {
                    putExtra(ProfileActivity.EXTRA_ONBOARDING, true)
                }
            )
        }

        ivTopProfileAvatar = findViewById(R.id.ivTopProfileAvatar)
        findViewById<View>(R.id.btnTopProfile).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        findViewById<View>(R.id.layoutBrandHeader).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }

        pageGallery = findViewById(R.id.pageGallery)
        pageExplore = findViewById(R.id.pageExplore)
        pageUpload = findViewById(R.id.pageUpload)
        pageEffects = findViewById(R.id.pageEffects)
        bottomNav = findViewById(R.id.bottomNav)
        fabCenterUpload = findViewById(R.id.fabCenterUpload)
        tvPackAnimeCount = findViewById(R.id.tvPackAnimeCount)
        tvPackCarsCount = findViewById(R.id.tvPackCarsCount)
        tvPackClassicCount = findViewById(R.id.tvPackClassicCount)
        tvPackNatureCount = findViewById(R.id.tvPackNatureCount)
        categoryChipScroll = findViewById(R.id.categoryChipScroll)
        downloadsActionBar = findViewById(R.id.downloadsActionBar)
        tvTabHeading = findViewById(R.id.tvTabHeading)
        tvTabSubheading = findViewById(R.id.tvTabSubheading)
        chipGroupCategoryFilter = findViewById(R.id.chipGroupCategoryFilter)

        val btnTopSettings: MaterialButton = findViewById(R.id.btnTopSettings)
        val btnSetWallpaper: MaterialButton = findViewById(R.id.btnSetWallpaper)
        val btnStudioSetLock: MaterialButton = findViewById(R.id.btnStudioSetLock)
        val btnTestNext: MaterialButton = findViewById(R.id.btnTestNext)
        val btnAddCustom: MaterialButton = findViewById(R.id.btnAddCustom)
        val btnUploadPick: MaterialButton = findViewById(R.id.btnUploadPick)
        btnUploadConfirm = findViewById(R.id.btnUploadConfirm)
        val btnPresetSmooth: MaterialButton = findViewById(R.id.btnPresetSmooth)
        val btnPresetMax: MaterialButton = findViewById(R.id.btnPresetMax)
        val btnPresetBattery: MaterialButton = findViewById(R.id.btnPresetBattery)
        val btnEnableAllStudio: MaterialButton = findViewById(R.id.btnEnableAllStudio)

        tvUploadEmptyHint = findViewById(R.id.tvUploadEmptyHint)
        cardUploadResult = findViewById(R.id.cardUploadResult)
        tvUploadResultBadge = findViewById(R.id.tvUploadResultBadge)
        tvUploadFileTitle = findViewById(R.id.tvUploadFileTitle)
        tvUploadResultSummary = findViewById(R.id.tvUploadResultSummary)
        tvUploadResultReason = findViewById(R.id.tvUploadResultReason)

        tvStudioHomeCurrent = findViewById(R.id.tvStudioHomeCurrent)
        tvStudioLockCurrent = findViewById(R.id.tvStudioLockCurrent)
        tvStudioUnlockStatus = findViewById(R.id.tvStudioUnlockStatus)
        tvLibraryQueueCount = findViewById(R.id.tvLibraryQueueCount)
        switchLibraryAutoUnlock = findViewById(R.id.switchLibraryAutoUnlock)
        switchLibraryAutoLock = findViewById(R.id.switchLibraryAutoLock)
        val btnLibrarySwitchNow: MaterialButton = findViewById(R.id.btnLibrarySwitchNow)
        val btnWatchUploadedReels: MaterialButton = findViewById(R.id.btnWatchUploadedReels)

        switchAnime = findViewById(R.id.switchAnime)
        switchCars = findViewById(R.id.switchCars)
        switchClassic = findViewById(R.id.switchClassic)
        switchNature = findViewById(R.id.switchNature)
        switchCustom = findViewById(R.id.switchCustom)

        sliderParallaxIntensity = findViewById(R.id.sliderParallaxIntensity)
        tvIntensityValue = findViewById(R.id.tvIntensityValue)
        chipGroupUnlockStyle = findViewById(R.id.chipGroupUnlockStyle)
        switchAutoUnlock = findViewById(R.id.switchAutoUnlock)
        switchStudioAutoLock = findViewById(R.id.switchStudioAutoLock)
        switchStudioAutoNext = findViewById(R.id.switchStudioAutoNext)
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
                if (enabled) {
                    prefs.setCategoryEnabled(item.category, true)
                }
                refreshStudioAndCounts()
                notifyWallpaperConfigChanged()
            },
            onRemoveCustom = { item ->
                prefs.removeCustomWallpaper(item.id)
                profilePrefs.syncCurrentAccountUploads(prefs)
                refreshCurrentTab()
                notifyWallpaperConfigChanged()
            },
            onPreviewNow = { item ->
                WallpaperApplyHelper.applyWithChoice(
                    activity = this,
                    prefs = prefs,
                    item = item,
                    forceChooser = true,
                    onApplied = { refreshStudioAndCounts() }
                )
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

        btnTopSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnSetWallpaper.setOnClickListener {
            WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = false)
        }

        btnStudioSetLock.setOnClickListener {
            WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = true)
        }

        btnTestNext.setOnClickListener {
            WallpaperApplyHelper.triggerNextWallpaperNow(this, prefs)
            refreshStudioAndCounts()
        }

        btnPresetSmooth.setOnClickListener {
            applyMotionPreset(intensityPct = 80, style = WallpaperPrefs.ENTRANCE_SLIDE_UP, particles = false)
        }
        btnPresetMax.setOnClickListener {
            applyMotionPreset(intensityPct = 140, style = WallpaperPrefs.ENTRANCE_ZOOM_BURST, particles = true)
        }
        btnPresetBattery.setOnClickListener {
            applyMotionPreset(intensityPct = 40, style = WallpaperPrefs.ENTRANCE_NONE, particles = false)
        }

        btnEnableAllStudio.setOnClickListener {
            prefs.enableAllWallpapers()
            setupCategorySwitches()
            refreshCurrentTab()
            notifyWallpaperConfigChanged()
            Toast.makeText(this, R.string.toast_all_enabled, Toast.LENGTH_SHORT).show()
        }

        btnAddCustom.setOnClickListener {
            try {
                pickCustomMediaLauncher.launch(arrayOf("image/*", "video/mp4"))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }

        btnUploadPick.setOnClickListener {
            try {
                pickValidatedUploadLauncher.launch(arrayOf("image/*", "video/mp4"))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }

        btnUploadConfirm.setOnClickListener {
            confirmValidatedUpload()
        }

        btnWatchUploadedReels.setOnClickListener {
            startActivity(Intent(this, ReelsActivity::class.java))
        }

        btnLibrarySwitchNow.setOnClickListener {
            WallpaperApplyHelper.triggerNextWallpaperNow(this, prefs)
            refreshStudioAndCounts()
        }

        switchLibraryAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchEnabled(isChecked)
            prefs.setAutoSwitchLockEnabled(prefs.isAutoSwitchLockEnabled())
            setupEffectsControls()
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        switchLibraryAutoLock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchLockEnabled(isChecked)
            setupEffectsControls()
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        findViewById<MaterialButton>(R.id.btnExploreShuffle).setOnClickListener {
            val all = WallpaperRepository.loadAllWallpapers(this, prefs)
            if (all.isNotEmpty()) {
                val pick = all.random()
                val detailIntent = Intent(this, WallpaperDetailActivity::class.java).apply {
                    putExtra(WallpaperDetailActivity.EXTRA_WALLPAPER_ID, pick.id)
                }
                startActivity(detailIntent)
            }
        }
        findViewById<View>(R.id.cardPackAnime).setOnClickListener { openCategoryOnHome(R.id.chipCatAnime) }
        findViewById<View>(R.id.cardPackCars).setOnClickListener { openCategoryOnHome(R.id.chipCatCars) }
        findViewById<View>(R.id.cardPackClassic).setOnClickListener { openCategoryOnHome(R.id.chipCatClassic) }
        findViewById<View>(R.id.cardPackNature).setOnClickListener { openCategoryOnHome(R.id.chipCatNature) }

        fabCenterUpload.setOnClickListener {
            isUploadCenterActive = true
            bottomNav.menu.findItem(R.id.nav_upload_spacer).isChecked = true
            refreshCurrentTab()
        }

        bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_upload_spacer) {
                isUploadCenterActive = true
                refreshCurrentTab()
                return@setOnItemSelectedListener false
            }
            isUploadCenterActive = false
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
        refreshProfileAvatar()
        setupEffectsControls()
        setupCategorySwitches()
        refreshCurrentTab()
        loadDynamicRemoteFeedAsync()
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

    private fun runQualityCheckForUpload(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }

        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                WallpaperQualityChecker.inspect(this@MainActivity, uri)
            }
            pendingUploadResult = result
            tvUploadEmptyHint.visibility = View.GONE
            cardUploadResult.visibility = View.VISIBLE
            tvUploadFileTitle.text = result.title
            tvUploadResultSummary.text = result.summary
            tvUploadResultReason.text = result.reason

            if (result.passed) {
                tvUploadResultBadge.text = "QUALITY PASSED"
                tvUploadResultBadge.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_cyan))
                btnUploadConfirm.visibility = View.VISIBLE
                btnUploadConfirm.isEnabled = true
            } else {
                tvUploadResultBadge.text = "REJECTED • LOW QUALITY"
                tvUploadResultBadge.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.danger_red))
                btnUploadConfirm.visibility = View.GONE
                btnUploadConfirm.isEnabled = false
            }
        }
    }

    private fun refreshProfileAvatar() {
        val file = profilePrefs.getAvatarFile()
        if (file.exists() && file.length() > 500L) {
            try {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    ivTopProfileAvatar.setImageBitmap(bmp)
                    return
                }
            } catch (_: Exception) {
            }
        }
        ivTopProfileAvatar.setImageResource(R.drawable.ic_person_avatar)
    }

    private fun confirmValidatedUpload() {
        val result = pendingUploadResult ?: return
        if (!result.passed) return

        val uploaderName = profilePrefs.getUserName().ifBlank { "Creator" }
        val uploaderGender = profilePrefs.getUserGender().ifBlank { "Other" }
        val serverUrl = profilePrefs.getCommunityServerUrl()

        btnUploadConfirm.isEnabled = false
        uiScope.launch {
            prefs.addCustomWallpaper(
                uriString = result.uri.toString(),
                title = result.title,
                isVideo = result.isVideo,
                uploaderName = uploaderName,
                uploaderGender = uploaderGender
            )
            profilePrefs.syncCurrentAccountUploads(prefs)
            prefs.setCategoryEnabled(WallpaperItem.CAT_CUSTOM, true)

            val outcome = withContext(Dispatchers.IO) {
                CommunityServerClient.uploadWallpaper(
                    context = this@MainActivity,
                    serverUrl = serverUrl,
                    fileUri = result.uri,
                    title = result.title,
                    isVideo = result.isVideo,
                    profilePrefs = profilePrefs
                )
            }

            if (outcome.uploadedToServer) {
                withContext(Dispatchers.IO) {
                    DynamicFeedLoader.fetchDynamicRemoteItems(serverUrl)
                }
            }

            btnUploadConfirm.isEnabled = true
            setupCategorySwitches()
            notifyWallpaperConfigChanged()
            Toast.makeText(this@MainActivity, outcome.message, Toast.LENGTH_LONG).show()
            pendingUploadResult = null
            cardUploadResult.visibility = View.GONE
            tvUploadEmptyHint.visibility = View.VISIBLE
            isUploadCenterActive = false
            bottomNav.selectedItemId = R.id.nav_downloads
        }
    }

    private fun applyMotionPreset(intensityPct: Int, style: Int, particles: Boolean) {
        prefs.setParallaxIntensity(intensityPct / 100f)
        prefs.setEntranceStyle(style)
        prefs.setParticlesEnabled(particles)
        setupEffectsControls()
        notifyWallpaperConfigChanged()
    }

    private fun loadDynamicRemoteFeedAsync() {
        val serverUrl = profilePrefs.getCommunityServerUrl()
        val hasAnyRemote = serverUrl.startsWith("http") ||
            BuildConfig.REMOTE_FEED_URL.trim().startsWith("http") ||
            BuildConfig.PEXELS_API_KEY.trim().isNotEmpty() ||
            BuildConfig.TENOR_API_KEY.trim().isNotEmpty()
        if (!hasAnyRemote) return

        uiScope.launch {
            val remoteItems = withContext(Dispatchers.IO) {
                DynamicFeedLoader.fetchDynamicRemoteItems(serverUrl)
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

    private fun openCategoryOnHome(chipId: Int) {
        isUploadCenterActive = false
        currentTabId = R.id.nav_home
        bottomNav.selectedItemId = R.id.nav_home
        chipGroupCategoryFilter.check(chipId)
        refreshCurrentTab()
    }

    private fun refreshCurrentTab() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        refreshStudioAndCounts(all)

        tvPackAnimeCount.text = "${all.count { it.category == WallpaperItem.CAT_ANIME }} 4D"
        tvPackCarsCount.text = "${all.count { it.category == WallpaperItem.CAT_CARS }} 4D"
        tvPackClassicCount.text = "${all.count { it.category == WallpaperItem.CAT_CLASSIC }} 4D"
        tvPackNatureCount.text = "${all.count { it.category == WallpaperItem.CAT_NATURE }} 4D"

        if (isUploadCenterActive) {
            adapter.pauseAllPreviews()
            pageGallery.visibility = View.GONE
            pageExplore.visibility = View.GONE
            pageEffects.visibility = View.GONE
            pageUpload.visibility = View.VISIBLE
            return
        }

        if (currentTabId == R.id.nav_explore) {
            adapter.pauseAllPreviews()
            pageGallery.visibility = View.GONE
            pageUpload.visibility = View.GONE
            pageEffects.visibility = View.GONE
            pageExplore.visibility = View.VISIBLE
            return
        }

        if (currentTabId == R.id.nav_effects) {
            adapter.pauseAllPreviews()
            pageGallery.visibility = View.GONE
            pageExplore.visibility = View.GONE
            pageUpload.visibility = View.GONE
            pageEffects.visibility = View.VISIBLE
            return
        }

        pageGallery.visibility = View.VISIBLE
        pageExplore.visibility = View.GONE
        pageUpload.visibility = View.GONE
        pageEffects.visibility = View.GONE

        var heroItem: WallpaperItem? = null
        val displayed: List<WallpaperItem> = when (currentTabId) {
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
        sliderParallaxIntensity.clearOnChangeListeners()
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

        chipGroupUnlockStyle.setOnCheckedStateChangeListener(null)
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

        switchAutoUnlock.setOnCheckedChangeListener(null)
        switchAutoUnlock.isChecked = prefs.isAutoSwitchEnabled()
        switchAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchEnabled(isChecked)
            prefs.setAutoSwitchLockEnabled(prefs.isAutoSwitchLockEnabled())
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        switchStudioAutoLock.setOnCheckedChangeListener(null)
        switchStudioAutoLock.isChecked = prefs.isAutoSwitchLockEnabled()
        switchStudioAutoLock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchLockEnabled(isChecked)
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        switchStudioAutoNext.setOnCheckedChangeListener(null)
        switchStudioAutoNext.isChecked = prefs.isAutoNextOnCompleteEnabled()
        switchStudioAutoNext.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoNextOnCompleteEnabled(isChecked)
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        switchParticles.setOnCheckedChangeListener(null)
        switchParticles.isChecked = prefs.isParticlesEnabled()
        switchParticles.setOnCheckedChangeListener { _, isChecked ->
            prefs.setParticlesEnabled(isChecked)
            notifyWallpaperConfigChanged()
        }
    }

    private fun setupCategorySwitches() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        bindCategorySwitch(switchAnime, WallpaperItem.CAT_ANIME, all)
        bindCategorySwitch(switchCars, WallpaperItem.CAT_CARS, all)
        bindCategorySwitch(switchClassic, WallpaperItem.CAT_CLASSIC, all)
        bindCategorySwitch(switchNature, WallpaperItem.CAT_NATURE, all)
        bindCategorySwitch(switchCustom, WallpaperItem.CAT_CUSTOM, all)
    }

    private fun bindCategorySwitch(sw: MaterialSwitch, category: String, all: List<WallpaperItem>) {
        val count = all.count { it.category == category }
        sw.text = "$category ($count)"
        sw.setOnCheckedChangeListener(null)
        sw.isChecked = prefs.isCategoryEnabled(category)
        sw.setOnCheckedChangeListener { _, isChecked ->
            prefs.setCategoryEnabled(category, isChecked)
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }
    }

    private fun refreshStudioAndCounts(allItems: List<WallpaperItem>? = null) {
        val all = allItems ?: WallpaperRepository.loadAllWallpapers(this, prefs)
        val activeCount = prefs.getEligibleWallpapers(all).size
        val autoOn = prefs.isAutoSwitchEnabled() || prefs.isAutoNextOnCompleteEnabled()
        tvSelectionCount.text = if (autoOn) {
            "$activeCount active • Auto-Switch ON"
        } else {
            "$activeCount active • Fixed mode"
        }

        val homeItem = all.firstOrNull { it.id == prefs.getHomeWallpaperId() } ?: all.firstOrNull()
        val lockItem = all.firstOrNull { it.id == prefs.getLockWallpaperId() } ?: homeItem
        tvStudioHomeCurrent.text = homeItem?.title ?: "None"
        tvStudioLockCurrent.text = lockItem?.title ?: "None"
        tvLibraryQueueCount.text = "$activeCount in queue"

        switchLibraryAutoUnlock.setOnCheckedChangeListener(null)
        switchLibraryAutoUnlock.isChecked = prefs.isAutoSwitchEnabled()
        switchLibraryAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchEnabled(isChecked)
            prefs.setAutoSwitchLockEnabled(prefs.isAutoSwitchLockEnabled())
            setupEffectsControls()
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        switchLibraryAutoLock.setOnCheckedChangeListener(null)
        switchLibraryAutoLock.isChecked = prefs.isAutoSwitchLockEnabled()
        switchLibraryAutoLock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchLockEnabled(isChecked)
            setupEffectsControls()
            refreshStudioAndCounts()
            notifyWallpaperConfigChanged()
        }

        tvStudioUnlockStatus.text = when {
            activeCount < 2 -> "Select at least 2 wallpapers so Auto-Switch can rotate!"
            prefs.isAutoNextOnCompleteEnabled() -> "ON • $activeCount wallpapers — switches automatically when video finishes."
            prefs.isAutoSwitchEnabled() || prefs.isAutoSwitchLockEnabled() -> "ON • $activeCount wallpapers ready — rotates on unlock."
            else -> "Auto-Switch is OFF — your wallpaper stays fixed."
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
        uiScope.launch {
            var addedCount = 0
            var rejectedCount = 0
            for (uri in uris) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                } catch (_: Exception) {
                }

                val check = withContext(Dispatchers.IO) {
                    WallpaperQualityChecker.inspect(this@MainActivity, uri)
                }
                if (check.passed) {
                    prefs.addCustomWallpaper(
                        uriString = uri.toString(),
                        title = check.title,
                        isVideo = check.isVideo,
                        uploaderName = profilePrefs.getUserName().ifBlank { null },
                        uploaderGender = profilePrefs.getUserGender().ifBlank { null }
                    )
                    addedCount++
                } else {
                    rejectedCount++
                }
            }

            if (addedCount > 0) {
                profilePrefs.syncCurrentAccountUploads(prefs)
                prefs.setCategoryEnabled(WallpaperItem.CAT_CUSTOM, true)
                setupCategorySwitches()
                refreshCurrentTab()
                notifyWallpaperConfigChanged()
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.toast_custom_added, addedCount),
                    Toast.LENGTH_SHORT
                ).show()
            } else if (rejectedCount > 0) {
                Toast.makeText(
                    this@MainActivity,
                    "Skipped $rejectedCount low-quality/unsupported file(s). Check details in Upload tab.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
