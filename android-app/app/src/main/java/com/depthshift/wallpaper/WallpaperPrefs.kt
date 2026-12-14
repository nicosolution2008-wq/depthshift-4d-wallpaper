package com.depthshift.wallpaper

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class WallpaperPrefs(private val context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isCategoryEnabled(category: String): Boolean {
        return prefs.getBoolean(KEY_CAT_PREFIX + category, true)
    }

    fun setCategoryEnabled(category: String, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CAT_PREFIX + category, enabled).apply()
    }

    fun isWallpaperEnabled(id: String): Boolean {
        val disabled = getDisabledIds()
        return !disabled.contains(id)
    }

    fun setWallpaperEnabled(id: String, enabled: Boolean) {
        val disabled = getDisabledIds().toMutableSet()
        if (enabled) {
            disabled.remove(id)
        } else {
            disabled.add(id)
        }
        prefs.edit().putStringSet(KEY_DISABLED_IDS, disabled).apply()
    }

    fun getDisabledIds(): Set<String> {
        return try {
            prefs.getStringSet(KEY_DISABLED_IDS, emptySet())?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun enableAllWallpapers() {
        val editor = prefs.edit().remove(KEY_DISABLED_IDS)
        WallpaperItem.ALL_CATEGORIES.forEach { cat ->
            editor.putBoolean(KEY_CAT_PREFIX + cat, true)
        }
        editor.apply()
    }

    fun getHomeWallpaperId(): String? {
        return prefs.getString(KEY_HOME_WALLPAPER_ID, null)
            ?: prefs.getString(KEY_LAST_SHOWN_ID, null)
    }

    fun setHomeWallpaperId(id: String) {
        prefs.edit()
            .putString(KEY_HOME_WALLPAPER_ID, id)
            .putString(KEY_LAST_SHOWN_ID, id)
            .apply()
    }

    fun getLockWallpaperId(): String? {
        return prefs.getString(KEY_LOCK_WALLPAPER_ID, null)
            ?: prefs.getString(KEY_HOME_WALLPAPER_ID, null)
            ?: prefs.getString(KEY_LAST_SHOWN_ID, null)
    }

    fun setLockWallpaperId(id: String) {
        prefs.edit().putString(KEY_LOCK_WALLPAPER_ID, id).apply()
    }

    fun hasSeparateHomeAndLock(): Boolean {
        val home = prefs.getString(KEY_HOME_WALLPAPER_ID, null)
        val lock = prefs.getString(KEY_LOCK_WALLPAPER_ID, null)
        return !home.isNullOrBlank() && !lock.isNullOrBlank() && home != lock
    }

    fun getLastShownId(): String? = getHomeWallpaperId()

    fun setLastShownId(id: String) {
        setHomeWallpaperId(id)
    }

    fun getDefaultApplyTarget(): Int {
        return prefs.getInt(KEY_DEFAULT_APPLY_TARGET, TARGET_ASK)
    }

    fun setDefaultApplyTarget(target: Int) {
        prefs.edit().putInt(KEY_DEFAULT_APPLY_TARGET, target).apply()
    }

    fun getAutoSwitchTarget(): Int {
        return prefs.getInt(KEY_AUTO_SWITCH_TARGET, TARGET_HOME)
    }

    fun setAutoSwitchTarget(target: Int) {
        prefs.edit().putInt(KEY_AUTO_SWITCH_TARGET, target).apply()
    }

    fun isAutoSwitchEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_SWITCH, true)
    }

    fun setAutoSwitchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SWITCH, enabled).apply()
    }

    fun isAutoSwitchLockEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_SWITCH_LOCK, true)
    }

    fun setAutoSwitchLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SWITCH_LOCK, enabled).apply()
        // Sync target cleanly
        val homeOn = isAutoSwitchEnabled()
        val target = when {
            homeOn && enabled -> TARGET_BOTH
            enabled -> TARGET_LOCK
            else -> TARGET_HOME
        }
        setAutoSwitchTarget(target)
    }

    fun isAutoNextOnCompleteEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_NEXT_ON_COMPLETE, false)
    }

    fun setAutoNextOnCompleteEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_NEXT_ON_COMPLETE, enabled).apply()
    }

    fun getParallaxIntensity(): Float {
        return prefs.getFloat(KEY_PARALLAX_INTENSITY, 0.8f).coerceIn(0f, 2.0f)
    }

    fun setParallaxIntensity(intensity: Float) {
        prefs.edit().putFloat(KEY_PARALLAX_INTENSITY, intensity.coerceIn(0f, 2.0f)).apply()
    }

    fun getEntranceStyle(): Int {
        return prefs.getInt(KEY_ENTRANCE_STYLE, ENTRANCE_ZOOM_BURST)
    }

    fun setEntranceStyle(style: Int) {
        prefs.edit().putInt(KEY_ENTRANCE_STYLE, style).apply()
    }

    fun isParticlesEnabled(): Boolean {
        // Off by default to keep mobile GPU cool and zero-lag
        return prefs.getBoolean(KEY_PARTICLES_V3, false)
    }

    fun setParticlesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PARTICLES_V3, enabled).apply()
    }

    fun isGridLivePreviewEnabled(): Boolean {
        return prefs.getBoolean(KEY_GRID_LIVE_PREVIEW, true)
    }

    fun setGridLivePreviewEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GRID_LIVE_PREVIEW, enabled).apply()
    }

    fun resetSettingsToDefaults() {
        val customRaw = prefs.getString(KEY_CUSTOM_ITEMS, "[]")
        val homeId = getHomeWallpaperId()
        val lockId = getLockWallpaperId()
        prefs.edit().clear()
            .putString(KEY_CUSTOM_ITEMS, customRaw)
            .apply {
                if (homeId != null) putString(KEY_HOME_WALLPAPER_ID, homeId)
                if (lockId != null) putString(KEY_LOCK_WALLPAPER_ID, lockId)
            }
            .apply()
    }

    fun getCustomWallpapersJson(): String {
        return prefs.getString(KEY_CUSTOM_ITEMS, "[]") ?: "[]"
    }

    fun replaceCustomWallpapersJson(rawJson: String) {
        prefs.edit().putString(KEY_CUSTOM_ITEMS, rawJson.ifBlank { "[]" }).apply()
    }

    fun getCustomWallpapers(): List<WallpaperItem> {
        val result = mutableListOf<WallpaperItem>()
        try {
            val raw = prefs.getString(KEY_CUSTOM_ITEMS, "[]") ?: "[]"
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val uri = obj.optString("uri")
                val title = obj.optString("title", "Custom ${i + 1}")
                val isVideo = obj.optBoolean("isVideo", false)
                val uploaderName = obj.optString("uploaderName").takeIf { it.isNotBlank() }
                val uploaderGender = obj.optString("uploaderGender").takeIf { it.isNotBlank() }
                if (id.isNotBlank() && uri.isNotBlank()) {
                    result.add(
                        WallpaperItem(
                            id = id,
                            title = title,
                            category = WallpaperItem.CAT_CUSTOM,
                            mediaType = if (isVideo) MediaType.CUSTOM_VIDEO else MediaType.CUSTOM_IMAGE,
                            basePath = uri,
                            depthPath = null,
                            foregroundPath = null,
                            isBoomIntro = true,
                            uploaderName = uploaderName,
                            uploaderGender = uploaderGender
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun addCustomWallpaper(
        uriString: String,
        title: String,
        isVideo: Boolean,
        uploaderName: String? = null,
        uploaderGender: String? = null
    ): WallpaperItem {
        val current = getCustomWallpapers().toMutableList()
        val id = "custom_${System.currentTimeMillis()}_${current.size}"
        val persistedPath = copyUploadToInternalStorage(uriString, id, isVideo) ?: uriString
        val existing = current.firstOrNull { it.basePath == persistedPath }
        if (existing != null) {
            return existing
        }

        val item = WallpaperItem(
            id = id,
            title = title.ifBlank { if (isVideo) "Custom Video" else "Custom Photo" },
            category = WallpaperItem.CAT_CUSTOM,
            mediaType = if (isVideo) MediaType.CUSTOM_VIDEO else MediaType.CUSTOM_IMAGE,
            basePath = persistedPath,
            depthPath = null,
            foregroundPath = null,
            isBoomIntro = true,
            uploaderName = uploaderName?.takeIf { it.isNotBlank() },
            uploaderGender = uploaderGender?.takeIf { it.isNotBlank() }
        )
        current.add(item)
        saveCustomWallpapers(current)
        return item
    }

    private fun copyUploadToInternalStorage(uriString: String, id: String, isVideo: Boolean): String? {
        return try {
            val uri = Uri.parse(uriString)
            val ext = if (isVideo) "mp4" else "jpg"
            val dir = File(context.applicationContext.filesDir, "uploads").apply { mkdirs() }
            val outFile = File(dir, "$id.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            }
            if (outFile.exists() && outFile.length() > 0L) Uri.fromFile(outFile).toString() else null
        } catch (_: Throwable) {
            null
        }
    }

    fun removeCustomWallpaper(id: String) {
        val current = getCustomWallpapers()
        current.firstOrNull { it.id == id }?.let { item ->
            try {
                if (item.basePath.startsWith("file://")) {
                    File(Uri.parse(item.basePath).path ?: "").delete()
                }
            } catch (_: Exception) {
            }
        }
        val updated = current.filterNot { it.id == id }
        saveCustomWallpapers(updated)
        val disabled = getDisabledIds().toMutableSet()
        if (disabled.remove(id)) {
            prefs.edit().putStringSet(KEY_DISABLED_IDS, disabled).apply()
        }
    }

    private fun saveCustomWallpapers(items: List<WallpaperItem>) {
        try {
            val arr = JSONArray()
            for (item in items) {
                val obj = JSONObject()
                obj.put("id", item.id)
                obj.put("uri", item.basePath)
                obj.put("title", item.title)
                obj.put("isVideo", item.mediaType == MediaType.CUSTOM_VIDEO)
                if (!item.uploaderName.isNullOrBlank()) obj.put("uploaderName", item.uploaderName)
                if (!item.uploaderGender.isNullOrBlank()) obj.put("uploaderGender", item.uploaderGender)
                arr.put(obj)
            }
            prefs.edit().putString(KEY_CUSTOM_ITEMS, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun getEligibleWallpapers(allItems: List<WallpaperItem>): List<WallpaperItem> {
        val disabled = getDisabledIds()
        return allItems.filter { item ->
            isCategoryEnabled(item.category) && !disabled.contains(item.id)
        }
    }

    fun selectWallpaperForScreen(
        allItems: List<WallpaperItem>,
        forLockScreen: Boolean,
        advance: Boolean
    ): WallpaperItem? {
        if (allItems.isEmpty()) return null
        val savedId = if (forLockScreen) getLockWallpaperId() else getHomeWallpaperId()

        if (!advance && !savedId.isNullOrBlank()) {
            val exact = allItems.firstOrNull { it.id == savedId }
            if (exact != null) return exact
        }

        val eligible = getEligibleWallpapers(allItems).ifEmpty { allItems }
        val chosen = if (!advance && savedId != null) {
            eligible.firstOrNull { it.id == savedId } ?: eligible.first()
        } else if (eligible.size == 1) {
            eligible.first()
        } else {
            val lastIdx = eligible.indexOfFirst { it.id == savedId }
            val nextIdx = if (lastIdx >= 0) (lastIdx + 1) % eligible.size else 0
            eligible[nextIdx]
        }

        if (forLockScreen) {
            setLockWallpaperId(chosen.id)
        } else {
            setHomeWallpaperId(chosen.id)
        }
        return chosen
    }

    fun selectWallpaper(allItems: List<WallpaperItem>, advance: Boolean): WallpaperItem? {
        return selectWallpaperForScreen(allItems, forLockScreen = false, advance = advance)
    }

    companion object {
        private const val PREFS_NAME = "depthshift_4d_prefs"
        private const val KEY_CAT_PREFIX = "cat_enabled_"
        private const val KEY_DISABLED_IDS = "disabled_wallpaper_ids"
        private const val KEY_LAST_SHOWN_ID = "last_shown_wallpaper_id"
        private const val KEY_HOME_WALLPAPER_ID = "home_wallpaper_id_v3"
        private const val KEY_LOCK_WALLPAPER_ID = "lock_wallpaper_id_v3"
        private const val KEY_DEFAULT_APPLY_TARGET = "default_apply_target_v3"
        private const val KEY_AUTO_SWITCH_TARGET = "auto_switch_target_v3"
        private const val KEY_AUTO_SWITCH_LOCK = "auto_switch_lock_v3"
        private const val KEY_AUTO_NEXT_ON_COMPLETE = "auto_next_on_complete_v3"
        private const val KEY_CUSTOM_ITEMS = "custom_wallpapers_json"
        private const val KEY_PARALLAX_INTENSITY = "parallax_intensity_v2"
        private const val KEY_ENTRANCE_STYLE = "entrance_style_v2"
        private const val KEY_AUTO_SWITCH = "auto_switch_on_unlock"
        private const val KEY_PARTICLES_V3 = "ambient_particles_enabled_v3"
        private const val KEY_GRID_LIVE_PREVIEW = "grid_live_preview_enabled"

        const val ENTRANCE_SLIDE_UP = 0
        const val ENTRANCE_ZOOM_BURST = 1
        const val ENTRANCE_SLIDE_SIDE = 2
        const val ENTRANCE_NONE = 3

        const val TARGET_ASK = 0
        const val TARGET_HOME = 1
        const val TARGET_LOCK = 2
        const val TARGET_BOTH = 3
    }
}
