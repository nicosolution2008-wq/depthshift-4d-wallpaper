package com.depthshift.wallpaper

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

class ProfilePrefs(private val context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isProfileCompleted(): Boolean = prefs.getBoolean(KEY_COMPLETED, false)

    fun getUserName(): String = prefs.getString(KEY_NAME, "")?.trim().orEmpty()

    fun getUserGender(): String = prefs.getString(KEY_GENDER, "")?.trim().orEmpty()

    fun getAvatarFile(): File = File(context.applicationContext.filesDir, "profile/avatar.jpg")

    fun hasAvatar(): Boolean {
        val f = getAvatarFile()
        return f.exists() && f.length() > 500L
    }

    fun saveProfile(name: String, gender: String) {
        prefs.edit()
            .putString(KEY_NAME, name.trim())
            .putString(KEY_GENDER, gender.trim())
            .putBoolean(KEY_COMPLETED, true)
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
            outFile.exists() && outFile.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val PREFS_NAME = "depthshift_profile_prefs"
        private const val KEY_COMPLETED = "profile_completed"
        private const val KEY_NAME = "user_name"
        private const val KEY_GENDER = "user_gender"
        private const val KEY_SERVER_URL = "community_server_url"
    }
}
