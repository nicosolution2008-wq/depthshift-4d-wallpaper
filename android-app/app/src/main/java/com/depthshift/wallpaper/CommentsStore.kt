package com.depthshift.wallpaper

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WallpaperComment(
    val id: String,
    val authorName: String,
    val text: String,
    val timestampMs: Long
)

object CommentsStore {

    private const val PREFS_NAME = "depthshift_comments_prefs"
    private const val KEY_PREFIX = "comments_"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLocalComments(context: Context, wallpaperId: String): List<WallpaperComment> {
        val list = mutableListOf<WallpaperComment>()
        try {
            val raw = prefs(context).getString(KEY_PREFIX + wallpaperId, "[]") ?: "[]"
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val author = o.optString("authorName", "User")
                val text = o.optString("text")
                val ts = o.optLong("timestampMs", 0L)
                if (text.isNotBlank()) {
                    list.add(WallpaperComment(id, author, text, ts))
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun getCommentCount(context: Context, wallpaperId: String): Int {
        return getLocalComments(context, wallpaperId).size
    }

    fun addLocalComment(
        context: Context,
        wallpaperId: String,
        authorName: String,
        text: String
    ): List<WallpaperComment> {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return getLocalComments(context, wallpaperId)

        val current = getLocalComments(context, wallpaperId).toMutableList()
        val item = WallpaperComment(
            id = "cmt_${System.currentTimeMillis()}",
            authorName = authorName.trim().ifBlank { "Creator" },
            text = cleanText,
            timestampMs = System.currentTimeMillis()
        )
        current.add(0, item)
        saveLocalComments(context, wallpaperId, current)
        return current
    }

    fun fetchAndMergeServerComments(
        context: Context,
        serverUrl: String,
        wallpaperId: String
    ): List<WallpaperComment> {
        val base = serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) return getLocalComments(context, wallpaperId)

        val cleanId = wallpaperId.removePrefix("srv_")
        var conn: HttpURLConnection? = null
        return try {
            val url = "$base/comments/${URLEncoder.encode(cleanId, "UTF-8")}"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return getLocalComments(context, wallpaperId)
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(body).optJSONArray("comments") ?: return getLocalComments(context, wallpaperId)
            val remote = mutableListOf<WallpaperComment>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val author = o.optString("authorName", "Creator")
                val text = o.optString("text")
                val ts = o.optLong("timestampMs", 0L)
                if (text.isNotBlank()) remote.add(WallpaperComment(id, author, text, ts))
            }
            if (remote.isNotEmpty()) {
                saveLocalComments(context, wallpaperId, remote)
                remote
            } else {
                getLocalComments(context, wallpaperId)
            }
        } catch (_: Throwable) {
            getLocalComments(context, wallpaperId)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    fun postCommentToServer(
        serverUrl: String,
        wallpaperId: String,
        authorName: String,
        text: String
    ) {
        val base = serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) return
        val cleanId = wallpaperId.removePrefix("srv_")
        var conn: HttpURLConnection? = null
        try {
            val url = "$base/comments/${URLEncoder.encode(cleanId, "UTF-8")}"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                doOutput = true
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
            val body = "authorName=${URLEncoder.encode(authorName, "UTF-8")}&text=${URLEncoder.encode(text, "UTF-8")}"
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(body)
                it.flush()
            }
            conn.responseCode
        } catch (_: Throwable) {
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveLocalComments(context: Context, wallpaperId: String, items: List<WallpaperComment>) {
        try {
            val arr = JSONArray()
            for (c in items) {
                val o = JSONObject()
                o.put("id", c.id)
                o.put("authorName", c.authorName)
                o.put("text", c.text)
                o.put("timestampMs", c.timestampMs)
                arr.put(o)
            }
            prefs(context).edit().putString(KEY_PREFIX + wallpaperId, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }
}
