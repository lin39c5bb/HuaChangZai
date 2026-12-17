package cn.huachangzai.app.memory

import android.database.sqlite.SQLiteDatabase

internal data class CallDiagnostics(val pending: Long, val total: Long, val page: Int, val text: String) {
    val hasNext get() = (page + 1) * PAGE_SIZE < total
}

private const val PAGE_SIZE = 5

internal suspend fun MemoryStore.callDiagnostics(requestedPage: Int): CallDiagnostics = transaction {
    val total = number("SELECT count(*) FROM calls")
    val pending = number("SELECT count(DISTINCT session) FROM call_messages WHERE processed=0")
    val page = requestedPage.coerceIn(0, ((total - 1) / PAGE_SIZE).toInt())
    val generation = progress().generation
    val text = rawQuery("""SELECT session, datetime(started,'unixepoch','localtime'), title, summary, generation,
        failures, datetime(retry_at,'unixepoch','localtime'), last_error,
        EXISTS(SELECT 1 FROM call_messages t WHERE t.session=c.session AND t.processed=0)
        FROM calls c ORDER BY started DESC,session LIMIT ? OFFSET ?""",
        arrayOf(PAGE_SIZE.toString(), (page * PAGE_SIZE).toString())).use { rows ->
        buildString {
            while (rows.moveToNext()) {
                val session = rows.getString(0)
                val failures = rows.getInt(5)
                val state = when {
                    session == activeCall -> "通话中"
                    rows.getInt(8) == 0 -> "已整理"
                    failures >= 3 -> "等待手动重试"
                    failures > 0 -> "下次重试 ${rows.getString(6)}"
                    else -> "待整理"
                }
                appendLine("${rows.getString(1)} · $state")
                if (failures > 0) appendLine("连续失败 $failures 次 · ${rows.getString(7)}")
                if (rows.getLong(4) == generation || rows.getString(3).isBlank()) {
                    appendLine(rows.getString(2).ifBlank { "暂无标题" })
                    appendLine(rows.getString(3).ifBlank { "暂无通话摘要" })
                } else appendLine("记忆已修订，旧摘要已停用")
                appendLine(callEpisodes(session))
                appendLine()
            }
        }.trim()
    }
    CallDiagnostics(pending, total, page, text)
}

private fun SQLiteDatabase.callEpisodes(session: String): String = rawQuery(
    """SELECT e.id,e.title,group_concat('M'||v.message, '、'),e.detail FROM episodes e
        JOIN evidence v ON v.episode=e.id JOIN call_messages t ON t.message=v.message
        WHERE t.session=? AND e.kind='episode' AND e.active=1
        GROUP BY e.id ORDER BY e.id""", arrayOf(session)
).use { rows ->
    buildString {
        append("有效经历 ${rows.count} 条")
        while (rows.moveToNext()) {
            append("\nE${rows.getLong(0)} ${rows.getString(1)} · ${rows.getString(2)}")
            append("\n${rows.getString(3)}")
        }
    }
}
