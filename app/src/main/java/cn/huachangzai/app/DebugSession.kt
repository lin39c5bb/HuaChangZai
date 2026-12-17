package cn.huachangzai.app

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.huachangzai.app.memory.ChatContext
import cn.huachangzai.app.memory.ChatMessage
import cn.huachangzai.app.memory.callDiagnostics
import cn.huachangzai.app.memory.MemoryStore
import cn.huachangzai.app.memory.search
import cn.huachangzai.app.services.ServiceException
import cn.huachangzai.app.services.ServiceMessage
import cn.huachangzai.app.services.Services
import cn.huachangzai.app.services.WebTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal class DebugSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val media: PhoneMedia,
    private val store: MemoryStore,
    private val normalize: suspend (ImageDecoder.Source, File) -> File,
    private val memoryAction: suspend (String) -> String,
) {
    val draft = mutableStateMapOf<String, String>()
    val results = mutableStateMapOf<String, String>()
    var memoryRevision by mutableStateOf(0)
        private set

    suspend fun callDiagnostics(page: Int) = store.callDiagnostics(page)

    fun invalidateMemory() {
        memoryRevision++
        results.remove("memory")
        results.remove("preview")
        results.remove("lookup")
    }
    var requests by mutableStateOf(emptyList<String>())
        private set
    var busy by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set
    var sample by mutableStateOf<File?>(null)
        private set
    var photo by mutableStateOf<Uri?>(null)
    private var speech: File? = null
    private var job: Job? = null
    private var timer: Job? = null
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun log(detail: String) {
        val time = LocalTime.now().format(timeFormat)
        scope.launch { requests = (listOf("$time  $detail") + requests).take(30) }
    }

    fun toggleRecording() {
        if (busy) return
        if (recording) {
            timer?.cancel()
            recording = false
            sample = media.finishRecording()
            results["asr"] = sample?.let { "已录制 ${it.length()} 字节，可先回放。" } ?: "录音失败，请多说几秒。"
            return
        }
        try {
            media.startRecording()
            sample?.delete()
            sample = null
            recording = true
            results["asr"] = "正在录音，最长 30 秒。"
            timer = scope.launch {
                delay(30_000)
                if (recording) toggleRecording()
            }
        } catch (_: Exception) {
            results["asr"] = "麦克风打开失败，请检查权限和占用情况。"
        }
    }

    fun replay() {
        sample?.let { media.play(it) { results["asr"] = "录音播放失败" } }
    }

    fun offline(text: String, language: ConversationLanguage) {
        results["tts"] = media.testOfflineVoice(text, language)
    }

    fun test(section: String, settings: Map<String, String>, text: String) {
        if (busy || recording) return
        media.stopPlayback()
        busy = true
        results[section] = "处理中…"
        job = scope.launch(start = CoroutineStart.LAZY) {
            val started = SystemClock.elapsedRealtime()
            var trace = ""
            val services = Services(settings) {
                trace += "\n$it"
                log("测试 · $section · $it")
            }
            try {
                val result = when (section) {
                    "web", "fetch" -> {
                        val web = WebTools(settings, ::log)
                        if (section == "fetch") web.allowLinks(text)
                        web.request(section == "fetch", text)
                    }
                    "chat" -> services.chat(listOf(ServiceMessage("user", text)), maxTokens = 700)
                    "persona" -> {
                        val sample = ChatContext(listOf(ChatMessage(0, "user", text)), "")
                        services.chat(conversationMessages(settings + ("toolsMode" to "off"), sample), maxTokens = 700)
                    }
                    "preview" -> {
                        val budget = settings["context_budget"]?.trim()?.toIntOrNull() ?: cn.huachangzai.app.memory.DEFAULT_BUDGET
                        val history = store.prepareContext(budget)
                        val preview = if (history.messages.lastOrNull()?.role == "user") history else {
                            history.copy(messages = history.messages + ChatMessage(0, "user", "（下一条消息占位，仅供预览）"))
                        }
                        conversationMessages(settings, preview).preview()
                    }
                    "compact", "overview", "calls" -> {
                        try {
                            memoryAction(section)
                        } finally {
                            invalidateMemory()
                        }
                    }
                    "vision" -> {
                        val source = ImageDecoder.createSource(context.contentResolver, requireNotNull(photo))
                        val file = normalize(source, context.cacheDir)
                        try {
                            services.chat(listOf(ServiceMessage("user", text, file)), maxTokens = 700)
                        } finally {
                            file.delete()
                        }
                    }
                    "asr" -> services.transcribe(requireNotNull(sample))
                    "tts" -> {
                        speech?.delete()
                        val file = File.createTempFile("preview-", services.speechSuffix, context.cacheDir)
                        speech = file
                        services.speak(text, file)
                        "合成完成 · ${file.extension} · ${file.length()} 字节"
                    }
                    "lookup" -> store.search(text.trim())
                    "memory" -> store.diagnostics()
                    "summary" -> services.chat(listOf(ServiceMessage("user", text)), memory = true)
                    else -> error("Unknown test")
                }
                results[section] = "${SystemClock.elapsedRealtime() - started} ms · $result$trace"
                if (section == "tts") media.play(requireNotNull(speech)) {
                    results[section] = "播放失败\n${results[section]}"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = (failure as? ServiceException)?.message ?: failure.javaClass.simpleName
                results[section] = "操作失败 · $reason$trace"
            } finally {
                if (job === coroutineContext[Job]) busy = false
            }
        }
        job?.start()
    }

    fun pause() {
        if (recording) {
            timer?.cancel()
            media.abortRecording()
            recording = false
            results["asr"] = "录音已中断"
        }
        if (busy) {
            job?.cancel()
            busy = false
            results.entries.firstOrNull { it.value == "处理中…" }?.setValue("操作已中断")
        }
    }

    fun close() {
        pause()
        media.stopPlayback()
        sample?.delete()
        sample = null
        speech?.delete()
        speech = null
        photo = null
        results.clear()
        draft.clear()
    }
}
