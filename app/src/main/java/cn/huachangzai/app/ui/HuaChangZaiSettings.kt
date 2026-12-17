package cn.huachangzai.app.ui

import android.Manifest
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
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

private val advancedFields = setOf(
    "deepseekAsrUrl", "deepseekUrl", "asrLanguage", "openaiAsrLanguage", "asrModel",
    "ttsVoice", "context_budget",
)

private fun fieldHelp(key: String): String = when (key) {
    "chatUrl" -> "填写兼容 Chat Completions 的 HTTPS 基础地址。可用上方预设自动填入。更换服务后请核对模型和密钥。"
    "chatModel" -> "填写服务商控制台中的模型 ID。需要查天气、设闹钟或联网时，请选择支持工具调用的模型。"
    "chatKey" -> "填入对话服务商签发的 API 密钥。使用 DeepSeek 官方服务时，识别、朗读和联网可以共用这把密钥。"
    "visionUrl", "memoryUrl" -> "需要单独使用其他服务时填写 HTTPS 基础地址。留空沿用对话地址。"
    "visionModel" -> "填写支持图片输入的模型 ID。留空沿用对话模型，若对话模型只能处理文字，请单独指定读图模型。"
    "memoryModel" -> "用于整理对话、提取经历和生成通话摘要。留空沿用对话模型，建议选择能稳定输出 JSON 的模型。"
    "visionKey", "memoryKey" -> "与对话服务地址相同时，留空可共用对话密钥。使用不同地址时请填写该服务自己的密钥。"
    "deepseekAsrUrl", "deepseekUrl" -> "默认使用 DeepSeek 官方服务。只有在使用支持相同语音接口的自定义服务时才需要更改。"
    "deepseekAsrKey", "deepseekKey", "deepseekWebKey" -> "使用 DeepSeek 官方对话和官方接口时可留空。若使用独立账户，请填入对应密钥。"
    "asrUrl" -> "填写百炼工作空间的兼容接口基础地址。北京工作空间地址还可以供百炼朗读使用。"
    "asrKey" -> "填写有语音识别权限的百炼工作空间密钥。同一工作空间的朗读服务也可以复用它。"
    "asrLanguage" -> "留空跟随对话语言，普通话用 zh，粤语用 yue。识别其他语言时可手动指定服务商支持的语言代码。"
    "asrModel" -> "默认使用 qwen3-asr-flash。若工作空间开通了其他兼容识别模型，可填写其模型 ID。"
    "openaiAsrUrl", "ttsUrl" -> "留空使用 https://api.openai.com/v1。使用兼容服务时请填写该服务的 HTTPS 基础地址。"
    "openaiAsrModel" -> "填写支持音频转写的模型 ID，默认使用 gpt-4o-mini-transcribe。"
    "openaiAsrLanguage" -> "留空让服务自动识别。若经常识别成其他语言，可以指定语言代码，例如中文用 zh。"
    "openaiAsrKey", "openaiTtsKey" -> "填写当前语音服务的 API 密钥，并确认账户已开通所选模型。"
    "bailianTtsUrl" -> "填入百炼北京工作空间的 HTTPS 地址。已设置同一工作空间的百炼识别时可留空。"
    "bailianTtsKey" -> "同一工作空间可留空复用百炼识别密钥。请确认密钥拥有所选朗读模型的权限。"
    "ttsRegion" -> "填写 Azure 语音资源所在区域的代码，例如 eastasia。请与密钥所属资源保持一致。"
    "ttsKey" -> "填写 Azure 语音资源的密钥。区域和密钥可以在该资源的控制台中找到。"
    "ttsVoice", "qwenVoice", "cosyVoice" -> "预设里找不到合适的声音时，可手动填入当前模型支持的音色 ID。清空后会重新跟随对话语言。"
    "ttsModel" -> "填写兼容语音合成接口的模型 ID，默认使用 gpt-4o-mini-tts。"
    "openaiTtsVoice" -> "填写所选模型支持的音色名称。留空使用 coral。"
    "tavilyKey", "exaKey" -> "填写所选搜索服务的 API 密钥。搜索和网页读取都会使用这个账户的额度。"
    "context_budget" -> "默认 65536 tokens，可填 1500 到 100000 的整数。请按模型上下文容量设置，并给回复留出空间。调小会更早整理旧对话，可能增加记忆服务调用次数。"
    "streamCall" -> "开启后分段合成并尽早播放。若兼容接口出现杂音、断句或播放失败，可关闭后再试。"
    "interrupt" -> "播报时继续收音，检测到插话会降低音量并发送给识别服务。外放时若经常误打断，可关闭并改用屏幕按钮。"
    "background" -> "开启后锁屏或切换应用时仍会收音。允许通知后，可以从通知栏返回通话或挂断。"
    "memoryToolsEnabled" -> "允许模型按需要查询记忆，或按你的要求记住、更正和忘记具体内容。自动整理对话由记忆设置控制。"
    "lifeToolsEnabled" -> "允许模型查询天气、请求设置闹钟或倒计时、预填日历。手机操作需要点按确认。天气查询会将地名发给 Open-Meteo。"
    else -> "请按照当前服务商的控制台填写。修改后可先测试，再保存全部。"
}

@Composable
private fun Help(title: String, description: String) {
    var visible by rememberSaveable(title) { mutableStateOf(false) }
    IconButton(onClick = { visible = true }, modifier = Modifier.semantics { contentDescription = "$title 的说明" }) {
        Box(Modifier.size(20.dp).border(1.dp, MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center) {
            Text("?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(title) },
        text = { Text(description) },
        confirmButton = { TextButton({ visible = false }) { Text("知道了") } },
    )
}

@Composable
private fun SettingLabel(title: String, description: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f, fill = false))
        Help(title, description)
    }
}

@Composable
private fun Advanced(content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "已展开" else "已收起" },
    ) {
        Text("高级", Modifier.weight(1f))
        Text(if (expanded) "收起  ▴" else "展开  ▾")
    }
    if (expanded) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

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
                            SettingLabel("对话语言", "决定默认提示词、百炼识别语言、默认音色和内置提示音。手动填入的语言和音色会保留。")
                            Choices(ConversationLanguage.entries.associate { it.id to it.label }, language.id, enabled) {
                                if (it != language.id) {
                                    changes[ConversationLanguage.KEY] = it
                                    for (test in listOf("chat", "persona", "preview", "vision", "asr", "tts")) {
                                        debug.results.remove(test)
                                    }
                                }
                            }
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
                            if (section == "vision") Text("留空沿用对话服务。读图需要支持图片输入的模型。")
                            if (section == "memory") Text("留空沿用对话服务。")
                        }
                        if (section == "web") {
                            SettingLabel("联网搜索与网页读取", "开启后可查询新信息和读取公开网页。搜索词和链接会发给所选服务，结果会发给对话模型，可能单独计费。")
                            val providers = mapOf("off" to "关闭") + WebProvider.entries.associate { it.id to it.label }
                            Choices(providers, mode, enabled) {
                                changes[modeKey] = it
                                debug.results.remove("web")
                                debug.results.remove("fetch")
                                debug.results.remove("preview")
                            }
                            if (mode == "off") return@Column
                            if (mode == "deepseek") Text("使用 DeepSeek 官方对话时，联网密钥可以留空。")
                            Text("正式聊天需在「对话 → 高级」启用模型工具调用。")
                        }
                        if (section == "asr" || section == "tts") {
                            if (section == "asr") SettingLabel("语音识别服务", "负责把录音转成文字。DeepSeek 自动判断语言，百炼默认跟随对话语言。")
                            else SettingLabel("朗读服务", "负责把聊天回复读出来。需要粤语时可选择百炼或 Azure。固定提示音跟随对话语言。")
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
                        if (section == "persona") {
                            PromptEditor(changes, debug, language, enabled)
                        }
                        if (mode == "deepseek" && section in setOf("asr", "tts")) {
                            Text("使用 DeepSeek 官方服务时可留空密钥，沿用对话密钥。")
                        }
                        if (mode == "deepseek" && section == "tts" && language == ConversationLanguage.CANTONESE) {
                            Text("需要粤语发音时，可以选择百炼或 Azure 的粤语音色。")
                        }
                        if (section == "asr" && mode == "qwen") Text("默认跟随对话语言，可在高级里指定识别语言。")
                        if (mode == "openai") Text("基础地址留空使用 https://api.openai.com/v1")
                        val input: @Composable (String) -> Unit = { name ->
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
                                label = { Text(field.label.substringBefore("（")) },
                                trailingIcon = { Help(field.label.substringBefore("（"), fieldHelp(name)) },
                                enabled = enabled,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None,
                                keyboardOptions = if (field.secret) KeyboardOptions(keyboardType = KeyboardType.Password)
                                    else KeyboardOptions.Default,
                            )
                        }
                        val fields = fieldsFor(section, mode)
                        fields.filterNot { it in advancedFields }.forEach { input(it) }
                        if (section == "chat") {
                            OutlinedTextField(
                                value = changes.getValue("weatherCity"),
                                onValueChange = {
                                    changes["weatherCity"] = it.take(40)
                                    debug.results.remove("preview")
                                },
                                label = { Text("常住城市（选填，例如广东省佛山市）") },
                                trailingIcon = { Help("常住城市", "问天气时如果没有说地名，会优先参考这里填写的城市。留空时可以在聊天里直接说城市名。") },
                                enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (section == "tts" && mode == "bailian") {
                            BailianVoices(changes, language, enabled) { name, value ->
                                changes[name] = value
                                debug.results.remove("tts")
                            }
                        }
                        if (section == "tts" && mode == "deepseek") {
                            SettingLabel("朗读音色", "选择聊天回复使用的声音。选好后可在下方合成并试听。")
                            Choices(mapOf("stella" to "海星 · 女声", "tide" to "暗潮 · 男声"), changes["deepseekVoice"], enabled) {
                                changes["deepseekVoice"] = it
                            }
                        }
                        if (section == "tts" && mode == "azure") {
                            VoiceChoices("ttsVoice", changes, language, enabled) {
                                changes["ttsVoice"] = it
                            }
                        }
                        if (section == "memory") MemorySearch(debug, enabled)
                        if (section != "persona") Advanced {
                            fields.filter { it in advancedFields }.forEach { input(it) }
                            if (section == "chat") {
                                SettingLabel("通话停顿", "说话时常停下来想一想，选耐心。希望更快接话，选灵敏。按静音时长判断时，三档约等 0.7 秒、1 秒和 1.6 秒。")
                                Choices(mapOf("QUICK" to "灵敏", "NORMAL" to "普通", "PATIENT" to "耐心"), changes["pause"], enabled) {
                                    changes["pause"] = it
                                }
                                SettingLabel("语义判停", "在手机上判断一句话是否说完。自动模式下普通话开启，粤语按停顿时长判断。若经常过早接话或等太久，可切换试试。")
                                Choices(mapOf("auto" to "自动", "true" to "开启", "false" to "关闭"), changes["semantic"], enabled) {
                                    changes["semantic"] = it
                                }
                                SettingLabel("静默多久后询问是否还在", "通话中持续没听到说话时，先问一声。再等 15 秒还没有回应就自动挂断。")
                                Choices(mapOf("30" to "30 秒", "90" to "90 秒", "180" to "3 分钟"), changes["silence"], enabled) {
                                    changes["silence"] = it
                                }
                                for ((key, title) in mapOf("streamCall" to "通话流式播报", "interrupt" to "说话打断（需要回声消除）", "background" to "锁屏和切换应用后继续通话")) {
                                    SettingLabel(title, fieldHelp(key))
                                    Choices(mapOf("true" to "开启", "false" to "关闭"), changes[key], enabled) { changes[key] = it }
                                }
                                SettingLabel("模型工具调用", "默认只为 DeepSeek 官方地址启用。其他兼容模型支持工具调用时可选开启。关闭后，模型无法主动联网、查询记忆或调用生活工具。")
                                Choices(mapOf("auto" to "仅 DeepSeek 官方", "on" to "开启", "off" to "关闭"),
                                    changes["toolsMode"], enabled) {
                                    changes["toolsMode"] = it
                                    debug.results.remove("preview")
                                }
                                for ((field, label) in mapOf("memoryToolsEnabled" to "记忆查询与编辑", "lifeToolsEnabled" to "闹钟、倒计时、日历和天气")) {
                                    SettingLabel(label, fieldHelp(field))
                                    Choices(mapOf("true" to "开启", "false" to "关闭"), changes[field],
                                        enabled && changes["toolsMode"] != "off") {
                                        changes[field] = it
                                        debug.results.remove("preview")
                                    }
                                }
                            }
                            if (section == "tts" && mode == "bailian") {
                                val field = if (changes["bailianModel"] == "qwen3-tts-flash") "qwenVoice" else "cosyVoice"
                                CustomVoice(field, changes, enabled) { name, value ->
                                    changes[name] = value
                                    debug.results.remove("tts")
                                }
                            }
                            if (section == "tts") {
                                OutlinedButton({ debug.offline(prompt, language) }, enabled = enabled && prompt.isNotBlank()) {
                                    Text("试听系统离线" + language.label)
                                }
                            }
                            if (section == "memory") {
                                CompactControls(debug, enabled)
                                Button({ debug.test("memory", changes.toMap(), "") }, enabled = enabled) {
                                    Text("读取记忆和压缩进度")
                                }
                                debug.results["memory"]?.let { ResultPanel(it) }
                            }
                            if (section == "web") {
                                val url = prompts["fetch"] ?: "https://api-docs.deepseek.com/"
                                OutlinedTextField(url, { prompts["fetch"] = it }, Modifier.fillMaxWidth(),
                                    enabled = enabled, label = { Text("公开网页地址") },
                                    trailingIcon = { Help("公开网页地址", "填入公开网页的 HTTPS 链接，测试当前联网服务是否能提取正文。测试会把链接发给服务商。") }, singleLine = true)
                                Button({ debug.test("fetch", changes.toMap(), url) }, Modifier.fillMaxWidth(),
                                    enabled = enabled && url.isNotBlank()) { Text("测试网页读取") }
                                debug.results["fetch"]?.let { ResultPanel(it) }
                            }
                            if (section in defaultPrompts) {
                                OutlinedTextField(prompt, { prompts[section] = it }, Modifier.fillMaxWidth(),
                                    enabled = enabled, label = { Text("测试文本") }, maxLines = 4,
                                    trailingIcon = { Help("测试文本", "只用于这个板块的测试。修改后收起高级，仍会使用填写的内容。退出设置后恢复默认示例。") })
                            }
                        }
                        val testTitle = when (section) {
                            "chat" -> "对话模型测试"
                            "persona" -> "带提示词测试"
                            else -> "接口测试"
                        }
                        Text(testTitle, style = MaterialTheme.typography.titleLarge)
                        if (section == "persona") Text("发送当前提示词、家人档案和测试文本，不附带历史对话。")
                        if (section == "chat") Text("仅发送测试文本，不附带提示词和对话历史。")
                        Text("按当前填写值调用，可能计费。测试内容不写入对话和记忆。",
                            style = MaterialTheme.typography.bodySmall)
                        if (section == "persona") {
                            OutlinedTextField(prompt, { prompts[section] = it }, Modifier.fillMaxWidth(),
                                enabled = enabled, label = { Text("测试文本") }, maxLines = 4,
                                trailingIcon = { Help("测试文本", "用于试验当前提示词和家人档案的效果，退出设置后恢复默认示例。") })
                        } else if (section in defaultPrompts) Text("测试文本：$prompt", maxLines = 2)
                        if (section == "memory") {
                            Button({ debug.test("summary", changes.toMap(), prompt) }, Modifier.fillMaxWidth(),
                                enabled = enabled && prompt.isNotBlank()) { Text("测试记忆模型") }
                            debug.results["summary"]?.let { ResultPanel(it) }
                        } else {
                            TestActions(section, debug, prompt, enabled) { debug.test(section, changes.toMap(), prompt) }
                            debug.results[section]?.let { ResultPanel(it) }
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
    Row(verticalAlignment = Alignment.CenterVertically) {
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
        Help("官方 API 预设", "选择服务商可自动填入基础地址。切换到不同地址会清空本板块原来的模型和密钥，请重新填写。")
    }
}

@Composable
private fun BailianVoices(
    values: Map<String, String>, language: ConversationLanguage, enabled: Boolean, change: (String, String) -> Unit,
) {
    Text("已配置北京百炼识别时，上面两项都可留空。密钥需有朗读模型权限。")
    SettingLabel("朗读模型", "不同模型支持的音色不同。默认使用 CosyVoice V3 Flash，切换后请重新试听。")
    val model = values["bailianModel"]
    Choices(mapOf(
        "cosyvoice-v3-flash" to "CosyVoice V3 Flash",
        "cosyvoice-v3-plus" to "CosyVoice V3 Plus",
        "qwen3-tts-flash" to "Qwen3-TTS Flash",
    ), model, enabled) { change("bailianModel", it) }
    val qwen = model == "qwen3-tts-flash"
    val field = if (qwen) "qwenVoice" else "cosyVoice"
    VoiceChoices(field, values, language, enabled) { change(field, it) }
    SettingLabel("语速", if (qwen) "手机播放时调整，1.0× 为正常速度。" else "合成时调整，1.0× 为正常速度。老人听不清时可试 0.9×。")
    Choices(listOf("0.75", "0.9", "1.0", "1.1", "1.25").associateWith { "$it×" },
        values["bailianRate"], enabled) { change("bailianRate", it) }
}

@Composable
private fun CustomVoice(field: String, values: Map<String, String>, enabled: Boolean, change: (String, String) -> Unit) {
    OutlinedTextField(
        value = values[field].orEmpty(), onValueChange = { change(field, it) },
        label = { Text("音色 ID（留空跟随对话语言）") },
        trailingIcon = { Help("音色 ID", fieldHelp(field)) },
        enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun VoiceChoices(
    field: String, values: Map<String, String>, language: ConversationLanguage, enabled: Boolean, choose: (String) -> Unit,
) {
    val presets = language.voicePresets(field)
    val current = values[field].orEmpty().trim()
    SettingLabel(language.label + "音色", "选默认会跟随对话语言切换。指定音色会固定使用这个声音，其他音色 ID 可以在高级里填写。")
    Choices(mapOf("" to "默认 · " + presets.values.first()) + presets, current, enabled, choose)
    if (current.isNotEmpty() && current !in presets) Text("自定义音色：$current")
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
        value = changes.getValue("profile"),
        onValueChange = { update("profile", it) },
        label = { Text("家人档案（选填）") },
        trailingIcon = { Help("家人档案", "记录称呼、家庭关系和生活习惯。内容会随正式对话和读图发给模型，清空对话记忆后仍保留。") },
        placeholder = { Text("怎么称呼她、家庭关系、常用地名和生活习惯") },
        enabled = enabled, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
    )
    Text(if (changes["systemPrompt"].isNullOrBlank()) "使用默认提示词" else "正在使用自定义提示词", style = MaterialTheme.typography.bodySmall)
    Advanced {
        OutlinedTextField(
            value = changes.getValue("systemPrompt"),
            onValueChange = { update("systemPrompt", it) },
            label = { Text("系统提示词（留空使用默认）") },
            trailingIcon = { Help("系统提示词", "设定说话风格和回答原则。留空会采用当前语言的默认提示词。点恢复默认会清空自定义内容，保存全部后生效。") },
            placeholder = { Text(language.defaultPrompt()) },
            enabled = enabled, minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth(),
        )
        TextButton({ update("systemPrompt", "") }, enabled = enabled) { Text("恢复默认提示词") }
        OutlinedButton({ debug.test("preview", changes.toMap(), "") }, enabled = enabled) { Text("本地预览当前上下文") }
        debug.results["preview"]?.let { preview ->
            TextButton({ debug.results.remove("preview") }) { Text("收起预览") }
            ResultPanel(preview)
        }
    }
}

@Composable
private fun MemorySearch(debug: DebugSession, enabled: Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(query, { query = it }, label = { Text("搜索本机记忆和原话") },
        trailingIcon = { Help("搜索本机记忆和原话", "输入人名、地点或事件关键词，在本机查找相关经历和原话。查询本身不会调用云端服务。") },
        modifier = Modifier.fillMaxWidth())
    OutlinedButton({ debug.test("lookup", emptyMap(), query) }, enabled = enabled) { Text("查询记忆") }
    debug.results["lookup"]?.let { ResultPanel(it) }
}

@Composable
private fun CompactControls(debug: DebugSession, enabled: Boolean) {
    var confirm by remember { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableStateOf(0) }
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
    section: String, debug: DebugSession, prompt: String, enabled: Boolean, run: () -> Unit,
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

    val ready = when (section) {
        "asr" -> debug.sample != null
        "vision" -> debug.photo != null && prompt.isNotBlank()
        else -> prompt.isNotBlank()
    }
    val label = when (section) {
        "web" -> "测试联网搜索"
        "tts" -> "合成并试听"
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
