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
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: WallpaperPrefs
    private lateinit var adapter: WallpaperAdapter

    private lateinit var switchAnime: MaterialSwitch
    private lateinit var switchCars: MaterialSwitch
    private lateinit var switchNature: MaterialSwitch
    private lateinit var switchBusiness: MaterialSwitch
    private lateinit var switchCustom: MaterialSwitch

    private lateinit var tvSelectionCount: TextView
    private lateinit var tvEmptyState: TextView
    private lateinit var rvWallpapers: RecyclerView

    private val pickCustomMediaLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            handlePickedMediaUris(uris)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = WallpaperPrefs(this)

        val btnSetWallpaper: MaterialButton = findViewById(R.id.btnSetWallpaper)
        val btnTestNext: MaterialButton = findViewById(R.id.btnTestNext)
        val btnAddCustom: MaterialButton = findViewById(R.id.btnAddCustom)

        switchAnime = findViewById(R.id.switchAnime)
        switchCars = findViewById(R.id.switchCars)
        switchNature = findViewById(R.id.switchNature)
        switchBusiness = findViewById(R.id.switchBusiness)
        switchCustom = findViewById(R.id.switchCustom)

        tvSelectionCount = findViewById(R.id.tvSelectionCount)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        rvWallpapers = findViewById(R.id.rvWallpapers)

        adapter = WallpaperAdapter(
            context = this,
            prefs = prefs,
            onToggleChanged = { item, enabled ->
                prefs.setWallpaperEnabled(item.id, enabled)
                updateSelectionCount()
                notifyWallpaperConfigChanged()
            },
            onRemoveCustom = { item ->
                prefs.removeCustomWallpaper(item.id)
                refreshWallpaperGrid()
                notifyWallpaperConfigChanged()
            }
        )

        rvWallpapers.layoutManager = GridLayoutManager(this, 2)
        rvWallpapers.adapter = adapter

        setupCategorySwitches()

        btnSetWallpaper.setOnClickListener {
            launchLiveWallpaperPicker()
        }

        btnTestNext.setOnClickListener {
            sendTestNextBroadcast()
        }

        btnAddCustom.setOnClickListener {
            try {
                pickCustomMediaLauncher.launch(arrayOf("image/*", "video/mp4"))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }

        refreshWallpaperGrid()
    }

    override fun onDestroy() {
        adapter.release()
        super.onDestroy()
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
            refreshWallpaperGrid()
            notifyWallpaperConfigChanged()
        }
    }

    private fun refreshWallpaperGrid() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        val visible = all.filter { prefs.isCategoryEnabled(it.category) }
        adapter.submitList(visible)
        tvEmptyState.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        updateSelectionCount(all)
    }

    private fun updateSelectionCount(allItems: List<WallpaperItem>? = null) {
        val all = allItems ?: WallpaperRepository.loadAllWallpapers(this, prefs)
        val activeCount = prefs.getEligibleWallpapers(all).size
        tvSelectionCount.text = "$activeCount active"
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
                // Some providers do not support persistable permissions; still attempt to store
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
            refreshWallpaperGrid()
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
