package com.example.data

import android.content.Context

class StatsStore(context: Context) {
    private val prefs = context.getSharedPreferences("pitchguess_stats", Context.MODE_PRIVATE)

    fun load(): PlayerStats = PlayerStats(
        streak = prefs.getInt(KEY_STREAK, 0),
        bestStreak = prefs.getInt(KEY_BEST_STREAK, 0),
        totalWins = prefs.getInt(KEY_TOTAL_WINS, 0),
        totalPoints = prefs.getInt(KEY_TOTAL_POINTS, 0)
    )

    fun recordWin(pointsEarned: Int): PlayerStats {
        val current = load()
        val newStreak = current.streak + 1
        val updated = PlayerStats(
            streak = newStreak,
            bestStreak = maxOf(current.bestStreak, newStreak),
            totalWins = current.totalWins + 1,
            totalPoints = current.totalPoints + pointsEarned
        )
        save(updated)
        return updated
    }

    fun recordLoss(): PlayerStats {
        val current = load()
        val updated = current.copy(streak = 0)
        save(updated)
        return updated
    }

    fun loadRecentPlayers(): List<String> {
        val raw = prefs.getString(KEY_RECENT_PLAYERS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("||").map { it.trim() }.filter { it.isNotBlank() }
    }

    fun recordRecentPlayer(name: String): List<String> {
        val cleaned = name.trim()
        if (cleaned.isBlank()) return loadRecentPlayers()
        val updated = (loadRecentPlayers().filterNot { it.equals(cleaned, ignoreCase = true) } + cleaned)
            .takeLast(MAX_RECENT_PLAYERS)
        prefs.edit()
            .putString(KEY_RECENT_PLAYERS, updated.joinToString("||"))
            .apply()
        return updated
    }

    fun clearRecentPlayers() {
        prefs.edit()
            .remove(KEY_RECENT_PLAYERS)
            .apply()
    }

    private fun save(stats: PlayerStats) {
        prefs.edit()
            .putInt(KEY_STREAK, stats.streak)
            .putInt(KEY_BEST_STREAK, stats.bestStreak)
            .putInt(KEY_TOTAL_WINS, stats.totalWins)
            .putInt(KEY_TOTAL_POINTS, stats.totalPoints)
            .apply()
    }

    private companion object {
        const val KEY_STREAK = "streak"
        const val KEY_BEST_STREAK = "best_streak"
        const val KEY_TOTAL_WINS = "total_wins"
        const val KEY_TOTAL_POINTS = "total_points"
        const val KEY_RECENT_PLAYERS = "recent_players"
        const val MAX_RECENT_PLAYERS = 50
    }
}
