package com.example.harmony

import android.content.ComponentName
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale
import java.util.concurrent.TimeUnit

class NowPlayingActivity : AppCompatActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private lateinit var albumArtView: ImageView
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var currentTimeView: TextView
    private lateinit var totalTimeView: TextView
    private lateinit var playPauseButton: ImageButton
    private lateinit var repeatButton: ImageButton
    private lateinit var playbackPrefs: PlaybackPrefs
    private lateinit var shuffleButton: ImageButton

    private var isUserSeeking = false
    private val progressHandler = Handler(Looper.getMainLooper())

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            val controller = mediaController
            if (controller != null && !isUserSeeking) {
                val duration = controller.duration.coerceAtLeast(0L)
                val position = controller.currentPosition.coerceAtLeast(0L)
                if (duration > 0L) {
                    seekBar.max = duration.toInt()
                    seekBar.progress = position.coerceAtMost(duration).toInt()
                    totalTimeView.text = formatTime(duration)
                }
                currentTimeView.text = formatTime(position)
            }
            progressHandler.postDelayed(this, 500L)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playPauseButton.setImageResource(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncMetadataFromController()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            updateRepeatUI(repeatMode)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now_playing)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.nowPlayingRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val closeButton = findViewById<ImageButton>(R.id.nowPlayingCloseButton)
        albumArtView = findViewById(R.id.nowPlayingAlbumArt)
        titleView = findViewById(R.id.nowPlayingTitle)
        artistView = findViewById(R.id.nowPlayingArtist)
        seekBar = findViewById(R.id.nowPlayingSeekBar)
        currentTimeView = findViewById(R.id.nowPlayingCurrentTime)
        totalTimeView = findViewById(R.id.nowPlayingTotalTime)
        val prevButton = findViewById<ImageButton>(R.id.nowPlayingPrevButton)
        playPauseButton = findViewById(R.id.nowPlayingPlayPauseButton)
        val nextButton = findViewById<ImageButton>(R.id.nowPlayingNextButton)
        repeatButton = findViewById(R.id.nowPlayingRepeatButton)
        playbackPrefs = PlaybackPrefs(this)
        shuffleButton = findViewById(R.id.nowPlayingShuffleButton)

        closeButton.setOnClickListener { finish() }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    currentTimeView.text = formatTime(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar?) {
                isUserSeeking = false
                mediaController?.seekTo(bar?.progress?.toLong() ?: 0L)
            }
        })

        playPauseButton.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            if (controller.isPlaying) controller.pause() else controller.play()
        }

        prevButton.setOnClickListener { mediaController?.seekToPrevious() }
        nextButton.setOnClickListener { mediaController?.seekToNext() }

        repeatButton.setOnClickListener {
            val controller = mediaController ?: return@setOnClickListener
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
            updateRepeatUI(nextMode)
        }

        shuffleButton.setOnClickListener {
            val nextShuffle = !playbackPrefs.loadState().shuffleEnabled
            playbackPrefs.saveShuffle(nextShuffle)
            updateShuffleUI(nextShuffle)
        }

    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture?.addListener({
            val controller = controllerFuture?.get()
            mediaController = controller
            controller?.addListener(playerListener)
            controller?.let {
                playPauseButton.setImageResource(
                    if (it.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                )
                updateRepeatUI(it.repeatMode)
                syncMetadataFromController()
                progressHandler.post(updateProgressRunnable)
                updateShuffleUI(playbackPrefs.loadState().shuffleEnabled)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        super.onStop()
        progressHandler.removeCallbacks(updateProgressRunnable)
        mediaController?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
    }

    private fun syncMetadataFromController() {
        val state = PlaybackPrefs(this).loadState()
        titleView.text = state.lastSongTitle.ifBlank { getString(R.string.nothing_playing) }
        artistView.text = state.lastSongArtist.ifBlank { getString(R.string.tap_a_song) }

        val uri = mediaController?.currentMediaItem?.localConfiguration?.uri
        loadEmbeddedArtwork(uri)
    }

    private fun loadEmbeddedArtwork(uri: Uri?) {
        if (uri == null) {
            albumArtView.setImageResource(R.mipmap.ic_launcher_round)
            return
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val artBytes = retriever.embeddedPicture
            if (artBytes != null) {
                val bitmap = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size)
                albumArtView.setImageBitmap(bitmap)
            } else {
                albumArtView.setImageResource(R.mipmap.ic_launcher_round)
            }
        } catch (_: Exception) {
            albumArtView.setImageResource(R.mipmap.ic_launcher_round)
        } finally {
            retriever.release()
        }
    }

    private fun updateRepeatUI(repeatMode: Int) {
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

    private fun formatTime(ms: Long): String {
        val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(ms.coerceAtLeast(0L))
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    private fun updateShuffleUI(enabled: Boolean) {
        shuffleButton.alpha = if (enabled) 1.0f else 0.5f
    }

}
