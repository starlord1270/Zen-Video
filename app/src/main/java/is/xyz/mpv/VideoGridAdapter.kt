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
import android.widget.ProgressBar

class VideoGridAdapter(
    private var videoList: List<VideoItem>,
    private val onVideoClick: (VideoItem) -> Unit,
    private val onVideoLongClick: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoGridAdapter.VideoViewHolder>() {

    private val adapterScope = CoroutineScope(Dispatchers.Main + Job())

    class VideoViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val thumbnailImage: ImageView = itemView.findViewById(R.id.thumbnailImage)
        val durationText: TextView = itemView.findViewById(R.id.durationText)
        val titleText: TextView = itemView.findViewById(R.id.titleText)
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

        val detailsStr = listOfNotNull(
            video.getResolutionString().ifEmpty { null },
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
        holder.thumbnailImage.setImageResource(R.drawable.ic_file_open_48dp)
        holder.thumbnailJob?.cancel()

        // Load thumbnail asynchronously
        holder.thumbnailJob = adapterScope.launch {
            val bitmap = loadThumbnail(holder.itemView.context, video)
            if (bitmap != null) {
                holder.thumbnailImage.setImageBitmap(bitmap)
            }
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
