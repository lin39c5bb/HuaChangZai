package cn.huachangzai.app.services

import cn.huachangzai.app.ConversationLanguage

internal fun ConversationLanguage.voicePresets(field: String): Map<String, String> = when (field) {
    "ttsVoice" -> if (this == ConversationLanguage.MANDARIN) mapOf(
        "zh-CN-XiaoxiaoNeural" to "晓晓 · 女声",
        "zh-CN-YunxiNeural" to "云希 · 男声",
    ) else mapOf(
        "zh-HK-HiuMaanNeural" to "香港女声",
        "zh-HK-WanLungNeural" to "香港男声",
        "yue-CN-XiaoMinNeural" to "大陆女声",
        "yue-CN-YunSongNeural" to "大陆男声",
    )
    "qwenVoice" -> if (this == ConversationLanguage.MANDARIN) mapOf(
        "Cherry" to "芊悦 · 女声",
        "Ethan" to "晨煦 · 男声",
    ) else mapOf(
        "Kiki" to "阿清 · 女声",
        "Rocky" to "阿强 · 男声",
    )
    "cosyVoice" -> if (this == ConversationLanguage.MANDARIN) mapOf(
        "longxiaochun_v3" to "龙小淳 · 女声",
        "longxiaoxia_v3" to "龙小夏 · 女声",
    ) else mapOf(
        "longjiaxin_v3" to "龙嘉欣 · 优雅女声",
        "longjiayi_v3" to "龙嘉怡 · 知性女声",
        "longanyue_v3" to "龙安粤 · 活泼男声",
    )
    else -> error("Unknown voice setting: $field")
}

private val azureLocalePrefix = Regex("^[a-z]{2,3}(?:-[A-Z][a-z]{3})?-[A-Z]{2}(?=-)")

internal fun azureVoiceLocale(voice: String, language: ConversationLanguage): String =
    azureLocalePrefix.find(voice)?.value ?: language.text("zh-CN", "zh-HK")
