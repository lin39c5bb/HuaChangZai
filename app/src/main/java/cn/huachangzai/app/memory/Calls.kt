package cn.huachangzai.app.memory

import android.database.sqlite.SQLiteDatabase

internal suspend fun MemoryStore.transcript(session: String): List<ChatMessage> = transaction {
    rawQuery("""SELECT m.id,m.role,m.body,m.photo,m.audio,datetime(m.created_at,'unixepoch','localtime'),
        t.heard,t.played_ms,t.duration_ms FROM messages m JOIN call_messages t ON m.id=t.message
        WHERE t.session=? ORDER BY m.id""", arrayOf(session)).use { rows ->
        buildList {
            while (rows.moveToNext()) add(rows.asMessage().copy(heard = rows.getInt(6), playedMs = rows.getInt(7), durationMs = rows.getInt(8)))
        }
    }
}

internal suspend fun MemoryStore.played(id: Long, position: Int, duration: Int, heard: Int = 0) = transaction {
    execSQL("UPDATE call_messages SET played_ms=?,duration_ms=?,heard=? WHERE message=?", arrayOf(position, duration, heard, id))
}

internal suspend fun MemoryStore.endCall(session: String, ended: Long) = transaction {
    execSQL("UPDATE calls SET ended=? WHERE session=?", arrayOf(ended, session))
}

// Preserve the full reply in the archive. Playback time cannot identify an exact word boundary.
internal fun SQLiteDatabase.callContext(session: String, pendingOnly: Boolean = false): List<ChatMessage> =
    rawQuery("""SELECT v.id,v.role,v.body,v.photo,v.audio,v.date,t.played_ms,t.duration_ms,t.heard
        FROM visible_messages v JOIN call_messages t ON v.id=t.message
        WHERE t.session=? AND (t.processed=0 OR ?='0') ORDER BY v.id""",
        arrayOf(session, if (pendingOnly) "1" else "0")).use { rows ->
        buildList {
            while (rows.moveToNext()) {
                val message = rows.asMessage()
                val position = rows.getInt(6)
                add(if (message.role == "assistant" && position >= 0) {
                    val heard = rows.getInt(8)
                    val heardText = message.text.take(heard)
                    message.copy(text = if (heard > 0) "$heardText【播报被打断，后文未确认听到】"
                        else "【回复仅播放了 $position 毫秒，未确认听到内容】")
                } else message)
            }
        }
    }

internal fun SQLiteDatabase.callNotes(active: String?, generation: Long, budget: Int): String {
    val previous = rawQuery("""SELECT t.session,c.summary,c.generation,max(t.message),v.date FROM call_messages t
        JOIN calls c ON c.session=t.session JOIN visible_messages v ON v.id=t.message
        WHERE t.session<>? GROUP BY t.session ORDER BY max(t.message) DESC LIMIT 1""", arrayOf(active.orEmpty()))
    return previous.use { row ->
        if (!row.moveToFirst()) return ""
        val after = number("SELECT count(*) FROM visible_messages WHERE role='user' AND id>" + row.getLong(3) +
            " AND id NOT IN (SELECT message FROM call_messages)")
        if (after > 6 && active == null) return ""
        buildString {
            appendLine("上次通话（" + row.getString(4) + "）：")
            if (row.getLong(2) == generation) appendLine(row.getString(1))
            if (after <= 3) {
                for (message in callContext(row.getString(0)).turns().takeLast(2).flatten()) {
                    appendLine(message.role + "：" + message.text.take(budget / 24))
                }
            }
        }.take(minOf(1600, budget / 4)) + "\n"
    }
}

internal data class LiveSummary(val session: String, val generation: Long, val through: Long, val text: String)

// Only the current call uses this rolling summary. End-of-call extraction reads the original turns.
internal suspend fun MemoryStore.compactCall(budget: Int, generate: suspend (String) -> String) {
    val session = activeCall ?: return
    val (generation, history) = transaction { progress().generation to callContext(session) }
    val prior = liveSummary?.takeIf { it.session == session && it.generation == generation }
    val pending = history.filter { it.id > (prior?.through ?: 0) }
    if (pending.sumOf { it.cost() } < budget / 2) return
    val through = pending.compactThrough(budget / 2, false, budget) ?: return
    val limit = minOf(1200, budget / 8)
    val summary = generate("""把本次通话较早部分压缩为最多 $limit 字的衔接摘要。只输出摘要，区分说话人、计划和结果，标明没说完或播放被打断的内容。
        旧摘要：${prior?.text.orEmpty()}
        发言：${pending.takeWhile { it.id <= through }.transcript()}""").trim().take(limit)
    if (summary.isNotEmpty()) liveSummary = LiveSummary(session, generation, through, summary)
}
