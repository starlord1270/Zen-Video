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
import android.view.ScaleGestureDetector
import android.view.View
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
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainScreenFragment : Fragment(R.layout.fragment_main_screen) {
    private lateinit var binding: FragmentMainScreenBinding

    private lateinit var permissionLauncher: ActivityResultLauncher<String>
    private lateinit var playerLauncher: ActivityResultLauncher<Intent>
    private lateinit var deleteLauncher: ActivityResultLauncher<IntentSenderRequest>
    private var pendingDeleteVideo: VideoItem? = null

    private lateinit var repository: VideoRepository
    private lateinit var adapter: VideoGridAdapter

    private lateinit var scaleGestureDetector: ScaleGestureDetector
    private var currentSpanCount = 2
    private val minSpanCount = 1
    private val maxSpanCount = 5

    private var allVideosList: List<VideoItem> = emptyList()
    private var currentFilteredList: List<VideoItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = VideoRepository(requireContext())

        deleteLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            val pendingVideo = pendingDeleteVideo
            if (result.resultCode == Activity.RESULT_OK || pendingVideo != null) {
                if (pendingVideo != null) {
                    executeVideoDeletion(pendingVideo)
                    pendingDeleteVideo = null
                } else {
                    loadVideos()
                }
            }
        }

        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                loadVideos()
            } else {
                showPermissionDeniedState()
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

        setupRecyclerView()
        setupButtons()

        if (hasStoragePermission()) {
            loadVideos()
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
            onVideoClick = { video -> playVideo(video) },
            onVideoLongClick = { video -> showVideoOptionsDialog(video) }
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
        binding.settingsBtn.setOnClickListener {
            startActivity(Intent(context, PreferenceActivity::class.java))
        }

        binding.grantPermissionBtn.setOnClickListener {
            requestStoragePermission()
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

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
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

        // Chip for "Todos los videos"
        val allChip = Chip(requireContext()).apply {
            text = "Todos los videos (${allVideosList.size})"
            isCheckable = true
            isChecked = true
            setChipBackgroundColorResource(android.R.color.transparent)
            setOnClickListener {
                currentFilteredList = allVideosList
                adapter.updateData(currentFilteredList)
            }
        }
        binding.folderChipGroup.addView(allChip)

        // Extract unique folders
        val folderMap = allVideosList.groupBy { it.folderName }
        for ((folderName, videos) in folderMap) {
            val chip = Chip(requireContext()).apply {
                text = "$folderName (${videos.size})"
                isCheckable = true
                setChipBackgroundColorResource(android.R.color.transparent)
                setOnClickListener {
                    currentFilteredList = videos
                    adapter.updateData(currentFilteredList)
                }
            }
            binding.folderChipGroup.addView(chip)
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
        val intent = Intent(requireContext(), MPVActivity::class.java).apply {
            if (video.filepath.startsWith("content://")) {
                action = Intent.ACTION_VIEW
                data = Uri.parse(video.filepath)
            } else {
                putExtra("filepath", video.filepath)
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

    private fun showVideoOptionsDialog(video: VideoItem) {
        val options = arrayOf(
            getString(R.string.action_share),
            getString(R.string.action_delete)
        )

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.CustomMaterialAlertDialog)
            .setTitle(video.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> shareVideo(video)
                    1 -> confirmAndDeleteVideo(video)
                }
            }
            .create()
        dialog.show()
    }

    private fun shareVideo(video: VideoItem) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, video.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, video.title))
    }

    private fun confirmAndDeleteVideo(video: VideoItem) {
        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.CustomMaterialAlertDialog)
            .setTitle(R.string.action_delete)
            .setMessage("¿Deseas eliminar permanentemente \"${video.title}\"?")
            .setPositiveButton(R.string.dialog_yes) { _, _ ->
                executeVideoDeletion(video)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(Color.WHITE)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(Color.WHITE)
        }
        dialog.show()
    }

    private fun executeVideoDeletion(video: VideoItem) {
        pendingDeleteVideo = video
        lifecycleScope.launch(Dispatchers.IO) {
            var deleted = false

            // Method 1: Android 11+ MediaStore.createDeleteRequest
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val pendingIntent = MediaStore.createDeleteRequest(
                        requireContext().contentResolver,
                        listOf(video.uri)
                    )
                    withContext(Dispatchers.Main) {
                        deleteLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                    }
                    return@launch
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // Method 2: ContentResolver delete URI (Handles RecoverableSecurityException on Android 10 API 29)
            try {
                val rows = requireContext().contentResolver.delete(video.uri, null, null)
                if (rows > 0) deleted = true
            } catch (securityException: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && securityException is RecoverableSecurityException) {
                    val intentSender = securityException.userAction.actionIntent.intentSender
                    withContext(Dispatchers.Main) {
                        deleteLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }
                    return@launch
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Method 3: Direct file deletion
            if (!deleted && video.filepath.isNotEmpty()) {
                try {
                    val file = java.io.File(video.filepath)
                    if (file.exists()) {
                        deleted = file.delete()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // Method 4: ContentResolver DATA column selection
            if (!deleted && video.filepath.isNotEmpty()) {
                try {
                    val rows = requireContext().contentResolver.delete(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        "${MediaStore.Video.Media.DATA}=?",
                        arrayOf(video.filepath)
                    )
                    if (rows > 0) deleted = true
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            withContext(Dispatchers.Main) {
                loadVideos()
            }
        }
    }
}
