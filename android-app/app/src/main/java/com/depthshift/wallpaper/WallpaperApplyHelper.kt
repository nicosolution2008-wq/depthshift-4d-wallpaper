package com.depthshift.wallpaper

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object WallpaperApplyHelper {

    fun homeServiceComponent(context: Context): ComponentName =
        ComponentName(context, ParallaxWallpaperService::class.java)

    fun lockServiceComponent(context: Context): ComponentName =
        ComponentName(context, LockParallaxWallpaperService::class.java)

    fun isHomeExclusiveActive(context: Context): Boolean {
        return try {
            val wm = WallpaperManager.getInstance(context)
            val homeComp = homeServiceComponent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val sysComp = wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)?.component
                val lockComp = wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component
                sysComp == homeComp && lockComp != homeComp
            } else {
                val sysComp = wm.wallpaperInfo?.component
                val dedicatedLockId = wm.getWallpaperId(WallpaperManager.FLAG_LOCK)
                sysComp == homeComp && dedicatedLockId > 0
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isLockDedicatedActive(context: Context): Boolean {
        return try {
            val wm = WallpaperManager.getInstance(context)
            val lockComp = lockServiceComponent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component == lockComp
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isOurServiceActiveAnywhere(context: Context): Boolean {
        return try {
            val wm = WallpaperManager.getInstance(context)
            val homeComp = homeServiceComponent(context)
            val lockComp = lockServiceComponent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val sys = wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)?.component
                val lck = wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component
                sys == homeComp || lck == homeComp || lck == lockComp
            } else {
                wm.wallpaperInfo?.component == homeComp
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Never double-prompts:
     * - If our Live Wallpaper is already active on the device, shows ONE fast in-app chooser (or applies instantly).
     * - If our Live Wallpaper is not yet active on the device, launches Android's system picker directly ONCE.
     */
    fun applyWithChoice(
        activity: Activity,
        prefs: WallpaperPrefs,
        item: WallpaperItem,
        forceChooser: Boolean = false,
        onApplied: (() -> Unit)? = null
    ) {
        if (!isOurServiceActiveAnywhere(activity)) {
            prefs.setHomeWallpaperId(item.id)
            prefs.setLockWallpaperId(item.id)
            prefs.setWallpaperSelectedFor(item.id, forLockScreen = false, selected = true)
            prefs.setWallpaperSelectedFor(item.id, forLockScreen = true, selected = true)
            sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_BOTH)
            launchServicePicker(activity, homeServiceComponent(activity))
            onApplied?.invoke()
            return
        }

        val options = arrayOf(
            activity.getString(R.string.dialog_opt_home),
            activity.getString(R.string.dialog_opt_lock),
            activity.getString(R.string.dialog_opt_both)
        )

        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.dialog_apply_title, item.title))
            .setItems(options) { _, which ->
                val target = when (which) {
                    0 -> WallpaperPrefs.TARGET_HOME
                    1 -> WallpaperPrefs.TARGET_LOCK
                    else -> WallpaperPrefs.TARGET_BOTH
                }
                applyToTarget(activity, prefs, item, target)
                onApplied?.invoke()
            }
            .show()
    }

    fun applyToTarget(
        activity: Activity,
        prefs: WallpaperPrefs,
        item: WallpaperItem,
        target: Int
    ) {
        when (target) {
            WallpaperPrefs.TARGET_HOME -> {
                prefs.setHomeWallpaperId(item.id)
                prefs.setWallpaperSelectedFor(item.id, forLockScreen = false, selected = true)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_HOME)
                if (isOurServiceActiveAnywhere(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_home_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    launchServicePicker(activity, homeServiceComponent(activity))
                }
            }

            WallpaperPrefs.TARGET_LOCK -> {
                prefs.setLockWallpaperId(item.id)
                prefs.setWallpaperSelectedFor(item.id, forLockScreen = true, selected = true)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_LOCK)
                if (isLockDedicatedActive(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_lock_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    launchServicePicker(activity, lockServiceComponent(activity))
                }
            }

            else -> {
                prefs.setHomeWallpaperId(item.id)
                prefs.setLockWallpaperId(item.id)
                prefs.setWallpaperSelectedFor(item.id, forLockScreen = false, selected = true)
                prefs.setWallpaperSelectedFor(item.id, forLockScreen = true, selected = true)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_BOTH)
                if (isOurServiceActiveAnywhere(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_both_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    launchServicePicker(activity, homeServiceComponent(activity))
                }
            }
        }
    }

    fun openPickerForScreen(activity: Activity, forLockScreen: Boolean) {
        if (forLockScreen) {
            launchServicePicker(activity, lockServiceComponent(activity))
        } else {
            launchServicePicker(activity, homeServiceComponent(activity))
        }
    }

    fun triggerNextWallpaperNow(context: Context, prefs: WallpaperPrefs, forLockScreen: Boolean = false): WallpaperItem? {
        val all = WallpaperRepository.loadAllWallpapers(context, prefs)
        val nextItem = prefs.selectWallpaperForScreen(all, forLockScreen = forLockScreen, advance = true)
        if (nextItem != null) {
            val target = if (forLockScreen) WallpaperPrefs.TARGET_LOCK else WallpaperPrefs.TARGET_HOME
            sendPreviewBroadcast(context, nextItem.id, target)
            Toast.makeText(
                context,
                context.getString(R.string.toast_next_triggered, nextItem.title),
                Toast.LENGTH_SHORT
            ).show()
        }
        return nextItem
    }

    private fun sendPreviewBroadcast(context: Context, wallpaperId: String, target: Int) {
        try {
            val previewIntent = Intent(ParallaxWallpaperService.ACTION_PREVIEW_WALLPAPER).apply {
                setPackage(context.packageName)
                putExtra(ParallaxWallpaperService.EXTRA_WALLPAPER_ID, wallpaperId)
                putExtra(ParallaxWallpaperService.EXTRA_TARGET_SCREEN, target)
            }
            context.sendBroadcast(previewIntent)
        } catch (_: Exception) {
        }
    }

    fun launchServicePicker(activity: Activity, component: ComponentName) {
        try {
            val pickerIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
            }
            activity.startActivity(pickerIntent)
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (_: Exception) {
                Toast.makeText(activity, R.string.toast_wallpaper_picker_error, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
