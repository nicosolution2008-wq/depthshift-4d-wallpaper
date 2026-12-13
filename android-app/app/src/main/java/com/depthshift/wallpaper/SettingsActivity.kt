package com.depthshift.wallpaper

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: WallpaperPrefs
    private lateinit var tvSettingsHomeCurrent: TextView
    private lateinit var tvSettingsLockCurrent: TextView
    private lateinit var tvSettingsRotationInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        prefs = WallpaperPrefs(this)

        val btnBack: MaterialButton = findViewById(R.id.btnSettingsBack)
        val btnBindHome: MaterialButton = findViewById(R.id.btnSettingsBindHome)
        val btnBindLock: MaterialButton = findViewById(R.id.btnSettingsBindLock)
        val chipGroupDefaultTarget: ChipGroup = findViewById(R.id.chipGroupDefaultTarget)
        val switchAutoUnlock: MaterialSwitch = findViewById(R.id.switchSettingsAutoUnlock)
        val chipGroupAutoSwitchTarget: ChipGroup = findViewById(R.id.chipGroupAutoSwitchTarget)
        val btnSwitchNow: MaterialButton = findViewById(R.id.btnSettingsSwitchNow)
        val switchGridPreviews: MaterialSwitch = findViewById(R.id.switchSettingsGridPreviews)
        val switchParticles: MaterialSwitch = findViewById(R.id.switchSettingsParticles)
        val btnEnableAll: MaterialButton = findViewById(R.id.btnSettingsEnableAll)
        val btnClearCache: MaterialButton = findViewById(R.id.btnSettingsClearCache)
        val btnReset: MaterialButton = findViewById(R.id.btnSettingsReset)

        tvSettingsHomeCurrent = findViewById(R.id.tvSettingsHomeCurrent)
        tvSettingsLockCurrent = findViewById(R.id.tvSettingsLockCurrent)
        tvSettingsRotationInfo = findViewById(R.id.tvSettingsRotationInfo)

        btnBack.setOnClickListener { finish() }
        btnBindHome.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = false) }
        btnBindLock.setOnClickListener { WallpaperApplyHelper.openPickerForScreen(this, forLockScreen = true) }

        bindControls(
            chipGroupDefaultTarget = chipGroupDefaultTarget,
            switchAutoUnlock = switchAutoUnlock,
            chipGroupAutoSwitchTarget = chipGroupAutoSwitchTarget,
            switchGridPreviews = switchGridPreviews,
            switchParticles = switchParticles
        )

        btnSwitchNow.setOnClickListener {
            WallpaperApplyHelper.triggerNextWallpaperNow(this, prefs)
            refreshStatusLabels()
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
                chipGroupAutoSwitchTarget = chipGroupAutoSwitchTarget,
                switchGridPreviews = switchGridPreviews,
                switchParticles = switchParticles
            )
            notifyConfigChanged()
            refreshStatusLabels()
            Toast.makeText(this, R.string.toast_settings_reset, Toast.LENGTH_SHORT).show()
        }

        refreshStatusLabels()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusLabels()
    }

    private fun bindControls(
        chipGroupDefaultTarget: ChipGroup,
        switchAutoUnlock: MaterialSwitch,
        chipGroupAutoSwitchTarget: ChipGroup,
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
            refreshStatusLabels()
            notifyConfigChanged()
        }

        chipGroupAutoSwitchTarget.setOnCheckedStateChangeListener(null)
        val autoChip = when (prefs.getAutoSwitchTarget()) {
            WallpaperPrefs.TARGET_LOCK -> R.id.chipAutoLock
            WallpaperPrefs.TARGET_BOTH -> R.id.chipAutoBoth
            else -> R.id.chipAutoHome
        }
        chipGroupAutoSwitchTarget.check(autoChip)
        chipGroupAutoSwitchTarget.setOnCheckedStateChangeListener { _, checkedIds ->
            val target = when (checkedIds.firstOrNull()) {
                R.id.chipAutoLock -> WallpaperPrefs.TARGET_LOCK
                R.id.chipAutoBoth -> WallpaperPrefs.TARGET_BOTH
                else -> WallpaperPrefs.TARGET_HOME
            }
            prefs.setAutoSwitchTarget(target)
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
        val homeId = prefs.getHomeWallpaperId()
        val lockId = prefs.getLockWallpaperId()
        val homeItem = all.firstOrNull { it.id == homeId } ?: all.firstOrNull()
        val lockItem = all.firstOrNull { it.id == lockId } ?: homeItem

        tvSettingsHomeCurrent.text = homeItem?.title ?: "Not selected"
        tvSettingsLockCurrent.text = lockItem?.title ?: "Not selected"

        val eligibleCount = prefs.getEligibleWallpapers(all).size
        tvSettingsRotationInfo.text = if (!prefs.isAutoSwitchEnabled()) {
            "Auto-Switch is OFF (wallpapers stay fixed)"
        } else if (eligibleCount < 2) {
            "Select at least 2 wallpapers so unlock auto-switch can rotate!"
        } else {
            "$eligibleCount wallpapers active — locks & unlocks will cycle automatically"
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
