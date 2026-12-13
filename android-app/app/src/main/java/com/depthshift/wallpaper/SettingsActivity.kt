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
import com.google.android.material.chip.ChipGroup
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
    private lateinit var tvSettingsRotationInfo: TextView
    private lateinit var tvSettingsVersion: TextView
    private lateinit var tvUpgradeStatus: TextView
    private lateinit var progressUpgrade: ProgressBar
    private lateinit var btnSettingsCheckUpgrade: MaterialButton

    private var pendingRelease: ReleaseInfo? = null
    private var isUpgradeBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        prefs = WallpaperPrefs(this)

        val btnBack: MaterialButton = findViewById(R.id.btnSettingsBack)
        val btnBindHome: MaterialButton = findViewById(R.id.btnSettingsBindHome)
        val btnBindLock: MaterialButton = findViewById(R.id.btnSettingsBindLock)
        val chipGroupDefaultTarget: ChipGroup = findViewById(R.id.chipGroupDefaultTarget)
        val switchAutoUnlock: MaterialSwitch = findViewById(R.id.switchSettingsAutoUnlock)
        val switchAutoLock: MaterialSwitch = findViewById(R.id.switchSettingsAutoLock)
        val switchAutoNext: MaterialSwitch = findViewById(R.id.switchSettingsAutoNext)
        val btnSwitchNow: MaterialButton = findViewById(R.id.btnSettingsSwitchNow)
        val btnSystemLock: MaterialButton = findViewById(R.id.btnSettingsSystemLock)
        val switchGridPreviews: MaterialSwitch = findViewById(R.id.switchSettingsGridPreviews)
        val switchParticles: MaterialSwitch = findViewById(R.id.switchSettingsParticles)
        val btnEnableAll: MaterialButton = findViewById(R.id.btnSettingsEnableAll)
        val btnClearCache: MaterialButton = findViewById(R.id.btnSettingsClearCache)
        val btnReset: MaterialButton = findViewById(R.id.btnSettingsReset)

        tvSettingsHomeCurrent = findViewById(R.id.tvSettingsHomeCurrent)
        tvSettingsLockCurrent = findViewById(R.id.tvSettingsLockCurrent)
        tvSettingsRotationInfo = findViewById(R.id.tvSettingsRotationInfo)
        tvSettingsVersion = findViewById(R.id.tvSettingsVersion)
        tvUpgradeStatus = findViewById(R.id.tvUpgradeStatus)
        progressUpgrade = findViewById(R.id.progressUpgrade)
        btnSettingsCheckUpgrade = findViewById(R.id.btnSettingsCheckUpgrade)

        tvSettingsVersion.text = "v${BuildConfig.VERSION_NAME}"

        btnBack.setOnClickListener { finish() }
        btnBindHome.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = false) }
        btnBindLock.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = true) }

        bindControls(
            chipGroupDefaultTarget = chipGroupDefaultTarget,
            switchAutoUnlock = switchAutoUnlock,
            switchAutoLock = switchAutoLock,
            switchAutoNext = switchAutoNext,
            switchGridPreviews = switchGridPreviews,
            switchParticles = switchParticles
        )

        btnSwitchNow.setOnClickListener {
            WallpaperApplyHelper.triggerNextWallpaperNow(this, prefs)
            refreshStatusLabels()
        }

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

        btnEnableAll.setOnClickListener {
            prefs.enableAllWallpapers()
            notifyConfigChanged()
            refreshStatusLabels()
            Toast.makeText(this, R.string.toast_all_enabled, Toast.LENGTH_SHORT).show()
        }

        btnClearCache.setOnClickListener {
            ExoCacheProvider.clearCache(this)
            Toast.makeText(this, R.string.toast_cache_cleared, Toast.LENGTH_SHORT).show()
        }

        btnReset.setOnClickListener {
            prefs.resetSettingsToDefaults()
            bindControls(
                chipGroupDefaultTarget = chipGroupDefaultTarget,
                switchAutoUnlock = switchAutoUnlock,
                switchAutoLock = switchAutoLock,
                switchAutoNext = switchAutoNext,
                switchGridPreviews = switchGridPreviews,
                switchParticles = switchParticles
            )
            notifyConfigChanged()
            refreshStatusLabels()
            Toast.makeText(this, R.string.toast_settings_reset, Toast.LENGTH_SHORT).show()
        }

        btnSettingsCheckUpgrade.setOnClickListener {
            val readyRelease = pendingRelease
            if (readyRelease != null) {
                downloadAndInstallUpgrade(readyRelease)
            } else {
                checkForUpgrade()
            }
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

    private fun checkForUpgrade() {
        if (isUpgradeBusy) return
        isUpgradeBusy = true
        btnSettingsCheckUpgrade.isEnabled = false
        tvUpgradeStatus.setText(R.string.upgrade_checking)
        progressUpgrade.visibility = View.VISIBLE
        progressUpgrade.isIndeterminate = true

        uiScope.launch {
            val release = withContext(Dispatchers.IO) { AppUpdater.checkLatestRelease() }
            isUpgradeBusy = false
            btnSettingsCheckUpgrade.isEnabled = true
            progressUpgrade.visibility = View.GONE
            progressUpgrade.isIndeterminate = false

            if (release == null) {
                tvUpgradeStatus.text = "Could not reach GitHub Releases. Check your internet connection and try again."
                return@launch
            }

            val sizeMb = if (release.sizeBytes > 0) String.format("%.1f MB", release.sizeBytes / (1024f * 1024f)) else ""
            pendingRelease = release
            btnSettingsCheckUpgrade.setText(R.string.btn_install_upgrade)
            tvUpgradeStatus.text = if (release.isNewer) {
                "New version ${release.tagName} ready ($sizeMb). Tap below to automatically download and install!"
            } else {
                "Latest GitHub release is ${release.tagName} ($sizeMb). Tap below if you want to reinstall/upgrade."
            }
        }
    }

    private fun downloadAndInstallUpgrade(release: ReleaseInfo) {
        if (isUpgradeBusy) return
        isUpgradeBusy = true
        btnSettingsCheckUpgrade.isEnabled = false
        progressUpgrade.visibility = View.VISIBLE
        progressUpgrade.isIndeterminate = false
        progressUpgrade.progress = 0

        uiScope.launch {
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
                tvUpgradeStatus.text = "Installer opened for ${release.tagName}!"
            }
        }
    }

    private fun bindControls(
        chipGroupDefaultTarget: ChipGroup,
        switchAutoUnlock: MaterialSwitch,
        switchAutoLock: MaterialSwitch,
        switchAutoNext: MaterialSwitch,
        switchGridPreviews: MaterialSwitch,
        switchParticles: MaterialSwitch
    ) {
        chipGroupDefaultTarget.setOnCheckedStateChangeListener(null)
        val defaultChip = when (prefs.getDefaultApplyTarget()) {
            WallpaperPrefs.TARGET_HOME -> R.id.chipTargetHome
            WallpaperPrefs.TARGET_LOCK -> R.id.chipTargetLock
            WallpaperPrefs.TARGET_BOTH -> R.id.chipTargetBoth
            else -> R.id.chipTargetAsk
        }
        chipGroupDefaultTarget.check(defaultChip)
        chipGroupDefaultTarget.setOnCheckedStateChangeListener { _, checkedIds ->
            val target = when (checkedIds.firstOrNull()) {
                R.id.chipTargetHome -> WallpaperPrefs.TARGET_HOME
                R.id.chipTargetLock -> WallpaperPrefs.TARGET_LOCK
                R.id.chipTargetBoth -> WallpaperPrefs.TARGET_BOTH
                else -> WallpaperPrefs.TARGET_ASK
            }
            prefs.setDefaultApplyTarget(target)
        }

        switchAutoUnlock.setOnCheckedChangeListener(null)
        switchAutoUnlock.isChecked = prefs.isAutoSwitchEnabled()
        switchAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchEnabled(isChecked)
            prefs.setAutoSwitchLockEnabled(prefs.isAutoSwitchLockEnabled())
            refreshStatusLabels()
            notifyConfigChanged()
        }

        switchAutoLock.setOnCheckedChangeListener(null)
        switchAutoLock.isChecked = prefs.isAutoSwitchLockEnabled()
        switchAutoLock.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoSwitchLockEnabled(isChecked)
            refreshStatusLabels()
            notifyConfigChanged()
        }

        switchAutoNext.setOnCheckedChangeListener(null)
        switchAutoNext.isChecked = prefs.isAutoNextOnCompleteEnabled()
        switchAutoNext.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoNextOnCompleteEnabled(isChecked)
            refreshStatusLabels()
            notifyConfigChanged()
        }

        switchGridPreviews.setOnCheckedChangeListener(null)
        switchGridPreviews.isChecked = prefs.isGridLivePreviewEnabled()
        switchGridPreviews.setOnCheckedChangeListener { _, isChecked ->
            prefs.setGridLivePreviewEnabled(isChecked)
        }

        switchParticles.setOnCheckedChangeListener(null)
        switchParticles.isChecked = prefs.isParticlesEnabled()
        switchParticles.setOnCheckedChangeListener { _, isChecked ->
            prefs.setParticlesEnabled(isChecked)
            notifyConfigChanged()
        }
    }

    private fun refreshStatusLabels() {
        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        val homeItem = all.firstOrNull { it.id == prefs.getHomeWallpaperId() } ?: all.firstOrNull()
        val lockItem = all.firstOrNull { it.id == prefs.getLockWallpaperId() } ?: homeItem

        tvSettingsHomeCurrent.text = homeItem?.title ?: "Not selected"
        tvSettingsLockCurrent.text = lockItem?.title ?: "Not selected"

        val eligibleCount = prefs.getEligibleWallpapers(all).size
        tvSettingsRotationInfo.text = when {
            eligibleCount < 2 -> "Enable at least 2 wallpapers so Auto-Switch can rotate!"
            prefs.isAutoNextOnCompleteEnabled() -> "$eligibleCount wallpapers • Switches when video completes"
            prefs.isAutoSwitchEnabled() || prefs.isAutoSwitchLockEnabled() -> "$eligibleCount wallpapers • Switches automatically"
            else -> "Auto-Switch is OFF (wallpapers stay fixed)"
        }
    }

    private fun notifyConfigChanged() {
        try {
            val intent = Intent(ParallaxWallpaperService.ACTION_CONFIG_CHANGED).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (_: Exception) {
        }
    }
}
