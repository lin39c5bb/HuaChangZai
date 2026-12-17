package cn.huachangzai.app.ui

import cn.huachangzai.app.CallPhase
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_MESSAGE_LENGTH = 6_000

data class HomeState(
    val messages: List<HomeMessage> = emptyList(),
    val recording: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val retry: Boolean = false,
)

data class HomeMessage(
    val id: Long,
    val assistant: Boolean,
    val text: String,
    val photoPath: String? = null,
    val audioPath: String? = null,
    val session: String? = null,
    val date: String = "",
    val callSeconds: Long = 0,
    val heard: Int = 0,
    val playedMs: Int = -1,
    val durationMs: Int = 0,
)

private val HuaChangZaiColors = lightColorScheme(
    primary = Color(0xFF1F644F),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFE4EFE7),
    onSecondaryContainer = Color(0xFF1D483A),
    background = Color(0xFFFBF7EE),
    onBackground = Color(0xFF222A25),
    surface = Color(0xFFFFFCF6),
    onSurface = Color(0xFF222A25),
    surfaceVariant = Color(0xFFE8ECE4),
    onSurfaceVariant = Color(0xFF404B42),
    error = Color(0xFFA62D28),
    onError = Color.White,
)

@Composable
internal fun HuaChangZaiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = HuaChangZaiColors, content = content)
}

@Composable
internal fun ActionConfirmation(prompt: String, decide: (Boolean) -> Unit) {
    HuaChangZaiTheme {
        AlertDialog(
            onDismissRequest = { decide(false) },
            text = { Text(prompt, style = MaterialTheme.typography.titleLarge) },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(
                        onClick = { decide(false) }, modifier = Modifier.weight(1f).heightIn(min = 72.dp),
                    ) { Text("✕ 取消", style = MaterialTheme.typography.titleLarge) }
                    Button(
                        onClick = { decide(true) }, modifier = Modifier.weight(1f).heightIn(min = 72.dp),
                    ) { Text("✓ 好", style = MaterialTheme.typography.titleLarge) }
                }
            },
        )
    }
}

@Composable
fun HuaChangZaiHome(
    state: HomeState,
    onRecord: () -> Unit,
    onCall: () -> Unit,
    onPhoto: () -> Unit,
    onReplay: (Long) -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onSendText: (String) -> Boolean,
    onOpenCall: (String) -> Unit,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    fun closeEditor() {
        focusManager.clearFocus()
        typing = false
    }
    BackHandler(enabled = typing) { closeEditor() }
    HuaChangZaiTheme {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "话常在",
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    TextButton(
                        onClick = { if (typing) closeEditor() else typing = true },
                        enabled = typing || (!state.recording && !state.busy),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(if (typing) "收起" else if (draft.isNotBlank()) "继续打字" else "打字")
                    }
                    TextButton(
                        onClick = onSettings,
                        enabled = !state.recording && !state.busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("家人设置")
                    }
                }
                if (state.messages.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!typing) Text("点麦克风说话", style = MaterialTheme.typography.headlineSmall)
                    }
                } else {
                    val listState = rememberLazyListState()
                    val newestMessage = state.messages.last().id
                    LaunchedEffect(newestMessage) {
                        listState.scrollToItem(state.messages.lastIndex)
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.messages, key = { it.id }) { message ->
                            if (message.session != null) {
                                CallCard(message, !state.recording && !state.busy) { onOpenCall(message.session) }
                            } else MessageBubble(message, !state.recording && (!state.busy || message.audioPath != null), onReplay)
                        }
                    }
                }
                if (typing) {
                    TextComposer(
                        draft = draft,
                        onChange = { draft = it },
                        enabled = !state.recording && !state.busy,
                        onSend = {
                            val text = draft.trim()
                            if (text.isNotEmpty() && onSendText(text)) {
                                draft = ""
                                closeEditor()
                            }
                        },
                    )
                } else {
                    HomeControls(state, onRecord, onCall, onPhoto, onRetry)
                }
            }
        }
    }
}

@Composable
private fun TextComposer(
    draft: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    onSend: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var overLimit by remember { mutableStateOf(false) }
    val canSend = enabled && !overLimit && draft.isNotBlank() && draft.length <= MAX_MESSAGE_LENGTH
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = { value ->
                overLimit = value.length > MAX_MESSAGE_LENGTH
                if (!overLimit) onChange(value)
            },
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            label = { Text("输入消息") },
            isError = overLimit,
            supportingText = if (overLimit) {
                { Text("最多 6000 字，刚才的输入未添加") }
            } else null,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
        )
        Button(onClick = onSend, enabled = canSend, modifier = Modifier.heightIn(min = 56.dp)) {
            Text("发送", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun MessageBubble(message: HomeMessage, canPlay: Boolean, onReplay: (Long) -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).align(
                if (message.assistant) Alignment.CenterStart else Alignment.CenterEnd,
            ),
            color = if (message.assistant) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (message.assistant) "话常在" else "你",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.date.length > 10) {
                    val playback = when {
                        !message.assistant || message.playedMs < 0 -> ""
                        message.playedMs == 0 -> " · 未播放"
                        else -> " · 播放到 " + elapsed(message.playedMs / 1000L) + " / " + elapsed(message.durationMs / 1000L)
                    }
                    if (message.playedMs >= 0 && message.heard > 0) {
                        Text("已播到「" + message.text.take(message.heard).takeLast(16) + "」", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(message.date.substringAfter(' ') + playback, style = MaterialTheme.typography.labelLarge)
                }
                message.photoPath?.let { ConversationPhoto(it) }
                if (message.text.isNotBlank()) {
                    Text(message.text, style = MaterialTheme.typography.bodyLarge)
                }
                if (message.assistant) {
                    FilledTonalButton(
                        onClick = { onReplay(message.id) },
                        enabled = canPlay,
                        modifier = Modifier.heightIn(min = 54.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HomeIcon(HomeSymbol.Play, MaterialTheme.colorScheme.onSecondaryContainer, 21)
                            Text(if (message.audioPath == null) "听回复" else "再听一次", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationPhoto(path: String) {
    val bitmap by produceState<ImageBitmap?>(null, path) {
        value = null
        value = withContext(Dispatchers.IO) {
            val file = File(path)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                        val longestSide = maxOf(info.size.width, info.size.height)
                        val sample = (longestSide - 1) / 960 + 1
                        decoder.setTargetSampleSize(sample)
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }.asImageBitmap()
                } catch (_: IOException) {
                    null
                }
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, options)
                val longestSide = maxOf(options.outWidth, options.outHeight)
                if (longestSide <= 0) return@withContext null
                var sample = 1
                while (longestSide / sample > 960) sample *= 2
                options.inJustDecodeBounds = false
                options.inSampleSize = sample
                BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
            }
        }
    }
    val preview = bitmap
    if (preview != null) {
        Image(
            bitmap = preview,
            contentDescription = "对话照片",
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun HomeControls(
    state: HomeState,
    onRecord: () -> Unit,
    onCall: () -> Unit,
    onPhoto: () -> Unit,
    onRetry: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val status = state.status.ifBlank {
                when {
                    state.recording -> "正在录音"
                    state.busy -> "请稍等"
                    else -> ""
                }
            }
            if (status.isNotBlank()) {
                Row(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                    Text(status, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                }
            }
            if (state.retry) {
                FilledTonalButton(
                    onClick = onRetry,
                    enabled = !state.busy && !state.recording,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                ) {
                    Text("再试一次", style = MaterialTheme.typography.titleMedium)
                }
            }
            val recordColor = if (state.recording) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary
            val recordContentColor = if (state.recording) MaterialTheme.colorScheme.onError
                else MaterialTheme.colorScheme.onPrimary
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onRecord,
                    enabled = !state.busy || state.recording,
                    modifier = Modifier.weight(1f).heightIn(min = 88.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = recordColor,
                        contentColor = recordContentColor,
                    ),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    ActionLabel(
                        if (state.recording) HomeSymbol.Stop else HomeSymbol.Microphone,
                        if (state.recording) "说完了" else "说话",
                    )
                }
                Button(
                    onClick = onCall,
                    enabled = !state.busy && !state.recording,
                    modifier = Modifier.weight(1f).heightIn(min = 88.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(8.dp),
                ) { ActionLabel(HomeSymbol.Phone, "通话") }
                FilledTonalButton(
                    onClick = onPhoto,
                    enabled = !state.busy && !state.recording,
                    modifier = Modifier.weight(1f).heightIn(min = 88.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    ActionLabel(HomeSymbol.Camera, "拍照")
                }
            }
        }
    }
}

@Composable
private fun ActionLabel(symbol: HomeSymbol, label: String) {
    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HomeIcon(symbol, androidx.compose.material3.LocalContentColor.current, 29)
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
}

private enum class HomeSymbol(val drawable: Int?) {
    Microphone(android.R.drawable.ic_btn_speak_now),
    Phone(android.R.drawable.ic_menu_call),
    Camera(android.R.drawable.ic_menu_camera),
    Stop(null),
    Play(android.R.drawable.ic_media_play),
}

@Composable
private fun HomeIcon(symbol: HomeSymbol, color: Color, iconSize: Int, modifier: Modifier = Modifier) {
    val resource = symbol.drawable
    if (resource == null) {
        Canvas(Modifier.size((iconSize - 8).dp)) {
            drawRoundRect(color, cornerRadius = CornerRadius(3.dp.toPx()))
        }
        return
    }
    val context = LocalContext.current
    val bitmap = remember(context, resource) {
        ContextCompat.getDrawable(context, resource)?.toBitmap()?.asImageBitmap()
    }
    bitmap?.let {
        Image(it, contentDescription = null, modifier = modifier.size(iconSize.dp), colorFilter = ColorFilter.tint(color))
    }
}

@Composable
internal fun CallScreen(phase: CallPhase, control: () -> Unit, hangUp: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    val (status, action) = when (phase) {
        CallPhase.LISTENING -> "我在听" to "静音"
        CallPhase.SPEECH -> "听到了，您接着说" to "静音"
        CallPhase.MUTED -> "已静音" to "继续说话"
        CallPhase.THINKING -> "想一想…" to null
        CallPhase.PLAYING -> "正在回答" to "打断，我来说"
    }
    HuaChangZaiTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            ) {
                Text("话常在", style = MaterialTheme.typography.headlineMedium)
                val color = MaterialTheme.colorScheme.primary
                when (phase) {
                    CallPhase.THINKING -> CircularProgressIndicator(Modifier.size(88.dp))
                    CallPhase.PLAYING -> HomeIcon(HomeSymbol.Play, color, 88)
                    CallPhase.MUTED -> HomeIcon(HomeSymbol.Microphone, Color.Gray, 88)
                    CallPhase.SPEECH -> HomeIcon(HomeSymbol.Microphone, Color(0xFF039455), 88)
                    CallPhase.LISTENING -> HomeIcon(HomeSymbol.Microphone, color, 88)
                }
                Text(status, style = MaterialTheme.typography.headlineSmall)
                Box(Modifier.fillMaxWidth().heightIn(min = 80.dp)) {
                    if (action != null) FilledTonalButton(control, Modifier.fillMaxWidth().heightIn(min = 80.dp)) {
                        HomeIcon(if (phase == CallPhase.PLAYING) HomeSymbol.Stop else HomeSymbol.Microphone, color, 32)
                        Text(action, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
                    }
                }
                Button(hangUp, Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    HomeIcon(HomeSymbol.Phone, Color.White, 42, Modifier.rotate(135f))
                    Text("挂断", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineSmall)
                }
            }
        }
    }
}

private fun elapsed(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun CallCard(message: HomeMessage, enabled: Boolean, open: () -> Unit) {
    FilledTonalButton(open, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeIcon(HomeSymbol.Phone, MaterialTheme.colorScheme.primary, 32)
            Column(Modifier.weight(1f)) {
                Text("语音通话  " + elapsed(message.callSeconds), style = MaterialTheme.typography.titleLarge)
                Text(message.text.ifBlank { "查看通话记录" }, style = MaterialTheme.typography.bodyLarge)
                Text(message.date.take(16), style = MaterialTheme.typography.labelLarge)
            }
            Text("〉", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
internal fun CallArchive(messages: List<HomeMessage>, busy: Boolean, close: () -> Unit, replay: (Long) -> Unit) {
    HuaChangZaiTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(close, enabled = !busy, modifier = Modifier.heightIn(min = 56.dp)) { Text("〈 返回") }
                    Text("通话记录", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.headlineSmall)
                    if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                    items(messages, key = { it.id }) { MessageBubble(it, !busy, replay) }
                }
            }
        }
    }
}
