package cn.huachangzai.app.services

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal enum class WebProvider(val id: String, val label: String, val keyField: String, val base: String, val fetchPath: String) {
    DEEPSEEK("deepseek", "DeepSeek", "deepseekWebKey", "https://api.deepseek.com/v1/tools", "fetch"),
    TAVILY("tavily", "Tavily", "tavilyKey", "https://api.tavily.com", "extract"),
    EXA("exa", "Exa", "exaKey", "https://api.exa.ai", "contents");

    companion object {
        fun from(mode: String?) = entries.firstOrNull { it.id == mode }
    }

    fun key(settings: Map<String, String>): String {
        val explicit = settings[keyField].orEmpty().trim()
        if (explicit.isNotEmpty() || this != DEEPSEEK) return explicit
        val chat = runCatching { apiEndpoint(settings["chatUrl"].orEmpty().trim(), "/chat/completions") }.getOrNull()
        return if (chat?.isOfficialDeepSeek() == true) settings["chatKey"].orEmpty().trim() else ""
    }
}

private fun webTool(name: String, description: String, field: String) = JSONObject().put("type", "function")
    .put("function", JSONObject().put("name", name).put("description", description)
        .put("parameters", JSONObject().put("type", "object")
            .put("properties", JSONObject().put(field, JSONObject().put("type", "string")))
            .put("required", JSONArray().put(field)).put("additionalProperties", false)))

internal val searchTool = webTool("web_search", "搜索最新公开资料。query 为 1 到 128 字的关键词，勿包含个人资料。", "query")
internal val fetchTool = webTool("fetch_url", "读取本轮用户提供或搜索返回的完整网页链接，原样传入 url。", "url")

private fun validLink(value: String): Boolean {
    if (value.length !in 1..2048) return false
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    return uri.scheme?.lowercase() in setOf("http", "https") && uri.userInfo == null && !uri.host.isNullOrBlank()
}

internal class WebTools(private val settings: Map<String, String>, private val log: (String) -> Unit) {
    private val links = mutableSetOf<String>()
    val canFetch get() = links.isNotEmpty()

    fun allowLinks(text: String) {
        Regex("""https?://[^\s<>"，。！？、；（）【】]+""", RegexOption.IGNORE_CASE).findAll(text).forEach {
            val link = it.value.trimEnd('.', ',', ')', ']', '”', '」')
            if (validLink(link)) links.add(link)
        }
    }

    suspend fun request(fetch: Boolean, input: String, limit: Int = 4000): String = call(if (fetch) "网页读取" else "联网搜索") { context ->
        val provider = WebProvider.from(settings["webMode"]) ?: throw ServiceException("请先选择联网服务")
        val key = provider.key(settings).ifBlank { throw ServiceException("请填写联网密钥") }
        val value = input.trim()
        if (fetch && (!validLink(value) || value !in links)) throw ServiceException("只能读取本轮提供的公开网页链接")
        if (!fetch && (value.isBlank() || value.codePointCount(0, value.length) > 128)) {
            throw ServiceException("搜索词应为 1 到 128 字")
        }
        val path = if (fetch) provider.fetchPath else "search"
        val payload = JSONObject()
        if (fetch) {
            if (provider == WebProvider.DEEPSEEK) payload.put("url", value)
            else payload.put("urls", JSONArray().put(value))
            if (provider == WebProvider.EXA) payload.put("text", JSONObject().put("maxCharacters", limit))
        } else {
            payload.put("query", value)
            when (provider) {
                WebProvider.DEEPSEEK -> payload.put("count", 5)
                WebProvider.TAVILY -> payload.put("max_results", 5)
                WebProvider.EXA -> payload.put("numResults", 5).put("contents",
                    JSONObject().put("text", JSONObject().put("maxCharacters", 500)))
            }
        }
        val bytes = post(URI(provider.base + "/" + path), mapOf("Authorization" to "Bearer $key"),
            "application/json", payload.toString().toByteArray(), 2 * 1024 * 1024, context, log)
        val response = JSONObject(String(bytes, Charsets.UTF_8))
        if (fetch) {
            val page = if (provider == WebProvider.DEEPSEEK) response else response.getJSONArray("results").optJSONObject(0)
            val field = when (provider) {
                WebProvider.DEEPSEEK -> "content"
                WebProvider.TAVILY -> "raw_content"
                WebProvider.EXA -> "text"
            }
            val content = page?.string(field).orEmpty().ifBlank { throw ServiceException("网页没有可读正文") }
            return@call content.take(limit) + if (content.length > limit) "（仅返回部分正文）" else ""
        }
        val results = response.getJSONArray("results")
        val snippets = JSONArray()
        var remaining = limit - 2
        for (index in 0 until minOf(5, results.length())) {
            val item = results.getJSONObject(index)
            val url = item.string("url")
            if (!validLink(url)) continue
            val summary = when (provider) {
                WebProvider.DEEPSEEK -> item.string("summary").ifBlank { item.string("snippet") }
                WebProvider.TAVILY -> item.string("content")
                WebProvider.EXA -> item.string("text")
            }
            val snippet = JSONObject().put("url", url).put("title", item.string("title").take(100))
                .put("date", item.string("date").ifBlank { item.string("publishedDate") }.take(32))
                .put("summary", summary.take(minOf(500, limit / 4)))
            val size = snippet.toString().length + 1
            if (size > remaining) continue
            remaining -= size
            snippets.put(snippet)
            links.add(url)
        }
        if (snippets.length() == 0) "未找到可用结果。" else snippets.toString()
    }
}

private fun JSONObject.string(field: String) = if (isNull(field)) "" else optString(field).trim()
