package `is`.xyz.mpv

import `is`.xyz.mpv.models.VideoItem
import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.provider.MediaStore

import android.content.Context
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView

class VideoGridAdapter(
    private var videoList: List<VideoItem>,
    private val onVideoClick: (VideoItem) -> Unit,
    private val onVideoLongClick: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoGridAdapter.VideoViewHolder>() {

    private val adapterScope = CoroutineScope(Dispatchers.Main + Job())
    private val selectedKeys = LinkedHashSet<String>()
    var isSelectionMode: Boolean = false
        private set

    class VideoViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val videoCard: MaterialCardView = itemView.findViewById(R.id.videoCard)
        val thumbnailImage: ImageView = itemView.findViewById(R.id.thumbnailImage)
        val selectionTintOverlay: View = itemView.findViewById(R.id.selectionTintOverlay)
        val selectionCheckBadge: FrameLayout = itemView.findViewById(R.id.selectionCheckBadge)
        val selectionCheckIcon: ImageView = itemView.findViewById(R.id.selectionCheckIcon)
        val durationText: TextView = itemView.findViewById(R.id.durationText)
        val titleText: TextView = itemView.findViewById(R.id.titleText)
        val resolutionBadge: TextView = itemView.findViewById(R.id.resolutionBadge)
        val detailsText: TextView = itemView.findViewById(R.id.detailsText)
        val videoProgressBar: ProgressBar = itemView.findViewById(R.id.videoProgressBar)
        var thumbnailJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_video_grid, parent, false)
        return VideoViewHolder(view)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        val video = videoList[position]

        holder.titleText.text = video.title
        holder.durationText.text = video.getFormattedDuration()

        val qualityLabel = video.getQualityBadge()
        if (qualityLabel.isNotEmpty()) {
            holder.resolutionBadge.text = qualityLabel
            holder.resolutionBadge.visibility = View.VISIBLE
        } else {
            holder.resolutionBadge.visibility = View.GONE
        }

        val detailsStr = listOfNotNull(
            video.getFormattedSize().ifEmpty { null },
            video.folderName
        ).joinToString(" • ")

        holder.detailsText.text = detailsStr

        // Watch progress bar calculation
        val prefs = holder.itemView.context.getSharedPreferences("watch_later_positions", Context.MODE_PRIVATE)
        val savedPosMs = prefs.getLong(video.filepath, 0L)

        if (savedPosMs > 2000L && video.durationMs > 0L) {
            val pct = ((savedPosMs.toDouble() / video.durationMs) * 100).toInt()
            if (pct in 1..98) {
                holder.videoProgressBar.progress = pct
                holder.videoProgressBar.visibility = View.VISIBLE
            } else {
                holder.videoProgressBar.visibility = View.GONE
            }
        } else {
            holder.videoProgressBar.visibility = View.GONE
        }

        // Reset thumbnail image placeholder
        holder.thumbnailImage.scaleType = ImageView.ScaleType.CENTER_INSIDE
        holder.thumbnailImage.alpha = 0.35f
        holder.thumbnailImage.setImageResource(R.drawable.ic_file_open_48dp)
        holder.thumbnailJob?.cancel()

        // Load thumbnail asynchronously
        holder.thumbnailJob = adapterScope.launch {
            val bitmap = loadThumbnail(holder.itemView.context, video)
            if (bitmap != null) {
                holder.thumbnailImage.scaleType = ImageView.ScaleType.CENTER_CROP
                holder.thumbnailImage.alpha = 1.0f
                holder.thumbnailImage.setImageBitmap(bitmap)
            }
        }

        // Selection visuals
        val ctx = holder.itemView.context
        val selected = isSelectionMode && video.selectionKey() in selectedKeys
        if (isSelectionMode) {
            holder.selectionCheckBadge.visibility = View.VISIBLE
            if (selected) {
                holder.selectionCheckBadge.setBackgroundResource(R.drawable.bg_selection_check_on)
                holder.selectionCheckIcon.visibility = View.VISIBLE
                holder.selectionTintOverlay.visibility = View.VISIBLE
                holder.videoCard.strokeWidth = Utils.convertDp(ctx, 2f)
                holder.videoCard.strokeColor = ContextCompat.getColor(ctx, R.color.text_primary)
            } else {
                holder.selectionCheckBadge.setBackgroundResource(R.drawable.bg_selection_check_off)
                holder.selectionCheckIcon.visibility = View.GONE
                holder.selectionTintOverlay.visibility = View.GONE
                holder.videoCard.strokeWidth = Utils.convertDp(ctx, 1f)
                holder.videoCard.strokeColor = ContextCompat.getColor(ctx, R.color.gunmetal_card_stroke)
            }
        } else {
            holder.selectionCheckBadge.visibility = View.GONE
            holder.selectionTintOverlay.visibility = View.GONE
            holder.videoCard.strokeWidth = Utils.convertDp(ctx, 1f)
            holder.videoCard.strokeColor = ContextCompat.getColor(ctx, R.color.gunmetal_card_stroke)
        }

        holder.itemView.setOnClickListener {
            onVideoClick(video)
        }

        holder.itemView.setOnLongClickListener {
            onVideoLongClick(video)
            true
        }
    }

    override fun getItemCount(): Int = videoList.size

    fun updateData(newList: List<VideoItem>) {
        videoList = newList
        notifyDataSetChanged()
    }

    fun toggleSelection(video: VideoItem): Int {
        val wasSelectionMode = isSelectionMode
        val key = video.selectionKey()
        if (key in selectedKeys) {
            selectedKeys.remove(key)
        } else {
            selectedKeys.add(key)
        }
        isSelectionMode = selectedKeys.isNotEmpty()
        if (wasSelectionMode != isSelectionMode) {
            notifyDataSetChanged()
        } else {
            val idx = videoList.indexOfFirst { it.selectionKey() == key }
            if (idx >= 0) notifyItemChanged(idx) else notifyDataSetChanged()
        }
        return selectedKeys.size
    }

    fun toggleSelectAll(visibleVideos: List<VideoItem>): Int {
        if (visibleVideos.isEmpty()) return selectedKeys.size
        val allVisibleSelected = visibleVideos.all { it.selectionKey() in selectedKeys }
        if (allVisibleSelected) {
            for (video in visibleVideos) {
                selectedKeys.remove(video.selectionKey())
            }
        } else {
            for (video in visibleVideos) {
                selectedKeys.add(video.selectionKey())
            }
        }
        isSelectionMode = selectedKeys.isNotEmpty()
        notifyDataSetChanged()
        return selectedKeys.size
    }

    fun clearSelection() {
        if (!isSelectionMode && selectedKeys.isEmpty()) return
        selectedKeys.clear()
        isSelectionMode = false
        notifyDataSetChanged()
    }

    fun getSelectedVideos(sourceList: List<VideoItem>): List<VideoItem> {
        if (selectedKeys.isEmpty()) return emptyList()
        val byKey = sourceList.associateBy { it.selectionKey() }
        return selectedKeys.mapNotNull { byKey[it] }
    }

    fun getSelectedCount(): Int = selectedKeys.size

    private fun VideoItem.selectionKey(): String = "$id|$filepath"

    private suspend fun loadThumbnail(context: android.content.Context, video: VideoItem): Bitmap? {
        return withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(video.uri, Size(320, 240), null)
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Video.Thumbnails.getThumbnail(
                        context.contentResolver,
                        video.id,
                        MediaStore.Video.Thumbnails.MINI_KIND,
                        null
                    )
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}
