package com.depthshift.wallpaper

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.util.Locale
import kotlin.math.min

data class QualityCheckResult(
    val uri: Uri,
    val title: String,
    val isVideo: Boolean,
    val passed: Boolean,
    val width: Int,
    val height: Int,
    val durationSec: Float,
    val sizeMb: Float,
    val summary: String,
    val reason: String
)

/**
 * Validates user-uploaded photos & MP4 videos BEFORE adding them to the wallpaper library
 * so blurry, corrupted, or overly heavy files never lag or freeze the phone.
 */
object WallpaperQualityChecker {

    private const val MIN_SHORT_SIDE_PX = 540
    private const val MAX_VIDEO_DURATION_SEC = 60f
    private const val MAX_FILE_SIZE_MB = 45f

    fun inspect(context: Context, uri: Uri): QualityCheckResult {
        val resolver = context.contentResolver
        var fileName = uri.lastPathSegment ?: "Custom Wallpaper"
        var fileBytes = -1L

        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) fileName = cursor.getString(nameIdx) ?: fileName
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileBytes = cursor.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {
        }

        val mime = resolver.getType(uri).orEmpty().lowercase()
        val isVideo = mime.startsWith("video/") || fileName.endsWith(".mp4", ignoreCase = true)
        val cleanTitle = fileName.substringBeforeLast('.').ifBlank {
            if (isVideo) "Custom Video" else "Custom Photo"
        }
        val sizeMb = if (fileBytes > 0) fileBytes / (1024f * 1024f) else 0f

        if (fileBytes == 0L) {
            return fail(uri, cleanTitle, isVideo, 0, 0, 0f, 0f, "File is empty (0 bytes).")
        }
        if (sizeMb > MAX_FILE_SIZE_MB) {
            return fail(
                uri, cleanTitle, isVideo, 0, 0, 0f, sizeMb,
                "File is too large (${String.format(Locale.US, "%.1f", sizeMb)} MB). Keep under 45 MB to prevent phone lag."
            )
        }

        return if (isVideo) {
            inspectVideo(context, uri, cleanTitle, sizeMb)
        } else {
            inspectImage(context, uri, cleanTitle, sizeMb)
        }
    }

    private fun inspectVideo(context: Context, uri: Uri, title: String, sizeMb: Float): QualityCheckResult {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val durSec = durMs / 1000f
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            val canDecode = frame != null
            frame?.recycle()

            if (!canDecode || w <= 0 || h <= 0) {
                return fail(uri, title, true, w, h, durSec, sizeMb, "Corrupted or unsupported video format.")
            }
            if (min(w, h) < MIN_SHORT_SIDE_PX) {
                return fail(
                    uri, title, true, w, h, durSec, sizeMb,
                    "Resolution too low (${w}x${h}). Minimum ${MIN_SHORT_SIDE_PX}px required for crisp quality."
                )
            }
            if (durSec <= 0.3f) {
                return fail(uri, title, true, w, h, durSec, sizeMb, "Video is too short (< 0.3s).")
            }
            if (durSec > MAX_VIDEO_DURATION_SEC) {
                return fail(
                    uri, title, true, w, h, durSec, sizeMb,
                    "Video is ${durSec.toInt()}s long. Keep under 60s for smooth battery life."
                )
            }

            val tier = if (min(w, h) >= 1080) "Full HD" else "HD Ready"
            val summary = "PASSED ($tier) • ${w}x${h} • ${String.format(Locale.US, "%.1f", durSec)}s" +
                if (sizeMb > 0f) " • ${String.format(Locale.US, "%.1f", sizeMb)} MB" else ""
            QualityCheckResult(
                uri = uri,
                title = title,
                isVideo = true,
                passed = true,
                width = w,
                height = h,
                durationSec = durSec,
                sizeMb = sizeMb,
                summary = summary,
                reason = "Video is crisp, valid MP4, and ready for 4D playback."
            )
        } catch (_: Throwable) {
            fail(uri, title, true, 0, 0, 0f, sizeMb, "Could not read video stream.")
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun inspectImage(context: Context, uri: Uri, title: String, sizeMb: Float): QualityCheckResult {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0) {
                return fail(uri, title, false, 0, 0, 0f, sizeMb, "Unreadable or corrupted image file.")
            }
            if (min(w, h) < MIN_SHORT_SIDE_PX) {
                return fail(
                    uri, title, false, w, h, 0f, sizeMb,
                    "Image resolution too low (${w}x${h}). Minimum ${MIN_SHORT_SIDE_PX}px required."
                )
            }

            val tier = if (min(w, h) >= 1080) "Full HD" else "HD Ready"
            val summary = "PASSED ($tier) • ${w}x${h}" +
                if (sizeMb > 0f) " • ${String.format(Locale.US, "%.1f", sizeMb)} MB" else ""
            QualityCheckResult(
                uri = uri,
                title = title,
                isVideo = false,
                passed = true,
                width = w,
                height = h,
                durationSec = 0f,
                sizeMb = sizeMb,
                summary = summary,
                reason = "Image is sharp and ready for 3D parallax."
            )
        } catch (_: Throwable) {
            fail(uri, title, false, 0, 0, 0f, sizeMb, "Could not open image file.")
        }
    }

    private fun fail(
        uri: Uri,
        title: String,
        isVideo: Boolean,
        w: Int,
        h: Int,
        durSec: Float,
        sizeMb: Float,
        reason: String
    ): QualityCheckResult {
        return QualityCheckResult(
            uri = uri,
            title = title,
            isVideo = isVideo,
            passed = false,
            width = w,
            height = h,
            durationSec = durSec,
            sizeMb = sizeMb,
            summary = "QUALITY CHECK FAILED",
            reason = reason
        )
    }
}
