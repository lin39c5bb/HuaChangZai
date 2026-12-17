package cn.huachangzai.app.memory

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.time.LocalDate

internal inline fun <T> SQLiteDatabase.atomic(block: SQLiteDatabase.() -> T): T {
    beginTransactionNonExclusive()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

internal fun SQLiteDatabase.number(sql: String): Long = rawQuery(sql, null).use {
    check(it.moveToFirst())
    it.getLong(0)
}

internal data class Progress(
    val generation: Long, val cutoff: Long, val summarized: Long, val extracted: Long,
    val summary: String, val target: Long, val overview: String, val indexed: Long,
    val summaryDirty: Boolean, val overviewDirty: Boolean, val extractionTarget: Long,
)

internal fun SQLiteDatabase.progress() = rawQuery(
    """SELECT generation, cutoff, summarized, extracted, summary, target, overview, indexed_id,
        summary_dirty, overview_dirty, extraction_target FROM memory""", null
).use {
    check(it.moveToFirst())
    Progress(it.getLong(0), it.getLong(1), it.getLong(2), it.getLong(3), it.getString(4),
        it.getLong(5), it.getString(6), it.getLong(7), it.getInt(8) != 0, it.getInt(9) != 0, it.getLong(10))
}

internal fun Cursor.asMessage() = ChatMessage(getLong(0), getString(1), getString(2), getString(3), getString(4), getString(5))

internal const val MESSAGE_COLUMNS = "id, role, body, photo, audio, date"

internal fun SQLiteDatabase.range(after: Long, through: Long = Long.MAX_VALUE): List<ChatMessage> = rawQuery(
    "SELECT $MESSAGE_COLUMNS FROM visible_messages WHERE id > ? AND id <= ? AND id NOT IN (SELECT message FROM call_messages) ORDER BY id",
    arrayOf(after.toString(), through.toString())
).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.asMessage()) } }

class MemoryStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "huachangzai.db", null, 4) {
    @Volatile internal var activeCall: String? = null
    @Volatile internal var liveSummary: LiveSummary? = null
    internal var callStarted = 0L

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, body TEXT NOT NULL, photo TEXT, audio TEXT, date TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE memory (id INTEGER PRIMARY KEY CHECK (id = 1), generation INTEGER NOT NULL DEFAULT 0,
            cutoff INTEGER NOT NULL DEFAULT 0, summarized INTEGER NOT NULL DEFAULT 0, extracted INTEGER NOT NULL DEFAULT 0,
            summary TEXT NOT NULL DEFAULT '', target INTEGER NOT NULL DEFAULT 0, overview TEXT NOT NULL DEFAULT '',
            indexed_id INTEGER NOT NULL DEFAULT 0, overview_hash TEXT NOT NULL DEFAULT '',
            summary_dirty INTEGER NOT NULL DEFAULT 0, overview_dirty INTEGER NOT NULL DEFAULT 0,
            extraction_target INTEGER NOT NULL DEFAULT 0, last_extraction INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("INSERT INTO memory (id) VALUES (1)")
        db.execSQL("ALTER TABLE messages ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE messages ADD COLUMN created_at INTEGER")
        db.execSQL("CREATE TABLE episodes (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, detail TEXT NOT NULL, kind TEXT NOT NULL, source INTEGER NOT NULL, expires TEXT, active INTEGER NOT NULL DEFAULT 1, uses INTEGER NOT NULL DEFAULT 0, generated_at INTEGER, source_updated_at INTEGER, last_usage INTEGER, last_used_message INTEGER, category TEXT NOT NULL DEFAULT 'event', hits INTEGER NOT NULL DEFAULT 0, last_hit_message INTEGER, revision_group INTEGER, superseded_by INTEGER, retired_reason TEXT, retired_at INTEGER)")
        db.execSQL("CREATE TABLE evidence (episode INTEGER, message INTEGER, PRIMARY KEY (episode, message))")
        db.execSQL("CREATE INDEX evidence_message ON evidence(message)")
        db.execSQL("CREATE TABLE edits (message INTEGER PRIMARY KEY, operation TEXT NOT NULL, reply TEXT NOT NULL)")
        db.execSQL("CREATE TABLE message_redactions(message_id INTEGER PRIMARY KEY, visible_text TEXT NOT NULL)")
        db.execSQL("""CREATE VIEW visible_messages AS SELECT m.id, m.role, coalesce(r.visible_text,m.body) AS body,
            CASE WHEN r.message_id IS NULL THEN m.photo END AS photo, m.audio, m.date, m.created_at
            FROM messages m LEFT JOIN message_redactions r ON r.message_id=m.id
            WHERE m.hidden=0 AND m.id > (SELECT cutoff FROM memory)""")
        createCallIndex(db)
    }

    private fun createCallIndex(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE calls(session TEXT PRIMARY KEY, started INTEGER NOT NULL, ended INTEGER,
            title TEXT NOT NULL DEFAULT '', summary TEXT NOT NULL DEFAULT '', generation INTEGER NOT NULL DEFAULT 0,
            failures INTEGER NOT NULL DEFAULT 0, retry_at INTEGER NOT NULL DEFAULT 0, last_error TEXT NOT NULL DEFAULT '')""")
        db.execSQL("""CREATE TABLE call_messages(message INTEGER PRIMARY KEY, session TEXT NOT NULL,
            processed INTEGER NOT NULL DEFAULT 0, played_ms INTEGER NOT NULL DEFAULT 0, duration_ms INTEGER NOT NULL DEFAULT 0, heard INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX call_history ON call_messages(session, message)")
        db.execSQL("CREATE INDEX pending_calls ON call_messages(processed, session, message)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 1) createCallIndex(db)
        if (oldVersion == 2) db.execSQL("ALTER TABLE call_messages ADD COLUMN heard INTEGER NOT NULL DEFAULT 0")
        if (oldVersion in 2..3) {
            db.execSQL("ALTER TABLE calls ADD COLUMN failures INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE calls ADD COLUMN retry_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE calls ADD COLUMN last_error TEXT NOT NULL DEFAULT ''")
        }
    }

    internal suspend fun <T> transaction(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) {
        writableDatabase.atomic(block)
    }

    suspend fun messages(limit: Int = 200): List<ChatMessage> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("""SELECT id,role,body,photo,audio,date,NULL AS session,0 AS seconds FROM messages
            WHERE id NOT IN (SELECT message FROM call_messages)
            UNION ALL SELECT min(m.id),'call',c.title,NULL,NULL,datetime(c.started,'unixepoch','localtime'),c.session,
                max(0,coalesce(c.ended,max(m.created_at))-c.started)
            FROM calls c JOIN call_messages t ON t.session=c.session JOIN messages m ON m.id=t.message
            GROUP BY c.session ORDER BY id DESC LIMIT ?""", arrayOf(limit.coerceIn(1, 1_000).toString())).use { rows ->
            buildList {
                while (rows.moveToNext()) add(rows.asMessage().copy(session = rows.getString(6), callSeconds = rows.getLong(7)))
            }.asReversed()
        }
    }

    suspend fun setAudioPath(id: Long, audioPath: String) = transaction {
        execSQL("UPDATE messages SET audio = ? WHERE id = ?", arrayOf(audioPath, id))
    }

    suspend fun append(role: String, text: String, photoPath: String? = null, audioPath: String? = null, callId: String? = null) = transaction {
        require(role == "user" || role == "assistant")
        val date = LocalDate.now().toString()
        val id = compileStatement("INSERT INTO messages (role, body, photo, audio, date, created_at) VALUES (?, ?, ?, ?, ?, strftime('%s','now'))").use {
            it.bindString(1, role)
            it.bindString(2, text)
            if (photoPath == null) it.bindNull(3) else it.bindString(3, photoPath)
            if (audioPath == null) it.bindNull(4) else it.bindString(4, audioPath)
            it.bindString(5, date)
            it.executeInsert()
        }
        if (callId != null) {
            execSQL("INSERT OR IGNORE INTO calls(session,started) VALUES (?,?)", arrayOf(callId, callStarted))
            execSQL("INSERT INTO call_messages(message,session) VALUES (?,?)", arrayOf(id, callId))
        }
        if (role == "assistant") {
            execSQL("""UPDATE messages SET hidden = 1 WHERE id = ? AND
                (SELECT max(id) FROM messages WHERE role='user') IN (SELECT message FROM edits)""", arrayOf(id))
        }
        if (role == "user" && photoPath == null && commandType(text) == MemoryCommand.FORGOTTEN) {
            execSQL("""UPDATE memory SET generation = generation + 1, cutoff = ?, summarized = ?, extracted = ?,
                target = 0, extraction_target=0, summary_dirty=0, overview_dirty=0, last_extraction=strftime('%s','now'), summary = '', overview = '', overview_hash = '', indexed_id = 0""", arrayOf(id, id, id))
            execSQL("UPDATE episodes SET active = 0 WHERE active = 1")
        }
        ChatMessage(id, role, text, photoPath, audioPath, date)
    }

    fun commandType(text: String): MemoryCommand {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(Regex("[\\s\\p{P}]+"), "")
        if (normalized in resetCommands) return MemoryCommand.FORGOTTEN
        if (forgetPrefixes.any { normalized.startsWith(it) }) return MemoryCommand.NEED_SCOPE
        return MemoryCommand.NONE
    }

    suspend fun prepareContext(budget: Int = DEFAULT_BUDGET): ChatContext = transaction {
        val state = progress()
        val session = activeCall
        val rolling = liveSummary?.takeIf { it.session == session && it.generation == state.generation }
        val daily = range(state.summarized)
        val history = if (session == null) daily else daily.turns().takeLast(3).flatten().map { it.copy(photoPath = null) } +
            callContext(session).filter { it.id > (rolling?.through ?: 0) }
        val newest = history.lastOrNull { it.role == "user" }
        val overview = if (state.overviewDirty) fallbackOverview(budget) else state.overview.fitOverview(budget)
        val summary = state.summary.take(minOf(4_096, budget / 6))
        val notes = buildString {
            if (rolling != null) appendLine("本次通话前文：${rolling.text}")
            append(callNotes(session, state.generation, budget))
            if (summary.isNotBlank()) appendLine("对话摘要（截至消息 ${state.summarized}）：$summary")
            val updates = pendingNotes(state.indexed, budget)
            if (updates.isNotBlank()) appendLine("最新记录（优先于旧摘要）：\n$updates")
        }.trim()
        val reference = newest?.text?.let { text -> photoReferenceWords.any { it in text } } == true
        val previous = if (!reference) null else rawQuery(
            "SELECT $MESSAGE_COLUMNS FROM visible_messages WHERE id > ? AND photo IS NOT NULL ORDER BY id DESC LIMIT 1",
            arrayOf(state.cutoff.toString())
        ).use { if (it.moveToFirst()) it.asMessage().copy(text = "较早传过的照片") else null }
        val turns = history.turns()
        val remaining = budget - estimateTokens(notes) - estimateTokens(overview) - 256
        val kept = turns.recentTurns(remaining)
        val photos = if (reference) kept else turns.takeLast(2).flatten()
        val imageIds = photos.filter { it.photoPath != null }.takeLast(3).map { it.id }
        val extra = previous?.takeIf { photo -> kept.none { it.id == photo.id } }
        val messages = kept.map { if (it.id in imageIds) it else it.copy(photoPath = null) }
        ChatContext((messages + listOfNotNull(extra)).sortedBy { it.id }, notes, overview)
    }

    suspend fun diagnostics(): String = transaction {
        val state = progress()
        val count = number("SELECT COUNT(*) FROM episodes WHERE active = 1")
        val retired = number("SELECT COUNT(*) FROM episodes WHERE active = 0")
        val recent = range(state.summarized)
        buildString {
            appendLine("近期 ${recent.size} 条消息，约 ${recent.sumOf { it.cost() }} tokens（仅消息）")
            appendLine("清空截至 #${state.cutoff}，压缩截至 #${state.summarized}，提取截至 #${state.extracted}")
            appendLine("压缩目标 ${state.target.takeIf { it > 0 } ?: "无"}，总览已评估至 E${state.indexed}")
            val unindexed = number("SELECT count(*) FROM episodes WHERE active=1 AND id>${state.indexed}")
            appendLine("摘要待修复 ${state.summaryDirty}，总览待重建 ${state.overviewDirty}，提取目标 ${state.extractionTarget}")
            appendLine("尚未评估进总览的新增记忆 $unindexed 条")
            val pendingCalls = number("SELECT count(DISTINCT session) FROM call_messages WHERE processed=0")
            appendLine("待整理通话 $pendingCalls 次")
            appendLine("经历及修订 $count 条，已撤回或替代 $retired 条")
            appendLine("总览占用 ${state.overview.toByteArray().size} / $OVERVIEW_BYTES 字节")
            appendLine("\n记忆总览\n${state.overview.ifBlank { "暂无" }}")
            appendLine("\n日常对话摘要\n${state.summary.ifBlank { "暂无" }}")
            appendLine("\n最近记录\n${findRecords("", 12, includeMessages = false)}")
        }
    }

    private companion object {
        val resetCommands = setOf("清空所有記憶", "清空所有记忆", "忘記所有嘢", "忘记所有嘢", "忘記所有記憶", "忘记所有记忆")
        val forgetPrefixes = setOf("幫我忘記", "帮我忘记", "你忘記", "你忘记", "請忘記", "请忘记", "唔好再記住", "唔好再记住", "唔好記住", "唔好记住", "唔好再提")
        val photoReferenceWords = listOf("張相", "张相", "嗰張", "嗰张", "呢張", "呢张", "第幾張", "圖片", "图片", "照片", "張圖", "張通知", "第二張", "第一張", "第一张", "第二张")
    }
}
