package com.depthshift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

interface LibraryHeaderCallbacks {
    fun getQueueCountLabel(): String
    fun isLockQueueSelected(): Boolean
    fun onQueueTargetChanged(forLock: Boolean)
    fun onSelectAllClicked()
    fun onClearAllClicked()
    fun isAutoUnlockOn(): Boolean
    fun onAutoUnlockChanged(enabled: Boolean)
    fun isAutoLockOn(): Boolean
    fun onAutoLockChanged(enabled: Boolean)
    fun isAutoNextOn(): Boolean
    fun onAutoNextChanged(enabled: Boolean)
    fun onSwitchNextClicked()
    fun onImportMediaClicked()
}

class WallpaperAdapter(
    private val context: Context,
    private val prefs: WallpaperPrefs,
    private val libraryCallbacks: LibraryHeaderCallbacks,
    private val onOpenDetail: (WallpaperItem) -> Unit,
    private val onToggleChanged: (WallpaperItem, Boolean) -> Unit,
    private val onRemoveCustom: (WallpaperItem) -> Unit,
    private val onPreviewNow: (WallpaperItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val entries = mutableListOf<DisplayEntry>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)
    private val attachedGridHolders = mutableListOf<GridViewHolder>()
    private var attachedHeroHolder: HeroViewHolder? = null

    private var tiltX = 0f
    private var tiltY = 0f
    private var editingLockQueue = false

    fun setEditingLockQueue(forLock: Boolean) {
        if (editingLockQueue != forLock) {
            editingLockQueue = forLock
            notifyDataSetChanged()
        }
    }

    private val thumbCache = object : LruCache<String, Bitmap>(32) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    sealed class DisplayEntry {
        data class Hero(val item: WallpaperItem) : DisplayEntry()
        data class Grid(val item: WallpaperItem) : DisplayEntry()
        object LibraryHeader : DisplayEntry()
    }

    fun submitWallpapers(
        heroItem: WallpaperItem?,
        gridItems: List<WallpaperItem>,
        includeLibraryHeader: Boolean = false
    ) {
        attachedHeroHolder?.releaseVideo()
        attachedHeroHolder = null
        attachedGridHolders.forEach { it.releaseVideoPreview() }
        attachedGridHolders.clear()

        entries.clear()
        if (includeLibraryHeader) {
            entries.add(DisplayEntry.LibraryHeader)
        }
        if (heroItem != null) {
            entries.add(DisplayEntry.Hero(heroItem))
        }
        gridItems.forEach { entries.add(DisplayEntry.Grid(it)) }
        notifyDataSetChanged()
    }

    fun isFullSpanPosition(position: Int): Boolean {
        return position in entries.indices &&
            (entries[position] is DisplayEntry.Hero || entries[position] is DisplayEntry.LibraryHeader)
    }

    fun isHeroPosition(position: Int): Boolean = isFullSpanPosition(position)

    fun applyTilt(x: Float, y: Float) {
        tiltX = x.coerceIn(-1f, 1f)
        tiltY = y.coerceIn(-1f, 1f)
        attachedHeroHolder?.apply3DTilt(tiltX, tiltY)
    }

    fun pauseAllPreviews() {
        attachedHeroHolder?.pauseVideo()
        attachedGridHolders.forEach { it.pauseVideoPreview() }
    }

    fun resumeAllPreviews() {
        attachedHeroHolder?.resumeVideo()
        refreshGridVideoPool()
    }

    fun release() {
        attachedHeroHolder?.releaseVideo()
        attachedHeroHolder = null
        attachedGridHolders.toList().forEach { it.releaseVideoPreview() }
        attachedGridHolders.clear()
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            thumbCache.evictAll()
        } catch (_: Exception) {
        }
    }

    private fun refreshGridVideoPool() {
        if (!prefs.isGridLivePreviewEnabled()) {
            attachedGridHolders.forEach { it.releaseVideoPreview() }
            return
        }
        var activeCount = 0
        for (holder in attachedGridHolders) {
            if (holder.canStreamLiveVideo() && activeCount < MAX_ACTIVE_GRID_PLAYERS) {
                holder.startOrResumeLiveVideo()
                activeCount++
            } else {
                holder.releaseVideoPreview()
            }
        }
    }

    override fun getItemViewType(position: Int): Int {
        return when (entries[position]) {
            is DisplayEntry.Hero -> VIEW_TYPE_HERO
            is DisplayEntry.Grid -> VIEW_TYPE_GRID
            is DisplayEntry.LibraryHeader -> VIEW_TYPE_LIBRARY_HEADER
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HERO -> HeroViewHolder(inflater.inflate(R.layout.item_wallpaper_hero, parent, false))
            VIEW_TYPE_LIBRARY_HEADER -> LibraryHeaderViewHolder(inflater.inflate(R.layout.item_library_header, parent, false))
            else -> GridViewHolder(inflater.inflate(R.layout.item_wallpaper, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = entries[position]) {
            is DisplayEntry.Hero -> (holder as HeroViewHolder).bind(entry.item)
            is DisplayEntry.Grid -> (holder as GridViewHolder).bind(entry.item)
            is DisplayEntry.LibraryHeader -> (holder as LibraryHeaderViewHolder).bind()
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is HeroViewHolder) {
            attachedHeroHolder = holder
            holder.startLiveVideo()
            holder.apply3DTilt(tiltX, tiltY)
        } else if (holder is GridViewHolder) {
            if (!attachedGridHolders.contains(holder)) {
                attachedGridHolders.add(holder)
            }
            refreshGridVideoPool()
        }
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        super.onViewDetachedFromWindow(holder)
        if (holder is HeroViewHolder) {
            if (attachedHeroHolder === holder) attachedHeroHolder = null
            holder.releaseVideo()
        } else if (holder is GridViewHolder) {
            attachedGridHolders.remove(holder)
            holder.releaseVideoPreview()
            refreshGridVideoPool()
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is HeroViewHolder) {
            if (attachedHeroHolder === holder) attachedHeroHolder = null
            holder.releaseVideo()
        } else if (holder is GridViewHolder) {
            attachedGridHolders.remove(holder)
            holder.releaseVideoPreview()
        }
    }

    override fun getItemCount(): Int = entries.size

    private fun loadThumbnailInto(imageView: ImageView, item: WallpaperItem) {
        imageView.tag = item.id
        val remoteThumb = item.thumbnailUrl
        if (!remoteThumb.isNullOrBlank() && remoteThumb.startsWith("http")) {
            imageView.load(remoteThumb) {
                crossfade(true)
                placeholder(R.drawable.ic_wallpaper_preview)
                error(R.drawable.ic_wallpaper_preview)
            }
            return
        }

        val cached = thumbCache.get(item.id)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
        } else {
            imageView.setImageResource(R.drawable.ic_wallpaper_preview)
            executor.execute {
                val bmp = WallpaperRepository.decodeThumbnail(context, item)
                if (bmp != null) {
                    thumbCache.put(item.id, bmp)
                    mainHandler.post {
                        if (imageView.tag == item.id && !bmp.isRecycled) {
                            imageView.setImageBitmap(bmp)
                        }
                    }
                }
            }
        }
    }

    private fun applyCenterCropMatrix(
        textureView: TextureView,
        viewW: Float,
        viewH: Float,
        videoW: Float,
        videoH: Float
    ) {
        if (viewW <= 0f || viewH <= 0f || videoW <= 0f || videoH <= 0f) return
        val viewRatio = viewW / viewH
        val videoRatio = videoW / videoH
        val scaleX: Float
        val scaleY: Float
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewRatio / videoRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        textureView.setTransform(matrix)
    }

    inner class HeroViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardHeroRoot: MaterialCardView = itemView.findViewById(R.id.cardHeroRoot)
        private val ivHeroThumbnail: ImageView = itemView.findViewById(R.id.ivHeroThumbnail)
        private val tvHeroVideoPreview: TextureView = itemView.findViewById(R.id.tvHeroVideoPreview)
        private val tvHeroTitle: TextView = itemView.findViewById(R.id.tvHeroTitle)
        private val tvHeroCategory: TextView = itemView.findViewById(R.id.tvHeroCategory)
        private val btnHeroOpen: MaterialButton = itemView.findViewById(R.id.btnHeroOpen)

        private var boundItem: WallpaperItem? = null
        private var heroPlayer: ExoPlayer? = null
        private var heroSurface: Surface? = null

        init {
            cardHeroRoot.cameraDistance = itemView.resources.displayMetrics.density * 4800f
        }

        fun bind(item: WallpaperItem) {
            releaseVideo()
            boundItem = item
            tvHeroTitle.text = item.title
            tvHeroCategory.text = if (!item.uploaderName.isNullOrBlank()) {
                "${item.category} • By ${item.uploaderName}"
            } else {
                item.category
            }
            loadThumbnailInto(ivHeroThumbnail, item)

            itemView.setOnClickListener { onOpenDetail(item) }
            btnHeroOpen.setOnClickListener { onOpenDetail(item) }

            if (itemView.isAttachedToWindow) {
                startLiveVideo()
            }
        }

        fun apply3DTilt(tx: Float, ty: Float) {
            cardHeroRoot.rotationY = tx * 5.5f
            cardHeroRoot.rotationX = -ty * 4.5f
        }

        fun startLiveVideo() {
            val item = boundItem ?: return
            if (!item.isVideo || heroPlayer != null) return

            tvHeroVideoPreview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    attachHeroPlayer(item, st, width, height)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    releaseVideo()
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                }
            }

            if (tvHeroVideoPreview.isAvailable) {
                tvHeroVideoPreview.surfaceTexture?.let { st ->
                    attachHeroPlayer(item, st, tvHeroVideoPreview.width, tvHeroVideoPreview.height)
                }
            }
        }

        private fun attachHeroPlayer(item: WallpaperItem, st: SurfaceTexture, viewW: Int, viewH: Int) {
            if (heroPlayer != null || boundItem?.id != item.id) return
            try {
                val surf = Surface(st)
                heroSurface = surf
                val player = ExoCacheProvider.buildPlayerFor(context, item).apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = 0f
                    setVideoSurface(surf)
                    addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            applyCenterCropMatrix(
                                tvHeroVideoPreview,
                                viewW.toFloat(),
                                viewH.toFloat(),
                                videoSize.width.toFloat(),
                                videoSize.height.toFloat()
                            )
                        }
                    })
                    setMediaItem(ExoCacheProvider.mediaItemFor(item))
                    prepare()
                    playWhenReady = true
                }
                heroPlayer = player
            } catch (_: Throwable) {
                releaseVideo()
            }
        }

        fun pauseVideo() {
            try {
                heroPlayer?.pause()
            } catch (_: Exception) {
            }
        }

        fun resumeVideo() {
            try {
                heroPlayer?.play()
            } catch (_: Exception) {
            }
        }

        fun releaseVideo() {
            try {
                heroPlayer?.setVideoSurface(null)
                heroPlayer?.stop()
                heroPlayer?.release()
            } catch (_: Exception) {
            }
            heroPlayer = null
            try {
                heroSurface?.release()
            } catch (_: Exception) {
            }
            heroSurface = null
        }
    }

    inner class GridViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumbnail: ImageView = itemView.findViewById(R.id.ivThumbnail)
        private val tvVideoPreview: TextureView = itemView.findViewById(R.id.tvVideoPreview)
        private val tvCategoryBadge: TextView = itemView.findViewById(R.id.tvCategoryBadge)
        private val tvDepthBadge: TextView = itemView.findViewById(R.id.tvDepthBadge)
        private val ivVideoBadge: ImageView = itemView.findViewById(R.id.ivVideoBadge)
        private val cbEnabled: CheckBox = itemView.findViewById(R.id.cbEnabled)
        private val tvWallpaperTitle: TextView = itemView.findViewById(R.id.tvWallpaperTitle)
        private val tvUploaderName: TextView = itemView.findViewById(R.id.tvUploaderName)
        private val btnRemoveCustom: TextView = itemView.findViewById(R.id.btnRemoveCustom)

        private var boundItem: WallpaperItem? = null
        private var previewPlayer: ExoPlayer? = null
        private var previewSurface: Surface? = null

        fun canStreamLiveVideo(): Boolean = boundItem?.isVideo == true

        fun bind(item: WallpaperItem) {
            releaseVideoPreview()
            boundItem = item

            tvWallpaperTitle.text = item.title
            tvCategoryBadge.text = item.category
            if (!item.uploaderName.isNullOrBlank()) {
                tvUploaderName.text = "By ${item.uploaderName}"
                tvUploaderName.visibility = View.VISIBLE
            } else {
                tvUploaderName.visibility = View.GONE
            }

            if (item.isVideo) {
                ivVideoBadge.visibility = View.VISIBLE
                tvDepthBadge.visibility = View.VISIBLE
                tvDepthBadge.setText(if (item.isBoomIntro) R.string.badge_boom else R.string.badge_live)
            } else {
                ivVideoBadge.visibility = View.GONE
                tvDepthBadge.visibility = View.VISIBLE
                tvDepthBadge.setText(R.string.badge_3d)
            }

            val isCustom = item.category == WallpaperItem.CAT_CUSTOM
            btnRemoveCustom.visibility = if (isCustom) View.VISIBLE else View.GONE
            btnRemoveCustom.setOnClickListener { onRemoveCustom(item) }

            val isSelected = prefs.isWallpaperSelectedFor(item.id, editingLockQueue)
            cbEnabled.setOnCheckedChangeListener(null)
            cbEnabled.isChecked = isSelected
            val card = itemView as? MaterialCardView
            if (card != null) {
                card.strokeColor = androidx.core.content.ContextCompat.getColor(
                    context,
                    if (isSelected) (if (editingLockQueue) R.color.accent_gold else R.color.accent_cyan) else R.color.divider_subtle
                )
                card.strokeWidth = if (isSelected) 3 else 1
            }
            cbEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggleChanged(item, isChecked)
            }

            itemView.setOnClickListener { onOpenDetail(item) }
            itemView.setOnLongClickListener {
                onPreviewNow(item)
                true
            }

            loadThumbnailInto(ivThumbnail, item)
        }

        fun startOrResumeLiveVideo() {
            val item = boundItem ?: return
            if (!item.isVideo) return

            val player = previewPlayer
            if (player != null) {
                try {
                    player.play()
                } catch (_: Exception) {
                }
                return
            }

            tvVideoPreview.visibility = View.VISIBLE
            tvVideoPreview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    attachPlayerToSurface(item, st, width, height)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    releaseVideoPreview()
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                }
            }

            if (tvVideoPreview.isAvailable) {
                tvVideoPreview.surfaceTexture?.let { st ->
                    attachPlayerToSurface(item, st, tvVideoPreview.width, tvVideoPreview.height)
                }
            }
        }

        private fun attachPlayerToSurface(
            item: WallpaperItem,
            st: SurfaceTexture,
            viewW: Int,
            viewH: Int
        ) {
            if (previewPlayer != null || boundItem?.id != item.id) return
            try {
                val surf = Surface(st)
                previewSurface = surf
                val player = ExoCacheProvider.buildPlayerFor(context, item).apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = 0f
                    setVideoSurface(surf)
                    addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            applyCenterCropMatrix(
                                tvVideoPreview,
                                viewW.toFloat(),
                                viewH.toFloat(),
                                videoSize.width.toFloat(),
                                videoSize.height.toFloat()
                            )
                        }
                    })
                    setMediaItem(ExoCacheProvider.mediaItemFor(item))
                    prepare()
                    playWhenReady = true
                }
                previewPlayer = player
            } catch (_: Throwable) {
                releaseVideoPreview()
            }
        }

        fun pauseVideoPreview() {
            try {
                previewPlayer?.pause()
            } catch (_: Exception) {
            }
        }

        fun releaseVideoPreview() {
            try {
                previewPlayer?.setVideoSurface(null)
                previewPlayer?.stop()
                previewPlayer?.release()
            } catch (_: Exception) {
            }
            previewPlayer = null
            try {
                previewSurface?.release()
            } catch (_: Exception) {
            }
            previewSurface = null
            tvVideoPreview.visibility = View.GONE
        }
    }

    inner class LibraryHeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvLibraryQueueCount: TextView = itemView.findViewById(R.id.tvLibraryQueueCount)
        private val chipGroupLibraryTarget: ChipGroup = itemView.findViewById(R.id.chipGroupLibraryTarget)
        private val btnLibSelectAll: MaterialButton = itemView.findViewById(R.id.btnLibSelectAll)
        private val btnLibClearAll: MaterialButton = itemView.findViewById(R.id.btnLibClearAll)
        private val switchLibraryAutoUnlock: MaterialSwitch = itemView.findViewById(R.id.switchLibraryAutoUnlock)
        private val switchLibraryAutoLock: MaterialSwitch = itemView.findViewById(R.id.switchLibraryAutoLock)
        private val switchLibraryAutoNext: MaterialSwitch = itemView.findViewById(R.id.switchLibraryAutoNext)
        private val btnLibrarySwitchNow: MaterialButton = itemView.findViewById(R.id.btnLibrarySwitchNow)
        private val btnAddCustom: MaterialButton = itemView.findViewById(R.id.btnAddCustom)

        fun bind() {
            tvLibraryQueueCount.text = libraryCallbacks.getQueueCountLabel()

            chipGroupLibraryTarget.setOnCheckedStateChangeListener(null)
            chipGroupLibraryTarget.check(if (libraryCallbacks.isLockQueueSelected()) R.id.chipLibLock else R.id.chipLibHome)
            chipGroupLibraryTarget.setOnCheckedStateChangeListener { _, checkedIds ->
                val id = checkedIds.firstOrNull() ?: R.id.chipLibHome
                libraryCallbacks.onQueueTargetChanged(id == R.id.chipLibLock)
            }

            btnLibSelectAll.setOnClickListener { libraryCallbacks.onSelectAllClicked() }
            btnLibClearAll.setOnClickListener { libraryCallbacks.onClearAllClicked() }

            switchLibraryAutoUnlock.setOnCheckedChangeListener(null)
            switchLibraryAutoUnlock.isChecked = libraryCallbacks.isAutoUnlockOn()
            switchLibraryAutoUnlock.setOnCheckedChangeListener { _, isChecked ->
                libraryCallbacks.onAutoUnlockChanged(isChecked)
            }

            switchLibraryAutoLock.setOnCheckedChangeListener(null)
            switchLibraryAutoLock.isChecked = libraryCallbacks.isAutoLockOn()
            switchLibraryAutoLock.setOnCheckedChangeListener { _, isChecked ->
                libraryCallbacks.onAutoLockChanged(isChecked)
            }

            switchLibraryAutoNext.setOnCheckedChangeListener(null)
            switchLibraryAutoNext.isChecked = libraryCallbacks.isAutoNextOn()
            switchLibraryAutoNext.setOnCheckedChangeListener { _, isChecked ->
                libraryCallbacks.onAutoNextChanged(isChecked)
            }

            btnLibrarySwitchNow.setOnClickListener { libraryCallbacks.onSwitchNextClicked() }
            btnAddCustom.setOnClickListener { libraryCallbacks.onImportMediaClicked() }
        }
    }

    companion object {
        private const val VIEW_TYPE_HERO = 0
        private const val VIEW_TYPE_GRID = 1
        private const val VIEW_TYPE_LIBRARY_HEADER = 2
        // Limit to 1 live grid decoder (+1 Hero = max 2 concurrent) so scrolling never lags the phone
        private const val MAX_ACTIVE_GRID_PLAYERS = 1
    }
}
