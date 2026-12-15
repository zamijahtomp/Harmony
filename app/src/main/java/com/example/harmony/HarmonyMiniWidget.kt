package com.example.harmony

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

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
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()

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
                            // If nothing is loaded yet in the session, open LibraryActivity to start
                            val launchIntent = Intent(appContext, LibraryActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            }
                            appContext.startActivity(launchIntent)
                        }
                    }
                }
                updateAllWidgets(appContext, isPlaying = controller.isPlaying)
            } catch (_: Exception) {
                updateAllWidgets(appContext)
            } finally {
                MediaController.releaseFuture(future)
                pendingResult.finish()
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    companion object {
        const val ACTION_WIDGET_PREV = "com.example.harmony.ACTION_WIDGET_PREV"
        const val ACTION_WIDGET_PLAY_PAUSE = "com.example.harmony.ACTION_WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.example.harmony.ACTION_WIDGET_NEXT"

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
