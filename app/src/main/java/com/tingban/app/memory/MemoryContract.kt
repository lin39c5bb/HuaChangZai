package com.tingban.app.memory

data class ChatContext @JvmOverloads constructor(val messages: List<ChatMessage>, val notes: String, val overview: String = "")

enum class MemoryCommand { NONE, FORGOTTEN, NEED_SCOPE }

internal const val DEFAULT_BUDGET = 65_536

internal fun migrateBudget(saved: Map<String, String>): Map<String, String> {
    if ("budget_unit" in saved) return saved
    val previous = saved["context_budget"]?.toIntOrNull()
    val threshold = if (previous == null || previous == 12_000) DEFAULT_BUDGET else previous
    return saved + mapOf("context_budget" to threshold.toString(), "budget_unit" to "tokens")
}

// Conservative for short Cantonese messages. Providers can report actual prompt usage.
internal fun estimateTokens(text: String): Int {
    val ascii = text.count { it.code < 128 }
    return text.length - ascii + (ascii + 2) / 3
}

internal fun ChatMessage.cost() = estimateTokens(text) + 16 + if (photoPath == null) 0 else 768

internal fun List<ChatMessage>.turns(): List<List<ChatMessage>> {
    val turns = mutableListOf<MutableList<ChatMessage>>()
    for (message in this) {
        if (message.role == "user" || turns.isEmpty()) turns.add(mutableListOf())
        turns.last().add(message)
    }
    return turns
}

internal fun List<List<ChatMessage>>.recentTurns(tokens: Int): List<ChatMessage> {
    var remaining = tokens
    var first = size
    for (index in indices.reversed()) {
        remaining -= this[index].sumOf { it.cost() }
        if (remaining < 0 && first != size) break
        first = index
    }
    return drop(first).flatten()
}

internal fun List<ChatMessage>.compactThrough(budget: Int, manual: Boolean, used: Int): Long? {
    if (!manual && used < budget) return null
    val turns = turns()
    if (turns.size < 2) return null
    val keep = if (manual) turns.last() else turns.recentTurns(minOf(16_384, budget / 4))
    if (keep.size == size) return turns.first().last().id
    return getOrNull(size - keep.size - 1)?.id
}

internal const val OVERVIEW_BYTES = 10_000

internal fun String.fitOverview(budget: Int): String {
    val limit = minOf(4_096, budget / 8)
    var end = 0
    var bytes = 0
    while (end < length && end < limit) {
        val point = codePointAt(end)
        bytes += when {
            point <= 0x7f -> 1
            point <= 0x7ff -> 2
            point <= 0xffff -> 3
            else -> 4
        }
        val next = end + Character.charCount(point)
        if (bytes > OVERVIEW_BYTES || next > limit) break
        end = next
    }
    return substring(0, end)
}
