package com.example.harmony

import android.content.Context
import org.json.JSONArray

class PlaybackPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("harmony_playback_prefs", Context.MODE_PRIVATE)

    data class SavedState(
        val lastSongId: Long,
        val queueIds: List<Long>,
        val queueIndex: Int,
        val shuffleEnabled: Boolean
    )

    fun saveState(queue: List<Song>, index: Int, shuffleEnabled: Boolean) {
        val currentSongId = if (index in queue.indices) queue[index].id else -1L
        val idsArray = JSONArray()
        queue.forEach { idsArray.put(it.id) }

        prefs.edit()
            .putLong(KEY_LAST_SONG_ID, currentSongId)
            .putString(KEY_QUEUE_IDS, idsArray.toString())
            .putInt(KEY_QUEUE_INDEX, index)
            .putBoolean(KEY_SHUFFLE_ENABLED, shuffleEnabled)
            .apply()
    }

    fun saveShuffle(shuffleEnabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_SHUFFLE_ENABLED, shuffleEnabled)
            .apply()
    }

    fun loadState(): SavedState {
        val lastSongId = prefs.getLong(KEY_LAST_SONG_ID, -1L)
        val queueIndex = prefs.getInt(KEY_QUEUE_INDEX, 0)
        val shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false)
        val rawJson = prefs.getString(KEY_QUEUE_IDS, "[]").orEmpty()

        val queueIds = mutableListOf<Long>()
        val jsonArray = JSONArray(rawJson)
        for (i in 0 until jsonArray.length()) {
            queueIds.add(jsonArray.optLong(i, -1L))
        }

        return SavedState(
            lastSongId = lastSongId,
            queueIds = queueIds.filter { it != -1L },
            queueIndex = queueIndex,
            shuffleEnabled = shuffleEnabled
        )
    }

    companion object {
        private const val KEY_LAST_SONG_ID = "last_song_id"
        private const val KEY_QUEUE_IDS = "last_queue_ids"
        private const val KEY_QUEUE_INDEX = "last_queue_index"
        private const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"
    }
}