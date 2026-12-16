package cn.huachangzai.app.memory

private val leakedDate = Regex("""^\s*[（(]发言日期\s*[:：]?\s*\d{4}-\d{2}-\d{2}[）)]\s*""")

internal fun String.replyBody(): String {
    var body = this
    while (true) {
        val prefix = leakedDate.find(body) ?: return body
        body = body.substring(prefix.range.last + 1)
    }
}

data class ChatMessage(
    val id: Long,
    val role: String,
    val text: String,
    val photoPath: String? = null,
    val audioPath: String? = null,
    val date: String = java.time.LocalDate.now().toString()
)
