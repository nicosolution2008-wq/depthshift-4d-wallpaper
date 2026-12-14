package com.depthshift.wallpaper

import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class ReelsActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: WallpaperPrefs
    private lateinit var profilePrefs: ProfilePrefs
    private lateinit var rvReels: RecyclerView
    private lateinit var reelsAdapter: ReelsAdapter
    private val snapHelper = PagerSnapHelper()
    private var currentSnapPos = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reels)

        prefs = WallpaperPrefs(this)
        profilePrefs = ProfilePrefs(this)

        findViewById<MaterialButton>(R.id.btnReelsBack).setOnClickListener { finish() }

        val all = WallpaperRepository.loadAllWallpapers(this, prefs)
        val uploaded = all.filter { it.category == WallpaperItem.CAT_CUSTOM || !it.uploaderName.isNullOrBlank() }
        val feedItems = if (uploaded.isNotEmpty()) uploaded else all

        val tvReelsEmpty: TextView = findViewById(R.id.tvReelsEmpty)
        tvReelsEmpty.visibility = if (feedItems.isEmpty()) View.VISIBLE else View.GONE

        rvReels = findViewById(R.id.rvReels)
        val lm = LinearLayoutManager(this, RecyclerView.VERTICAL, false)
        rvReels.layoutManager = lm
        snapHelper.attachToRecyclerView(rvReels)

        reelsAdapter = ReelsAdapter(feedItems)
        rvReels.adapter = reelsAdapter

        rvReels.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val snapView = snapHelper.findSnapView(lm) ?: return
                    val pos = lm.getPosition(snapView)
                    if (pos != currentSnapPos && pos in feedItems.indices) {
                        currentSnapPos = pos
                        reelsAdapter.playOnlyPosition(pos)
                    }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reelsAdapter.playOnlyPosition(currentSnapPos)
    }

    override fun onPause() {
        reelsAdapter.pauseCurrent()
        super.onPause()
    }

    override fun onDestroy() {
        uiScope.cancel()
        reelsAdapter.releaseAll()
        super.onDestroy()
    }

    private fun openCommentsSheet(item: WallpaperItem, onCountChanged: (Int) -> Unit) {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_comments, null)
        dialog.setContentView(sheetView)

        val tvTitle: TextView = sheetView.findViewById(R.id.tvSheetCommentsTitle)
        val tvEmpty: TextView = sheetView.findViewById(R.id.tvCommentsEmpty)
        val rvComments: RecyclerView = sheetView.findViewById(R.id.rvComments)
        val etInput: EditText = sheetView.findViewById(R.id.etCommentInput)
        val btnSend: MaterialButton = sheetView.findViewById(R.id.btnSendComment)

        val commentAdapter = CommentListAdapter()
        rvComments.layoutManager = LinearLayoutManager(this)
        rvComments.adapter = commentAdapter

        fun renderComments(list: List<WallpaperComment>) {
            commentAdapter.submit(list)
            tvTitle.text = "${getString(R.string.comments_title)} (${list.size})"
            tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            onCountChanged(list.size)
        }

        renderComments(CommentsStore.getLocalComments(this, item.id))

        val serverUrl = profilePrefs.getCommunityServerUrl()
        if (serverUrl.startsWith("http")) {
            uiScope.launch {
                val merged = withContext(Dispatchers.IO) {
                    CommentsStore.fetchAndMergeServerComments(this@ReelsActivity, serverUrl, item.id)
                }
                renderComments(merged)
            }
        }

        btnSend.setOnClickListener {
            val text = etInput.text.toString().trim()
            if (text.isEmpty()) return@setOnClickListener
            val author = profilePrefs.getUserName().ifBlank { "Creator" }
            val updated = CommentsStore.addLocalComment(this, item.id, author, text)
            etInput.setText("")
            renderComments(updated)

            if (serverUrl.startsWith("http")) {
                uiScope.launch(Dispatchers.IO) {
                    CommentsStore.postCommentToServer(serverUrl, item.id, author, text)
                }
            }
        }

        dialog.show()
    }

    private class CommentListAdapter : RecyclerView.Adapter<CommentListAdapter.VH>() {
        private val items = mutableListOf<WallpaperComment>()

        fun submit(newItems: List<WallpaperComment>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_comment, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = items[position]
            holder.tvAuthor.text = "@${c.authorName}"
            holder.tvText.text = c.text
        }

        override fun getItemCount(): Int = items.size

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvAuthor: TextView = v.findViewById(R.id.tvCommentAuthor)
            val tvText: TextView = v.findViewById(R.id.tvCommentText)
        }
    }

    inner class ReelsAdapter(
        private val items: List<WallpaperItem>
    ) : RecyclerView.Adapter<ReelsAdapter.ReelViewHolder>() {

        private val mainHandler = Handler(Looper.getMainLooper())
        private val executor = Executors.newSingleThreadExecutor()
        private val holders = mutableMapOf<Int, ReelViewHolder>()
        private var activePosition = 0

        fun playOnlyPosition(pos: Int) {
            activePosition = pos
            holders.forEach { (idx, h) ->
                if (idx == pos) h.startVideo() else h.stopVideo()
            }
        }

        fun pauseCurrent() {
            holders[activePosition]?.pauseVideo()
        }

        fun releaseAll() {
            holders.values.forEach { it.stopVideo() }
            holders.clear()
            try {
                executor.shutdownNow()
            } catch (_: Exception) {
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReelViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_reel, parent, false)
            return ReelViewHolder(view)
        }

        override fun onBindViewHolder(holder: ReelViewHolder, position: Int) {
            holders[position] = holder
            holder.bind(items[position], position == activePosition)
        }

        override fun onViewRecycled(holder: ReelViewHolder) {
            super.onViewRecycled(holder)
            holder.stopVideo()
        }

        override fun getItemCount(): Int = items.size

        inner class ReelViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val ivReelThumb: ImageView = itemView.findViewById(R.id.ivReelThumb)
            private val tvReelVideo: TextureView = itemView.findViewById(R.id.tvReelVideo)
            private val ivReelCreatorAvatar: ImageView = itemView.findViewById(R.id.ivReelCreatorAvatar)
            private val tvReelCreatorName: TextView = itemView.findViewById(R.id.tvReelCreatorName)
            private val tvReelTitle: TextView = itemView.findViewById(R.id.tvReelTitle)
            private val tvReelMeta: TextView = itemView.findViewById(R.id.tvReelMeta)
            private val btnReelComments: View = itemView.findViewById(R.id.btnReelComments)
            private val tvReelCommentCount: TextView = itemView.findViewById(R.id.tvReelCommentCount)
            private val btnReelSetWallpaper: MaterialButton = itemView.findViewById(R.id.btnReelSetWallpaper)

            private var boundItem: WallpaperItem? = null
            private var player: ExoPlayer? = null
            private var surface: Surface? = null

            fun bind(item: WallpaperItem, shouldPlay: Boolean) {
                stopVideo()
                boundItem = item

                val creator = item.uploaderName?.takeIf { it.isNotBlank() }
                    ?: if (item.category == WallpaperItem.CAT_CUSTOM) {
                        profilePrefs.getUserName().ifBlank { "DepthShift Creator" }
                    } else {
                        "DepthShift Studio"
                    }
                tvReelCreatorName.text = "@$creator"
                tvReelTitle.text = item.title
                tvReelMeta.text = if (item.isVideo) "${item.category} • 4D SHORT" else "${item.category} • HD"
                tvReelCommentCount.text = CommentsStore.getCommentCount(this@ReelsActivity, item.id).toString()

                if (!item.uploaderAvatarUrl.isNullOrBlank()) {
                    ivReelCreatorAvatar.load(item.uploaderAvatarUrl) {
                        placeholder(R.drawable.ic_person_avatar)
                        error(R.drawable.ic_person_avatar)
                    }
                } else if (item.uploaderName == profilePrefs.getUserName() || item.category == WallpaperItem.CAT_CUSTOM) {
                    val localAvatar = profilePrefs.getAvatarFile()
                    if (localAvatar.exists() && localAvatar.length() > 500L) {
                        try {
                            val bmp = BitmapFactory.decodeFile(localAvatar.absolutePath)
                            if (bmp != null) ivReelCreatorAvatar.setImageBitmap(bmp)
                        } catch (_: Exception) {
                            ivReelCreatorAvatar.setImageResource(R.drawable.ic_person_avatar)
                        }
                    } else {
                        ivReelCreatorAvatar.setImageResource(R.drawable.ic_person_avatar)
                    }
                } else {
                    ivReelCreatorAvatar.setImageResource(R.drawable.ic_person_avatar)
                }

                ivReelThumb.tag = item.id
                ivReelThumb.setImageResource(R.drawable.ic_wallpaper_preview)
                executor.execute {
                    val bmp = WallpaperRepository.decodeThumbnail(this@ReelsActivity, item)
                    if (bmp != null) {
                        mainHandler.post {
                            if (ivReelThumb.tag == item.id && !bmp.isRecycled) {
                                ivReelThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }

                btnReelComments.setOnClickListener {
                    openCommentsSheet(item) { newCount ->
                        tvReelCommentCount.text = newCount.toString()
                    }
                }

                btnReelSetWallpaper.setOnClickListener {
                    WallpaperApplyHelper.applyWithChoice(
                        activity = this@ReelsActivity,
                        prefs = prefs,
                        item = item
                    )
                }

                if (shouldPlay && item.isVideo) {
                    startVideo()
                }
            }

            fun startVideo() {
                val item = boundItem ?: return
                if (!item.isVideo) return
                if (player != null) {
                    try {
                        player?.play()
                    } catch (_: Exception) {
                    }
                    return
                }

                tvReelVideo.visibility = View.VISIBLE
                tvReelVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        attach(item, st, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        stopVideo()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                    }
                }

                if (tvReelVideo.isAvailable) {
                    tvReelVideo.surfaceTexture?.let { st ->
                        attach(item, st, tvReelVideo.width, tvReelVideo.height)
                    }
                }
            }

            private fun attach(item: WallpaperItem, st: SurfaceTexture, viewW: Int, viewH: Int) {
                if (player != null || boundItem?.id != item.id) return
                try {
                    val surf = Surface(st)
                    surface = surf
                    player = ExoCacheProvider.buildPlayerFor(this@ReelsActivity, item).apply {
                        repeatMode = Player.REPEAT_MODE_ONE
                        volume = 0f
                        setVideoSurface(surf)
                        addListener(object : Player.Listener {
                            override fun onVideoSizeChanged(videoSize: VideoSize) {
                                if (viewW > 0 && viewH > 0 && videoSize.width > 0 && videoSize.height > 0) {
                                    val viewRatio = viewW.toFloat() / viewH.toFloat()
                                    val vidRatio = videoSize.width.toFloat() / videoSize.height.toFloat()
                                    val sx = if (vidRatio > viewRatio) vidRatio / viewRatio else 1f
                                    val sy = if (vidRatio > viewRatio) 1f else viewRatio / vidRatio
                                    val m = Matrix()
                                    m.setScale(sx, sy, viewW / 2f, viewH / 2f)
                                    tvReelVideo.setTransform(m)
                                }
                            }
                        })
                        setMediaItem(ExoCacheProvider.mediaItemFor(item))
                        prepare()
                        playWhenReady = true
                    }
                } catch (_: Throwable) {
                    stopVideo()
                }
            }

            fun pauseVideo() {
                try {
                    player?.pause()
                } catch (_: Exception) {
                }
            }

            fun stopVideo() {
                try {
                    player?.setVideoSurface(null)
                    player?.stop()
                    player?.release()
                } catch (_: Exception) {
                }
                player = null
                try {
                    surface?.release()
                } catch (_: Exception) {
                }
                surface = null
                tvReelVideo.visibility = View.GONE
            }
        }
    }
}
