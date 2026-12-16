package com.depthshift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri

object WallpaperRepository {

    fun loadAllWallpapers(context: Context, prefs: WallpaperPrefs): List<WallpaperItem> {
        val items = mutableListOf<WallpaperItem>()
        items.addAll(DynamicFeedLoader.loadLocalJsonFeed(context))
        items.addAll(DynamicFeedLoader.getCachedRemoteItems())
        items.addAll(prefs.getCustomWallpapers())
        return items.distinctBy { it.id }
    }

    fun decodeThumbnail(context: Context, item: WallpaperItem): Bitmap? {
        return try {
            val thumb = item.thumbnailUrl
            if (!thumb.isNullOrBlank() && thumb.startsWith("asset:///")) {
                val rel = thumb.removePrefix("asset:///")
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                return context.assets.open(rel).use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }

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

                MediaType.ASSET_VIDEO -> {
                    val assetRel = item.basePath.removePrefix("asset:///")
                    val retriever = MediaMetadataRetriever()
                    try {
                        context.assets.openFd(assetRel).use { afd ->
                            retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                        }
                        extractScaledFrame(retriever)
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                }

                MediaType.CUSTOM_VIDEO -> {
                    val retriever = MediaMetadataRetriever()
                    try {
                        val uri = Uri.parse(item.basePath)
                        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                            java.io.FileInputStream(uri.path!!).use { fis ->
                                retriever.setDataSource(fis.fd)
                            }
                        } else {
                            retriever.setDataSource(context, uri)
                        }
                        extractScaledFrame(retriever)
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                }

                MediaType.REMOTE_VIDEO -> null
                MediaType.REMOTE_IMAGE -> decodeRemoteBitmap(item.thumbnailUrl ?: item.basePath, maxDim = 480)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractScaledFrame(retriever: MediaMetadataRetriever): Bitmap? {
        val frame = retriever.getFrameAtTime(
            400_000L,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        ) ?: retriever.frameAtTime
        return if (frame != null && frame.width > 360) {
            val ratio = 360f / frame.width.toFloat()
            val targetH = (frame.height * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(frame, 360, targetH, true)
            if (scaled !== frame) frame.recycle()
            scaled
        } else {
            frame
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

    fun decodeRemoteBitmap(urlString: String, maxDim: Int = 2048): Bitmap? {
        var conn: java.net.HttpURLConnection? = null
        return try {
            conn = (java.net.URL(urlString).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inScaled = false
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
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
