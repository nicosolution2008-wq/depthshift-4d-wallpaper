package com.depthshift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONObject

object WallpaperRepository {

    private const val ASSETS_ROOT = "wallpapers"
    private const val MANIFEST_PATH = "$ASSETS_ROOT/manifest.json"

    fun loadAllWallpapers(context: Context, prefs: WallpaperPrefs): List<WallpaperItem> {
        val items = mutableListOf<WallpaperItem>()
        items.addAll(loadBundledWallpapers(context))
        items.addAll(prefs.getCustomWallpapers())
        return items
    }

    fun loadBundledWallpapers(context: Context): List<WallpaperItem> {
        val items = mutableListOf<WallpaperItem>()
        try {
            val jsonText = context.assets.open(MANIFEST_PATH).bufferedReader().use { it.readText() }
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("wallpapers") ?: return items
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val title = obj.optString("title", id)
                val category = obj.optString("category", WallpaperItem.CAT_ANIME)
                val baseRel = obj.optString("base")
                val depthRel = obj.optString("depth").takeIf { it.isNotBlank() }
                val fgRel = obj.optString("foreground").takeIf { it.isNotBlank() }

                if (id.isNotBlank() && baseRel.isNotBlank()) {
                    items.add(
                        WallpaperItem(
                            id = id,
                            title = title,
                            category = category,
                            mediaType = MediaType.BUNDLED_IMAGE,
                            basePath = "$ASSETS_ROOT/$baseRel",
                            depthPath = depthRel?.let { "$ASSETS_ROOT/$it" },
                            foregroundPath = fgRel?.let { "$ASSETS_ROOT/$it" }
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Manifest may be absent in a fresh local checkout before CI runs prepare_assets.py
        }
        return items
    }

    fun decodeThumbnail(context: Context, item: WallpaperItem): Bitmap? {
        return try {
            when (item.mediaType) {
                MediaType.BUNDLED_IMAGE -> {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = 4
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    context.assets.open(item.basePath).use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }

                MediaType.CUSTOM_IMAGE -> {
                    val uri = Uri.parse(item.basePath)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = 4
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }

                MediaType.CUSTOM_VIDEO -> {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, Uri.parse(item.basePath))
                        val frame = retriever.getFrameAtTime(
                            500_000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                        ) ?: retriever.frameAtTime
                        if (frame != null && frame.width > 360) {
                            val ratio = 360f / frame.width.toFloat()
                            val targetH = (frame.height * ratio).toInt().coerceAtLeast(1)
                            val scaled = Bitmap.createScaledBitmap(frame, 360, targetH, true)
                            if (scaled !== frame) {
                                frame.recycle()
                            }
                            scaled
                        } else {
                            frame
                        }
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeAssetBitmap(context: Context, assetPath: String, maxDim: Int = 2400): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inScaled = false
            }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeUriBitmap(context: Context, uriString: String, maxDim: Int = 2048): Bitmap? {
        return try {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inScaled = false
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        if (width <= 0 || height <= 0) return inSampleSize
        var halfW = width
        var halfH = height
        while (halfW > maxDim || halfH > maxDim) {
            halfW /= 2
            halfH /= 2
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
