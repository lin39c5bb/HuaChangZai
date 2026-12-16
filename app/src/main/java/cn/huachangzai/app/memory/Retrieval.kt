package cn.huachangzai.app.memory

import android.database.sqlite.SQLiteDatabase

private fun String.snippet(words: List<String>): String {
    val first = words.map { indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
    val start = (first - 60).coerceAtLeast(0)
    return (if (start > 0) "…" else "") + drop(start).take(280).replace('\n', ' ').replace('\r', ' ')
}

internal fun SQLiteDatabase.findRecords(
    query: String, limit: Int, includeMessages: Boolean, message: Long? = null,
): String {
    val words = query.split(Regex("[，,、\\s]+")).filter { it.isNotBlank() }.distinct().take(6)
    val match = words.joinToString(" OR ") { "instr(snippet, ?) > 0" }.ifEmpty { "1" }
    // A source is redundant only for terms also present in one of its live episodes.
    val uncovered = words.indices.joinToString(" OR ") { index ->
        val term = "?${index + 1}"
        """(instr(m.body,$term)>0 AND NOT EXISTS (SELECT 1 FROM evidence v JOIN live e ON e.id=v.episode
            WHERE v.message=m.id AND instr(e.snippet,$term)>0))"""
    }.ifEmpty { "NOT EXISTS (SELECT 1 FROM evidence v JOIN live e ON e.id=v.episode WHERE v.message=m.id)" }
    val raw = if (!includeMessages) "" else """UNION ALL
        SELECT 'M'||m.id, m.date, m.body, m.id, 0 FROM visible_messages m
        WHERE m.role='user' AND m.id < (SELECT max(id) FROM messages) AND ($uncovered)"""
    val rows = rawQuery("""WITH live AS (
        SELECT id,source,title||' '||detail AS snippet FROM episodes WHERE $LIVE
    ) SELECT ref,day,snippet FROM (
        SELECT 'E'||e.id AS ref, m.date AS day, e.snippet, e.source AS origin, 1 AS preferred
        FROM live e JOIN messages m ON m.id=e.source WHERE $match
        $raw) ORDER BY origin DESC, preferred DESC LIMIT ?""", (words + limit.toString()).toTypedArray())
    val hits = mutableListOf<Long>()
    val result = rows.use { cursor ->
        buildString {
            while (cursor.moveToNext()) {
                val ref = cursor.getString(0)
                if (ref.startsWith('E')) hits.add(ref.drop(1).toLong())
                appendLine("$ref ${cursor.getString(1)} ${cursor.getString(2).snippet(words)}")
            }
        }
    }
    if (message != null) for (id in hits) {
        execSQL("""UPDATE episodes SET hits=hits+1, last_hit_message=? WHERE id=?
            AND (last_hit_message IS NULL OR last_hit_message < ?)""", arrayOf(message, id, message))
    }
    return result.ifBlank { "未查到相符记录。" }
}

internal suspend fun MemoryStore.search(query: String, message: Long? = null): String = transaction {
    findRecords(query, 8, true, message)
}

internal fun SQLiteDatabase.sourceText(id: Long, before: Long): String? = rawQuery(
    "SELECT body FROM visible_messages WHERE role='user' AND id=? AND id<?",
    arrayOf(id.toString(), before.toString())
).use { if (it.moveToFirst()) it.getString(0) else null }

internal suspend fun MemoryStore.readRecord(ref: String, message: Long, includeSources: Boolean = false): String? = transaction {
    val id = ref.drop(1).toLongOrNull() ?: return@transaction null
    if (ref.startsWith('M')) return@transaction sourceText(id, message)
    if (!ref.startsWith('E')) return@transaction null
    val detail = rawQuery("SELECT title||'：'||detail FROM episodes WHERE $LIVE AND id=?", arrayOf(id.toString())).use {
        if (!it.moveToFirst()) return@transaction null
        it.getString(0)
    }
    execSQL("""UPDATE episodes SET uses=uses+1, last_usage=strftime('%s','now'), last_used_message=?
        WHERE id=? AND (last_used_message IS NULL OR last_used_message < ?)""", arrayOf(message, id, message))
    if (!includeSources) return@transaction detail
    buildString {
        appendLine(detail)
        rawQuery("""SELECT m.id,m.date,m.body FROM evidence v JOIN visible_messages m ON m.id=v.message
            WHERE v.episode=? AND m.role='user' AND m.id<? ORDER BY m.id DESC LIMIT 8""",
            arrayOf(id.toString(), message.toString())).use { cursor ->
            while (cursor.moveToNext() && length < 6000) {
                appendLine("M${cursor.getLong(0)} ${cursor.getString(1)} ${cursor.getString(2)}")
            }
        }
    }.take(6000)
}
