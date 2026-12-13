package com.depthshift.wallpaper

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class WallpaperPrefs(context: Context) {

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

    fun getLastShownId(): String? {
        return prefs.getString(KEY_LAST_SHOWN_ID, null)
    }

    fun setLastShownId(id: String) {
        prefs.edit().putString(KEY_LAST_SHOWN_ID, id).apply()
    }

    fun getParallaxIntensity(): Float {
        return prefs.getFloat(KEY_PARALLAX_INTENSITY, 1.0f).coerceIn(0f, 2.0f)
    }

    fun setParallaxIntensity(intensity: Float) {
        prefs.edit().putFloat(KEY_PARALLAX_INTENSITY, intensity.coerceIn(0f, 2.0f)).apply()
    }

    fun getEntranceStyle(): Int {
        return prefs.getInt(KEY_ENTRANCE_STYLE, ENTRANCE_SLIDE_UP)
    }

    fun setEntranceStyle(style: Int) {
        prefs.edit().putInt(KEY_ENTRANCE_STYLE, style).apply()
    }

    fun isAutoSwitchEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_SWITCH, true)
    }

    fun setAutoSwitchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SWITCH, enabled).apply()
    }

    fun isParticlesEnabled(): Boolean {
        return prefs.getBoolean(KEY_PARTICLES_ENABLED, true)
    }

    fun setParticlesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PARTICLES_ENABLED, enabled).apply()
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
                if (id.isNotBlank() && uri.isNotBlank()) {
                    result.add(
                        WallpaperItem(
                            id = id,
                            title = title,
                            category = WallpaperItem.CAT_CUSTOM,
                            mediaType = if (isVideo) MediaType.CUSTOM_VIDEO else MediaType.CUSTOM_IMAGE,
                            basePath = uri,
                            depthPath = null,
                            foregroundPath = null
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Return whatever parsed cleanly
        }
        return result
    }

    fun addCustomWallpaper(uriString: String, title: String, isVideo: Boolean): WallpaperItem {
        val current = getCustomWallpapers().toMutableList()
        val existing = current.firstOrNull { it.basePath == uriString }
        if (existing != null) {
            return existing
        }

        val item = WallpaperItem(
            id = "custom_${System.currentTimeMillis()}_${current.size}",
            title = title.ifBlank { if (isVideo) "Custom Video" else "Custom Photo" },
            category = WallpaperItem.CAT_CUSTOM,
            mediaType = if (isVideo) MediaType.CUSTOM_VIDEO else MediaType.CUSTOM_IMAGE,
            basePath = uriString,
            depthPath = null,
            foregroundPath = null
        )
        current.add(item)
        saveCustomWallpapers(current)
        return item
    }

    fun removeCustomWallpaper(id: String) {
        val updated = getCustomWallpapers().filterNot { it.id == id }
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
                arr.put(obj)
            }
            prefs.edit().putString(KEY_CUSTOM_ITEMS, arr.toString()).apply()
        } catch (_: Exception) {
            // Ignore serialization errors safely
        }
    }

    fun getEligibleWallpapers(allItems: List<WallpaperItem>): List<WallpaperItem> {
        val disabled = getDisabledIds()
        return allItems.filter { item ->
            isCategoryEnabled(item.category) && !disabled.contains(item.id)
        }
    }

    fun selectWallpaper(allItems: List<WallpaperItem>, advance: Boolean): WallpaperItem? {
        if (allItems.isEmpty()) return null
        val eligible = getEligibleWallpapers(allItems).ifEmpty { allItems }
        val lastId = getLastShownId()

        val chosen = if (!advance && lastId != null) {
            eligible.firstOrNull { it.id == lastId } ?: eligible.first()
        } else if (eligible.size == 1) {
            eligible.first()
        } else {
            val lastIdx = eligible.indexOfFirst { it.id == lastId }
            val nextIdx = if (lastIdx >= 0) (lastIdx + 1) % eligible.size else 0
            var candidate = eligible[nextIdx]
            if (candidate.id == lastId && eligible.size > 1) {
                candidate = eligible[(nextIdx + 1) % eligible.size]
            }
            candidate
        }

        setLastShownId(chosen.id)
        return chosen
    }

    companion object {
        const val ENTRANCE_SLIDE_UP = 0
        const val ENTRANCE_ZOOM_BURST = 1
        const val ENTRANCE_SLIDE_SIDE = 2
        const val ENTRANCE_NONE = 3

        private const val PREFS_NAME = "depthshift_4d_prefs"
        private const val KEY_CAT_PREFIX = "cat_enabled_"
        private const val KEY_DISABLED_IDS = "disabled_wallpaper_ids"
        private const val KEY_CUSTOM_ITEMS = "custom_wallpapers_json"
        private const val KEY_LAST_SHOWN_ID = "last_shown_wallpaper_id"
        private const val KEY_PARALLAX_INTENSITY = "parallax_intensity"
        private const val KEY_ENTRANCE_STYLE = "entrance_style"
        private const val KEY_AUTO_SWITCH = "auto_switch_on_unlock"
        private const val KEY_PARTICLES_ENABLED = "ambient_particles_enabled"
    }
}
