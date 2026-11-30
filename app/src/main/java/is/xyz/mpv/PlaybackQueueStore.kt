package `is`.xyz.mpv

data class QueueEntry(
    val filepath: String,
    val title: String,
    val durationText: String
)

/**
 * In-memory queue handoff between the video grid and [MPVActivity] so large
 * folder queues avoid Intent Binder transaction size limits.
 */
object PlaybackQueueStore {
    var items: List<QueueEntry> = emptyList()
        private set
    var startIndex: Int = 0
        private set

    fun setQueue(entries: List<QueueEntry>, index: Int) {
        items = entries
        startIndex = index.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    }

    fun clear() {
        items = emptyList()
        startIndex = 0
    }
}
