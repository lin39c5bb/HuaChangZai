package cn.huachangzai.app.services

import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** Preserve UTF-8 characters split across TCP packets. */
internal class EventLines(private val consume: (JSONObject) -> Unit) {
    private val line = ByteArrayOutputStream()
    fun accept(bytes: ByteArray, size: Int) {
        var start = 0
        for (i in 0 until size) if (bytes[i] == 10.toByte()) {
            line.write(bytes, start, i - start)
            flush()
            start = i + 1
        }
        line.write(bytes, start, size - start)
    }

    fun flush() {
        val raw = line.toString("UTF-8").trim()
        line.reset()
        if (!raw.startsWith("data:")) return
        val data = raw.substring(5).trim()
        if (data.isNotEmpty() && data != "[DONE]") consume(JSONObject(data))
    }
}

internal class ChatStream(private val onText: (String) -> Unit) {
    private val content = StringBuilder()
    private val calls = sortedMapOf<Int, JSONObject>()
    private var finish = ""
    private var usage: JSONObject? = null
    val events = EventLines { event ->
        event.optJSONObject("usage")?.let { usage = it }
        val choice = event.optJSONArray("choices")?.optJSONObject(0) ?: return@EventLines
        (choice.opt("finish_reason") as? String)?.let { finish = it }
        val delta = choice.optJSONObject("delta") ?: return@EventLines
        val tools = delta.optJSONArray("tool_calls")
        if (tools != null) for (i in 0 until tools.length()) {
            val part = tools.getJSONObject(i)
            val call = calls.getOrPut(part.optInt("index", i)) {
                JSONObject().put("type", "function").put("function", JSONObject())
            }
            (part.opt("id") as? String)?.let { call.put("id", it) }
            val func = part.optJSONObject("function") ?: continue
            val merged = call.getJSONObject("function")
            for (key in listOf("name", "arguments")) {
                (func.opt(key) as? String)?.let { merged.put(key, merged.optString(key) + it) }
            }
        }
        (delta.opt("content") as? String)?.let {
            content.append(it)
            if (calls.isEmpty()) onText(content.toString())
        }
    }

    fun result(bytes: ByteArray): JSONObject {
        events.flush()
        if (finish.isBlank()) {
            if (bytes.toString(Charsets.UTF_8).trimStart().startsWith("{")) return JSONObject(bytes.toString(Charsets.UTF_8))
            throw ServiceException("流式回答中断")
        }
        val message = JSONObject().put("content", content.toString())
        if (calls.isNotEmpty()) message.put("tool_calls", JSONArray(calls.values.toList()))
        val choice = JSONObject().put("message", message).put("finish_reason", finish)
        return JSONObject().put("choices", JSONArray().put(choice)).put("usage", usage)
    }
}
