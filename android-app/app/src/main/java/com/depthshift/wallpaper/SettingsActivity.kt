package com.depthshift.wallpaper

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: WallpaperPrefs

    private lateinit var tvSettingsHomeCurrent: TextView
    private lateinit var tvSettingsLockCurrent: TextView
    private lateinit var tvSettingsVersion: TextView
    private lateinit var tvUpgradeStatus: TextView
    private lateinit var progressUpgrade: ProgressBar
    private lateinit var btnSettingsCheckUpgrade: MaterialButton

    private var isUpgradeBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        prefs = WallpaperPrefs(this)

        val btnBack: MaterialButton = findViewById(R.id.btnSettingsBack)
        val btnBindHome: MaterialButton = findViewById(R.id.btnSettingsBindHome)
        val btnBindLock: MaterialButton = findViewById(R.id.btnSettingsBindLock)
        val btnSystemLock: MaterialButton = findViewById(R.id.btnSettingsSystemLock)
        val switchGridPreviews: MaterialSwitch = findViewById(R.id.switchSettingsGridPreviews)
        val btnClearCache: MaterialButton = findViewById(R.id.btnSettingsClearCache)

        tvSettingsHomeCurrent = findViewById(R.id.tvSettingsHomeCurrent)
        tvSettingsLockCurrent = findViewById(R.id.tvSettingsLockCurrent)
        tvSettingsVersion = findViewById(R.id.tvSettingsVersion)
        tvUpgradeStatus = findViewById(R.id.tvUpgradeStatus)
        progressUpgrade = findViewById(R.id.progressUpgrade)
        btnSettingsCheckUpgrade = findViewById(R.id.btnSettingsCheckUpgrade)

        tvSettingsVersion.text = BuildConfig.VERSION_NAME

        btnBack.setOnClickListener { finish() }
        btnBindHome.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = false) }
        btnBindLock.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = true) }

        btnSystemLock.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                }
            }
        }

        switchGridPreviews.isChecked = prefs.isGridLivePreviewEnabled()
        switchGridPreviews.setOnCheckedChangeListener { _, isChecked ->
            prefs.setGridLivePreviewEnabled(isChecked)
        }

        btnClearCache.setOnClickListener {
            ExoCacheProvider.clearCache(this)
            Toast.makeText(this, R.string.toast_cache_cleared, Toast.LENGTH_SHORT).show()
        }

        btnSettingsCheckUpgrade.setOnClickListener {
            upgradeToLatestAutomatically()
        }

        refreshStatusLabels()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusLabels()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun upgradeToLatestAutomatically() {
        if (isUpgradeBusy) return
        isUpgradeBusy = true
        btnSettingsCheckUpgrade.isEnabled = false
        tvUpgradeStatus.setText(R.string.upgrade_checking)
        progressUpgrade.visibility = View.VISIBLE
        progressUpgrade.isIndeterminate = true

        uiScope.launch {
            val release = withContext(Dispatchers.IO) { AppUpdater.checkLatestRelease() }
            if (release == null) {
                isUpgradeBusy = false
                btnSettingsCheckUpgrade.isEnabled = true
                progressUpgrade.visibility = View.GONE
                progressUpgrade.isIndeterminate = false
                tvUpgradeStatus.text = "Could not reach GitHub Releases. Check your internet connection and try again."
                return@launch
            }

            if (!release.isNewer) {
                isUpgradeBusy = false
                btnSettingsCheckUpgrade.isEnabled = true
                progressUpgrade.visibility = View.GONE
                progressUpgrade.isIndeterminate = false
                val msg = "You are already on the latest version (${BuildConfig.VERSION_NAME})!"
                tvUpgradeStatus.text = msg
                Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_SHORT).show()
                return@launch
            }

            val sizeMb = if (release.sizeBytes > 0) String.format("%.1f MB", release.sizeBytes / (1024f * 1024f)) else ""
            progressUpgrade.isIndeterminate = false
            progressUpgrade.progress = 0
            tvUpgradeStatus.text = "Downloading ${release.tagName} ($sizeMb)…"

            val apkFile = withContext(Dispatchers.IO) {
                AppUpdater.downloadApk(this@SettingsActivity, release.apkUrl) { pct ->
                    runOnUiThread {
                        progressUpgrade.progress = pct
                        tvUpgradeStatus.text = getString(R.string.upgrade_downloading, pct)
                    }
                }
            }
            isUpgradeBusy = false
            btnSettingsCheckUpgrade.isEnabled = true
            progressUpgrade.visibility = View.GONE

            if (apkFile == null) {
                tvUpgradeStatus.text = "Download failed. Please check your connection and tap again."
                return@launch
            }

            val launched = AppUpdater.installApk(this@SettingsActivity, apkFile)
            if (!launched) {
                tvUpgradeStatus.setText(R.string.upgrade_allow_unknown)
            } else {
                tvUpgradeStatus.text = "Installing ${release.tagName}!"
            }
        }
    }

    private fun refreshStatusLabels() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        val homeItem = all.firstOrNull { it.id == prefs.getHomeWallpaperId() } ?: all.firstOrNull()
        val lockItem = all.firstOrNull { it.id == prefs.getLockWallpaperId() } ?: homeItem

        tvSettingsHomeCurrent.text = homeItem?.title ?: "Not selected"
        tvSettingsLockCurrent.text = lockItem?.title ?: "Not selected"
    }
}
