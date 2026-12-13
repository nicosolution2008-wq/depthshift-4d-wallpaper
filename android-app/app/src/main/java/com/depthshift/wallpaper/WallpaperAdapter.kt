package com.depthshift.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class WallpaperAdapter(
    private val context: Context,
    private val prefs: WallpaperPrefs,
    private val onOpenDetail: (WallpaperItem) -> Unit,
    private val onToggleChanged: (WallpaperItem, Boolean) -> Unit,
    private val onRemoveCustom: (WallpaperItem) -> Unit,
    private val onPreviewNow: (WallpaperItem) -> Unit
) : RecyclerView.Adapter<WallpaperAdapter.WallpaperViewHolder>() {

    private val items = mutableListOf<WallpaperItem>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)

    private val thumbCache = object : LruCache<String, Bitmap>(24) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun submitList(newItems: List<WallpaperItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun release() {
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            thumbCache.evictAll()
        } catch (_: Exception) {
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WallpaperViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_wallpaper, parent, false)
        return WallpaperViewHolder(view)
    }

    override fun onBindViewHolder(holder: WallpaperViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item)
    }

    override fun getItemCount(): Int = items.size

    inner class WallpaperViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumbnail: ImageView = itemView.findViewById(R.id.ivThumbnail)
        private val tvCategoryBadge: TextView = itemView.findViewById(R.id.tvCategoryBadge)
        private val tvDepthBadge: TextView = itemView.findViewById(R.id.tvDepthBadge)
        private val ivVideoBadge: ImageView = itemView.findViewById(R.id.ivVideoBadge)
        private val cbEnabled: CheckBox = itemView.findViewById(R.id.cbEnabled)
        private val tvWallpaperTitle: TextView = itemView.findViewById(R.id.tvWallpaperTitle)
        private val btnRemoveCustom: TextView = itemView.findViewById(R.id.btnRemoveCustom)

        fun bind(item: WallpaperItem) {
            tvWallpaperTitle.text = item.title
            tvCategoryBadge.text = item.category

            if (item.mediaType == MediaType.CUSTOM_VIDEO) {
                tvDepthBadge.visibility = View.GONE
                ivVideoBadge.visibility = View.VISIBLE
            } else {
                ivVideoBadge.visibility = View.GONE
                tvDepthBadge.visibility = View.VISIBLE
                tvDepthBadge.setText(
                    if (item.foregroundPath != null) R.string.badge_4d else R.string.badge_3d
                )
            }

            val isCustom = item.category == WallpaperItem.CAT_CUSTOM
            btnRemoveCustom.visibility = if (isCustom) View.VISIBLE else View.GONE
            btnRemoveCustom.setOnClickListener {
                onRemoveCustom(item)
            }

            cbEnabled.setOnCheckedChangeListener(null)
            cbEnabled.isChecked = prefs.isWallpaperEnabled(item.id)
            cbEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggleChanged(item, isChecked)
            }

            // Tap card -> Open Full-Screen Live 4D Preview
            itemView.setOnClickListener {
                onOpenDetail(item)
            }

            // Long-press card -> Instant Apply
            itemView.setOnLongClickListener {
                onPreviewNow(item)
                true
            }

            ivThumbnail.tag = item.id
            val cached = thumbCache.get(item.id)
            if (cached != null && !cached.isRecycled) {
                ivThumbnail.setImageBitmap(cached)
            } else {
                ivThumbnail.setImageResource(R.drawable.ic_wallpaper_preview)
                executor.execute {
                    val bmp = WallpaperRepository.decodeThumbnail(context, item)
                    if (bmp != null) {
                        thumbCache.put(item.id, bmp)
                        mainHandler.post {
                            if (ivThumbnail.tag == item.id && !bmp.isRecycled) {
                                ivThumbnail.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }
    }
}
