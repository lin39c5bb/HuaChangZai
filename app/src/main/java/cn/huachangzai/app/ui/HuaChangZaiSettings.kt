package cn.huachangzai.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import cn.huachangzai.app.memory.CallDiagnostics
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import cn.huachangzai.app.DebugSession
import cn.huachangzai.app.ConversationLanguage
import cn.huachangzai.app.defaultPrompt
import cn.huachangzai.app.services.voicePresets
import cn.huachangzai.app.services.WebProvider

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

data class SettingField(
    val key: String,
    val label: String,
    val value: String,
    val secret: Boolean = false,
)

private val sections = mapOf(
    "chat" to "对话", "persona" to "提示词", "vision" to "读图", "asr" to "识别",
    "tts" to "朗读", "web" to "联网", "memory" to "记忆", "log" to "请求记录",
)

private val modelProviders = mapOf(
    "DeepSeek" to "https://api.deepseek.com",
    "阿里云百炼（中国内地）" to "https://dashscope.aliyuncs.com/compatible-mode/v1",
    "火山引擎 · 方舟" to "https://ark.cn-beijing.volces.com/api/v3",
    "腾讯混元" to "https://tokenhub.tencentmaas.com/v1",
    "月之暗面 · Kimi" to "https://api.moonshot.cn/v1",
    "智谱 AI" to "https://open.bigmodel.cn/api/paas/v4",
    "小米 MiMo" to "https://api.xiaomimimo.com/v1",
    "MiniMax（中国内地）" to "https://api.minimax.cn/v1",
    "阶跃星辰" to "https://api.stepfun.com/v1",
    "OpenAI" to "https://api.openai.com/v1",
    "Google Gemini" to "https://generativelanguage.googleapis.com/v1beta/openai",
    "xAI" to "https://api.x.ai/v1",
)

private fun fieldsFor(section: String, mode: String?): List<String> = when (section) {
    "web" -> listOfNotNull(WebProvider.from(mode)?.keyField)
    "chat" -> listOf("chatUrl", "chatModel", "chatKey")
    "vision" -> listOf("visionUrl", "visionModel", "visionKey")
    "asr" -> when (mode) {
        "deepseek" -> listOf("deepseekAsrUrl", "deepseekAsrKey")
        "openai" -> listOf("openaiAsrUrl", "openaiAsrModel", "openaiAsrLanguage", "openaiAsrKey")
        else -> listOf("asrUrl", "asrModel", "asrLanguage", "asrKey")
    }
    "tts" -> when (mode) {
        "bailian" -> listOf("bailianTtsUrl", "bailianTtsKey")
        "deepseek" -> listOf("deepseekUrl", "deepseekKey")
        "azure" -> listOf("ttsRegion", "ttsVoice", "ttsKey")
        else -> listOf("ttsUrl", "ttsModel", "openaiTtsVoice", "openaiTtsKey")
    }
    "memory" -> listOf("context_budget", "memoryUrl", "memoryModel", "memoryKey")
    else -> emptyList()
}

@Composable
internal fun HuaChangZaiSettings(
    values: List<SettingField>,
    onSave: (Map<String, String>) -> Unit,
    onBack: () -> Unit,
    debug: DebugSession,
    busy: Boolean = false,
    error: String? = null,
) {
    val changes = remember(values) {
        debug.draft.apply { if (isEmpty()) values.forEach { put(it.key, it.value) } }
    }
    var section by rememberSaveable { mutableStateOf("chat") }
    val enabled = !busy && !debug.busy && !debug.recording
    val modeKey = "${section}Mode"
    val mode = changes[modeKey]
    val language = ConversationLanguage.from(changes)
    val defaultPrompts = mapOf(
        "web" to "中国国家博物馆 开放时间 官网",
        "chat" to language.text("用普通话说句早上好。", "用简体粤语讲句早晨。"),
        "vision" to language.text("请用普通话简短描述这张图片。", "请用粤语简短讲吓呢张相。"),
        "persona" to language.text("今天去市场买鱼，一条要四十多块，真贵啊。", "今日去市场买咗条鱼，好贵呀，成四十几蚊。"),
        "memory" to "用一句简体中文概括最新安排。甲说星期三去喝茶，后来更正为星期五。",
        "tts" to language.text("早上好，今天想聊些什么？", "早晨呀，今日想同我倾啲咩呀？"),
    )
    val prompts = remember { mutableStateMapOf<String, String>() }
    val prompt = prompts[section] ?: defaultPrompts[section].orEmpty()
    HuaChangZaiTheme {
        Scaffold { insets ->
            Column(
                modifier = Modifier.fillMaxSize().padding(insets).imePadding().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onBack, enabled = !busy) { Text("返回") }
                    Text("家人设置", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall)
                    Button(onClick = { onSave(changes.toMap()) }, enabled = enabled) { Text("保存全部") }
                }
                Choices(sections, section, enabled) { section = it }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                key(section) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (section == "log") {
                            Text("本次运行最近 30 条记录 · 收发量单位为字节")
                            if (debug.requests.isEmpty()) Text("暂无请求")
                            debug.requests.forEach { ResultPanel(it) }
                            return@Column
                        }
                        if (section == "chat") {
                            Text("对话语言")
                            Choices(ConversationLanguage.entries.associate { it.id to it.label }, language.id, enabled) {
                                if (it != language.id) {
                                    changes[ConversationLanguage.KEY] = it
                                    for (test in listOf("chat", "persona", "preview", "vision", "asr", "tts")) {
                                        debug.results.remove(test)
                                    }
                                }
                            }
                            Text("切换后，默认提示词和语音设置会随之调整，手动填写的配置会保留。")
                        }
                        if (section == "chat" || section == "vision" || section == "memory") {
                            ModelProviderMenu(enabled) { url ->
                                val urlField = "${section}Url"
                                val previous = changes.getValue(urlField).trim().ifBlank { changes.getValue("chatUrl").trim() }
                                if (previous.trimEnd('/') != url) {
                                    changes["${section}Model"] = ""
                                    changes["${section}Key"] = ""
                                }
                                changes[urlField] = url
                                debug.results.remove(if (section == "memory") "summary" else section)
                                debug.results.remove("preview")
                                if (section == "chat") {
                                    debug.results.remove("persona")
                                    debug.results.remove("vision")
                                    debug.results.remove("summary")
                                }
                            }
                            if (section == "vision") Text("请选择支持图片输入的模型。")
                        }
                        if (section == "web") {
                            Text("联网搜索与网页读取")
                            val providers = mapOf("off" to "关闭") + WebProvider.entries.associate { it.id to it.label }
                            Choices(providers, mode, enabled) {
                                changes[modeKey] = it
                                debug.results.remove("web")
                                debug.results.remove("fetch")
                                debug.results.remove("preview")
                            }
                            if (mode == "off") return@Column
                            Text("搜索词和链接会发给所选服务，结果会发给对话模型。DeepSeek 官方对话可复用对话密钥。")
                            Text("正式对话受「对话 → 模型工具调用」控制。使用其他对话服务时，请选择支持工具的模型并开启工具调用。")
                        }
                        if (section == "asr" || section == "tts") {
                            val providers = if (section == "asr") {
                                mapOf("deepseek" to "DeepSeek", "qwen" to "百炼", "openai" to "OpenAI 兼容")
                            } else {
                                mapOf("deepseek" to "DeepSeek", "bailian" to "百炼", "azure" to "Azure", "openai" to "OpenAI 兼容")
                            }
                            Choices(providers, mode, enabled) { next ->
                                if (mode != next) {
                                    changes[modeKey] = next
                                    debug.results.remove(section)
                                }
                            }
                        }
                        if (section == "chat") {
                            Text("通话停顿")
                            Choices(mapOf("QUICK" to "灵敏", "NORMAL" to "普通", "PATIENT" to "耐心"), changes["pause"], enabled) {
                                changes["pause"] = it
                            }
                            Text("语义判停（自动时仅普通话开启）")
                            Choices(mapOf("auto" to "自动", "true" to "开启", "false" to "关闭"), changes["semantic"], enabled) {
                                changes["semantic"] = it
                            }
                            Text("静默多久后询问是否还在")
                            Choices(mapOf("30" to "30 秒", "90" to "90 秒", "180" to "3 分钟"), changes["silence"], enabled) {
                                changes["silence"] = it
                            }
                            for ((key, title) in mapOf("streamCall" to "通话流式播报", "interrupt" to "说话打断（需要回声消除）", "background" to "锁屏和切换应用后继续通话")) {
                                Text(title)
                                Choices(mapOf("true" to "开启", "false" to "关闭"), changes[key], enabled) { changes[key] = it }
                            }
                            Text("模型工具调用")
                            Choices(mapOf("auto" to "仅 DeepSeek 官方", "on" to "开启", "off" to "关闭"),
                                changes["toolsMode"], enabled) {
                                changes["toolsMode"] = it
                                debug.results.remove("preview")
                            }
                            for ((field, label) in mapOf("memoryToolsEnabled" to "记忆查询与编辑", "lifeToolsEnabled" to "闹钟、倒计时、日历和天气")) {
                                Text(label)
                                Choices(mapOf("true" to "开启", "false" to "关闭"), changes[field],
                                    enabled && changes["toolsMode"] != "off") {
                                    changes[field] = it
                                    debug.results.remove("preview")
                                }
                            }
                            Text("仅正式文字和语音对话使用，独立读图模型不调用工具。天气查询会把地名发给 Open-Meteo，地名数据来自 GeoNames。")
                            OutlinedTextField(
                                value = changes.getValue("weatherCity"),
                                onValueChange = {
                                    changes["weatherCity"] = it.take(40)
                                    debug.results.remove("preview")
                                },
                                label = { Text("常住城市（选填，例如广东省佛山市）") },
                                enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (section == "persona") {
                            PromptEditor(changes, debug, language, enabled)
                        }
                        if (mode == "deepseek" && section == "asr") {
                            Text("自动判断语种。官方地址可留空密钥，沿用 DeepSeek 对话密钥。")
                        }
                        if (mode == "deepseek" && section == "tts" && language == ConversationLanguage.CANTONESE) {
                            Text("需要粤语发音时，可以选择百炼或 Azure 的粤语音色。")
                        }
                        if (mode == "openai") Text("基础地址留空使用 https://api.openai.com/v1")
                        fieldsFor(section, mode).forEach { name ->
                            val field = values.first { it.key == name }
                            OutlinedTextField(
                                value = changes.getValue(name),
                                onValueChange = {
                                    changes[name] = it
                                    if (section == "web") {
                                        debug.results.remove("web")
                                        debug.results.remove("fetch")
                                    }
                                    if (name.startsWith("bailian") || name in setOf("asrUrl", "asrKey")) debug.results.remove("tts")
                                    if (name in setOf("context_budget", "chatUrl", "visionUrl", "visionModel")) debug.results.remove("preview")
                                },
                                label = { Text(field.label) },
                                enabled = enabled,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None,
                                keyboardOptions = if (field.secret) KeyboardOptions(keyboardType = KeyboardType.Password)
                                    else KeyboardOptions.Default,
                            )
                        }
                        if (section == "tts" && mode == "bailian") {
                            BailianVoices(changes, language, enabled) { name, value ->
                                changes[name] = value
                                debug.results.remove("tts")
                            }
                        }
                        if (section == "tts" && mode == "deepseek") {
                            Choices(mapOf("stella" to "海星 · 女声", "tide" to "暗潮 · 男声"), changes["deepseekVoice"], enabled) {
                                changes["deepseekVoice"] = it
                            }
                        }
                        if (section == "tts" && mode == "azure") {
                            VoiceChoices("ttsVoice", changes, language, enabled) {
                                changes["ttsVoice"] = it
                            }
                        }
                        if (section == "memory") CompactControls(debug, enabled)
                        val testTitle = when (section) {
                            "chat" -> "裸模型测试"
                            "persona" -> "带提示词测试"
                            else -> "接口测试"
                        }
                        Text(testTitle, style = MaterialTheme.typography.titleLarge)
                        if (section == "persona") Text("发送当前提示词、家人档案和测试文本，不附带历史对话。")
                        Text("按当前填写值调用，可能计费。测试内容不写入对话和记忆。",
                            style = MaterialTheme.typography.bodySmall)
                        if (section in defaultPrompts) {
                            OutlinedTextField(prompt, { prompts[section] = it }, Modifier.fillMaxWidth(),
                                enabled = enabled, label = { Text("测试文本") }, maxLines = 4)
                        }
                        if (section == "memory") {
                            Button({ debug.test("summary", changes.toMap(), prompt) }, Modifier.fillMaxWidth(),
                                enabled = enabled && prompt.isNotBlank()) { Text("测试记忆模型") }
                            debug.results["summary"]?.let { ResultPanel(it) }
                            Text("本地诊断", style = MaterialTheme.typography.titleLarge)
                        }
                        TestActions(section, debug, prompt, language, enabled) { debug.test(section, changes.toMap(), prompt) }
                        debug.results[section]?.let { ResultPanel(it) }
                        if (section == "web") {
                            val url = prompts["fetch"] ?: "https://api-docs.deepseek.com/"
                            OutlinedTextField(url, { prompts["fetch"] = it }, Modifier.fillMaxWidth(),
                                enabled = enabled, label = { Text("公开网页地址") }, singleLine = true)
                            Button({ debug.test("fetch", changes.toMap(), url) }, Modifier.fillMaxWidth(),
                                enabled = enabled && url.isNotBlank()) { Text("测试网页读取") }
                            debug.results["fetch"]?.let { ResultPanel(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelProviderMenu(enabled: Boolean, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, enabled = enabled) { Text("选择官方 API 预设") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            modelProviders.forEach { (name, url) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        expanded = false
                        select(url)
                    },
                )
            }
        }
    }
    Text("预设填入基础地址。更换地址后，请填写对应的模型和密钥。", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun BailianVoices(
    values: Map<String, String>, language: ConversationLanguage, enabled: Boolean, change: (String, String) -> Unit,
) {
    Text("已配置北京百炼识别时，上面两项都可留空。密钥需有朗读模型权限。")
    Text("朗读模型")
    val model = values["bailianModel"]
    Choices(mapOf(
        "cosyvoice-v3-flash" to "CosyVoice V3 Flash",
        "cosyvoice-v3-plus" to "CosyVoice V3 Plus",
        "qwen3-tts-flash" to "Qwen3-TTS Flash",
    ), model, enabled) { change("bailianModel", it) }
    val qwen = model == "qwen3-tts-flash"
    val field = if (qwen) "qwenVoice" else "cosyVoice"
    OutlinedTextField(
        value = values[field].orEmpty(), onValueChange = { change(field, it) },
        label = { Text("音色 ID（留空跟随对话语言）") },
        enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    VoiceChoices(field, values, language, enabled) { change(field, it) }
    Text(if (qwen) "语速（手机播放时调整）" else "语速（合成时调整）")
    Choices(listOf("0.75", "0.9", "1.0", "1.1", "1.25").associateWith { "$it×" },
        values["bailianRate"], enabled) { change("bailianRate", it) }
}

@Composable
private fun VoiceChoices(
    field: String, values: Map<String, String>, language: ConversationLanguage, enabled: Boolean, choose: (String) -> Unit,
) {
    val presets = language.voicePresets(field)
    Text(language.label + "音色")
    Choices(mapOf("" to "默认 · " + presets.values.first()) + presets, values[field]?.trim(), enabled, choose)
}

@Composable
private fun PromptEditor(
    changes: MutableMap<String, String>, debug: DebugSession, language: ConversationLanguage, enabled: Boolean,
) {
    fun update(field: String, value: String) {
        changes[field] = value
        debug.results.remove("preview")
        debug.results.remove("persona")
    }
    OutlinedTextField(
        value = changes.getValue("systemPrompt"),
        onValueChange = { update("systemPrompt", it) },
        label = { Text("系统提示词（留空使用默认）") },
        placeholder = { Text(language.defaultPrompt()) },
        enabled = enabled, minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth(),
    )
    TextButton({ update("systemPrompt", "") }, enabled = enabled) { Text("恢复默认提示词") }
    OutlinedTextField(
        value = changes.getValue("profile"),
        onValueChange = { update("profile", it) },
        label = { Text("家人档案（选填）") },
        placeholder = { Text("怎么称呼她、家庭关系、常用地名和生活习惯") },
        enabled = enabled, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
    )
    Text("档案会随正式对话和读图发送。清空对话记忆后仍保留档案。", style = MaterialTheme.typography.bodySmall)
    OutlinedButton({ debug.test("preview", changes.toMap(), "") }, enabled = enabled) { Text("本地预览当前上下文") }
    debug.results["preview"]?.let { preview ->
        TextButton({ debug.results.remove("preview") }) { Text("收起预览") }
        ResultPanel(preview)
    }
}

@Composable
private fun CompactControls(debug: DebugSession, enabled: Boolean) {
    var confirm by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    Text("默认 65536 tokens，自动压缩保留最近约 16K 原话。压缩时整理记忆。新增约 8K tokens 并空闲半小时，或满 7 天新增约 2K 时，也会调用记忆服务提取经历。更正和遗忘后自动重建，可能产生 API 费用。")
    OutlinedTextField(query, { query = it }, label = { Text("搜索本机记忆和原话") }, modifier = Modifier.fillMaxWidth())
    OutlinedButton({ debug.test("lookup", emptyMap(), query) }, enabled = enabled) { Text("查询记忆") }
    debug.results["lookup"]?.let { ResultPanel(it) }
    var page by remember { mutableStateOf(0) }
    var calls by remember { mutableStateOf<CallDiagnostics?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(page, debug.memoryRevision) {
        failed = false
        try {
            calls = debug.callDiagnostics(page)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            calls = null
            failed = true
        }
    }
    val pending = calls?.pending
    val actions = mapOf(
        "compact" to "立即压缩日常对话",
        "calls" to ("重试通话整理" + (pending?.let { "（$it）" } ?: "")),
        "overview" to "刷新记忆总览",
    )
    for ((action, title) in actions) {
        OutlinedButton({ confirm = action }, enabled = enabled && (action != "calls" || pending != 0L),
            modifier = Modifier.fillMaxWidth()) { Text(title) }
        debug.results[action]?.let { ResultPanel(it) }
    }
    confirm?.let { action ->
        val description = when (action) {
            "calls" -> "立即重试所有待整理的通话，包括已暂停重试的通话。只发送未处理的有效片段及已有衔接摘要。"
            "overview" -> "根据现有经历重新评估总览。入选内容有变化时才请求模型。"
            else -> "分批整理日常聊天，提取经历并更新总览。保留最近一轮和全部聊天记录。"
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(actions.getValue(action)) },
            text = { Text(description + "使用已保存的记忆服务，可能产生费用。") },
            confirmButton = {
                TextButton({
                    confirm = null
                    debug.test(action, emptyMap(), "")
                }, enabled = enabled) { Text("继续") }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("取消") } },
        )
    }
    Text("通话整理记录", style = MaterialTheme.typography.titleLarge)
    if (failed) Text("无法读取通话整理记录。")
    calls?.let { data ->
        ResultPanel(data.text.ifBlank { "暂无通话记录" })
        if (data.page > 0 || data.hasNext) {
            Row {
                TextButton({ page = data.page - 1 }, enabled = data.page > 0) { Text("较新记录") }
                TextButton({ page = data.page + 1 }, enabled = data.hasNext) { Text("较早记录") }
            }
        }
    }
}

@Composable
private fun Choices(options: Map<String, String>, selected: String?, enabled: Boolean, choose: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, label) ->
            FilterChip(selected == id, { choose(id) }, { Text(label) }, enabled = enabled)
        }
    }
}

@Composable
private fun TestActions(
    section: String, debug: DebugSession, prompt: String, language: ConversationLanguage, enabled: Boolean, run: () -> Unit,
) {
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) debug.toggleRecording() else debug.results["asr"] = "请允许使用麦克风。"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            debug.photo = uri
            debug.results["vision"] = "已选择图片，点击测试后发送。"
        }
    }
    if (section == "asr") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (debug.recording) debug.toggleRecording() else microphone.launch(Manifest.permission.RECORD_AUDIO)
            }, enabled = enabled || debug.recording) { Text(if (debug.recording) "结束录音" else "录制样本") }
            OutlinedButton(onClick = debug::replay, enabled = enabled && debug.sample != null) { Text("回放录音") }
        }
    }
    if (section == "vision") {
        OutlinedButton({ picker.launch("image/*") }, enabled = enabled) {
            Text(if (debug.photo == null) "选择图片" else "更换图片")
        }
    }
    if (section == "tts") {
        OutlinedButton({ debug.offline(prompt, language) }, enabled = enabled && prompt.isNotBlank()) { Text("试听系统离线" + language.label) }
    }
    val ready = when (section) {
        "asr" -> debug.sample != null
        "vision" -> debug.photo != null && prompt.isNotBlank()
        "memory" -> true
        else -> prompt.isNotBlank()
    }
    val label = when (section) {
        "web" -> "测试联网搜索"
        "tts" -> "合成并试听"
        "memory" -> "读取记忆和压缩进度"
        else -> "测试${sections[section]}"
    }
    Button(run, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled && ready) { Text(label) }
}

@Composable
private fun ResultPanel(content: String) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
        SelectionContainer {
            Text(content, Modifier.fillMaxWidth().padding(12.dp), fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}
