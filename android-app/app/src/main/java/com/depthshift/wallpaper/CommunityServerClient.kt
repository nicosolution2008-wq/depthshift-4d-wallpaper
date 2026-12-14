package com.depthshift.wallpaper

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class ServerUploadOutcome(
    val uploadedToServer: Boolean,
    val message: String
)

object CommunityServerClient {

    fun fetchCommunityWallpapers(serverUrl: String): List<WallpaperItem> {
        val base = serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) return emptyList()

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$base/wallpapers").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "DepthShift4D-Android/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val arr = root.optJSONArray("wallpapers") ?: return emptyList()
            val list = mutableListOf<WallpaperItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val title = obj.optString("title", "Community 4D")
                val cat = WallpaperItem.normalizeCategory(obj.optString("category", WallpaperItem.CAT_CUSTOM))
                val isVideo = obj.optString("type", "video").lowercase() == "video"
                val mediaUrl = obj.optString("videoUrl").ifBlank { obj.optString("url") }
                val thumbUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() }
                val uploaderName = obj.optString("uploaderName").takeIf { it.isNotBlank() }
                val uploaderGender = obj.optString("uploaderGender").takeIf { it.isNotBlank() }
                val uploaderAvatar = obj.optString("uploaderAvatarUrl").takeIf { it.isNotBlank() }

                if (id.isNotBlank() && mediaUrl.isNotBlank()) {
                    list.add(
                        WallpaperItem(
                            id = "srv_$id",
                            title = title,
                            category = cat,
                            mediaType = if (isVideo) MediaType.REMOTE_VIDEO else MediaType.REMOTE_IMAGE,
                            basePath = resolveAbsoluteUrl(base, mediaUrl),
                            thumbnailUrl = thumbUrl?.let { resolveAbsoluteUrl(base, it) },
                            isBoomIntro = true,
                            uploaderName = uploaderName,
                            uploaderGender = uploaderGender,
                            uploaderAvatarUrl = uploaderAvatar?.let { resolveAbsoluteUrl(base, it) }
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    fun uploadWallpaper(
        context: Context,
        serverUrl: String,
        fileUri: Uri,
        title: String,
        isVideo: Boolean,
        profilePrefs: ProfilePrefs
    ): ServerUploadOutcome {
        val base = serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) {
            return ServerUploadOutcome(
                uploadedToServer = false,
                message = "Saved on your phone! Add a Community Server URL in Settings to share with everyone."
            )
        }

        val boundary = "----DepthShiftBoundary${UUID.randomUUID()}"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$base/upload").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                requestMethod = "POST"
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("User-Agent", "DepthShift4D-Android/${BuildConfig.VERSION_NAME}")
            }

            DataOutputStream(conn.outputStream).use { out ->
                writeFormField(out, boundary, "title", title)
                writeFormField(out, boundary, "category", WallpaperItem.CAT_CUSTOM)
                writeFormField(out, boundary, "type", if (isVideo) "video" else "image")
                writeFormField(
                    out,
                    boundary,
                    "uploaderName",
                    profilePrefs.getUserName().ifBlank { "Anonymous" }
                )
                writeFormField(
                    out,
                    boundary,
                    "uploaderGender",
                    profilePrefs.getUserGender().ifBlank { "Other" }
                )

                val fileName = if (isVideo) "wallpaper.mp4" else "wallpaper.jpg"
                val mime = if (isVideo) "video/mp4" else "image/jpeg"
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n")
                out.writeBytes("Content-Type: $mime\r\n\r\n")
                context.contentResolver.openInputStream(fileUri)?.use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                }
                out.writeBytes("\r\n")

                val avatar = profilePrefs.getAvatarFile()
                if (avatar.exists() && avatar.length() > 500L) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"avatar\"; filename=\"avatar.jpg\"\r\n")
                    out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
                    avatar.inputStream().use { input ->
                        val buf = ByteArray(8 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    out.writeBytes("\r\n")
                }

                out.writeBytes("--$boundary--\r\n")
                out.flush()
            }

            if (conn.responseCode in 200..299) {
                ServerUploadOutcome(
                    uploadedToServer = true,
                    message = "Uploaded to Community Server! Everyone can now see it by ${profilePrefs.getUserName()}."
                )
            } else {
                ServerUploadOutcome(
                    uploadedToServer = false,
                    message = "Saved on your phone (server returned HTTP ${conn.responseCode})."
                )
            }
        } catch (_: Throwable) {
            ServerUploadOutcome(
                uploadedToServer = false,
                message = "Saved on your phone (could not reach Community Server right now)."
            )
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun writeFormField(out: DataOutputStream, boundary: String, name: String, value: String) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        out.write(value.toByteArray(Charsets.UTF_8))
        out.writeBytes("\r\n")
    }

    private fun resolveAbsoluteUrl(base: String, path: String): String {
        return if (path.startsWith("http")) path else "$base/${path.trimStart('/')}"
    }
}
