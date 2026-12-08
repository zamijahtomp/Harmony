package com.example.harmony

import android.content.Context
import org.json.JSONArray

class PlaybackPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("harmony_playback_prefs", Context.MODE_PRIVATE)

    data class SavedState(
        val lastSongId: Long,
        val lastSongTitle: String,
        val lastSongArtist: String,
        val queueIds: List<Long>,
        val queueIndex: Int,
        val shuffleEnabled: Boolean
    )

    fun saveState(queue: List<Song>, index: Int, shuffleEnabled: Boolean) {
        val currentSong = if (index in queue.indices) queue[index] else null
        val idsArray = JSONArray()
        queue.forEach { idsArray.put(it.id) }

        prefs.edit()
            .putLong(KEY_LAST_SONG_ID, currentSong?.id ?: -1L)
            .putString(KEY_LAST_SONG_TITLE, currentSong?.title.orEmpty())
            .putString(KEY_LAST_SONG_ARTIST, currentSong?.artist.orEmpty())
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
        val lastSongTitle = prefs.getString(KEY_LAST_SONG_TITLE, "").orEmpty()
        val lastSongArtist = prefs.getString(KEY_LAST_SONG_ARTIST, "").orEmpty()
        val queueIndex = prefs.getInt(KEY_QUEUE_INDEX, 0)
        val shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false)
        val rawJson = prefs.getString(KEY_QUEUE_IDS, "[]").orEmpty()

        val queueIds = mutableListOf<Long>()
        val jsonArray = JSONArray(rawJson)
        for (i in 0 until jsonArray.length()) {
            val id = jsonArray.optLong(i, -1L)
            if (id != -1L) queueIds.add(id)
        }

        return SavedState(
            lastSongId = lastSongId,
            lastSongTitle = lastSongTitle,
            lastSongArtist = lastSongArtist,
            queueIds = queueIds,
            queueIndex = queueIndex,
            shuffleEnabled = shuffleEnabled
        )
    }

    companion object {
        private const val KEY_LAST_SONG_ID = "last_song_id"
        private const val KEY_LAST_SONG_TITLE = "last_song_title"
        private const val KEY_LAST_SONG_ARTIST = "last_song_artist"
        private const val KEY_QUEUE_IDS = "last_queue_ids"
        private const val KEY_QUEUE_INDEX = "last_queue_index"
        private const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"
    }
}