package cn.huachangzai.app.services

import cn.huachangzai.app.ConversationLanguage

import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import javax.net.ssl.SSLException

data class ServiceMessage(val role: String, val text: String, val image: File? = null)

internal data class ToolCall(val id: String, val name: String, val arguments: JSONObject)
internal sealed interface ChatTurn {
    data class Reply(val text: String) : ChatTurn
    data class Invoke(val tool: ToolCall) : ChatTurn
}

data class ServiceSetting(val key: String, val label: String, val default: String, val secret: Boolean = false)

val serviceSettings = listOf(
    ServiceSetting("webMode", "联网服务", "off"),
    ServiceSetting("deepseekWebKey", "DeepSeek 联网密钥（官方对话可留空）", "", secret = true),
    ServiceSetting("tavilyKey", "Tavily API 密钥", "", secret = true),
    ServiceSetting("exaKey", "Exa API 密钥", "", secret = true),
    ServiceSetting("chatUrl", "对话 API 基础地址", "https://$DEEPSEEK_HOST"),
    ServiceSetting("chatKey", "对话 API 密钥", "", secret = true),
    ServiceSetting("chatModel", "对话模型", "deepseek-flash"),
    ServiceSetting("visionUrl", "读图 API 基础地址（留空则沿用对话服务）", ""),
    ServiceSetting("visionKey", "读图 API 密钥（同一地址可留空）", "", secret = true),
    ServiceSetting("visionModel", "读图模型（留空则沿用对话模型）", ""),
    ServiceSetting("memoryUrl", "记忆 API 基础地址（留空沿用对话）", ""),
    ServiceSetting("memoryModel", "记忆模型（留空沿用对话）", ""),
    ServiceSetting("memoryKey", "记忆 API 密钥（同一地址可留空）", "", secret = true),
    ServiceSetting("asrMode", "语音识别协议（deepseek、qwen 或 openai）", "deepseek"),
    ServiceSetting("deepseekAsrUrl", "DeepSeek 语音识别 API 基础地址", DEEPSEEK_BASE),
    ServiceSetting("deepseekAsrKey", "DeepSeek 语音识别密钥（官方服务可复用对话密钥）", "", secret = true),
    ServiceSetting("asrUrl", "语音识别 API 基础地址（按百炼工作空间填写）", ""),
    ServiceSetting("asrKey", "语音识别 API 密钥", "", secret = true),
    ServiceSetting("asrModel", "语音识别模型（留空用协议默认模型）", ""),
    ServiceSetting("asrLanguage", "识别语言（留空跟随对话语言）", ""),
    ServiceSetting("openaiAsrUrl", "识别 API 基础地址", ""),
    ServiceSetting("openaiAsrKey", "识别 API 密钥", "", secret = true),
    ServiceSetting("openaiAsrModel", "识别模型", "gpt-4o-mini-transcribe"),
    ServiceSetting("openaiAsrLanguage", "识别语言（留空自动识别）", ""),
    ServiceSetting("openaiTtsKey", "朗读 API 密钥", "", secret = true),
    ServiceSetting("openaiTtsVoice", "朗读音色（默认 coral）", ""),
    ServiceSetting("ttsMode", "语音合成协议", "deepseek"),
    ServiceSetting("bailianTtsUrl", "北京工作空间地址（留空沿用百炼识别地址）", ""),
    ServiceSetting("bailianTtsKey", "朗读密钥（同工作空间可沿用识别密钥）", "", secret = true),
    ServiceSetting("bailianModel", "百炼朗读模型", "cosyvoice-v3-flash"),
    ServiceSetting("cosyVoice", "CosyVoice 音色", ""),
    ServiceSetting("qwenVoice", "千问音色", ""),
    ServiceSetting("bailianRate", "百炼语速", "1.0"),
    ServiceSetting("deepseekUrl", "DeepSeek 语音合成 API 基础地址", DEEPSEEK_BASE),
    ServiceSetting("deepseekKey", "DeepSeek 语音合成密钥（官方服务可复用对话密钥）", "", secret = true),
    ServiceSetting("deepseekVoice", "DeepSeek 朗读音色（stella 或 tide）", "stella"),
    ServiceSetting("ttsRegion", "Azure 语音服务区域（例如 eastasia）", "eastasia"),
    ServiceSetting("ttsUrl", "兼容语音合成 API 基础地址", ""),
    ServiceSetting("ttsKey", "语音合成 API 密钥", "", secret = true),
    ServiceSetting("ttsModel", "兼容语音合成模型", "gpt-4o-mini-tts"),
    ServiceSetting("ttsVoice", "Azure 音色（留空跟随对话语言）", ""),
)

class ServiceException(message: String, val contextLimit: Boolean = false, val httpCode: Int? = null) : Exception(message)

class Services(settings: Map<String, String>, private val diagnostic: (String) -> Unit = {}) {
    private val settings = settings.toMap()
    private val language = ConversationLanguage.from(this.settings)

    val speechExtension: String
        get() = if (get("ttsMode") in setOf("deepseek", "bailian")) "wav" else "mp3"

    // Keep Qwen playback speed with cached audio across settings changes.
    val speechSuffix: String
        get() = if (get("ttsMode") == "bailian" && get("bailianModel") == "qwen3-tts-flash") {
            ".qwen-${get("bailianRate")}.wav"
        } else ".$speechExtension"

    suspend fun transcribe(audio: File): String = call("语音识别") { context ->
        when (get("asrMode")) {
            "deepseek" -> {
                val endpoint = apiEndpoint(get("deepseekAsrUrl").ifBlank { DEEPSEEK_BASE }, "/tools/asr")
                val key = deepSeekKey(endpoint, "deepseekAsrKey", "识别")
                val wav = if (audio.extension == "wav") readMedia(audio, MAX_AUDIO_BYTES, "录音", context)
                    else decodeAsWav(audio, context)
                if (wav.size > 8 * 1024 * 1024) throw ServiceException("录音太大，请分几段说")
                transcribeMultipart(endpoint, key, wav, "wav", "audio/wav", emptyMap(), context)
            }
            "qwen" -> transcribeQwen(audio, get("asrUrl"), required("asrKey", "请家人设置语音识别密钥"), context)
            "openai" -> transcribeOpenAi(audio, get("openaiAsrUrl").ifBlank { OPENAI_BASE },
                required("openaiAsrKey", "请家人设置语音识别密钥"), context)
            else -> throw ServiceException("请家人检查语音识别协议")
        }
    }

    suspend fun chat(
        messages: List<ServiceMessage>,
        vision: Boolean = false,
        maxTokens: Int = 1_536,
        memory: Boolean = false,
    ): String = when (val turn = chatTurn(messages, maxTokens, vision, memory)) {
        is ChatTurn.Reply -> turn.text
        is ChatTurn.Invoke -> throw ServiceException("收到未请求的工具调用")
    }

    internal var promptTokens: Int = 0
        private set

    internal var onCallText: ((String) -> Unit)? = null

    internal suspend fun chatTurn(
        messages: List<ServiceMessage>,
        maxTokens: Int,
        vision: Boolean = false,
        memory: Boolean = false,
        tools: List<JSONObject> = emptyList(),
        results: List<Pair<ToolCall, String>> = emptyList(),
    ): ChatTurn = call("对话") { context ->
        val (prefix, operation) = when {
            vision || messages.any { it.image != null } -> "vision" to "读图"
            memory -> "memory" to "记忆整理"
            else -> "chat" to "对话"
        }
        val chatBase = get("chatUrl").trimEnd('/')
        val base = get("${prefix}Url").trimEnd('/').ifBlank { chatBase }
        val key = get("${prefix}Key").ifBlank { if (base == chatBase) get("chatKey") else "" }
        if (key.isBlank()) throw ServiceException("请家人设置${operation}密钥")
        val model = get("${prefix}Model").ifBlank { get("chatModel") }
        if (model.isBlank()) throw ServiceException("请家人设置模型名称")

        val content = JSONArray()
        val requestTextBytes = messages.sumOf { it.text.toByteArray(Charsets.UTF_8).size.toLong() }
        if (requestTextBytes > MAX_CHAT_TEXT_BYTES) throw ServiceException("对话内容太长，请缩短后再试", contextLimit = true)
        var imageBytes = 0L
        for (message in messages) {
            context.ensureActive()
            val entry = JSONObject().put("role", message.role)
            val image = message.image
            if (image == null) {
                entry.put("content", message.text)
            } else {
                val mime = when (image.extension.lowercase(Locale.ROOT)) {
                    "jpg", "jpeg" -> "image/jpeg"
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    else -> throw ServiceException("暂不支持这种照片格式，请重新拍一张")
                }
                if (image.length() > MAX_PHOTO_BYTES || imageBytes + image.length() > MAX_IMAGE_BYTES) {
                    throw ServiceException("照片太大，请重新拍一张")
                }
                val bytes = readMedia(image, MAX_PHOTO_BYTES, "照片", context)
                imageBytes += bytes.size
                if (imageBytes > MAX_IMAGE_BYTES) throw ServiceException("照片太大，请重新拍一张")
                val parts = JSONArray()
                if (message.text.isNotBlank()) parts.put(JSONObject().put("type", "text").put("text", message.text))
                parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUri(mime, bytes))))
                entry.put("content", parts)
            }
            content.put(entry)
        }

        val endpoint = apiEndpoint(base, "/chat/completions")
        for ((tool, output) in results) {
            val function = JSONObject().put("name", tool.name).put("arguments", tool.arguments.toString())
            val invocation = JSONObject().put("id", tool.id).put("type", "function").put("function", function)
            content.put(JSONObject().put("role", "assistant").put("content", "")
                .put("tool_calls", JSONArray().put(invocation)))
            content.put(JSONObject().put("role", "tool").put("tool_call_id", tool.id).put("content", output))
        }
        val payload = JSONObject().put("model", model).put("messages", content).put("stream", false)
            .put("max_tokens", maxTokens.coerceIn(128, 4_096))
        if (tools.isNotEmpty()) payload.put("tools", JSONArray(tools))
        if (endpoint.host.equals(DEEPSEEK_HOST, ignoreCase = true)) {
            payload.put("thinking", JSONObject().put("type", "disabled"))
        }
        val callback = onCallText?.takeIf { prefix == "chat" }
        val response = if (callback == null) {
            postJson(endpoint, key, payload, context) { diagnostic("$operation · $it") }
        } else {
            // A tool-enabled response may contain text before its tool arguments. Hold it until confirmed.
            val stream = ChatStream { if (tools.isEmpty()) callback(it) }
            payload.put("stream", true)
            try {
                val bytes = post(endpoint, mapOf("Authorization" to "Bearer $key", "Accept" to "text/event-stream"),
                    "application/json", payload.toString().toByteArray(), MAX_JSON_BYTES, context,
                    { diagnostic("通话 · $it") }, onChunk = stream.events::accept)
                stream.result(bytes)
            } catch (error: ServiceException) {
                if (error.httpCode !in setOf(400, 406, 415, 422)) throw error
                diagnostic("该接口拒绝流式请求，改用完整回复")
                postJson(endpoint, key, payload.put("stream", false), context) { diagnostic("通话 · $it") }
            }
        }
        response.optJSONObject("usage")?.let { usage ->
            if (!memory && results.isEmpty()) promptTokens = usage.optInt("prompt_tokens", 0)
            val hits = usage.optLong("prompt_cache_hit_tokens", -1)
            val misses = usage.optLong("prompt_cache_miss_tokens", -1)
            if (hits >= 0 && misses >= 0) {
                diagnostic("$operation · 输入缓存命中 $hits，未命中 $misses tokens")
            }
        }
        val choice = response.optJSONArray("choices")?.optJSONObject(0)
        val calls = choice?.optJSONObject("message")?.optJSONArray("tool_calls")
        if (calls == null || calls.length() == 0) return@call ChatTurn.Reply(completion(response))
        if (tools.isEmpty() || choice.optString("finish_reason") !in setOf("tool_calls", "stop")) {
            throw ServiceException("未请求或不完整的工具调用")
        }
        if (calls.length() != 1) return@call ChatTurn.Reply(language.text("一次做一件事，你想先做哪件？", "一次做一件事先，你想先做边样呀？"))
        val invocation = calls.getJSONObject(0)
        val function = invocation.getJSONObject("function")
        val name = function.getString("name")
        if (invocation.optString("type") != "function" || tools.none { it.getJSONObject("function").getString("name") == name }) {
            throw ServiceException("模型请求了不可用的工具")
        }
        diagnostic("对话 · 请求工具 $name")
        ChatTurn.Invoke(ToolCall(invocation.getString("id"), name, JSONObject(function.getString("arguments"))))
    }

    suspend fun speak(text: String, target: File): Unit = call("语音合成") { context ->
        if (text.isBlank()) throw ServiceException("无内容可以朗读")
        if (text.length > MAX_TTS_CHARS) throw ServiceException("回复太长，暂时未能朗读")
        val audio = when (get("ttsMode")) {
            "deepseek" -> speakDeepSeek(text, context)
            "bailian" -> speakBailian(text, context, language, ::get, diagnostic)
            "azure" -> speakAzure(text, required("ttsKey", "请家人设置语音合成密钥"), context)
            "openai" -> {
                val key = required("openaiTtsKey", "请家人设置语音合成密钥")
                val payload = JSONObject().put("model", get("ttsModel"))
                    .put("voice", get("openaiTtsVoice").ifBlank { "coral" })
                    .put("input", text).put("response_format", "mp3")
                post(
                    apiEndpoint(get("ttsUrl").ifBlank { OPENAI_BASE }, "/audio/speech"),
                    mapOf("Authorization" to "Bearer $key"), "application/json", payload.toString().toByteArray(),
                    MAX_MP3_BYTES, context, diagnostic, audioFormat = "audio/mpeg",
                )
            }
            else -> throw ServiceException("请家人检查语音合成协议")
        }
        if (audio.isEmpty()) throw ServiceException("未收到语音")
        context.ensureActive()
        val directory = target.absoluteFile.parentFile ?: throw ServiceException("未能保存语音")
        val temporary = File.createTempFile("speech-", ".part", directory)
        try {
            temporary.writeBytes(audio)
            context.ensureActive()
            if (!temporary.renameTo(target)) throw ServiceException("未能保存语音")
        } finally {
            temporary.delete()
        }
    }

    private fun transcribeQwen(audio: File, base: String, key: String, context: CoroutineContext): String {
        val (mime, bytes) = if (audio.extension.equals("m4a", ignoreCase = true)) {
            "audio/aac" to toAdts(audio, context)
        } else {
            audioMime(audio) to readMedia(audio, MAX_AUDIO_BYTES, "录音", context)
        }
        val audioPart = JSONObject().put("type", "input_audio")
            .put("input_audio", JSONObject().put("data", dataUri(mime, bytes)))
        val message = JSONObject().put("role", "user").put("content", JSONArray().put(audioPart))
        val payload = JSONObject().put("model", get("asrModel").ifBlank { "qwen3-asr-flash" })
            .put("stream", false).put("messages", JSONArray().put(message))
            .put("asr_options", JSONObject().put("language", get("asrLanguage").ifBlank { language.asrLanguage }))
        return completion(postJson(apiEndpoint(base, "/chat/completions"), key, payload, context) { diagnostic("语音识别 · $it") })
    }

    private fun transcribeOpenAi(audio: File, base: String, key: String, context: CoroutineContext): String {
        val fields = mutableMapOf("model" to get("openaiAsrModel").ifBlank { "gpt-4o-mini-transcribe" })
        val language = get("openaiAsrLanguage")
        if (language.isNotBlank()) fields["language"] = language
        return transcribeMultipart(apiEndpoint(base, "/audio/transcriptions"), key,
            readMedia(audio, MAX_AUDIO_BYTES, "录音", context), audio.extension.lowercase(Locale.ROOT),
            audioMime(audio), fields, context)
    }

    private fun transcribeMultipart(
        endpoint: URI,
        key: String,
        bytes: ByteArray,
        extension: String,
        mime: String,
        fields: Map<String, String>,
        context: CoroutineContext,
    ): String {
        val boundary = "HuaChangZai-${UUID.randomUUID()}"
        val body = ByteArrayOutputStream()
        for ((name, value) in fields) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        body.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; " +
            "filename=\"recording.$extension\"\r\nContent-Type: $mime\r\n\r\n").toByteArray())
        body.write(bytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        val response = post(
            endpoint, mapOf("Authorization" to "Bearer $key"),
            "multipart/form-data; boundary=$boundary", body.toByteArray(), MAX_JSON_BYTES, context, diagnostic,
        )
        return nonempty(JSONObject(response.toString(Charsets.UTF_8)).opt("text") as? String)
    }

    internal val pcmCalls get() = get("ttsMode") in setOf("deepseek", "bailian", "azure", "openai")
    internal val callSuffix get() = if (speechSuffix.endsWith(".wav")) speechSuffix else ".wav"
    internal val callRate get() = if (speechSuffix.startsWith(".qwen-")) get("bailianRate").toFloatOrNull() ?: 1f else 1f

    internal suspend fun streamVoice(text: String, boundary: (Int, Int) -> Unit, consume: (ByteArray, Int) -> Unit) = call("通话朗读") { context ->
        when (get("ttsMode")) {
            "deepseek" -> speakDeepSeek(text, context, consume)
            "azure" -> speakAzure(text, required("ttsKey", "请家人设置语音合成密钥"), context, consume)
            "openai" -> {
                val key = required("openaiTtsKey", "请家人设置语音合成密钥")
                val payload = JSONObject().put("model", get("ttsModel")).put("voice", get("openaiTtsVoice").ifBlank { "coral" })
                    .put("input", text).put("response_format", "pcm")
                post(apiEndpoint(get("ttsUrl").ifBlank { OPENAI_BASE }, "/audio/speech"),
                    mapOf("Authorization" to "Bearer $key"), "application/json", payload.toString().toByteArray(),
                    MAX_WAV_BYTES, context, diagnostic, audioFormat = "audio/pcm", onChunk = consume)
            }
            else -> speakBailian(text, context, language, ::get, diagnostic, consume, boundary)
        }
        Unit
    }

    private fun speakDeepSeek(text: String, context: CoroutineContext, pcm: ((ByteArray, Int) -> Unit)? = null): ByteArray {
        val base = get("deepseekUrl").ifBlank { DEEPSEEK_BASE }
        val endpoint = apiEndpoint(base, "/tools/tts")
        val key = deepSeekKey(endpoint, "deepseekKey", "合成")
        val voice = get("deepseekVoice").ifBlank { "stella" }
        if (voice != "stella" && voice != "tide") throw ServiceException("请家人检查 DeepSeek 音色")
        val body = JSONObject().put("text", text).put("voice_id", voice).put("format", if (pcm == null) "wav" else "pcm")
            .toString().toByteArray()
        if (body.size > 64 * 1024) throw ServiceException("回复太长，暂时未能朗读")
        return post(
            endpoint, mapOf("Authorization" to "Bearer $key"), "application/json", body,
            MAX_WAV_BYTES, context, diagnostic, audioFormat = if (pcm == null) "audio/wav" else "audio/pcm", onChunk = pcm,
        )
    }

    private fun deepSeekKey(endpoint: URI, field: String, operation: String): String = get(field).ifBlank {
        val chatEndpoint = runCatching { apiEndpoint(get("chatUrl"), "/chat/completions") }.getOrNull()
        if (endpoint.isOfficialDeepSeek() && chatEndpoint?.isOfficialDeepSeek() == true) get("chatKey") else ""
    }.ifBlank { throw ServiceException("请家人设置 DeepSeek 语音${operation}密钥") }

    private fun speakAzure(text: String, key: String, context: CoroutineContext, pcm: ((ByteArray, Int) -> Unit)? = null): ByteArray {
        val region = get("ttsRegion")
        val voice = get("ttsVoice").ifBlank { language.voicePresets("ttsVoice").keys.first() }
        if (!region.matches(Regex("[a-z0-9-]{1,40}")) || !voice.matches(Regex("[A-Za-z0-9-]{1,100}"))) {
            throw ServiceException("请家人检查 Azure 区域和音色")
        }
        val escaped = text.filter { it >= ' ' || it == '\n' || it == '\r' || it == '\t' }
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val locale = azureVoiceLocale(voice, language)
        val ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"$locale\">" +
            "<voice name=\"$voice\">$escaped</voice></speak>"
        return post(
            URI("https://$region.tts.speech.microsoft.com/cognitiveservices/v1"),
            mapOf("Ocp-Apim-Subscription-Key" to key, "X-Microsoft-OutputFormat" to if (pcm == null) "audio-24khz-48kbitrate-mono-mp3" else "raw-24khz-16bit-mono-pcm"),
            "application/ssml+xml", ssml.toByteArray(), MAX_WAV_BYTES, context, diagnostic,
            audioFormat = if (pcm == null) "audio/mpeg" else "audio/pcm", onChunk = pcm,
        )
    }

    private fun get(name: String): String = (settings[name] ?: serviceSettings.first { it.key == name }.default).trim()

    private fun required(name: String, error: String): String = get(name).ifBlank { throw ServiceException(error) }
}

private const val OPENAI_BASE = "https://api.openai.com/v1"
private const val DEEPSEEK_HOST = "api.deepseek.com"
private const val DEEPSEEK_BASE = "https://$DEEPSEEK_HOST/v1"
const val MAX_PHOTO_BYTES = 3 * 1024 * 1024
private const val MAX_IMAGE_BYTES = 6 * 1024 * 1024
private const val MAX_AUDIO_BYTES = 7 * 1024 * 1024
private const val MAX_CHAT_TEXT_BYTES = 512 * 1024
private const val MAX_JSON_BYTES = 256 * 1024
private const val MAX_MP3_BYTES = 4 * 1024 * 1024
internal const val MAX_WAV_BYTES = 16 * 1024 * 1024
private const val MAX_TTS_CHARS = 4_000

internal suspend fun <Result> call(name: String, block: (CoroutineContext) -> Result): Result =
    withContext(Dispatchers.IO) {
        try {
            block(coroutineContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ServiceException) {
            throw error
        } catch (_: SocketTimeoutException) {
            throw ServiceException("$name 超时，请再试一次")
        } catch (_: org.json.JSONException) {
            throw ServiceException("$name 服务回传的格式不正确")
        } catch (_: Exception) {
            throw ServiceException("$name 未能完成，请再试一次")
        }
    }

internal fun apiEndpoint(base: String, suffix: String): URI {
    val address = base.trimEnd('/')
    val uri = try {
        URI(if (address.endsWith(suffix)) address else address + suffix)
    } catch (_: Exception) {
        throw ServiceException("请家人检查 API 地址")
    }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
        uri.userInfo != null || uri.query != null || uri.fragment != null
    ) throw ServiceException("请家人设置有效的 HTTPS API 地址")
    return uri
}

internal fun URI.isOfficialDeepSeek(): Boolean = host.equals(DEEPSEEK_HOST, ignoreCase = true) && (port == -1 || port == 443)

private fun postJson(
    endpoint: URI,
    key: String,
    payload: JSONObject,
    context: CoroutineContext,
    diagnostic: (String) -> Unit,
): JSONObject {
    val result = post(endpoint, mapOf("Authorization" to "Bearer $key"), "application/json",
        payload.toString().toByteArray(), MAX_JSON_BYTES, context, diagnostic)
    return JSONObject(result.toString(Charsets.UTF_8))
}

internal fun post(
    endpoint: URI,
    headers: Map<String, String>,
    contentType: String,
    body: ByteArray,
    responseLimit: Int,
    context: CoroutineContext,
    diagnostic: (String) -> Unit,
    audioFormat: String? = null,
    onChunk: ((ByteArray, Int) -> Unit)? = null,
): ByteArray {
    val started = System.nanoTime()
    var activeConnection: HttpURLConnection? = null
    var status: Int? = null
    var uploadedBytes = 0
    var receivedBytes = 0
    var failure = "none"
    try {
        context.ensureActive()
        val connection = (endpoint.toURL().openConnection() as HttpURLConnection).also { activeConnection = it }
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 25_000
        connection.requestMethod = "POST"
        connection.useCaches = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", contentType)
        connection.setRequestProperty("Accept", audioFormat ?: "application/json")
        connection.setRequestProperty("User-Agent", "HuaChangZai/0.2")
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { output ->
            while (uploadedBytes < body.size) {
                context.ensureActive()
                val count = minOf(16 * 1024, body.size - uploadedBytes)
                output.write(body, uploadedBytes, count)
                uploadedBytes += count
            }
        }
        context.ensureActive()
        val code = connection.responseCode
        status = code
        if (endpoint.path.endsWith("/chat/completions") &&
            (code == 413 || (code == 400 && isContextError(connection.errorStream, context) { receivedBytes += it }))
        ) {
            failure = "context_limit"
            throw ServiceException("对话太长，试试分几段说。", contextLimit = true)
        }
        if (code !in 200..299) {
            failure = if (code in 300..399) "redirect" else "http"
            throw ServiceException(when (code) {
                401, 403 -> "服务未授权，请家人检查密钥和权限（HTTP $code）"
                413 -> "发送的内容太大，请分段后再试（HTTP 413）"
                429 -> "服务忙或额度不足，请稍后再试（HTTP 429）"
                in 300..399 -> "服务地址转向了其他位置，请家人核对 API 地址（HTTP $code）"
                else -> "服务暂时未能处理，请家人检查设置（HTTP $code）"
            }, httpCode = code)
        }
        if (audioFormat != null) {
            val responseType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
            if (audioFormat == "audio/pcm" && responseType in setOf("audio/wav", "audio/mpeg", "audio/mp3", "audio/x-wav")) {
                throw ServiceException("该服务未提供 PCM 音频，请关闭通话流式播报")
            }
            if (!responseType.startsWith("audio/") && responseType != "application/octet-stream") {
                failure = "invalid_audio"
                throw ServiceException("语音服务未回传音频")
            }
        }
        val length = connection.getHeaderField("Content-Length")?.toLongOrNull()
        if (length != null && length > responseLimit) {
            failure = "response_limit"
            throw ServiceException("服务回传的内容太大")
        }
        val result = connection.inputStream.use { input ->
            readLimited(input, responseLimit, "服务回传的内容太大", context, onChunk = onChunk, onBytes = { count ->
                receivedBytes += count
                if (receivedBytes > responseLimit) failure = "response_limit"
            }) {
                if (System.nanoTime() - started > 60_000_000_000L) throw SocketTimeoutException()
            }
        }
        if (length != null && length >= 0 && result.size.toLong() != length) {
            failure = "incomplete_response"
            throw ServiceException("服务回传的内容不完整，请再试一次")
        }
        if (audioFormat == "audio/wav" && !isWav(result)) {
            failure = "invalid_audio"
            throw ServiceException("语音服务回传的 WAV 音频不完整")
        }
        return result
    } catch (error: Exception) {
        if (failure == "none") failure = when (error) {
            is CancellationException -> "cancelled"
            is SocketTimeoutException -> "timeout"
            is UnknownHostException -> "dns"
            is SSLException -> "tls"
            is IOException -> "io"
            is ServiceException -> "response"
            else -> "internal"
        }
        throw error
    } finally {
        runCatching { activeConnection?.disconnect() }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        val host = diagnosticHost(endpoint)
        val operation = when {
            endpoint.path.startsWith("/v1/tools/") && host == DEEPSEEK_HOST -> endpoint.path.substringAfterLast('/')
            host == "api.tavily.com" || host == "api.exa.ai" -> endpoint.path.removePrefix("/")
            endpoint.path.endsWith("/tools/asr") || endpoint.path.endsWith("/audio/transcriptions") -> "asr"
            audioFormat != null || headers.containsKey("X-DashScope-SSE") -> "tts"
            else -> "completion"
        }
        runCatching {
            diagnostic("op=$operation host=$host status=${status ?: "-"} ms=$elapsed sent=$uploadedBytes received=$receivedBytes error=$failure")
        }
    }
}

private fun diagnosticHost(uri: URI): String {
    val host = uri.host.lowercase(Locale.ROOT)
    return when {
        host == "api.tavily.com" || host == "api.exa.ai" -> host
        host == DEEPSEEK_HOST || host == "api.openai.com" -> host
        host.endsWith(".speech.microsoft.com") -> "*.speech.microsoft.com"
        host.endsWith(".maas.aliyuncs.com") -> "*.maas.aliyuncs.com"
        host == "dashscope.aliyuncs.com" -> host
        else -> "custom"
    }
}

private fun isWav(audio: ByteArray): Boolean {
    if (audio.size <= 44 || !audio.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) ||
        !audio.copyOfRange(8, 12).contentEquals("WAVE".toByteArray())
    ) return false
    val declaredSize = (0..3).fold(0L) { size, index ->
        size or ((audio[4 + index].toLong() and 0xff) shl (8 * index))
    }
    return declaredSize == 0L || declaredSize >= 0x7fff0000L || declaredSize + 8L <= audio.size
}

private fun isContextError(input: InputStream?, context: CoroutineContext, onBytes: (Int) -> Unit): Boolean {
    if (input == null) return false
    return try {
        val payload = input.use { readLimited(it, 16 * 1024, "", context, onBytes = onBytes) }
        val error = JSONObject(payload.toString(Charsets.UTF_8)).optJSONObject("error") ?: return false
        val code = error.optString("code")
        val message = error.optString("message").lowercase(Locale.ROOT)
        code in setOf("context_length_exceeded", "max_context_length_exceeded") ||
            "maximum context length" in message || "context length exceeded" in message
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

private fun readMedia(file: File, limit: Int, label: String, context: CoroutineContext): ByteArray {
    if (!file.isFile || file.length() <= 0) throw ServiceException("未能读取$label")
    if (file.length() > limit) throw ServiceException("${label}太大，请重新录制或拍摄")
    return file.inputStream().use { readLimited(it, limit, "${label}太大，请重新录制或拍摄", context) }
        .also { if (it.isEmpty()) throw ServiceException("未能读取$label") }
}

private fun readLimited(
    input: InputStream,
    limit: Int,
    error: String,
    context: CoroutineContext,
    onBytes: (Int) -> Unit = {},
    onChunk: ((ByteArray, Int) -> Unit)? = null,
    checkTime: () -> Unit = {},
): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        context.ensureActive()
        checkTime()
        val count = input.read(buffer)
        if (count < 0) break
        onBytes(count)
        if (output.size() + count > limit) throw ServiceException(error)
        onChunk?.invoke(buffer, count)
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun audioMime(file: File): String = when (file.extension.lowercase(Locale.ROOT)) {
    "m4a", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "wav" -> "audio/wav"
    "mp3", "mpeg", "mpga" -> "audio/mpeg"
    "ogg", "oga" -> "audio/ogg"
    "flac" -> "audio/flac"
    "webm" -> "audio/webm"
    else -> throw ServiceException("暂不支持这种录音格式")
}

private fun dataUri(mime: String, bytes: ByteArray) = "data:$mime;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}"

private fun completion(response: JSONObject): String {
    val choice = response.optJSONArray("choices")?.optJSONObject(0)
    when (choice?.opt("finish_reason") as? String) {
        "length" -> throw ServiceException("回答未写完整，请缩短问题后再试")
        "content_filter" -> throw ServiceException("服务暂时无法回答这个问题")
    }
    return nonempty(choice?.optJSONObject("message")?.opt("content") as? String)
}

private fun nonempty(text: String?): String = text.orEmpty().trim()
    .ifBlank { throw ServiceException("服务没有回传内容，请再试一次") }

private fun toAdts(file: File, context: CoroutineContext): ByteArray {
    if (!file.isFile || file.length() <= 0L) throw ServiceException("未能读取录音")
    if (file.length() > MAX_AUDIO_BYTES) throw ServiceException("录音太长，请分几段说")
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC
        } ?: throw ServiceException("未能读取录音格式")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val rateIndex = listOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050,
            16_000, 12_000, 11_025, 8_000, 7_350).indexOf(rate)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val config = format.getByteBuffer("csd-0")
        val profile = if (config != null && config.hasRemaining()) {
            (config.get(config.position()).toInt() and 0xff) ushr 3
        } else if (format.containsKey(MediaFormat.KEY_AAC_PROFILE)) {
            format.getInteger(MediaFormat.KEY_AAC_PROFILE)
        } else 0
        if (profile != MediaCodecInfo.CodecProfileLevel.AACObjectLC || rateIndex < 0 || channels !in 1..2) {
            throw ServiceException("未能使用这个 AAC 录音格式")
        }
        val sample = ByteBuffer.allocate(8192)
        val output = ByteArrayOutputStream()
        while (true) {
            context.ensureActive()
            sample.clear()
            val size = extractor.readSampleData(sample, 0)
            if (size < 0) break
            val length = size + 7
            if (size == 0 || length >= 8192 || output.size() + length > MAX_AUDIO_BYTES) {
                throw ServiceException("录音太长或格式不受支持，请重新录音")
            }
            output.write(byteArrayOf(
                0xff.toByte(), 0xf1.toByte(),
                (((profile - 1) shl 6) or (rateIndex shl 2) or (channels ushr 2)).toByte(),
                (((channels and 3) shl 6) or (length ushr 11)).toByte(),
                (length ushr 3).toByte(),
                (((length and 7) shl 5) or 0x1f).toByte(),
                0xfc.toByte(),
            ))
            output.write(sample.array(), 0, size)
            if (!extractor.advance()) break
        }
        if (output.size() == 0) throw ServiceException("未能读取录音")
        return output.toByteArray()
    } finally {
        extractor.release()
    }
}
