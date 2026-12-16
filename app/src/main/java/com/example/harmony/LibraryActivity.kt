package com.example.harmony

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.util.concurrent.ListenableFuture

enum class SortField(val label: String) {
    TITLE("Song Name"),
    ARTIST("Artist Name"),
    ALBUM("Album Name"),
    FOLDER("Folder Name"),
    DATE_ADDED("Added Time"),
    PLAY_COUNT("Play Count"),
    YEAR("Year"),
    DURATION("Duration"),
    SIZE("File Size"),
    RANDOM("Random")
}

class LibraryActivity : AppCompatActivity() {

    private val allSongs = mutableListOf<Song>()
    private val displayedSongs = mutableListOf<Song>()
    private val activeQueue = mutableListOf<Song>()
    private val unshuffledQueue = mutableListOf<Song>()
    private var lastCountedSongId: Long? = null

    private lateinit var songAdapter: SongAdapter
    private lateinit var listeningTracker: ListeningTracker
    private lateinit var playbackPrefs: PlaybackPrefs

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var currentIndex = -1
    private var countedCurrentItem = false
    private var pendingQueue: Pair<List<Song>, Int>? = null
    private var currentSortField = SortField.TITLE
    private var isAscending = true

    private lateinit var miniSongTitle: TextView
    private lateinit var miniSongArtist: TextView
    private lateinit var playPauseButton: ImageButton
    private lateinit var shuffleButton: ImageButton
    private lateinit var repeatButton: ImageButton
    private lateinit var searchInput: EditText

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playPauseButton.setImageResource(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )
            if (isPlaying) {
                recordCurrentSongPlayIfNeeded()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val controller = mediaController ?: return
            val index = controller.currentMediaItemIndex
            countedCurrentItem = false
            if (index in activeQueue.indices) {
                currentIndex = index
                updateMiniPlayerUI(activeQueue[index])
                playbackPrefs.saveState(activeQueue, currentIndex, controller.shuffleModeEnabled)
                if (controller.isPlaying) {
                    recordCurrentSongPlayIfNeeded()
                }
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            shuffleButton.alpha = if (shuffleModeEnabled) 1.0f else 0.5f
            playbackPrefs.saveShuffle(shuffleModeEnabled)
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            updateRepeatButtonUI(repeatMode)
        }
    }

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                loadLocalAudio()
            } else {
                Toast.makeText(this, "Audio permission is needed to find your songs", Toast.LENGTH_LONG).show()
            }
        }

    private val mostListenedLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && result.data != null) {
                val ids = result.data!!.getLongArrayExtra(MostListenedActivity.EXTRA_PLAYLIST_SONG_IDS)
                    ?: return@registerForActivityResult
                val startIndex = result.data!!.getIntExtra(MostListenedActivity.EXTRA_START_INDEX, 0)
                val songById = allSongs.associateBy { it.id }
                val resolvedSongs = ids.asSequence().mapNotNull { songById[it] }.toList()
                if (resolvedSongs.isNotEmpty()) {
                    val safeIndex = startIndex.coerceIn(0, resolvedSongs.lastIndex)
                    if (mediaController != null) {
                        startQueue(resolvedSongs, safeIndex)
                    } else {
                        pendingQueue = resolvedSongs to safeIndex
                        activeQueue.clear()
                        activeQueue.addAll(resolvedSongs)
                        currentIndex = safeIndex
                        countedCurrentItem = false
                        updateMiniPlayerUI(resolvedSongs[safeIndex])
                        playbackPrefs.saveState(
                            activeQueue,
                            currentIndex,
                            playbackPrefs.loadState().shuffleEnabled
                        )
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)

        listeningTracker = ListeningTracker(this)
        playbackPrefs = PlaybackPrefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.libraryMain)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        miniSongTitle = findViewById(R.id.miniSongTitle)
        miniSongArtist = findViewById(R.id.miniSongArtist)
        playPauseButton = findViewById(R.id.playPauseButton)
        shuffleButton = findViewById(R.id.shuffleButton)
        val prevButton = findViewById<ImageButton>(R.id.prevButton)
        val nextButton = findViewById<ImageButton>(R.id.nextButton)
        val queueButton = findViewById<ImageButton>(R.id.queueButton)
        val sortButton = findViewById<Button>(R.id.sortButton)
        searchInput = findViewById(R.id.searchInput)
        repeatButton = findViewById(R.id.repeatButton)

        // Apply saved shuffle visual state immediately on launch
        val savedState = playbackPrefs.loadState()
        shuffleButton.alpha = if (savedState.shuffleEnabled) 1.0f else 0.5f

        hideSearchKeyboard()

        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                hideSearchKeyboard()
                true
            } else {
                false
            }
        }

        sortButton.setOnClickListener { showSortDialog() }

        repeatButton.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
            updateRepeatButtonUI(nextMode)

            val label = when (nextMode) {
                Player.REPEAT_MODE_ALL -> "Repeat queue"
                Player.REPEAT_MODE_ONE -> "Repeat current song"
                else -> "Repeat off"
            }
            Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
        }

        val recyclerView = findViewById<RecyclerView>(R.id.songsRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(this)
        songAdapter = SongAdapter(
            songs = displayedSongs,
            onSongClick = { selectedSong ->
                hideSearchKeyboard()
                val isSearching = searchInput.text.toString().trim().isNotEmpty()
                if (isSearching) {
                    startQueue(listOf(selectedSong), startIndex = 0)
                } else {
                    val indexInDisplayed = displayedSongs.indexOfFirst { it.id == selectedSong.id }
                    if (indexInDisplayed != -1) {
                        startQueue(displayedSongs, startIndex = indexInDisplayed)
                    }
                }
            },
            onSongLongClick = { selectedSong ->
                hideSearchKeyboard()
                showSongActionSheet(selectedSong)
            }
        )

        recyclerView.adapter = songAdapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFiltersAndSort()
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        val mostListenedButton = findViewById<Button>(R.id.mostListenedButton)
        mostListenedButton.setOnClickListener {
            mostListenedLauncher.launch(Intent(this, MostListenedActivity::class.java))
        }

        val wrapUpButton = findViewById<Button>(R.id.wrapUpButton)
        wrapUpButton.setOnClickListener {
            mostListenedLauncher.launch(Intent(this, WrappedActivity::class.java))
        }

        playPauseButton.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.mediaItemCount == 0 && activeQueue.isNotEmpty() && currentIndex in activeQueue.indices) {
                // Restored queue from PlaybackPrefs: prepare and play without losing saved index
                startQueue(activeQueue.toList(), startIndex = currentIndex)
            } else if (activeQueue.isEmpty() && displayedSongs.isNotEmpty()) {
                startQueue(displayedSongs, startIndex = 0)
            } else if (controller.isPlaying) {
                controller.pause()
            } else {
                controller.play()
            }
        }

        shuffleButton.setOnClickListener {
            val currentlyEnabled = playbackPrefs.loadState().shuffleEnabled
            val newShuffleState = !currentlyEnabled
            shuffleButton.alpha = if (newShuffleState) 1.0f else 0.5f
            playbackPrefs.saveShuffle(newShuffleState)

            val currentSong = activeQueue.getOrNull(currentIndex)
            if (newShuffleState && activeQueue.size > 1 && currentSong != null) {
                if (unshuffledQueue.isEmpty()) {
                    unshuffledQueue.addAll(activeQueue)
                }
                val rest = activeQueue.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
                val newOrder = listOf(currentSong) + rest
                val wasPlaying = mediaController?.isPlaying == true
                val posMs = mediaController?.currentPosition ?: 0L

                activeQueue.clear()
                activeQueue.addAll(newOrder)
                currentIndex = 0
                playbackPrefs.saveState(activeQueue, currentIndex, true)

                mediaController?.apply {
                    shuffleModeEnabled = false
                    setMediaItems(activeQueue.map { MediaItem.fromUri(it.uri) }, 0, posMs)
                    prepare()
                    if (wasPlaying) play()
                }
            } else if (!newShuffleState && unshuffledQueue.isNotEmpty() && currentSong != null) {
                val restored = unshuffledQueue.toList()
                val targetIdx = restored.indexOfFirst { it.id == currentSong.id }.coerceAtLeast(0)
                val wasPlaying = mediaController?.isPlaying == true
                val posMs = mediaController?.currentPosition ?: 0L

                activeQueue.clear()
                activeQueue.addAll(restored)
                currentIndex = targetIdx
                playbackPrefs.saveState(activeQueue, currentIndex, false)

                mediaController?.apply {
                    shuffleModeEnabled = false
                    setMediaItems(activeQueue.map { MediaItem.fromUri(it.uri) }, targetIdx, posMs)
                    prepare()
                    if (wasPlaying) play()
                }
            }

            Toast.makeText(
                this,
                if (newShuffleState) "Shuffle on" else "Shuffle off",
                Toast.LENGTH_SHORT
            ).show()
        }

        prevButton.setOnClickListener {
            mediaController?.seekToPrevious()
        }

        nextButton.setOnClickListener {
            mediaController?.seekToNext()
        }

        queueButton.setOnClickListener {
            showQueueDialog()
        }

        miniSongTitle.setOnClickListener {
            startActivity(Intent(this, NowPlayingActivity::class.java))
        }
        miniSongArtist.setOnClickListener {
            startActivity(Intent(this, NowPlayingActivity::class.java))
        }


        checkAudioPermission()
    }

    override fun onStart() {
        super.onStart()
        hideSearchKeyboard()

        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            val controller = controllerFuture?.get()
            mediaController = controller
            val queued = pendingQueue
            if (queued != null && controller != null) {
                pendingQueue = null
                startQueue(queued.first, queued.second)
            }
            controller?.addListener(playerListener)
            controller?.let {
                val savedShuffle = playbackPrefs.loadState().shuffleEnabled
                if (it.mediaItemCount > 0 && it.currentMediaItemIndex in activeQueue.indices) {
                    currentIndex = it.currentMediaItemIndex
                    updateMiniPlayerUI(activeQueue[currentIndex])
                }
                if (it.mediaItemCount == 0) {
                    it.shuffleModeEnabled = savedShuffle
                }
                shuffleButton.alpha = if (it.shuffleModeEnabled) 1.0f else 0.5f

                if (it.currentMediaItemIndex in activeQueue.indices) {
                    currentIndex = it.currentMediaItemIndex
                    updateMiniPlayerUI(activeQueue[currentIndex])
                }

                playPauseButton.setImageResource(
                    if (it.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                )
                updateRepeatButtonUI(it.repeatMode)

                if (it.isPlaying) {
                    recordCurrentSongPlayIfNeeded()
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        super.onStop()
        mediaController?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }

    private fun hideSearchKeyboard() {
        searchInput.clearFocus()
        findViewById<View>(R.id.libraryMain).requestFocus()
        WindowCompat.getInsetsController(window, searchInput).hide(WindowInsetsCompat.Type.ime())
    }

    private fun playNextSong(song: Song) {
        if (activeQueue.isEmpty() || currentIndex !in activeQueue.indices) {
            addSongToQueue(song)
            return
        }
        val insertIndex = currentIndex + 1
        activeQueue.add(insertIndex, song)
        val shuffleEnabled = mediaController?.shuffleModeEnabled
            ?: playbackPrefs.loadState().shuffleEnabled
        playbackPrefs.saveState(activeQueue, currentIndex, shuffleEnabled)
        mediaController?.addMediaItem(insertIndex, MediaItem.fromUri(song.uri))
        Toast.makeText(this, "Playing \"${song.title}\" next", Toast.LENGTH_SHORT).show()
    }

    private fun showSongActionSheet(song: Song) {
        val dialog = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_song_actions, null)
        dialog.setContentView(sheetView)

        sheetView.findViewById<TextView>(R.id.actionSongTitle).text = song.title
        sheetView.findViewById<TextView>(R.id.actionSongSubtitle).text = "${song.artist} • ${song.album}"

        sheetView.findViewById<Button>(R.id.actionPlayNextButton).setOnClickListener {
            playNextSong(song)
            dialog.dismiss()
        }

        sheetView.findViewById<Button>(R.id.actionAddToQueueButton).setOnClickListener {
            addSongToQueue(song)
            dialog.dismiss()
        }

        sheetView.findViewById<Button>(R.id.actionGoToAlbumButton).setOnClickListener {
            searchInput.setText(song.album)
            hideSearchKeyboard()
            dialog.dismiss()
        }

        sheetView.findViewById<Button>(R.id.actionGoToArtistButton).setOnClickListener {
            searchInput.setText(song.artist)
            hideSearchKeyboard()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun recordCurrentSongPlayIfNeeded() {
        if (countedCurrentItem) return
        val song = activeQueue.getOrNull(currentIndex) ?: return
        if (lastCountedSongId == song.id && mediaController?.isPlaying == true) {
            countedCurrentItem = true
            return
        }
        listeningTracker.recordPlay(song)
        lastCountedSongId = song.id
        countedCurrentItem = true
    }

    private fun startQueue(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty() || startIndex !in songs.indices) return
        activeQueue.clear()
        activeQueue.addAll(songs)
        currentIndex = startIndex
        countedCurrentItem = false
        lastCountedSongId = null

        val song = activeQueue[startIndex]
        updateMiniPlayerUI(song)

        val shuffleEnabled = mediaController?.shuffleModeEnabled
            ?: playbackPrefs.loadState().shuffleEnabled
        playbackPrefs.saveState(activeQueue, currentIndex, shuffleEnabled)

        val controller = mediaController ?: return
        val mediaItems = activeQueue.map { MediaItem.fromUri(it.uri) }
        controller.shuffleModeEnabled = shuffleEnabled
        controller.setMediaItems(mediaItems, startIndex, 0L)
        controller.prepare()
        controller.play()
    }

    private fun addSongToQueue(song: Song) {
        activeQueue.add(song)
        if (currentIndex == -1) {
            currentIndex = 0
            updateMiniPlayerUI(song)
        }
        val shuffleEnabled = mediaController?.shuffleModeEnabled
            ?: playbackPrefs.loadState().shuffleEnabled
        playbackPrefs.saveState(activeQueue, currentIndex, shuffleEnabled)
        mediaController?.addMediaItem(MediaItem.fromUri(song.uri))
        Toast.makeText(this, "Added \"${song.title}\" to queue", Toast.LENGTH_SHORT).show()
    }

    private fun updateMiniPlayerUI(song: Song) {
        miniSongTitle.text = song.title
        miniSongArtist.text = song.artist
    }

    private fun updateRepeatButtonUI(repeatMode: Int) {
        when (repeatMode) {
            Player.REPEAT_MODE_OFF -> {
                repeatButton.setImageResource(R.drawable.ic_repeat)
                repeatButton.alpha = 0.5f
            }
            Player.REPEAT_MODE_ALL -> {
                repeatButton.setImageResource(R.drawable.ic_repeat)
                repeatButton.alpha = 1.0f
            }
            Player.REPEAT_MODE_ONE -> {
                repeatButton.setImageResource(R.drawable.ic_repeat_one)
                repeatButton.alpha = 1.0f
            }
        }
    }

    private fun checkAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            loadLocalAudio()
        } else {
            requestPermissionLauncher.launch(permission)
        }
    }

    private fun loadLocalAudio() {
        allSongs.clear()
        displayedSongs.clear()

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.SIZE
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val relPathCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val yearCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val title = cursor.getString(titleCol) ?: "Unknown Title"
                val artist = cursor.getString(artistCol) ?: "Unknown Artist"
                val duration = cursor.getLong(durationCol)
                val contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                )
                val album = cursor.getString(albumCol) ?: "Unknown Album"
                val rawRelPath = cursor.getString(relPathCol).orEmpty().trim('/')
                val folderName = rawRelPath.substringAfterLast('/', missingDelimiterValue = "")
                    .ifEmpty { rawRelPath.ifEmpty { "Music" } }
                val dateAddedSec = cursor.getLong(dateAddedCol)
                val releaseYear = cursor.getInt(yearCol)
                val sizeBytes = cursor.getLong(sizeCol)
                allSongs.add(
                    Song(
                        id = id,
                        title = title,
                        artist = artist,
                        album = album,
                        folderName = folderName,
                        durationMs = duration,
                        dateAddedSec = dateAddedSec,
                        releaseYear = releaseYear,
                        sizeBytes = sizeBytes,
                        uri = contentUri
                    )
                )
            }
        }

        restoreSavedPlaybackState()
        applyFiltersAndSort()
    }

    private fun restoreSavedPlaybackState() {
        val savedState = playbackPrefs.loadState()
        shuffleButton.alpha = if (savedState.shuffleEnabled) 1.0f else 0.5f

        if (activeQueue.isNotEmpty() || allSongs.isEmpty()) return

        val songById = allSongs.associateBy { it.id }
        val restoredQueue = savedState.queueIds.mapNotNull { songById[it] }

        if (restoredQueue.isNotEmpty()) {
            activeQueue.addAll(restoredQueue)
            currentIndex = savedState.queueIndex.coerceIn(0, restoredQueue.lastIndex)
            updateMiniPlayerUI(activeQueue[currentIndex])
        } else if (savedState.lastSongId != -1L) {
            val fallbackSong = songById[savedState.lastSongId]
            if (fallbackSong != null) {
                activeQueue.add(fallbackSong)
                currentIndex = 0
                updateMiniPlayerUI(fallbackSong)
            }
        }
    }

    private fun showSortDialog() {
        val dialog = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_sort, null)
        dialog.setContentView(sheetView)

        val fieldsContainer = sheetView.findViewById<LinearLayout>(R.id.sortFieldsContainer)
        val orderHeader = sheetView.findViewById<TextView>(R.id.sortOrderHeader)
        val directionRow = sheetView.findViewById<LinearLayout>(R.id.directionButtonsRow)
        val ascButton = sheetView.findViewById<Button>(R.id.ascDirectionButton)
        val descButton = sheetView.findViewById<Button>(R.id.descDirectionButton)
        val applyButton = sheetView.findViewById<Button>(R.id.applySortButton)

        var pendingField = currentSortField
        var pendingAscending = isAscending
        val fieldButtons = mutableMapOf<SortField, Button>()

        fun refreshSheetState() {
            fieldButtons.forEach { (field, btn) ->
                val selected = field == pendingField
                btn.text = if (selected) "✓  ${field.label}" else field.label
                btn.alpha = if (selected) 1.0f else 0.55f
            }

            if (pendingField == SortField.RANDOM) {
                orderHeader.alpha = 0.4f
                directionRow.alpha = 0.4f
                ascButton.isEnabled = false
                descButton.isEnabled = false
                ascButton.text = "—"
                descButton.text = "—"
            } else {
                orderHeader.alpha = 1.0f
                directionRow.alpha = 1.0f
                ascButton.isEnabled = true
                descButton.isEnabled = true

                val (ascLabel, descLabel) = when (pendingField) {
                    SortField.TITLE, SortField.ARTIST, SortField.ALBUM, SortField.FOLDER ->
                        "A → Z" to "Z → A"
                    SortField.DATE_ADDED, SortField.YEAR ->
                        "Old → New" to "New → Old"
                    SortField.PLAY_COUNT, SortField.DURATION, SortField.SIZE ->
                        "Low → High" to "High → Low"
                    SortField.RANDOM -> "" to ""
                }

                ascButton.text = if (pendingAscending) "✓ $ascLabel" else ascLabel
                descButton.text = if (!pendingAscending) "✓ $descLabel" else descLabel
                ascButton.alpha = if (pendingAscending) 1.0f else 0.55f
                descButton.alpha = if (!pendingAscending) 1.0f else 0.55f
            }
        }

        val density = resources.displayMetrics.density
        val verticalMarginPx = (4 * density).toInt()
        val horizontalPadPx = (16 * density).toInt()
        val buttonHeightPx = (40 * density).toInt()

        SortField.entries.forEach { field ->
            val btn = Button(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    buttonHeightPx
                ).apply {
                    setMargins(0, verticalMarginPx, 0, verticalMarginPx)
                }
                setBackgroundResource(R.drawable.bg_control_pill)
                backgroundTintList = null
                setTextColor(Color.WHITE)
                textSize = 13f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(horizontalPadPx, 0, horizontalPadPx, 0)
                setOnClickListener {
                    pendingField = field
                    refreshSheetState()
                }
            }
            fieldButtons[field] = btn
            fieldsContainer.addView(btn)
        }

        ascButton.setOnClickListener {
            pendingAscending = true
            refreshSheetState()
        }

        descButton.setOnClickListener {
            pendingAscending = false
            refreshSheetState()
        }

        applyButton.setOnClickListener {
            currentSortField = pendingField
            isAscending = pendingAscending
            applyFiltersAndSort()
            dialog.dismiss()
        }

        refreshSheetState()
        dialog.show()
    }

private fun buildOrderedQueueIndices(): List<Int> {
    if (activeQueue.isEmpty()) return emptyList()

    val controller = mediaController
    val shuffleOn = controller?.shuffleModeEnabled
        ?: playbackPrefs.loadState().shuffleEnabled
    val timeline = controller?.currentTimeline

    if (!shuffleOn || timeline == null || timeline.isEmpty || timeline.windowCount != activeQueue.size) {
        return activeQueue.indices.toList()
    }

    val ordered = mutableListOf<Int>()
    val visited = HashSet<Int>(activeQueue.size)
    var idx = timeline.getFirstWindowIndex(true)

    while (idx != androidx.media3.common.C.INDEX_UNSET && idx in activeQueue.indices && visited.add(idx)) {
        ordered.add(idx)
        idx = timeline.getNextWindowIndex(idx, Player.REPEAT_MODE_OFF, true)
    }

    // Fallback in case any window wasn't reached in the chain
    if (ordered.size < activeQueue.size) {
        activeQueue.indices.forEach { queueIdx ->
            if (visited.add(queueIdx)) {
                ordered.add(queueIdx)
            }
        }
    }

    return ordered
}

    private fun showQueueDialog() {
        val dialog = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_queue, null)
        dialog.setContentView(sheetView)

        val titleView = sheetView.findViewById<TextView>(R.id.queueSheetTitle)
        val emptyView = sheetView.findViewById<TextView>(R.id.queueEmptyText)
        val scrollView = sheetView.findViewById<NestedScrollView>(R.id.queueScrollView)
        val itemsContainer = sheetView.findViewById<LinearLayout>(R.id.queueItemsContainer)
        val closeButton = sheetView.findViewById<Button>(R.id.closeQueueSheetButton)

        val isShuffled = mediaController?.shuffleModeEnabled
            ?: playbackPrefs.loadState().shuffleEnabled
        val suffix = if (isShuffled) " • Shuffled" else ""
        titleView.text = "${getString(R.string.current_queue)} (${activeQueue.size})$suffix"

        if (activeQueue.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            scrollView.visibility = View.GONE
        } else {
            emptyView.visibility = View.GONE
            scrollView.visibility = View.VISIBLE

            val density = resources.displayMetrics.density
            val verticalMarginPx = (4 * density).toInt()
            val horizontalPadPx = (16 * density).toInt()
            val rowHeightPx = (44 * density).toInt()

            val orderedIndices = buildOrderedQueueIndices()
            val activeIdx = mediaController?.currentMediaItemIndex?.takeIf { it in activeQueue.indices }
                ?: currentIndex

            orderedIndices.forEachIndexed { displayPos, queueIdx ->
                val song = activeQueue[queueIdx]
                val isCurrent = queueIdx == activeIdx
                val label = if (isCurrent) {
                    "▶  ${song.title} — ${song.artist}"
                } else {
                    "${displayPos + 1}.  ${song.title} — ${song.artist}"
                }

                val rowBtn = Button(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        rowHeightPx
                    ).apply {
                        setMargins(0, verticalMarginPx, 0, verticalMarginPx)
                    }
                    text = label
                    setBackgroundResource(R.drawable.bg_control_pill)
                    backgroundTintList = null
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    isAllCaps = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    alpha = if (isCurrent) 1.0f else 0.7f
                    setPadding(horizontalPadPx, 0, horizontalPadPx, 0)
                    setOnClickListener {
                        currentIndex = queueIdx
                        countedCurrentItem = false
                        updateMiniPlayerUI(song)
                        playbackPrefs.saveState(activeQueue, currentIndex, isShuffled)
                        if ((mediaController?.mediaItemCount ?: 0) == 0) {
                            startQueue(activeQueue.toList(), startIndex = queueIdx)
                        } else {
                            mediaController?.seekTo(queueIdx, 0L)
                            mediaController?.play()
                        }
                        dialog.dismiss()
                    }
                }
                itemsContainer.addView(rowBtn)
            }
        }

        closeButton.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }
    private fun applyFiltersAndSort() {
        val query = searchInput.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = if (query.isEmpty()) {
            allSongs.toList()
        } else {
            allSongs.filter { song ->
                song.title.lowercase().contains(query) ||
                        song.artist.lowercase().contains(query) ||
                        song.album.lowercase().contains(query)
            }
        }

        val playCounts = if (currentSortField == SortField.PLAY_COUNT) {
            listeningTracker.getMostListenedSongs(limit = Int.MAX_VALUE)
                .associate { it.songId to it.playCount }
        } else {
            emptyMap()
        }

        val sorted = when (currentSortField) {
            SortField.RANDOM -> filtered.shuffled()
            SortField.TITLE -> if (isAscending) filtered.sortedBy { it.title.lowercase() } else filtered.sortedByDescending { it.title.lowercase() }
            SortField.ARTIST -> if (isAscending) filtered.sortedBy { it.artist.lowercase() } else filtered.sortedByDescending { it.artist.lowercase() }
            SortField.ALBUM -> if (isAscending) filtered.sortedBy { it.album.lowercase() } else filtered.sortedByDescending { it.album.lowercase() }
            SortField.FOLDER -> if (isAscending) filtered.sortedBy { it.folderName.lowercase() } else filtered.sortedByDescending { it.folderName.lowercase() }
            SortField.DATE_ADDED -> if (isAscending) filtered.sortedBy { it.dateAddedSec } else filtered.sortedByDescending { it.dateAddedSec }
            SortField.PLAY_COUNT -> if (isAscending) filtered.sortedBy { playCounts[it.id] ?: 0 } else filtered.sortedByDescending { playCounts[it.id] ?: 0 }
            SortField.YEAR -> if (isAscending) filtered.sortedBy { it.releaseYear } else filtered.sortedByDescending { it.releaseYear }
            SortField.DURATION -> if (isAscending) filtered.sortedBy { it.durationMs } else filtered.sortedByDescending { it.durationMs }
            SortField.SIZE -> if (isAscending) filtered.sortedBy { it.sizeBytes } else filtered.sortedByDescending { it.sizeBytes }
        }

        displayedSongs.clear()
        displayedSongs.addAll(sorted)
        songAdapter.updateSongs(displayedSongs)
    }
}