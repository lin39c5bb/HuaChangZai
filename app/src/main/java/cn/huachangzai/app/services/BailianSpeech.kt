package cn.huachangzai.app.services

import cn.huachangzai.app.ConversationLanguage

import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

private const val COSY_PATH = "/api/v1/services/audio/tts/SpeechSynthesizer"
private const val QWEN_PATH = "/api/v1/services/aigc/multimodal-generation/generation"
private const val SAMPLE_RATE = 24_000

private fun workspaceHost(address: String): String? {
    val uri = runCatching { URI(address) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.scheme != "https" || uri.port !in setOf(-1, 443) || uri.userInfo != null ||
        uri.query != null || uri.fragment != null || uri.path.trimEnd('/') !in setOf(
            "", "/compatible-mode/v1", "/compatible-mode/v1/chat/completions", COSY_PATH, QWEN_PATH
        )) return null
    return host.takeIf { it.matches(Regex("ws-[a-z0-9-]+\\.cn-beijing\\.maas\\.aliyuncs\\.com")) }
}

internal fun speakBailian(
    text: String,
    context: CoroutineContext,
    language: ConversationLanguage,
    get: (String) -> String,
    diagnostic: (String) -> Unit,
    consume: ((ByteArray, Int) -> Unit)? = null,
    boundary: ((Int, Int) -> Unit)? = null,
): ByteArray {
    val recognitionHost = workspaceHost(get("asrUrl"))
    val address = get("bailianTtsUrl").ifBlank { get("asrUrl") }
    val host = workspaceHost(address) ?: throw ServiceException("请填写百炼北京工作空间的 HTTPS 地址")
    val key = get("bailianTtsKey").ifBlank { if (host == recognitionHost) get("asrKey") else "" }
    if (key.isBlank()) throw ServiceException("请填写百炼朗读密钥，或使用与识别相同的工作空间")
    val model = get("bailianModel")
    val qwen = model == "qwen3-tts-flash"
    if (!qwen && model !in setOf("cosyvoice-v3-flash", "cosyvoice-v3-plus")) {
        throw ServiceException("请选择百炼朗读模型")
    }
    val endpoint = URI("https://$host" + if (qwen) QWEN_PATH else COSY_PATH)
    val voiceField = if (qwen) "qwenVoice" else "cosyVoice"
    val voice = get(voiceField).ifBlank { language.voicePresets(voiceField).keys.first() }
    val input = JSONObject().put("voice", voice)
    if (qwen) input.put("language_type", "Chinese")
    else input.put("format", "pcm").put("sample_rate", SAMPLE_RATE).put("rate", get("bailianRate").toDouble())
    if (!qwen && boundary != null) input.put("word_timestamp_enabled", true)
    val headers = mapOf("Authorization" to "Bearer $key", "X-DashScope-SSE" to "enable", "Accept" to "text/event-stream")
    val pcm = ByteArrayOutputStream()
    var offset = 0
    for (part in speechParts(text)) {
        var lastWord = 0
        val payload = JSONObject().put("model", model).put("input", input.put("text", part))
        val before = pcm.size()
        var finished = false
        val events = EventLines { event ->
            context.ensureActive()
            val output = event.optJSONObject("output") ?: throw ServiceException("百炼合成失败，请检查模型权限和音色")
            val words = output.optJSONObject("sentence")?.optJSONArray("words")
            if (boundary != null && words != null) for (i in 0 until words.length()) {
                val word = words.getJSONObject(i)
                val start = word.optInt("begin_index", -1)
                val end = word.optInt("end_index", -1)
                val ms = word.optInt("end_time", -1)
                // Normalized numbers and abbreviations do not always map to original indices.
                if (start < lastWord || end <= start || end > part.length || ms !in 1..360000) continue
                if (part.substring(start, end) != word.optString("text")) continue
                boundary(before / 2 + ms * 24, offset + end)
                lastWord = end
            }
            val encoded = output.optJSONObject("audio")?.opt("data") as? String
            if (!encoded.isNullOrEmpty()) {
                val chunk = Base64.getDecoder().decode(encoded)
                if (pcm.size() + chunk.size > MAX_WAV_BYTES - 44) throw ServiceException("百炼朗读音频太长")
                pcm.write(chunk)
                consume?.invoke(chunk, chunk.size)
            }
            if (output.optString("finish_reason") == "stop") finished = true
        }
        post(endpoint, headers, "application/json", payload.toString().toByteArray(),
            24 * 1024 * 1024, context, { diagnostic("百炼朗读 · $model · $it") }, onChunk = events::accept)
        events.flush()
        offset += part.length
        if (!finished || pcm.size() == before || pcm.size() % 2 != 0) {
            throw ServiceException("百炼朗读音频不完整，请重试")
        }
    }
    return monoPcm16Wav(pcm.toByteArray(), SAMPLE_RATE)
}

// Stay below the Qwen 600-character limit and prefer a natural pause.
internal fun speechParts(text: String): Sequence<String> = sequence {
    var start = 0
    while (start < text.length) {
        var end = minOf(start + 500, text.length)
        if (end < text.length) {
            val pause = text.lastIndexOfAny("。！？；，\n.!?".toCharArray(), end - 1)
            if (pause >= start + 250) end = pause + 1
            if (text[end - 1].isHighSurrogate()) end--
        }
        val part = text.substring(start, end)
        if (part.isNotBlank()) yield(part)
        start = end
    }
}
