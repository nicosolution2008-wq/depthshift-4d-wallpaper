package com.depthshift.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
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
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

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
    private lateinit var switchNature: MaterialSwitch
    private lateinit var switchBusiness: MaterialSwitch
    private lateinit var switchCustom: MaterialSwitch

    private lateinit var sliderParallaxIntensity: Slider
    private lateinit var tvIntensityValue: TextView
    private lateinit var chipGroupUnlockStyle: ChipGroup
    private lateinit var switchAutoUnlock: MaterialSwitch
    private lateinit var switchParticles: MaterialSwitch

    private lateinit var tvSelectionCount: TextView
    private lateinit var tvEmptyState: TextView
    private lateinit var rvWallpapers: RecyclerView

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
        switchNature = findViewById(R.id.switchNature)
        switchBusiness = findViewById(R.id.switchBusiness)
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

        rvWallpapers.layoutManager = GridLayoutManager(this, 2)
        rvWallpapers.adapter = adapter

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
    }

    override fun onResume() {
        super.onResume()
        refreshCurrentTab()
    }

    override fun onDestroy() {
        adapter.release()
        super.onDestroy()
    }

    private fun setupCategoryFilterChips() {
        chipGroupCategoryFilter.check(R.id.chipCatAll)
        chipGroupCategoryFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipCatAll
            selectedCategoryFilter = when (id) {
                R.id.chipCatAnime -> WallpaperItem.CAT_ANIME
                R.id.chipCatCars -> WallpaperItem.CAT_CARS
                R.id.chipCatNature -> WallpaperItem.CAT_NATURE
                R.id.chipCatBusiness -> WallpaperItem.CAT_BUSINESS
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
            pageGallery.visibility = View.GONE
            pageEffects.visibility = View.VISIBLE
            return
        }

        pageGallery.visibility = View.VISIBLE
        pageEffects.visibility = View.GONE

        val displayed: List<WallpaperItem> = when (currentTabId) {
            R.id.nav_new -> {
                tvTabHeading.setText(R.string.new_tab_title)
                tvTabSubheading.setText(R.string.new_tab_subtitle)
                tvTabSubheading.visibility = View.VISIBLE
                categoryChipScroll.visibility = View.GONE
                downloadsActionBar.visibility = View.GONE
                // Show 4D cutout wallpapers first, then all others
                all.sortedByDescending { it.foregroundPath != null }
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
                // nav_home
                tvTabHeading.setText(R.string.app_subtitle)
                tvTabSubheading.visibility = View.GONE
                categoryChipScroll.visibility = View.VISIBLE
                downloadsActionBar.visibility = View.GONE
                val cat = selectedCategoryFilter
                if (cat == null) all else all.filter { it.category == cat }
            }
        }

        adapter.submitList(displayed)
        tvEmptyState.visibility = if (displayed.isEmpty()) View.VISIBLE else View.GONE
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
            WallpaperPrefs.ENTRANCE_ZOOM_BURST -> R.id.chipStyleZoomBurst
            WallpaperPrefs.ENTRANCE_SLIDE_SIDE -> R.id.chipStyleSlideSide
            WallpaperPrefs.ENTRANCE_NONE -> R.id.chipStyleNone
            else -> R.id.chipStyleSlideUp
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
        bindCategorySwitch(switchNature, WallpaperItem.CAT_NATURE)
        bindCategorySwitch(switchBusiness, WallpaperItem.CAT_BUSINESS)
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
            Toast.makeText(
                this,
                getString(R.string.toast_applied_now, item.title),
                Toast.LENGTH_SHORT
            ).show()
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
        var added = 0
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
                val mime = contentResolver.getType(uri) ?: ""
                val isVideo = mime.startsWith("video/") ||
                    uri.toString().lowercase().endsWith(".mp4")
                val title = queryDisplayName(uri) ?: if (isVideo) "Custom Video" else "Custom Photo"
                prefs.addCustomWallpaper(uri.toString(), title, isVideo)
                added++
            } catch (_: Exception) {
            }
        }

        if (added > 0) {
            if (!prefs.isCategoryEnabled(WallpaperItem.CAT_CUSTOM)) {
                prefs.setCategoryEnabled(WallpaperItem.CAT_CUSTOM, true)
                switchCustom.isChecked = true
            }
            refreshCurrentTab()
            notifyWallpaperConfigChanged()
            Toast.makeText(
                this,
                getString(R.string.toast_custom_added, added),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
