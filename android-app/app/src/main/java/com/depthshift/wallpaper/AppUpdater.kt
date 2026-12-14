package com.depthshift.wallpaper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val isNewer: Boolean
)

object AppUpdater {

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/nicosolution2008-wq/depthshift-4d-wallpaper/releases/latest"

    fun checkLatestRelease(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 12_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DepthShift4D-Updater/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode !in 200..299) return null

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val tag = root.optString("tag_name")
            val name = root.optString("name", tag)
            val assets = root.optJSONArray("assets") ?: return null

            var apkUrl = ""
            var apkSize = 0L
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                if (assetName.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url")
                    apkSize = asset.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl.isBlank()) return null

            val remoteBuildNum = extractTrailingNumber(tag)
            val isNewer = if (remoteBuildNum > 0) {
                remoteBuildNum > BuildConfig.VERSION_CODE
            } else {
                tag.isNotBlank() && tag != BuildConfig.VERSION_NAME
            }

            ReleaseInfo(
                tagName = tag,
                title = name,
                apkUrl = apkUrl,
                sizeBytes = apkSize,
                isNewer = isNewer
            )
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): File? {
        var conn: HttpURLConnection? = null
        return try {
            val outDir = File(context.cacheDir, "upgrades").apply { mkdirs() }
            val outFile = File(outDir, "DepthShift-4D-Update.apk")
            if (outFile.exists()) outFile.delete()

            conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "DepthShift4D-Updater/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode !in 200..299) return null

            val total = conn.contentLengthLong.coerceAtLeast(1L)
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPct = -1
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                    output.flush()
                }
            }
            if (outFile.exists() && outFile.length() > 100_000L) outFile else null
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    fun installApk(activity: Activity, apkFile: File): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !activity.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(permIntent)
                return false
            }

            val apkUri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(installIntent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractTrailingNumber(tag: String): Int {
        val digits = tag.substringAfterLast('.', "").filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }
}
