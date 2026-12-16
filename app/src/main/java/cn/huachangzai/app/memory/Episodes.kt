package cn.huachangzai.app.memory

import android.database.sqlite.SQLiteDatabase
import cn.huachangzai.app.ConversationLanguage

internal fun SQLiteDatabase.addEpisode(
    title: String, detail: String, kind: String, sources: List<Long>, expires: String? = null,
    category: String = "event",
): Long {
    val episode = compileStatement("""INSERT INTO episodes(title,detail,kind,source,expires,category,generated_at,source_updated_at)
        VALUES (?,?,?,?,?,?,strftime('%s','now'),(SELECT strftime('%s',date,'utc') FROM messages WHERE id=?))""").use {
        it.bindString(1, title)
        it.bindString(2, detail)
        it.bindString(3, kind)
        it.bindLong(4, sources.max())
        if (expires == null) it.bindNull(5) else it.bindString(5, expires)
        it.bindString(6, category)
        it.bindLong(7, sources.max())
        it.executeInsert()
    }
    for (message in sources) execSQL("INSERT INTO evidence VALUES (?,?)", arrayOf(episode, message))
    return episode
}

internal const val LIVE = "active = 1 AND (expires IS NULL OR expires >= date('now','localtime'))"

internal fun SQLiteDatabase.pendingNotes(indexed: Long, budget: Int): String = rawQuery(
    """SELECT id, detail FROM episodes WHERE $LIVE AND (id > ? OR expires IS NOT NULL)
       ORDER BY (kind IN ('remember','correct_memory')) DESC, source DESC LIMIT 40""", arrayOf(indexed.toString())
).use { cursor ->
    buildString {
        val limit = minOf(4_096, budget / 6)
        while (cursor.moveToNext()) {
            val line = "E${cursor.getLong(0)} ${cursor.getString(1)}"
            if (length + line.length > limit && isNotEmpty()) continue
            appendLine(line)
        }
    }
}

internal suspend fun MemoryStore.previousEdit(message: Long): String? = transaction {
    rawQuery("SELECT reply FROM edits WHERE message = ?", arrayOf(message.toString())).use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}

private fun SQLiteDatabase.hideTurn(source: Long) {
    execSQL("""UPDATE messages SET hidden = 1 WHERE id >= ? AND id < COALESCE(
        (SELECT min(id) FROM messages WHERE role = 'user' AND id > ?), 9223372036854775807)""", arrayOf(source, source))
}

private fun SQLiteDatabase.ids(sql: String, id: Long) = rawQuery(sql, arrayOf(id.toString())).use { cursor ->
    buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
}

private fun SQLiteDatabase.maskSource(source: Long, retained: String?) {
    hideTurn(source)
    if (!retained.isNullOrBlank()) {
        execSQL("INSERT OR REPLACE INTO message_redactions VALUES (?,?)", arrayOf(source, retained))
        execSQL("UPDATE messages SET hidden=0 WHERE id=?", arrayOf(source))
    }
}

internal suspend fun MemoryStore.revise(
    message: Long, operation: String, edit: MemoryEdit, language: ConversationLanguage,
): String = transaction {
    val clarify = language.text("我还没找到那件事，能再说一句是哪件吗？", "我未揾准嗰件事，讲多句系边件呀？")
    if (message != number("SELECT max(id) FROM messages WHERE role='user'")) return@transaction clarify
    if (operation != "forget_memory" && edit.detail.length !in 1..500) return@transaction clarify
    val episodes = mutableSetOf<Long>()
    val sources = mutableSetOf<Long>()
    val retained = mutableMapOf<Long, String>()
    for (ref in edit.refs) {
        val id = ref.drop(1).toLongOrNull() ?: return@transaction clarify
        if (ref.startsWith('E')) {
            val evidence = ids("SELECT message FROM evidence JOIN episodes ON episodes.id=episode WHERE $LIVE AND episode=?", id)
            if (evidence.isEmpty() || evidence.any { it >= message }) return@transaction clarify
            episodes.add(id)
            sources.addAll(evidence)
        } else {
            if (sourceText(id, message) == null) return@transaction clarify
            sources.add(id)
        }
    }
    // Only remove literal spans of the already visible text. Never accept replacement text from the model.
    for ((id, fragment) in edit.removals) {
        if (id !in sources || fragment.isBlank()) return@transaction clarify
        val body = retained[id] ?: sourceText(id, message) ?: return@transaction clarify
        if (!body.contains(fragment)) return@transaction clarify
        retained[id] = body.replace(fragment, "").trim(' ', '，', '。', '、', ',')
    }
    for (source in sources) {
        val linked = ids("SELECT episode FROM evidence JOIN episodes ON episodes.id=episode WHERE $LIVE AND message=?", source)
        if ("M$source" in edit.refs && linked.none { it in episodes }) {
            // If a raw source was indexed mid-request, re-check the target before changing it.
            if (linked.isNotEmpty() && source !in retained) return@transaction clarify
            val removed = edit.removals.filter { it.first == source }.map { it.second }
            for (id in linked) {
                val detail = rawQuery("SELECT title||detail FROM episodes WHERE id=?", arrayOf(id.toString())).use {
                    it.moveToFirst()
                    it.getString(0)
                }
                if (removed.any { detail.contains(it) }) return@transaction clarify
            }
        }
    }
    val replacement = if (operation == "forget_memory") null else
        addEpisode("明确修订", edit.detail, operation, listOf(message))
    if (operation != "remember") {
        for (source in sources) maskSource(source, retained[source])
        for (id in episodes) {
            if (replacement != null) {
                execSQL("""UPDATE episodes SET revision_group=coalesce(revision_group,
                    (SELECT coalesce(revision_group,id) FROM episodes WHERE id=?)),
                    uses=max(uses,(SELECT uses FROM episodes WHERE id=?)),
                    category=(SELECT category FROM episodes WHERE id=?) WHERE id=?""", arrayOf(id,id,id,replacement))
            }
            execSQL("""UPDATE episodes SET active=0, superseded_by=?, retired_reason=?,
                retired_at=strftime('%s','now') WHERE id=?""", arrayOf(replacement, operation, id))
        }
        execSQL("""UPDATE memory SET generation=generation+1, summary='', overview='', overview_hash='',
            summary_dirty=(summarized>cutoff), overview_dirty=1""")
    }
    // The request itself may repeat the obsolete value. Keep its replacement separately.
    hideTurn(message)
    val reply = when (operation) {
        "remember" -> language.text("好，我记下了。", "好，我记低咗。")
        "correct_memory" -> language.text("好，我改好了。", "好，我改好咗。")
        else -> language.text("好，那条记忆已撤回，以前的聊天还能重听。", "好，嗰条记忆撤回咗，旧对话仲可以重听。")
    }
    execSQL("INSERT INTO edits VALUES (?,?,?)", arrayOf(message, operation, reply))
    reply
}
