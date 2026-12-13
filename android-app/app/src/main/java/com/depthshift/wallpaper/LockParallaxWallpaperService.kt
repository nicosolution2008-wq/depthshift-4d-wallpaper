package com.depthshift.wallpaper

/**
 * Dedicated Lock Screen Live Wallpaper service component.
 * Because Android's WallpaperManager keys active live wallpapers by ComponentName,
 * giving Lock Screen its own service class guarantees setting a Lock Screen wallpaper
 * never overwrites the Home Screen service, and vice versa.
 */
class LockParallaxWallpaperService : ParallaxWallpaperService() {
    override val isDedicatedLockService: Boolean = true
}
