package com.depthshift.wallpaper

enum class MediaType {
    BUNDLED_IMAGE,
    CUSTOM_IMAGE,
    CUSTOM_VIDEO,
    ASSET_VIDEO,
    REMOTE_VIDEO,
    REMOTE_IMAGE
}

data class WallpaperItem(
    val id: String,
    val title: String,
    val category: String,
    val mediaType: MediaType,
    val basePath: String,
    val depthPath: String? = null,
    val foregroundPath: String? = null,
    val thumbnailUrl: String? = null,
    val isBoomIntro: Boolean = false,
    val isFeatured: Boolean = false,
    val uploaderName: String? = null,
    val uploaderGender: String? = null,
    val uploaderAvatarUrl: String? = null
) {
    val isVideo: Boolean
        get() = mediaType == MediaType.CUSTOM_VIDEO ||
            mediaType == MediaType.ASSET_VIDEO ||
            mediaType == MediaType.REMOTE_VIDEO

    companion object {
        const val CAT_ANIME = "Anime"
        const val CAT_CARS = "Cars"
        const val CAT_CLASSIC = "Classic"
        const val CAT_NATURE = "Nature"
        const val CAT_CUSTOM = "Custom"

        val ALL_CATEGORIES = listOf(
            CAT_ANIME,
            CAT_CARS,
            CAT_CLASSIC,
            CAT_NATURE,
            CAT_CUSTOM
        )

        fun normalizeCategory(raw: String): String {
            return when (raw.trim().lowercase()) {
                "anime", "anime boom" -> CAT_ANIME
                "car", "cars", "3d cars", "supercars" -> CAT_CARS
                "classic", "amoled", "abstract", "silly smiles", "4d parallax", "parallax" -> CAT_CLASSIC
                "nature", "landscapes" -> CAT_NATURE
                "custom", "community", "uploads" -> CAT_CUSTOM
                else -> CAT_CLASSIC
            }
        }
    }
}
