package cn.huachangzai.app

internal enum class ConversationLanguage(val id: String, val label: String, val asrLanguage: String) {
    MANDARIN("mandarin", "普通话", "zh"),
    CANTONESE("cantonese", "粤语", "yue");

    fun text(mandarin: String, cantonese: String): String = if (this == MANDARIN) mandarin else cantonese

    companion object {
        const val KEY = "conversationLanguage"

        fun from(settings: Map<String, String>): ConversationLanguage =
            entries.firstOrNull { it.id == settings[KEY] } ?: MANDARIN
    }
}

