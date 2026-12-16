package com.tingban.app.memory

import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import java.security.MessageDigest

private const val MAX_CANDIDATES = 128
private const val RECENT_SLOTS = 16

internal data class OverviewInput(val text: String, val hash: String, val evaluatedThrough: Long, val unchanged: Boolean)

// A search hit only breaks ties between records with the same number of explicit reads.
private fun SQLiteDatabase.rankedEpisodes() = rawQuery(
        """WITH recent AS (
            SELECT id FROM episodes WHERE active=1 AND expires IS NULL AND kind='episode'
            ORDER BY source DESC, id DESC LIMIT $RECENT_SLOTS
        )
        SELECT e.id, m.date, e.source, e.kind, e.title, e.detail, e.category
        FROM episodes e JOIN messages m ON m.id=e.source
        WHERE e.active=1 AND e.expires IS NULL AND (
            e.kind IN ('remember','correct_memory','legacy') OR
            e.category='relation' OR
            coalesce(e.last_usage,e.source_updated_at,e.generated_at,0) >= CAST(strftime('%s','now') AS INTEGER) -
                86400 * CASE e.category WHEN 'habit' THEN 365 WHEN 'preference' THEN 365
                    WHEN 'mood' THEN 30 ELSE 180 END
        )
        ORDER BY (e.kind IN ('remember','correct_memory')) DESC,
            (e.id IN (SELECT id FROM recent)) DESC, e.uses DESC, min(e.hits, 3) DESC,
            coalesce(e.last_usage,e.source_updated_at,e.generated_at,0) DESC, e.source DESC, e.id DESC
        LIMIT $MAX_CANDIDATES""", null
    )

// Keep the most important records first while a replacement overview is pending or offline.
internal fun SQLiteDatabase.fallbackOverview(budget: Int): String = rankedEpisodes().use { cursor ->
    buildString {
        while (cursor.moveToNext() && length < minOf(4_096, budget / 8)) {
            appendLine("E${cursor.getLong(0)} ${cursor.getString(1)} ${cursor.getString(5)}")
        }
    }.fitOverview(budget)
}

// Ranking chooses membership. Stable serialization keeps changes in rank alone from causing a model call.
internal fun SQLiteDatabase.overviewInput(budget: Int): OverviewInput {
    val through = number("SELECT coalesce(max(id),0) FROM episodes")
    val candidates = rankedEpisodes().use { cursor ->
        val lines = sortedMapOf<Long, String>()
        var remaining = (budget / 2).coerceIn(800, 8_192)
        while (cursor.moveToNext()) {
            val id = cursor.getLong(0)
            val line = "E$id ${cursor.getString(1)} 来源消息 ${cursor.getLong(2)} ${cursor.getString(3)} " +
                "${cursor.getString(6)} ${cursor.getString(4)}：${cursor.getString(5)}"
            val cost = estimateTokens(line) + 1
            if (cost > remaining) continue
            lines[id] = line
            remaining -= cost
        }
        lines.values.joinToString("\n")
    }
    val digest = MessageDigest.getInstance("SHA-256").digest("v2:${minOf(3_000, budget / 8)}:$candidates".toByteArray())
    val hash = Base64.encodeToString(digest, Base64.NO_WRAP)
    val unchanged = rawQuery("SELECT overview_hash FROM memory", null).use { it.moveToFirst() && it.getString(0) == hash }
    return OverviewInput(candidates, hash, through, unchanged)
}
