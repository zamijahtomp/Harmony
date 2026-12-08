package com.example.harmony

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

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
        if (intent.action == ACTION_WIDGET_OPEN_OR_PLAY) {
            val launchIntent = Intent(context, LibraryActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            context.startActivity(launchIntent)
        }
    }

    companion object {
        const val ACTION_WIDGET_OPEN_OR_PLAY = "com.example.harmony.ACTION_WIDGET_OPEN_OR_PLAY"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, HarmonyMiniWidget::class.java))
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val state = PlaybackPrefs(context).loadState()
            val views = RemoteViews(context.packageName, R.layout.widget_harmony_mini)

            val title = state.lastSongTitle.ifBlank { context.getString(R.string.nothing_playing) }
            val artist = state.lastSongArtist.ifBlank { context.getString(R.string.tap_a_song) }

            views.setTextViewText(R.id.widgetSongTitle, title)
            views.setTextViewText(R.id.widgetSongArtist, artist)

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

            val actionIntent = Intent(context, HarmonyMiniWidget::class.java).apply {
                action = ACTION_WIDGET_OPEN_OR_PLAY
            }
            val actionPendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId + 10000,
                actionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetPlayPauseButton, actionPendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}