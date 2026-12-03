package `is`.xyz.mpv.data

import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.models.VideoItem
import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

class VideoRepository(private val context: Context) {

    companion object {
        private const val TAG = "VideoRepository"

        private val STANDARD_MEDIA_ROOTS = setOf(
            "dcim", "pictures", "movies", "download", "downloads", "music", "android"
        )

        private val GENERIC_LEAF_DIRS = setOf(
            "video", "videos", "audio", "download", "downloads",
            "sent", "media", "files", "private", "output"
        )

        private val STORAGE_ROOT_PREFIX_REGEX = Regex(
            "^/(?:storage/(?:emulated/\\d+|[^/]+)|mnt/(?:media_rw/[^/]+|sdcard)|sdcard)/+"
        )

        private val VIDEO_EXTENSIONS = setOf(
            "264", "265", "266", "3g2", "3gp", "3gp2", "3gpp", "3gpp2",
            "asf", "av1", "avc", "avf", "avi", "divx", "dv", "evo", "evob",
            "f4v", "flc", "fli", "flic", "flv", "h264", "h265", "h266",
            "hdmov", "hdv", "hevc", "lrv", "m1v", "m2t", "m2ts", "m2v",
            "m4v", "mk3d", "mkv", "mj2", "mov", "mp2", "mp2v", "mp4", "mp4v",
            "mpe", "mpeg", "mpeg2", "mpeg4", "mpg", "mpg4", "mpv", "mpv2",
            "mts", "mtv", "mxf", "nsv", "nut", "ogm", "ogv", "qt", "rm",
            "rmvb", "rv", "tod", "trp", "ts", "vob", "vro", "vvc", "webm",
            "wm", "wmv", "wtv", "x264", "x265", "xvid", "y4m", "yuv"
        )
    }

    private data class RawVideoEntry(
        val item: VideoItem,
        val relativeFolder: String
    )

    suspend fun getAllVideos(): List<VideoItem> = withContext(Dispatchers.IO) {
        val storageRoots = collectStorageRoots()
        val entries = queryMediaStoreEntries(storageRoots)
        val resolved = resolveFolderNames(entries)
        Log.d(
            TAG,
            "getAllVideos: count=${resolved.size}, folders=${resolved.map { it.folderName }.distinct().size}"
        )
        resolved
    }

    private fun queryMediaStoreEntries(storageRoots: List<File>): List<RawVideoEntry> {
        val entries = mutableListOf<RawVideoEntry>()

        val projectionList = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Video.Media.RELATIVE_PATH)
        }
        val projection = projectionList.toTypedArray()

        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dataColumn = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val durationColumn = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val sizeColumn = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val widthColumn = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightColumn = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val dateColumn = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                val bucketColumn = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val relPathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val name = cursor.getString(nameColumn) ?: "Video"
                    val path = if (dataColumn >= 0) cursor.getString(dataColumn) ?: "" else ""
                    val duration = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0L
                    val size = if (sizeColumn >= 0) cursor.getLong(sizeColumn) else 0L
                    val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
                    val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0
                    val dateModified = if (dateColumn >= 0) cursor.getLong(dateColumn) else 0L
                    val bucketName = if (bucketColumn >= 0) cursor.getString(bucketColumn) ?: "General" else "General"
                    val relPathRaw = if (relPathColumn >= 0) cursor.getString(relPathColumn) else null

                    val relativeFolder = extractRelativeFolder(
                        relativePathRaw = relPathRaw,
                        filePath = path,
                        storageRoots = storageRoots
                    )

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id
                    )

                    entries.add(
                        RawVideoEntry(
                            item = VideoItem(
                                id = id,
                                title = name,
                                filepath = if (path.isNotEmpty()) path else contentUri.toString(),
                                uri = contentUri,
                                durationMs = duration,
                                sizeBytes = size,
                                width = width,
                                height = height,
                                dateModified = dateModified,
                                folderName = bucketName
                            ),
                            relativeFolder = relativeFolder
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed querying MediaStore videos", e)
        }

        return entries
    }

    suspend fun scanStorageAndGetVideos(onProgress: (Int) -> Unit): List<VideoItem> = withContext(Dispatchers.IO) {
        var lastReportedProgress = 0
        fun reportProgress(pct: Int) {
            val clamped = pct.coerceIn(0, 100)
            if (clamped > lastReportedProgress) {
                lastReportedProgress = clamped
                onProgress(clamped)
            }
        }

        onProgress(0)

        val storageRoots = collectStorageRoots()
        val existingVideos = queryMediaStoreEntries(storageRoots)
        val existingPaths = HashSet<String>(existingVideos.size * 2)
        for (entry in existingVideos) {
            val filepath = entry.item.filepath
            if (!filepath.startsWith("content://")) {
                existingPaths.add(filepath)
                safeCanonicalPath(File(filepath))?.let { existingPaths.add(it) }
            }
        }
        reportProgress(5)

        val topLevelDirs = mutableListOf<File>()
        val discoveredFiles = mutableListOf<File>()
        val visitedDirs = HashSet<String>()

        for (root in storageRoots) {
            safeCanonicalPath(root)?.let { visitedDirs.add(it) }
            val children = try {
                root.listFiles()
            } catch (_: SecurityException) {
                null
            } ?: continue

            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!isRestrictedAndroidDir(child)) {
                        topLevelDirs.add(child)
                    }
                } else if (child.isFile && child.length() > 0 && isVideoFile(child)) {
                    discoveredFiles.add(child)
                }
            }
        }

        if (topLevelDirs.isNotEmpty()) {
            val totalBranches = topLevelDirs.size
            for ((index, branchDir) in topLevelDirs.withIndex()) {
                val sliceStart = 5.0 + (60.0 * index / totalBranches)
                val sliceEnd = 5.0 + (60.0 * (index + 1) / totalBranches)

                val queue = ArrayDeque<File>()
                val branchCanon = safeCanonicalPath(branchDir) ?: branchDir.absolutePath
                if (visitedDirs.add(branchCanon)) {
                    queue.addLast(branchDir)
                }

                var processedInBranch = 0
                var totalInBranch = queue.size.coerceAtLeast(1)

                while (queue.isNotEmpty()) {
                    val currentDir = queue.removeFirst()
                    processedInBranch++

                    if (currentDir.canRead()) {
                        val entries = try {
                            currentDir.listFiles()
                        } catch (_: SecurityException) {
                            null
                        }

                        if (entries != null) {
                            for (entry in entries) {
                                if (entry.name.startsWith(".")) continue
                                if (entry.isDirectory) {
                                    if (!isRestrictedAndroidDir(entry)) {
                                        val entryCanon = safeCanonicalPath(entry) ?: entry.absolutePath
                                        if (visitedDirs.add(entryCanon)) {
                                            queue.addLast(entry)
                                            totalInBranch++
                                        }
                                    }
                                } else if (entry.isFile && entry.length() > 0 && isVideoFile(entry)) {
                                    discoveredFiles.add(entry)
                                }
                            }
                        }
                    }

                    val branchFraction = (processedInBranch.toDouble() / totalInBranch).coerceIn(0.0, 1.0)
                    val pct = (sliceStart + (sliceEnd - sliceStart) * branchFraction).toInt()
                    reportProgress(pct.coerceIn(5, 65))
                }

                reportProgress(sliceEnd.toInt().coerceIn(5, 65))
            }
        }
        reportProgress(65)

        val newFiles = discoveredFiles.filter { file ->
            val absPath = file.absolutePath
            val canonPath = safeCanonicalPath(file)
            absPath !in existingPaths && (canonPath == null || canonPath !in existingPaths)
        }

        if (newFiles.isNotEmpty()) {
            val totalNew = newFiles.size
            val completedCount = AtomicInteger(0)
            val batches = newFiles.chunked(40)
            for (batch in batches) {
                val paths = batch.map { it.absolutePath }.toTypedArray()
                scanBatchWithMediaScanner(paths) {
                    val done = completedCount.incrementAndGet()
                    val pct = 65 + (25.0 * done / totalNew).toInt()
                    reportProgress(pct.coerceIn(65, 90))
                }
            }
        }
        reportProgress(90)

        val refreshedEntries = queryMediaStoreEntries(storageRoots)
        val refreshedPaths = HashSet<String>(refreshedEntries.size * 2)
        for (entry in refreshedEntries) {
            val filepath = entry.item.filepath
            if (!filepath.startsWith("content://")) {
                refreshedPaths.add(filepath)
                safeCanonicalPath(File(filepath))?.let { refreshedPaths.add(it) }
            }
        }
        reportProgress(95)

        val unindexedEntries = mutableListOf<RawVideoEntry>()
        var metadataReads = 0
        for (file in discoveredFiles) {
            val absPath = file.absolutePath
            val canonPath = safeCanonicalPath(file)
            if (absPath !in refreshedPaths && (canonPath == null || canonPath !in refreshedPaths)) {
                var durationMs = 0L
                var width = 0
                var height = 0
                if (metadataReads < 15) {
                    metadataReads++
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(absPath)
                        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull() ?: 0
                        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull() ?: 0
                    } catch (_: Exception) {
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                }

                val relFolder = extractRelativeFolder(
                    relativePathRaw = null,
                    filePath = absPath,
                    storageRoots = storageRoots
                )
                unindexedEntries.add(
                    RawVideoEntry(
                        item = VideoItem(
                            id = -absPath.hashCode().toLong(),
                            title = file.name,
                            filepath = absPath,
                            uri = Uri.fromFile(file),
                            durationMs = durationMs,
                            sizeBytes = file.length(),
                            width = width,
                            height = height,
                            dateModified = file.lastModified() / 1000L,
                            folderName = file.parentFile?.name ?: "General"
                        ),
                        relativeFolder = relFolder
                    )
                )
            }
        }

        val combinedEntries = if (unindexedEntries.isEmpty()) {
            refreshedEntries
        } else {
            (refreshedEntries + unindexedEntries).sortedByDescending { it.item.dateModified }
        }
        val finalVideos = resolveFolderNames(combinedEntries)

        Log.d(
            TAG,
            "scanStorageAndGetVideos: roots=${storageRoots.size}, discovered=${discoveredFiles.size}, " +
                "new=${newFiles.size}, unindexed=${unindexedEntries.size}, total=${finalVideos.size}"
        )

        reportProgress(100)
        finalVideos
    }

    private fun extractRelativeFolder(
        relativePathRaw: String?,
        filePath: String,
        storageRoots: List<File>
    ): String {
        val fromRelativeColumn = relativePathRaw
            ?.trim()
            ?.trim('/')
            ?.takeIf { it.isNotEmpty() }
        if (fromRelativeColumn != null) {
            return fromRelativeColumn
        }

        val parentPath = File(filePath).parentFile?.absolutePath ?: return ""
        val normalizedParent = parentPath.replace('\\', '/')

        for (root in storageRoots) {
            val rootPath = root.absolutePath.trimEnd('/')
            if (normalizedParent == rootPath) {
                return ""
            }
            if (normalizedParent.startsWith("$rootPath/")) {
                return normalizedParent.substring(rootPath.length + 1).trim('/')
            }
        }

        val stripped = STORAGE_ROOT_PREFIX_REGEX.replaceFirst(normalizedParent, "").trim('/')
        if (stripped != normalizedParent.trim('/')) {
            return stripped
        }

        return File(filePath).parentFile?.name ?: ""
    }

    private fun deriveFolderLabel(relativeFolder: String, fallbackBucket: String): String {
        val segments = relativeFolder.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) {
            return fallbackBucket.ifBlank { "General" }
        }
        if (segments.size == 1) {
            return segments[0]
        }

        val first = segments.first()
        val parent = segments[segments.size - 2]
        val leaf = segments.last()

        val isStandardRoot = first.lowercase(Locale.ROOT) in STANDARD_MEDIA_ROOTS
        if (!isStandardRoot) {
            return if (segments.size == 2 && leaf.contains(first, ignoreCase = true)) {
                leaf
            } else {
                "$parent/$leaf"
            }
        }

        val isGenericLeaf = leaf.lowercase(Locale.ROOT) in GENERIC_LEAF_DIRS
        return if (segments.size == 2 && !isGenericLeaf) {
            leaf
        } else {
            "$parent/$leaf"
        }
    }

    private fun resolveFolderNames(entries: List<RawVideoEntry>): List<VideoItem> {
        if (entries.isEmpty()) return emptyList()

        val candidates = entries.map { entry ->
            deriveFolderLabel(entry.relativeFolder, entry.item.folderName)
        }.toMutableList()

        // Disambiguate any label shared across different relative folder paths
        val labelToFolders = HashMap<String, MutableSet<String>>()
        for (i in entries.indices) {
            val relKey = entries[i].relativeFolder.ifEmpty { entries[i].item.folderName }
            labelToFolders.getOrPut(candidates[i]) { HashSet() }.add(relKey)
        }

        for (i in entries.indices) {
            val label = candidates[i]
            if ((labelToFolders[label]?.size ?: 0) > 1) {
                val rel = entries[i].relativeFolder
                if (rel.isNotEmpty()) {
                    candidates[i] = rel
                }
            }
        }

        return entries.mapIndexed { index, entry ->
            val resolvedName = candidates[index]
            if (resolvedName == entry.item.folderName) {
                entry.item
            } else {
                entry.item.copy(folderName = resolvedName)
            }
        }
    }

    private fun collectStorageRoots(): List<File> {
        val roots = mutableListOf<File>()
        val seen = HashSet<String>()

        fun addIfReadable(dir: File?) {
            if (dir == null || !dir.exists() || !dir.isDirectory || !dir.canRead()) return
            val key = safeCanonicalPath(dir) ?: dir.absolutePath
            if (seen.add(key)) {
                roots.add(dir)
            }
        }

        try {
            for (vol in Utils.getStorageVolumes(context)) {
                addIfReadable(vol.path)
            }
        } catch (_: Exception) {
        }

        @Suppress("DEPRECATION")
        addIfReadable(Environment.getExternalStorageDirectory())

        return roots
    }

    private fun isRestrictedAndroidDir(dir: File): Boolean {
        val name = dir.name
        return (name == "data" || name == "obb") && dir.parentFile?.name == "Android"
    }

    private fun isVideoFile(file: File): Boolean {
        val ext = file.extension.lowercase(Locale.ROOT)
        return ext.isNotEmpty() && ext in VIDEO_EXTENSIONS
    }

    private fun safeCanonicalPath(file: File): String? {
        return try {
            file.canonicalPath
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun scanBatchWithMediaScanner(
        paths: Array<String>,
        onFileScanned: () -> Unit
    ) {
        if (paths.isEmpty()) return
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine { continuation ->
                val remaining = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(context.applicationContext, paths, null) { _, _ ->
                    onFileScanned()
                    if (remaining.decrementAndGet() <= 0 && continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }
            }
        }
    }
}
