package com.depthshift.wallpaper

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File

@OptIn(UnstableApi::class)
object ExoCacheProvider {

    private const val MAX_CACHE_BYTES = 120L * 1024L * 1024L

    @Volatile
    private var simpleCache: SimpleCache? = null

    fun getCache(context: Context): SimpleCache {
        return simpleCache ?: synchronized(this) {
            simpleCache ?: run {
                val cacheDir = File(context.applicationContext.cacheDir, "depthshift_exo_cache")
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
                SimpleCache(cacheDir, evictor, dbProvider).also { simpleCache = it }
            }
        }
    }

    fun clearCache(context: Context) {
        synchronized(this) {
            try {
                simpleCache?.release()
            } catch (_: Exception) {
            }
            simpleCache = null
            try {
                File(context.applicationContext.cacheDir, "depthshift_exo_cache").deleteRecursively()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildRenderersFactory(appContext: Context): DefaultRenderersFactory {
        // Enable software/secondary H.264 decoder fallback so concurrent Home + Lock + Preview
        // engines never freeze when hardware MediaCodec instances are busy.
        return DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)
    }

    fun buildPlayerFor(context: Context, item: WallpaperItem): ExoPlayer {
        val appContext = context.applicationContext
        return if (item.mediaType == MediaType.REMOTE_VIDEO && item.basePath.startsWith("http")) {
            buildCachedPlayer(appContext)
        } else {
            val localFactory = DefaultDataSource.Factory(appContext)
            val mediaSourceFactory = DefaultMediaSourceFactory(appContext)
                .setDataSourceFactory(localFactory)
            ExoPlayer.Builder(appContext, buildRenderersFactory(appContext))
                .setMediaSourceFactory(mediaSourceFactory)
                .build()
        }
    }

    fun buildCachedPlayer(context: Context): ExoPlayer {
        val appContext = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)

        val upstreamFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(getCache(appContext))
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val mediaSourceFactory = DefaultMediaSourceFactory(appContext)
            .setDataSourceFactory(cacheDataSourceFactory)

        return ExoPlayer.Builder(appContext, buildRenderersFactory(appContext))
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
    }

    fun mediaItemFor(item: WallpaperItem): MediaItem {
        val uri = Uri.parse(item.basePath)
        return MediaItem.fromUri(uri)
    }
}
