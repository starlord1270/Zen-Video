package `is`.xyz.mpv

import `is`.xyz.mpv.data.VideoRepository
import `is`.xyz.mpv.databinding.FragmentMainScreenBinding
import `is`.xyz.mpv.models.VideoItem
import `is`.xyz.mpv.preferences.PreferenceActivity
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ScaleGestureDetector
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.chip.Chip
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MainScreenFragment : Fragment(R.layout.fragment_main_screen) {
    private lateinit var binding: FragmentMainScreenBinding

    private lateinit var permissionLauncher: ActivityResultLauncher<String>
    private lateinit var writePermissionLauncher: ActivityResultLauncher<String>
    private lateinit var playerLauncher: ActivityResultLauncher<Intent>
    private lateinit var deleteLauncher: ActivityResultLauncher<IntentSenderRequest>
    private var pendingDeleteVideos: List<VideoItem> = emptyList()
    private var pendingFileOnlyDeleteVideos: List<VideoItem> = emptyList()
    private var pendingDeleteRequiresRetry = false
    private var pendingWriteDeleteVideos: List<VideoItem> = emptyList()
    private lateinit var selectionBackCallback: OnBackPressedCallback

    private lateinit var repository: VideoRepository
    private lateinit var adapter: VideoGridAdapter

    private lateinit var scaleGestureDetector: ScaleGestureDetector
    private var currentSpanCount = 2
    private val minSpanCount = 1
    private val maxSpanCount = 5

    private var allVideosList: List<VideoItem> = emptyList()
    private var currentFilteredList: List<VideoItem> = emptyList()

    private var isScanning = false
    private var pendingScanAfterPermission = false
    private var scanJob: Job? = null
    private var alertHideJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = VideoRepository(requireContext())

        deleteLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            val pendingVideos = pendingDeleteVideos
            val fileOnlyVideos = pendingFileOnlyDeleteVideos
            val shouldRetryDirectDelete = pendingDeleteRequiresRetry
            pendingDeleteVideos = emptyList()
            pendingFileOnlyDeleteVideos = emptyList()
            pendingDeleteRequiresRetry = false

            if (result.resultCode == Activity.RESULT_OK && (pendingVideos.isNotEmpty() || fileOnlyVideos.isNotEmpty())) {
                if (shouldRetryDirectDelete) {
                    executeDirectBatchDeletion(pendingVideos + fileOnlyVideos)
                } else {
                    if (pendingVideos.isNotEmpty()) {
                        removeVideosFromUi(pendingVideos)
                    }
                    if (fileOnlyVideos.isNotEmpty()) {
                        executeDirectBatchDeletion(fileOnlyVideos)
                    } else {
                        exitSelectionMode()
                    }
                }
            }
        }

        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                if (pendingScanAfterPermission) {
                    pendingScanAfterPermission = false
                    startStorageScan()
                } else {
                    loadVideos()
                }
            } else {
                pendingScanAfterPermission = false
                if (!hasStoragePermission()) {
                    showPermissionDeniedState()
                }
            }
        }

        writePermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            val videos = pendingWriteDeleteVideos
            pendingWriteDeleteVideos = emptyList()
            if (isGranted && videos.isNotEmpty()) {
                confirmAndDeleteVideos(videos)
            } else if (videos.isNotEmpty()) {
                Toast.makeText(
                    requireContext(),
                    "Se requiere permiso de escritura para eliminar videos",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        playerLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            // Returned from player
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding = FragmentMainScreenBinding.bind(view)
        Utils.handleInsetsAsPadding(binding.root)

        selectionBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                exitSelectionMode()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)

        setupRecyclerView()
        setupButtons()

        if (hasStoragePermission()) {
            loadVideos()
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q && !hasWriteStoragePermission()) {
                permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } else {
            showPermissionRequiredState()
        }
    }

    private fun setupRecyclerView() {
        currentSpanCount = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 2
        val gridLayoutManager = GridLayoutManager(requireContext(), currentSpanCount)
        binding.videoRecyclerView.layoutManager = gridLayoutManager

        adapter = VideoGridAdapter(
            emptyList(),
            onVideoClick = { video ->
                if (adapter.isSelectionMode) {
                    toggleVideoSelection(video)
                } else {
                    playVideo(video)
                }
            },
            onVideoLongClick = { video ->
                toggleVideoSelection(video)
            }
        )
        binding.videoRecyclerView.adapter = adapter

        // Pinch-to-Zoom Gesture Detector to adjust grid thumbnail size dynamically
        scaleGestureDetector = ScaleGestureDetector(
            requireContext(),
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private var accumScaleFactor = 1.0f

                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    accumScaleFactor = 1.0f
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    accumScaleFactor *= detector.scaleFactor

                    if (accumScaleFactor > 1.25f) {
                        // Pinch outwards (zoom in) -> decrease columns (bigger thumbnails)
                        if (currentSpanCount > minSpanCount) {
                            currentSpanCount--
                            (binding.videoRecyclerView.layoutManager as? GridLayoutManager)?.spanCount = currentSpanCount
                        }
                        accumScaleFactor = 1.0f
                    } else if (accumScaleFactor < 0.75f) {
                        // Pinch inwards (zoom out) -> increase columns (smaller thumbnails)
                        if (currentSpanCount < maxSpanCount) {
                            currentSpanCount++
                            (binding.videoRecyclerView.layoutManager as? GridLayoutManager)?.spanCount = currentSpanCount
                        }
                        accumScaleFactor = 1.0f
                    }
                    return true
                }
            }
        )

        binding.videoRecyclerView.setOnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            false // allow normal scrolling
        }
    }

    private fun setupButtons() {
        binding.scanVideosBtn.setOnClickListener {
            if (isScanning) return@setOnClickListener
            if (hasStoragePermission()) {
                startStorageScan()
            } else {
                pendingScanAfterPermission = true
                requestStoragePermission()
            }
        }

        binding.settingsBtn.setOnClickListener {
            startActivity(Intent(context, PreferenceActivity::class.java))
        }

        binding.grantPermissionBtn.setOnClickListener {
            requestStoragePermission()
        }

        binding.closeSelectionBtn.setOnClickListener {
            exitSelectionMode()
        }

        binding.selectAllBtn.setOnClickListener {
            adapter.toggleSelectAll(currentFilteredList)
            updateSelectionUi()
        }

        binding.playSelectedBtn.setOnClickListener {
            val selected = adapter.getSelectedVideos(allVideosList)
            if (selected.isNotEmpty()) {
                exitSelectionMode()
                playVideoQueue(selected, 0)
            }
        }

        binding.shareSelectedBtn.setOnClickListener {
            val selected = adapter.getSelectedVideos(allVideosList)
            if (selected.isNotEmpty()) {
                shareVideos(selected)
                exitSelectionMode()
            }
        }

        binding.deleteSelectedBtn.setOnClickListener {
            val selected = adapter.getSelectedVideos(allVideosList)
            if (selected.isNotEmpty()) {
                requestDeleteVideos(selected)
            }
        }
    }

    private fun toggleVideoSelection(video: VideoItem) {
        adapter.toggleSelection(video)
        updateSelectionUi()
    }

    private fun exitSelectionMode() {
        if (::adapter.isInitialized && adapter.isSelectionMode) {
            adapter.clearSelection()
        }
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        if (!::adapter.isInitialized) return
        val inSelection = adapter.isSelectionMode
        val count = adapter.getSelectedCount()

        if (::selectionBackCallback.isInitialized) {
            selectionBackCallback.isEnabled = inSelection
        }

        binding.normalHeaderBar.isVisible = !inSelection
        binding.selectionHeaderBar.isVisible = inSelection
        binding.selectionActionBar.isVisible = inSelection && count > 0

        if (inSelection) {
            binding.selectionCountText.text = if (count == 1) {
                getString(R.string.selection_count_single)
            } else {
                getString(R.string.selection_count_plural, count)
            }
        }
    }

    private fun startStorageScan() {
        if (isScanning) return
        exitSelectionMode()
        isScanning = true
        binding.scanVideosBtn.isEnabled = false
        alertHideJob?.cancel()
        binding.scanCompleteAlert.animate().cancel()
        binding.scanCompleteAlert.isVisible = false

        binding.scanIcon.isVisible = false
        binding.scanPercentText.isVisible = true
        binding.scanPercentText.text = "0%"

        val targetProgress = AtomicInteger(0)
        val scanCompleted = AtomicBoolean(false)

        scanJob?.cancel()
        scanJob = viewLifecycleOwner.lifecycleScope.launch {
            var displayedPercent = 0
            val tickerJob = launch {
                while (!scanCompleted.get() || displayedPercent < 100) {
                    val target = if (scanCompleted.get()) 100 else targetProgress.get()
                    if (displayedPercent < target) {
                        val remaining = target - displayedPercent
                        val step = when {
                            scanCompleted.get() -> (remaining / 4).coerceAtLeast(2)
                            remaining > 15 -> (remaining / 5).coerceAtLeast(1)
                            else -> 1
                        }
                        displayedPercent = (displayedPercent + step).coerceAtMost(target)
                        binding.scanPercentText.text = "${displayedPercent}%"
                    }
                    delay(16L)
                }
            }

            try {
                val scannedVideos = repository.scanStorageAndGetVideos { progress ->
                    targetProgress.set(progress)
                }
                scanCompleted.set(true)
                tickerJob.join()
                binding.scanPercentText.text = "100%"
                delay(200L)

                allVideosList = scannedVideos
                binding.loadingProgressBar.isVisible = false
                if (allVideosList.isEmpty()) {
                    showEmptyState()
                } else {
                    binding.stateContainer.isVisible = false
                    binding.videoRecyclerView.isVisible = true
                    currentFilteredList = allVideosList
                    adapter.updateData(currentFilteredList)
                    setupFolderChips()
                }

                showScanCompletedAlert()
            } finally {
                tickerJob.cancel()
                binding.scanPercentText.isVisible = false
                binding.scanIcon.isVisible = true
                binding.scanVideosBtn.isEnabled = true
                isScanning = false
            }
        }
    }

    private fun showScanCompletedAlert() {
        alertHideJob?.cancel()
        val alert = binding.scanCompleteAlert
        alert.animate().cancel()
        alert.alpha = 0f
        alert.translationY = 24f
        alert.isVisible = true
        alert.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .start()

        alertHideJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(3000L)
            alert.animate()
                .alpha(0f)
                .translationY(16f)
                .setDuration(220L)
                .withEndAction {
                    alert.isVisible = false
                }
                .start()
        }
    }

    private fun hasStoragePermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(
            requireContext(),
            permission
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasWriteStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        }
        permissionLauncher.launch(permission)
    }

    private fun loadVideos() {
        binding.loadingProgressBar.isVisible = true
        binding.stateContainer.isVisible = false
        binding.videoRecyclerView.isVisible = false

        lifecycleScope.launch {
            allVideosList = repository.getAllVideos()
            binding.loadingProgressBar.isVisible = false

            if (allVideosList.isEmpty()) {
                showEmptyState()
            } else {
                binding.videoRecyclerView.isVisible = true
                currentFilteredList = allVideosList
                adapter.updateData(currentFilteredList)
                setupFolderChips()
            }
        }
    }

    private fun setupFolderChips() {
        binding.folderChipGroup.removeAllViews()

        val allChip = createFolderChip(
            label = "Todos los videos (${allVideosList.size})",
            checked = true
        ) {
            currentFilteredList = allVideosList
            adapter.updateData(currentFilteredList)
        }
        binding.folderChipGroup.addView(allChip)

        // Extract unique folders
        val folderMap = allVideosList.groupBy { it.folderName }
        for ((folderName, videos) in folderMap) {
            val chip = createFolderChip(
                label = "$folderName (${videos.size})",
                checked = false
            ) {
                currentFilteredList = videos
                adapter.updateData(currentFilteredList)
            }
            binding.folderChipGroup.addView(chip)
        }
    }

    private fun createFolderChip(
        label: String,
        checked: Boolean,
        onSelected: () -> Unit
    ): Chip {
        val ctx = requireContext()
        val strokePx = Utils.convertDp(ctx, 1f).toFloat()
        val radiusPx = Utils.convertDp(ctx, 18f).toFloat()
        val horizontalPadPx = Utils.convertDp(ctx, 6f).toFloat()

        return Chip(ctx).apply {
            text = label
            isCheckable = true
            isChecked = checked
            isCheckedIconVisible = false
            setEnsureMinTouchTargetSize(false)
            chipCornerRadius = radiusPx
            chipStrokeWidth = strokePx
            chipStartPadding = horizontalPadPx
            chipEndPadding = horizontalPadPx
            setChipBackgroundColorResource(R.color.chip_folder_bg)
            setChipStrokeColorResource(R.color.chip_folder_stroke)
            setTextColor(ContextCompat.getColorStateList(ctx, R.color.chip_folder_text))
            val baseTypeface = typeface
            setTypeface(baseTypeface, if (checked) Typeface.BOLD else Typeface.NORMAL)

            setOnCheckedChangeListener { buttonView, isNowChecked ->
                buttonView.setTypeface(baseTypeface, if (isNowChecked) Typeface.BOLD else Typeface.NORMAL)
            }
            setOnClickListener {
                onSelected()
            }
        }
    }

    private fun showPermissionRequiredState() {
        binding.loadingProgressBar.isVisible = false
        binding.videoRecyclerView.isVisible = false
        binding.stateContainer.isVisible = true

        binding.stateTitleText.text = "Permiso de almacenamiento requerido"
        binding.stateSubtitleText.text = "Concede acceso a tus videos para poder indexar y reproducir los archivos de tu dispositivo."
        binding.grantPermissionBtn.isVisible = true
    }

    private fun showPermissionDeniedState() {
        binding.loadingProgressBar.isVisible = false
        binding.videoRecyclerView.isVisible = false
        binding.stateContainer.isVisible = true

        binding.stateTitleText.text = "Permiso denegado"
        binding.stateSubtitleText.text = "Sin el permiso de acceso a videos no podemos mostrar la biblioteca local. Puedes habilitarlo en los ajustes del sistema."
        binding.grantPermissionBtn.isVisible = true
    }

    private fun showEmptyState() {
        binding.stateContainer.isVisible = true
        binding.videoRecyclerView.isVisible = false
        binding.loadingProgressBar.isVisible = false

        binding.stateTitleText.text = "No se encontraron videos"
        binding.stateSubtitleText.text = "No se hallaron archivos de video en el almacenamiento interno ni tarjeta SD."
        binding.grantPermissionBtn.isVisible = false
    }

    private fun playVideo(video: VideoItem) {
        val queue = if (currentFilteredList.isNotEmpty()) currentFilteredList else listOf(video)
        val index = queue.indexOfFirst { it.id == video.id && it.filepath == video.filepath }.coerceAtLeast(0)
        playVideoQueue(queue, index)
    }

    private fun playVideoQueue(queue: List<VideoItem>, startIndex: Int) {
        if (queue.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, queue.lastIndex)
        val startVideo = queue[safeIndex]

        PlaybackQueueStore.setQueue(
            queue.map {
                QueueEntry(
                    filepath = it.filepath,
                    title = it.title,
                    durationText = it.getFormattedDuration()
                )
            },
            safeIndex
        )

        val intent = Intent(requireContext(), MPVActivity::class.java).apply {
            putExtra("use_queue", true)
            if (startVideo.filepath.startsWith("content://")) {
                action = Intent.ACTION_VIEW
                data = Uri.parse(startVideo.filepath)
            } else {
                putExtra("filepath", startVideo.filepath)
            }
        }
        playerLauncher.launch(intent)
    }

    private fun playUrl(url: String) {
        val intent = Intent(requireContext(), MPVActivity::class.java).apply {
            putExtra("filepath", url)
        }
        playerLauncher.launch(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) {
            adapter.notifyDataSetChanged()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        currentSpanCount = if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 2
        (binding.videoRecyclerView.layoutManager as? GridLayoutManager)?.spanCount = currentSpanCount
    }

    private fun shareVideos(videos: List<VideoItem>) {
        val shareableUris = ArrayList(videos.map { it.uri })
        if (shareableUris.isEmpty()) return

        val intent = if (shareableUris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, shareableUris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "video/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, shareableUris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val chooserTitle = if (videos.size == 1) {
            videos.first().title
        } else {
            getString(R.string.selection_count_plural, videos.size)
        }
        startActivity(Intent.createChooser(intent, chooserTitle))
    }

    private fun requestDeleteVideos(videos: List<VideoItem>) {
        if (videos.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val contentVideos = videos.filter { it.uri.scheme == "content" }
            val fileOnlyVideos = videos.filter { it.uri.scheme != "content" }
            if (contentVideos.isNotEmpty()) {
                launchMediaStoreDeleteRequest(contentVideos, fileOnlyVideos)
            } else {
                confirmAndDeleteVideos(fileOnlyVideos)
            }
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q && !hasWriteStoragePermission()) {
            pendingWriteDeleteVideos = videos
            writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            confirmAndDeleteVideos(videos)
        }
    }

    private fun launchMediaStoreDeleteRequest(
        contentVideos: List<VideoItem>,
        fileOnlyVideos: List<VideoItem>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            confirmAndDeleteVideos(contentVideos + fileOnlyVideos)
            return
        }
        try {
            val pendingIntent = MediaStore.createDeleteRequest(
                requireContext().contentResolver,
                contentVideos.map { it.uri }
            )
            pendingDeleteVideos = contentVideos
            pendingFileOnlyDeleteVideos = fileOnlyVideos
            pendingDeleteRequiresRetry = false
            deleteLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
        } catch (e: Exception) {
            e.printStackTrace()
            pendingDeleteVideos = emptyList()
            pendingFileOnlyDeleteVideos = emptyList()
            pendingDeleteRequiresRetry = false
            confirmAndDeleteVideos(contentVideos + fileOnlyVideos)
        }
    }

    private fun confirmAndDeleteVideos(videos: List<VideoItem>) {
        if (videos.isEmpty()) return
        val message = if (videos.size == 1) {
            "¿Deseas eliminar permanentemente \"${videos.first().title}\"?"
        } else {
            "¿Deseas eliminar permanentemente ${videos.size} videos?"
        }

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.CustomMaterialAlertDialog)
            .setTitle(R.string.action_delete)
            .setMessage(message)
            .setPositiveButton(R.string.dialog_yes) { _, _ ->
                executeDirectBatchDeletion(videos)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(Color.WHITE)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(Color.WHITE)
        }
        dialog.show()
    }

    private fun executeDirectBatchDeletion(videos: List<VideoItem>) {
        if (videos.isEmpty()) return
        val appContext = requireContext().applicationContext
        val resolver = appContext.contentResolver

        lifecycleScope.launch(Dispatchers.IO) {
            val deletedVideos = mutableListOf<VideoItem>()
            val deletedLocalPaths = mutableListOf<String>()
            var pendingSecurityException: RecoverableSecurityException? = null
            val remainingForRetry = mutableListOf<VideoItem>()

            for ((index, video) in videos.withIndex()) {
                var deleted = false
                val hasLocalPath = video.filepath.isNotEmpty() && !video.filepath.startsWith("content://")

                // Try direct file deletion first when write access is available
                if (hasWriteStoragePermission() && hasLocalPath) {
                    try {
                        val file = java.io.File(video.filepath)
                        if (!file.exists() || file.delete()) {
                            deleted = !file.exists()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                // Remove or delete via ContentResolver
                try {
                    if (video.uri.scheme == "content") {
                        val rows = resolver.delete(video.uri, null, null)
                        if (rows > 0 && (!hasLocalPath || !java.io.File(video.filepath).exists())) {
                            deleted = true
                        }
                    } else if (video.filepath.isNotEmpty()) {
                        val rows = resolver.delete(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                            "${MediaStore.Video.Media.DATA}=?",
                            arrayOf(video.filepath)
                        )
                        if (rows > 0 && !java.io.File(video.filepath).exists()) {
                            deleted = true
                        }
                    }
                } catch (securityException: SecurityException) {
                    if (!deleted &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        securityException is RecoverableSecurityException &&
                        pendingSecurityException == null
                    ) {
                        pendingSecurityException = securityException
                        remainingForRetry.addAll(videos.subList(index, videos.size))
                        break
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                if (deleted) {
                    deletedVideos.add(video)
                    if (hasLocalPath) {
                        deletedLocalPaths.add(video.filepath)
                    }
                }
            }

            if (deletedLocalPaths.isNotEmpty()) {
                MediaScannerConnection.scanFile(
                    appContext,
                    deletedLocalPaths.toTypedArray(),
                    null,
                    null
                )
            }

            withContext(Dispatchers.Main) {
                if (deletedVideos.isNotEmpty()) {
                    removeVideosFromUi(deletedVideos)
                }

                val recoverable = pendingSecurityException
                if (recoverable != null) {
                    pendingDeleteVideos = remainingForRetry
                    pendingFileOnlyDeleteVideos = emptyList()
                    pendingDeleteRequiresRetry = true
                    deleteLauncher.launch(
                        IntentSenderRequest.Builder(recoverable.userAction.actionIntent.intentSender).build()
                    )
                } else {
                    exitSelectionMode()
                    if (deletedVideos.isEmpty()) {
                        Toast.makeText(
                            requireContext(),
                            "No se pudieron eliminar los videos",
                            Toast.LENGTH_SHORT
                        ).show()
                        loadVideos()
                    }
                }
            }
        }
    }

    private fun removeVideosFromUi(deletedVideos: List<VideoItem>) {
        if (deletedVideos.isEmpty()) return
        val deletedKeys = deletedVideos.mapTo(HashSet()) { "${it.id}|${it.filepath}" }
        allVideosList = allVideosList.filterNot { "${it.id}|${it.filepath}" in deletedKeys }
        currentFilteredList = currentFilteredList.filterNot { "${it.id}|${it.filepath}" in deletedKeys }

        if (allVideosList.isEmpty()) {
            exitSelectionMode()
            showEmptyState()
        } else {
            adapter.updateData(currentFilteredList)
            setupFolderChips()
        }
    }
}
