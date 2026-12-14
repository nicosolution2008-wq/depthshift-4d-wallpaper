package com.depthshift.wallpaper

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Loads the bundled offline assets/wallpapers.json feed plus optional remote feeds when configured.
 */
object DynamicFeedLoader {

    private const val LOCAL_FEED_ASSET = "wallpapers.json"

    @Volatile
    private var cachedDynamicItems: List<WallpaperItem> = emptyList()

    fun getCachedRemoteItems(): List<WallpaperItem> = cachedDynamicItems

    fun loadLocalJsonFeed(context: Context): List<WallpaperItem> {
        return try {
            val text = context.assets.open(LOCAL_FEED_ASSET).bufferedReader().use { it.readText() }
            parseWallpapersJson(text)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun fetchDynamicRemoteItems(communityServerUrl: String = ""): List<WallpaperItem> {
        val collected = mutableListOf<WallpaperItem>()

        if (communityServerUrl.startsWith("http")) {
            collected.addAll(CommunityServerClient.fetchCommunityWallpapers(communityServerUrl))
        }

        val feedUrl = BuildConfig.REMOTE_FEED_URL.trim()
        if (feedUrl.startsWith("http")) {
            httpGet(feedUrl)?.let { body ->
                collected.addAll(parseWallpapersJson(body))
            }
        }

        val pexelsKey = BuildConfig.PEXELS_API_KEY.trim()
        if (pexelsKey.isNotEmpty()) {
            collected.addAll(fetchPexelsVideos(pexelsKey, "neon sports car night", WallpaperItem.CAT_CARS, 4))
            collected.addAll(fetchPexelsVideos(pexelsKey, "neon cyberpunk dark", WallpaperItem.CAT_ANIME, 4))
        }

        val tenorKey = BuildConfig.TENOR_API_KEY.trim()
        if (tenorKey.isNotEmpty()) {
            collected.addAll(fetchTenorLoops(tenorKey, "anime neon aura vertical", WallpaperItem.CAT_ANIME, 4))
        }

        if (collected.isNotEmpty()) {
            cachedDynamicItems = collected.distinctBy { it.id }
        }
        return cachedDynamicItems
    }

    private fun parseWallpapersJson(jsonText: String): List<WallpaperItem> {
        val list = mutableListOf<WallpaperItem>()
        try {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("wallpapers") ?: return list
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val title = obj.optString("title", "4D Loop ${i + 1}")
                val category = WallpaperItem.normalizeCategory(obj.optString("category", WallpaperItem.CAT_CLASSIC))
                val type = obj.optString("type", "video").lowercase()
                val videoUrl = obj.optString("videoUrl").ifBlank { obj.optString("url") }
                val thumbUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() }
                val isBoom = obj.optBoolean("isBoomIntro", true)
                val featured = obj.optBoolean("featured", false)

                if (id.isNotBlank() && videoUrl.isNotBlank() && type == "video") {
                    val mediaType = if (videoUrl.startsWith("asset:///")) {
                        MediaType.ASSET_VIDEO
                    } else {
                        MediaType.REMOTE_VIDEO
                    }
                    list.add(
                        WallpaperItem(
                            id = id,
                            title = title,
                            category = category,
                            mediaType = mediaType,
                            basePath = videoUrl,
                            thumbnailUrl = thumbUrl,
                            isBoomIntro = isBoom,
                            isFeatured = featured
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchPexelsVideos(
        apiKey: String,
        query: String,
        category: String,
        limit: Int
    ): List<WallpaperItem> {
        val list = mutableListOf<WallpaperItem>()
        try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://api.pexels.com/videos/search?query=$q&orientation=portrait&size=medium&per_page=$limit"
            val body = httpGet(url, mapOf("Authorization" to apiKey)) ?: return list
            val root = JSONObject(body)
            val videos = root.optJSONArray("videos") ?: return list
            for (i in 0 until videos.length()) {
                val v = videos.optJSONObject(i) ?: continue
                val vidId = v.optLong("id", i.toLong())
                val thumb = v.optString("image").takeIf { it.isNotBlank() }
                val files = v.optJSONArray("video_files") ?: continue
                var bestMp4: String? = null
                var bestHeight = 0
                for (j in 0 until files.length()) {
                    val f = files.optJSONObject(j) ?: continue
                    val fileType = f.optString("file_type")
                    val link = f.optString("link")
                    val h = f.optInt("height", 0)
                    val w = f.optInt("width", 0)
                    if (fileType.contains("mp4") && link.isNotBlank() && h >= w) {
                        if (h in 720..1920 && h > bestHeight) {
                            bestHeight = h
                            bestMp4 = link
                        } else if (bestMp4 == null) {
                            bestMp4 = link
                        }
                    }
                }
                if (bestMp4 != null) {
                    val author = v.optJSONObject("user")?.optString("name").orEmpty()
                    val title = if (author.isNotBlank()) "$category • $author" else "$category Loop #${i + 1}"
                    list.add(
                        WallpaperItem(
                            id = "pexels_$vidId",
                            title = title,
                            category = category,
                            mediaType = MediaType.REMOTE_VIDEO,
                            basePath = bestMp4,
                            thumbnailUrl = thumb,
                            isBoomIntro = true
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchTenorLoops(
        apiKey: String,
        query: String,
        category: String,
        limit: Int
    ): List<WallpaperItem> {
        val list = mutableListOf<WallpaperItem>()
        try {
            val q = URLEncoder.encode(query, "UTF-8")
            val k = URLEncoder.encode(apiKey, "UTF-8")
            val url = "https://tenor.googleapis.com/v2/search?q=$q&key=$k&limit=$limit&media_filter=mp4,gifpreview"
            val body = httpGet(url) ?: return list
            val root = JSONObject(body)
            val results = root.optJSONArray("results") ?: return list
            for (i in 0 until results.length()) {
                val r = results.optJSONObject(i) ?: continue
                val id = r.optString("id", i.toString())
                val desc = r.optString("content_description").ifBlank { "$category Loop #${i + 1}" }
                val formats = r.optJSONObject("media_formats") ?: continue
                val mp4Url = formats.optJSONObject("mp4")?.optString("url")
                    ?: formats.optJSONObject("tinymp4")?.optString("url")
                    ?: continue
                val thumbUrl = formats.optJSONObject("gifpreview")?.optString("url")
                list.add(
                    WallpaperItem(
                        id = "tenor_$id",
                        title = desc.take(28),
                        category = category,
                        mediaType = MediaType.REMOTE_VIDEO,
                        basePath = mp4Url,
                        thumbnailUrl = thumbUrl,
                        isBoomIntro = true
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "DepthShift4D-Android/2.0")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
