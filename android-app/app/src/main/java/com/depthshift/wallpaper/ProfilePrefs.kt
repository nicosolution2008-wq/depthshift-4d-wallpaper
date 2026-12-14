package com.depthshift.wallpaper

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class AccountAuthResult(
    val restored: Boolean,
    val accountId: String,
    val name: String
)

class ProfilePrefs(private val context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isProfileCompleted(): Boolean = prefs.getBoolean(KEY_COMPLETED, false)

    fun getUserName(): String = prefs.getString(KEY_NAME, "")?.trim().orEmpty()

    fun getUserGender(): String = prefs.getString(KEY_GENDER, "")?.trim().orEmpty()

    fun getUserDob(): String = prefs.getString(KEY_DOB, "")?.trim().orEmpty()

    fun getActiveAccountId(): String = prefs.getString(KEY_ACTIVE_ACCOUNT_ID, "")?.trim().orEmpty()

    fun getAvatarFile(): File = File(context.applicationContext.filesDir, "profile/avatar.jpg")

    private fun accountAvatarFile(accountId: String): File =
        File(context.applicationContext.filesDir, "profile/${accountId}_avatar.jpg")

    fun hasAvatar(): Boolean {
        val f = getAvatarFile()
        return f.exists() && f.length() > 500L
    }

    fun loginOrCreateAccount(
        name: String,
        gender: String,
        dob: String,
        wallpaperPrefs: WallpaperPrefs
    ): AccountAuthResult {
        val cleanName = name.trim()
        val cleanGender = gender.trim()
        val cleanDob = dob.trim()
        val key = buildAccountKey(cleanName, cleanGender, cleanDob)

        val registry = loadRegistry()
        val existing = registry.optJSONObject(key)

        if (existing != null) {
            val accId = existing.optString("accountId", "acc_${System.currentTimeMillis()}")
            val savedName = existing.optString("name", cleanName)
            val savedGender = existing.optString("gender", cleanGender)
            val savedDob = existing.optString("dob", cleanDob)
            val savedCustomJson = existing.optString("customWallpapersJson", "[]")

            prefs.edit()
                .putString(KEY_ACTIVE_ACCOUNT_ID, accId)
                .putString(KEY_NAME, savedName)
                .putString(KEY_GENDER, savedGender)
                .putString(KEY_DOB, savedDob)
                .putBoolean(KEY_COMPLETED, true)
                .apply()

            // Restore account's saved avatar if present
            val accAvatar = accountAvatarFile(accId)
            val activeAvatar = getAvatarFile()
            if (accAvatar.exists() && accAvatar.length() > 500L) {
                activeAvatar.parentFile?.mkdirs()
                accAvatar.copyTo(activeAvatar, overwrite = true)
            } else if (activeAvatar.exists()) {
                activeAvatar.delete()
            }

            // Restore account's saved uploaded wallpapers
            wallpaperPrefs.replaceCustomWallpapersJson(savedCustomJson)
            return AccountAuthResult(restored = true, accountId = accId, name = savedName)
        }

        // Create brand-new account keyed by (Name + Gender + DOB)
        val newId = "acc_${System.currentTimeMillis()}"
        val entry = JSONObject().apply {
            put("accountId", newId)
            put("name", cleanName)
            put("gender", cleanGender)
            put("dob", cleanDob)
            put("customWallpapersJson", "[]")
        }
        registry.put(key, entry)
        saveRegistry(registry)

        prefs.edit()
            .putString(KEY_ACTIVE_ACCOUNT_ID, newId)
            .putString(KEY_NAME, cleanName)
            .putString(KEY_GENDER, cleanGender)
            .putString(KEY_DOB, cleanDob)
            .putBoolean(KEY_COMPLETED, true)
            .apply()

        val activeAvatar = getAvatarFile()
        if (activeAvatar.exists() && activeAvatar.length() > 500L) {
            accountAvatarFile(newId).parentFile?.mkdirs()
            activeAvatar.copyTo(accountAvatarFile(newId), overwrite = true)
        }
        wallpaperPrefs.replaceCustomWallpapersJson("[]")
        return AccountAuthResult(restored = false, accountId = newId, name = cleanName)
    }

    fun syncCurrentAccountUploads(wallpaperPrefs: WallpaperPrefs) {
        val name = getUserName()
        val gender = getUserGender()
        val dob = getUserDob()
        if (name.isBlank() || dob.isBlank()) return
        val key = buildAccountKey(name, gender, dob)
        val registry = loadRegistry()
        val existing = registry.optJSONObject(key) ?: JSONObject().apply {
            put("accountId", getActiveAccountId().ifBlank { "acc_${System.currentTimeMillis()}" })
            put("name", name)
            put("gender", gender)
            put("dob", dob)
        }
        existing.put("customWallpapersJson", wallpaperPrefs.getCustomWallpapersJson())
        registry.put(key, existing)
        saveRegistry(registry)
    }

    fun logoutToSwitchAccount() {
        val activeAvatar = getAvatarFile()
        if (activeAvatar.exists()) {
            try {
                activeAvatar.delete()
            } catch (_: Exception) {
            }
        }
        prefs.edit()
            .putBoolean(KEY_COMPLETED, false)
            .remove(KEY_ACTIVE_ACCOUNT_ID)
            .remove(KEY_NAME)
            .remove(KEY_GENDER)
            .remove(KEY_DOB)
            .apply()
    }

    fun getCommunityServerUrl(): String {
        val saved = prefs.getString(KEY_SERVER_URL, null)?.trim().orEmpty()
        if (saved.isNotEmpty()) return saved.trimEnd('/')
        return BuildConfig.COMMUNITY_SERVER_URL.trim().trimEnd('/')
    }

    fun setCommunityServerUrl(url: String) {
        prefs.edit().putString(KEY_SERVER_URL, url.trim().trimEnd('/')).apply()
    }

    fun saveAvatarFromUri(uri: Uri): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (w > 512 || h > 512) {
                w /= 2
                h /= 2
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
            val bmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return false

            val outFile = getAvatarFile()
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            bmp.recycle()

            val accId = getActiveAccountId()
            if (accId.isNotBlank() && outFile.exists()) {
                outFile.copyTo(accountAvatarFile(accId), overwrite = true)
            }
            outFile.exists() && outFile.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildAccountKey(name: String, gender: String, dob: String): String {
        return "${name.trim().lowercase()}|${gender.trim().lowercase()}|${dob.trim()}"
    }

    private fun loadRegistry(): JSONObject {
        return try {
            val raw = prefs.getString(KEY_ACCOUNTS_REGISTRY, "{}") ?: "{}"
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun saveRegistry(obj: JSONObject) {
        try {
            prefs.edit().putString(KEY_ACCOUNTS_REGISTRY, obj.toString()).apply()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PREFS_NAME = "depthshift_profile_prefs"
        private const val KEY_COMPLETED = "profile_completed"
        private const val KEY_ACTIVE_ACCOUNT_ID = "active_account_id"
        private const val KEY_NAME = "user_name"
        private const val KEY_GENDER = "user_gender"
        private const val KEY_DOB = "user_dob"
        private const val KEY_ACCOUNTS_REGISTRY = "accounts_registry_json"
        private const val KEY_SERVER_URL = "community_server_url"
    }
}
