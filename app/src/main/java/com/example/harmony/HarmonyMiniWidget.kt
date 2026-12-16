package com.example.harmony

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class HarmonyMiniWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return

        if (action !in setOf(
                ACTION_WIDGET_PREV,
                ACTION_WIDGET_PLAY_PAUSE,
                ACTION_WIDGET_NEXT
            )
        ) {
            return
        }

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        val sessionToken = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future: ListenableFuture<MediaController> =
            MediaController.Builder(appContext, sessionToken).buildAsync()

        val mainHandler = Handler(Looper.getMainLooper())
        var finished = false
        var timeoutRunnable: Runnable? = null
        var transitionListener: Player.Listener? = null

        fun finishAndCleanup(controller: MediaController?) {
            if (finished) return
            finished = true
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            if (controller != null && transitionListener != null) {
                runCatching { controller.removeListener(transitionListener!!) }
            }
            syncPrefsAndWidgets(appContext, controller)
            runCatching { MediaController.releaseFuture(future) }
            runCatching { pendingResult.finish() }
        }

        future.addListener({
            try {
                val controller = future.get()
                when (action) {
                    ACTION_WIDGET_PREV -> controller.seekToPrevious()
                    ACTION_WIDGET_NEXT -> controller.seekToNext()
                    ACTION_WIDGET_PLAY_PAUSE -> {
                        if (controller.isPlaying) {
                            controller.pause()
                        } else if (controller.mediaItemCount > 0) {
                            controller.play()
                        } else {
                            val launchIntent = Intent(appContext, LibraryActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            }
                            appContext.startActivity(launchIntent)
                        }
                    }
                }

                // Give track transitions a brief moment to update currentMediaItem before saving prefs
                val listener = object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                        mainHandler.postDelayed({ finishAndCleanup(controller) }, 120L)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (action == ACTION_WIDGET_PLAY_PAUSE) {
                            mainHandler.postDelayed({ finishAndCleanup(controller) }, 100L)
                        }
                    }
                }
                transitionListener = listener
                controller.addListener(listener)

                val fallback = Runnable { finishAndCleanup(controller) }
                timeoutRunnable = fallback
                mainHandler.postDelayed(fallback, 450L)
            } catch (_: Exception) {
                finishAndCleanup(null)
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    companion object {
        const val ACTION_WIDGET_PREV = "com.example.harmony.ACTION_WIDGET_PREV"
        const val ACTION_WIDGET_PLAY_PAUSE = "com.example.harmony.ACTION_WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.example.harmony.ACTION_WIDGET_NEXT"

        private fun syncPrefsAndWidgets(context: Context, controller: MediaController?) {
            if (controller != null && controller.currentMediaItem != null) {
                val prefs = PlaybackPrefs(context)
                val state = prefs.loadState()
                val item = controller.currentMediaItem
                val uri = item?.localConfiguration?.uri
                val songId = uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
                val title = item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: querySongTitle(context, uri)
                    ?: state.lastSongTitle
                val artist = item?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }
                    ?: querySongArtist(context, uri)
                    ?: state.lastSongArtist
                val idx = controller.currentMediaItemIndex.coerceAtLeast(0)

                if (state.queueIds.isNotEmpty() && idx in state.queueIds.indices) {
                    val queueSongs = state.queueIds.mapIndexed { i, id ->
                        Song(
                            id = id,
                            title = if (i == idx) title else "",
                            artist = if (i == idx) artist else "",
                            album = "",
                            folderName = "",
                            durationMs = 0L,
                            dateAddedSec = 0L,
                            releaseYear = 0,
                            sizeBytes = 0L,
                            uri = if (i == idx && uri != null) uri
                            else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        )
                    }
                    prefs.saveState(queueSongs, idx, state.shuffleEnabled)
                } else if (songId != null) {
                    val singleSong = Song(
                        id = songId,
                        title = title,
                        artist = artist,
                        album = "",
                        folderName = "",
                        durationMs = 0L,
                        dateAddedSec = 0L,
                        releaseYear = 0,
                        sizeBytes = 0L,
                        uri = uri
                    )
                    prefs.saveState(listOf(singleSong), 0, state.shuffleEnabled)
                }
            }
            updateAllWidgets(context, isPlaying = controller?.isPlaying)
        }


        private fun querySongTitle(context: Context, uri: android.net.Uri?): String? {
            val id = uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() } ?: return null
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.TITLE),
                "${MediaStore.Audio.Media._ID} = ?",
                arrayOf(id.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)?.takeIf { it.isNotBlank() }
            }
            return null
        }

        private fun querySongArtist(context: Context, uri: android.net.Uri?): String? {
            val id = uri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() } ?: return null
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.ARTIST),
                "${MediaStore.Audio.Media._ID} = ?",
                arrayOf(id.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)?.takeIf { it.isNotBlank() }
            }
            return null
        }

        fun updateAllWidgets(context: Context, isPlaying: Boolean? = null) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, HarmonyMiniWidget::class.java))
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateWidget(context, manager, id, isPlaying)
                }
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isPlaying: Boolean? = null
        ) {
            val state = PlaybackPrefs(context).loadState()
            val views = RemoteViews(context.packageName, R.layout.widget_harmony_mini)

            val title = state.lastSongTitle.ifBlank { context.getString(R.string.nothing_playing) }
            val artist = state.lastSongArtist.ifBlank { context.getString(R.string.tap_a_song) }

            views.setTextViewText(R.id.widgetSongTitle, title)
            views.setTextViewText(R.id.widgetSongArtist, artist)

            val playPauseIcon = if (isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play
            views.setImageViewResource(R.id.widgetPlayPauseButton, playPauseIcon)

            val openAppIntent = Intent(context, LibraryActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetTextContainer, openPendingIntent)

            fun buildActionPendingIntent(action: String, requestCodeOffset: Int): PendingIntent {
                val actionIntent = Intent(context, HarmonyMiniWidget::class.java).apply {
                    this.action = action
                }
                return PendingIntent.getBroadcast(
                    context,
                    appWidgetId + requestCodeOffset,
                    actionIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            views.setOnClickPendingIntent(
                R.id.widgetPrevButton,
                buildActionPendingIntent(ACTION_WIDGET_PREV, 10000)
            )
            views.setOnClickPendingIntent(
                R.id.widgetPlayPauseButton,
                buildActionPendingIntent(ACTION_WIDGET_PLAY_PAUSE, 20000)
            )
            views.setOnClickPendingIntent(
                R.id.widgetNextButton,
                buildActionPendingIntent(ACTION_WIDGET_NEXT, 30000)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
