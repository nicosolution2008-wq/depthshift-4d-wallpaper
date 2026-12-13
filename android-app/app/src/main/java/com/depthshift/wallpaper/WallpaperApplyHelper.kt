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
                // On API 26-33, only skip picker if Lock already uses dedicated Lock service or static lock wallpaper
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

    fun isBothSharedActive(context: Context): Boolean {
        return try {
            val wm = WallpaperManager.getInstance(context)
            val homeComp = homeServiceComponent(context)
            val lockComp = lockServiceComponent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val sys = wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)?.component
                val lck = wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component
                (sys == homeComp && (lck == homeComp || lck == lockComp))
            } else {
                wm.wallpaperInfo?.component == homeComp
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Prompts the user for Home Screen / Lock Screen / Both (unless a default target was chosen in Settings)
     * and routes Home to ParallaxWallpaperService and Lock to LockParallaxWallpaperService so they never overwrite each other.
     */
    fun applyWithChoice(
        activity: Activity,
        prefs: WallpaperPrefs,
        item: WallpaperItem,
        forceChooser: Boolean = false,
        onApplied: (() -> Unit)? = null
    ) {
        val defaultTarget = prefs.getDefaultApplyTarget()
        if (!forceChooser && defaultTarget != WallpaperPrefs.TARGET_ASK) {
            applyToTarget(activity, prefs, item, defaultTarget)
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
        prefs.setWallpaperEnabled(item.id, true)
        prefs.setCategoryEnabled(item.category, true)

        when (target) {
            WallpaperPrefs.TARGET_HOME -> {
                prefs.setHomeWallpaperId(item.id)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_HOME)

                if (isHomeExclusiveActive(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_home_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(activity, R.string.toast_pick_home_hint, Toast.LENGTH_LONG).show()
                    launchServicePicker(activity, homeServiceComponent(activity))
                }
            }

            WallpaperPrefs.TARGET_LOCK -> {
                prefs.setLockWallpaperId(item.id)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_LOCK)

                if (isLockDedicatedActive(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_lock_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(activity, R.string.toast_pick_lock_hint, Toast.LENGTH_LONG).show()
                    launchServicePicker(activity, lockServiceComponent(activity))
                }
            }

            else -> {
                prefs.setHomeWallpaperId(item.id)
                prefs.setLockWallpaperId(item.id)
                sendPreviewBroadcast(activity, item.id, WallpaperPrefs.TARGET_BOTH)

                if (isBothSharedActive(activity)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.toast_applied_both_instant, item.title),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(activity, R.string.toast_pick_both_hint, Toast.LENGTH_LONG).show()
                    launchServicePicker(activity, homeServiceComponent(activity))
                }
            }
        }
    }

    fun openPickerForScreen(activity: Activity, forLockScreen: Boolean) {
        if (forLockScreen) {
            Toast.makeText(activity, R.string.toast_pick_lock_hint, Toast.LENGTH_LONG).show()
            launchServicePicker(activity, lockServiceComponent(activity))
        } else {
            Toast.makeText(activity, R.string.toast_pick_home_hint, Toast.LENGTH_LONG).show()
            launchServicePicker(activity, homeServiceComponent(activity))
        }
    }

    fun triggerNextWallpaperNow(context: Context, prefs: WallpaperPrefs): WallpaperItem? {
        val all = WallpaperRepository.loadAllWallpapers(context, prefs)
        val autoTarget = prefs.getAutoSwitchTarget()
        val nextItem = when (autoTarget) {
            WallpaperPrefs.TARGET_LOCK -> prefs.selectWallpaperForScreen(all, forLockScreen = true, advance = true)
            WallpaperPrefs.TARGET_BOTH -> {
                val chosen = prefs.selectWallpaperForScreen(all, forLockScreen = false, advance = true)
                if (chosen != null) prefs.setLockWallpaperId(chosen.id)
                chosen
            }
            else -> prefs.selectWallpaperForScreen(all, forLockScreen = false, advance = true)
        }

        if (nextItem != null) {
            sendPreviewBroadcast(context, nextItem.id, autoTarget)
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
