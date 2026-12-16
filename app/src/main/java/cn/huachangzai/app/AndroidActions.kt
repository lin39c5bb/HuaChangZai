package cn.huachangzai.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

private fun actionSchema(
    name: String,
    description: String,
    properties: JSONObject,
    vararg required: String,
): JSONObject {
    val parameters = JSONObject()
        .put("type", "object")
        .put("properties", properties)
        .put("required", JSONArray(required.toList()))
        .put("additionalProperties", false)
    val function = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("parameters", parameters)
    return JSONObject().put("type", "function").put("function", function)
}

private fun actionText(description: String) = JSONObject()
    .put("type", "string").put("description", description).put("maxLength", 100)

private const val LOCAL_TIME = "手机本地时间，24 小时制，格式 yyyy-MM-ddTHH:mm"
private const val LABEL = "用户指定的简短用途，可省略"

internal val androidTools: List<JSONObject> = listOf(
    actionSchema(
        "set_alarm",
        "用户明确要求设一次性闹钟时调用。只能设下一次到达的时刻，不能指定更远日期、重复或改期。日期、上下午有歧义先问清。",
        JSONObject().put("at", actionText(LOCAL_TIME)).put("label", actionText(LABEL)),
        "at",
    ),
    actionSchema(
        "set_timer",
        "用户明确要求从现在开始倒计时或一段时间后响铃时调用。时长不明确先问清。",
        JSONObject()
            .put("seconds", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 86400))
            .put("label", actionText(LABEL)),
        "seconds",
    ),
    actionSchema(
        "add_calendar_event",
        "用户明确要求新增单次日程时打开日历预填页，需用户手动保存。不能指定提前提醒。主题、日期或开始时间不清楚就先问。",
        JSONObject()
            .put("title", actionText("日程标题"))
            .put("start", actionText(LOCAL_TIME))
            .put("end", actionText("仅用户指定结束时间或时长时填写，$LOCAL_TIME")),
        "title", "start",
    ),
)

private val inputTime = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val spokenTime = DateTimeFormatter.ofPattern("yyyy年M月d日ah点m分", Locale.SIMPLIFIED_CHINESE)

private fun JSONObject.localTime(key: String, zone: ZoneId): ZonedDateTime? {
    val raw = opt(key) as? String ?: return null
    if (raw.length != 16) return null
    val local = try {
        LocalDateTime.parse(raw, inputTime)
    } catch (_: DateTimeParseException) {
        return null
    }
    // Reject nonexistent and ambiguous wall times instead of silently shifting an event.
    val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
    return ZonedDateTime.ofStrict(local, offset, zone)
}

private fun timerDuration(seconds: Int, language: ConversationLanguage): String = buildString {
    if (seconds >= 3600) append("${seconds / 3600}${language.text("小时", "个钟")}")
    if (seconds / 60 % 60 != 0) append("${seconds / 60 % 60}分钟")
    if (seconds % 60 != 0) append("${seconds % 60}秒")
}

private data class AndroidAction(val intent: Intent, val prompt: String, val reply: String)

private fun prepareAction(name: String, arguments: JSONObject, language: ConversationLanguage): AndroidAction? {
    val schema = androidTools.firstOrNull { it.getJSONObject("function").getString("name") == name }
        ?: return null
    val fields = schema.getJSONObject("function").getJSONObject("parameters").getJSONObject("properties")
    if (arguments.keys().asSequence().any { !fields.has(it) }) return null

    val now = ZonedDateTime.now()
    val intent: Intent
    val prompt: String
    val reply: String
    when (name) {
        "set_alarm" -> {
            val at = arguments.localTime("at", now.zone) ?: return null
            if (at <= now) return null
            // ACTION_SET_ALARM only takes a clock time, never a calendar date.
            val today = now.toLocalDate()
            val nextDate = if (at.toLocalTime() > now.toLocalTime()) today else today.plusDays(1)
            if (at.toLocalDate() != nextDate) return null
            intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, at.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, at.minute)
            prompt = "设一次闹钟，${at.format(spokenTime)}响"
            reply = language.text("我已请手机设置${at.format(spokenTime)}的闹钟，还没确认设好。", "我请咗手机设${at.format(spokenTime)}嘅闹钟，仲未确认设好。")
        }
        "set_timer" -> {
            val seconds = arguments.opt("seconds") as? Int ?: return null
            if (seconds !in 1..86400) return null
            intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            prompt = language.text("倒计时${timerDuration(seconds, language)}", "倒数${timerDuration(seconds, language)}")
            reply = language.text("我已请手机$prompt，还没确认开始。", "我请咗手机$prompt，仲未确认开始咗。")
        }
        "add_calendar_event" -> {
            val title = (arguments.opt("title") as? String)?.trim().orEmpty()
            if (title.isEmpty() || title.length > 100) return null
            val start = arguments.localTime("start", now.zone) ?: return null
            if (start <= now) return null
            intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toInstant().toEpochMilli())
            var period = start.format(spokenTime)
            if (arguments.has("end")) {
                val end = arguments.localTime("end", now.zone) ?: return null
                if (end <= start) return null
                intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.toInstant().toEpochMilli())
                period += "到${end.format(spokenTime)}"
            }
            prompt = language.text("在日历里记下，$period，$title。打开日历后还要点保存。", "喺日历记低，$period，$title。打开日历之后仲要揿保存。")
            reply = language.text("我已请日历填好${start.format(spokenTime)}的日程，还要在日历里点保存。", "我请咗日历填好${start.format(spokenTime)}嘅日程，仲要喺日历揿保存。")
            return AndroidAction(intent, prompt, reply)
        }
        else -> return null
    }
    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    val label = arguments.opt("label") ?: ""
    if (label !is String) return null
    if (label.length > 100) return null
    if (label.isBlank()) return AndroidAction(intent, "$prompt。", reply)
    intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
    return AndroidAction(intent, "$prompt，${label.trim()}。", reply)
}

internal fun androidActionPrompt(name: String, arguments: JSONObject, language: ConversationLanguage): String? =
    prepareAction(name, arguments, language)?.prompt

internal fun runAndroidAction(activity: Activity, name: String, arguments: JSONObject, language: ConversationLanguage): String {
    if (activity.isFinishing || activity.isDestroyed) return language.text("话常在已经关闭，还没帮你设置。", "话常在已经关咗，未帮你设置。")
    // The requested time may have passed while waiting for confirmation.
    val action = prepareAction(name, arguments, language) ?: return language.text("时间或内容不合适，还没设置。请再说一次。", "时间或者内容唔啱，未设到。请再讲一次。")
    return try {
        activity.startActivity(action.intent)
        action.reply
    } catch (_: ActivityNotFoundException) {
        if (name == "add_calendar_event") language.text("手机找不到可以添加日程的日历，还没记下。", "手机揾唔到可以加日程嘅日历，未记到。") else language.text("手机找不到可用的时钟应用，还没设置。", "手机揾唔到可以帮手嘅时钟，未设到。")
    } catch (_: SecurityException) {
        language.text("手机没允许这个操作，还没设置。", "手机唔俾话常在做呢个操作，未设到。")
    }
}
