package com.depthshift.wallpaper

enum class MediaType {
    BUNDLED_IMAGE,
    CUSTOM_IMAGE,
    CUSTOM_VIDEO
}

data class WallpaperItem(
    val id: String,
    val title: String,
    val category: String,
    val mediaType: MediaType,
    val basePath: String,
    val depthPath: String? = null,
    val foregroundPath: String? = null
) {
    companion object {
        const val CAT_ANIME = "Anime"
        const val CAT_CARS = "Cars"
        const val CAT_NATURE = "Nature"
        const val CAT_BUSINESS = "Business"
        const val CAT_CUSTOM = "Custom"

        val ALL_CATEGORIES = listOf(
            CAT_ANIME,
            CAT_CARS,
            CAT_NATURE,
            CAT_BUSINESS,
            CAT_CUSTOM
        )
    }
}
