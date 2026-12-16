package cn.huachangzai.app.memory

import org.json.JSONArray
import org.json.JSONObject

private fun tool(name: String, description: String, vararg fields: String): JSONObject {
    val properties = JSONObject()
    for (field in fields) properties.put(field, JSONObject().put("type", "string"))
    if (name == "read_memory") properties.put("include_sources", JSONObject().put("type", "boolean"))
    if (name == "forget_memory" || name == "correct_memory") {
        properties.put("refs", JSONObject("""{"type":"array","items":{"type":"string"},"minItems":1}"""))
        properties.put("redactions", JSONObject("""{"type":"array","items":{"type":"object",
            "properties":{"ref":{"type":"string"},"remove":{"type":"string"}},
            "required":["ref","remove"],"additionalProperties":false}}"""))
    }
    val parameters = JSONObject().put("type", "object").put("properties", properties)
        .put("additionalProperties", false).put("required", JSONArray(fields.toList()))
    return JSONObject().put("type", "function").put("function", JSONObject()
        .put("name", name).put("description", description).put("parameters", parameters))
}

internal val memoryTools = listOf(
    tool("search_memory", "查询本机经历和原话，query 用空格分隔人名、别名或关键词。空串查最近记录。", "query"),
    tool("read_memory", "按总览或搜索返回的 E 或 M 编号读取细节。include_sources=true 可查看经历对应的可见原话及编号。", "ref"),
    tool("remember", "仅用户本轮明确要求记住时调用。detail 是完整独立事实，最多500字。", "detail"),
    tool("correct_memory", "用户本轮明确更正时，先搜索，refs 列出同一事实的所有相关记录。detail 只含更正后的完整事实。", "refs", "detail"),
    tool("forget_memory", "仅本轮明确要求遗忘才调用。先搜索，refs 列出同一事实的所有相关记录，歧义时先询问。", "refs"),
)

internal data class MemoryEdit(val refs: Set<String>, val detail: String, val removals: List<Pair<Long, String>>)

internal fun parseEdit(name: String, args: JSONObject, found: Set<String>): MemoryEdit? {
    val detail = (args.opt("detail") as? String).orEmpty().trim()
    if (name == "remember") return MemoryEdit(emptySet(), detail, emptyList())
    val refs = args.optJSONArray("refs") ?: return null
    if (refs.length() !in 1..24) return null
    val selected = List(refs.length()) { refs.optString(it) }.toSet()
    if (!found.containsAll(selected)) return null
    val spans = args.optJSONArray("redactions")
    if (spans == null && args.has("redactions")) return null
    val removals = mutableListOf<Pair<Long, String>>()
    if (spans != null) for (index in 0 until spans.length()) {
        val item = spans.optJSONObject(index) ?: return null
        val ref = item.optString("ref")
        if (!ref.startsWith('M')) return null
        val id = ref.drop(1).toLongOrNull() ?: return null
        removals.add(id to (item.opt("remove") as? String ?: return null))
    }
    return MemoryEdit(selected, detail, removals)
}
