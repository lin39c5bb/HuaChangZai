package cn.huachangzai.app

internal enum class VoiceCue(val zh: Int, val yue: Int, val mandarin: String, val cantonese: String) {
    SAVED(R.raw.cue_saved_zh, R.raw.cue_saved_yue, "设置好了。", "设置好喇。"),
    RETRY(R.raw.cue_retry_zh, R.raw.cue_retry_yue, "这次没成功，点「再试一次」吧。", "今次未做到，揿『再试一次』吖。"),
    MIC(R.raw.cue_mic_zh, R.raw.cue_mic_yue, "麦克风打不开，请家人帮忙看看。", "开唔到咪高峰，揾屋企人睇一睇啦。"),
    PERMISSION(R.raw.cue_permission_zh, R.raw.cue_permission_yue, "需要允许使用麦克风，我才能听到你说话。", "要开咪高峰嘅权限，我先听到你讲嘢。"),
    PHOTO(R.raw.cue_photo_zh, R.raw.cue_photo_yue, "打不开这张照片，可以再拍一次。", "开唔到张相，可以再影过。"),
    MISSED(R.raw.cue_missed_zh, R.raw.cue_missed_yue, "刚才那句没听清，可以再说一次吗？", "听唔到啱啱嗰句，可以讲多次吗？"),
    PLAY(R.raw.cue_play_zh, R.raw.cue_play_yue, "这段语音播不了。", "呢段声播唔到。"),
    LONG(R.raw.cue_long_zh, R.raw.cue_long_yue, "这段太长了，请分几段发。", "呢段太长喇，请分开几段发。"),
    LIMIT(R.raw.cue_limit_zh, R.raw.cue_limit_yue, "这句太长了，可以分几段说。", "嗰句太长喇，分开几段讲吖。"),
    REPLAY(R.raw.cue_replay_zh, R.raw.cue_replay_yue, "回复暂时播不了，点「再试一次」吧。", "而家播唔到答复，揿『再试一次』吖。"),
    PENDING(R.raw.cue_pending_zh, R.raw.cue_pending_yue, "还有一句没答完，可以先点「再试一次」。", "仲有一句未答完，可以先揿『再试一次』。"),
    DISCONNECTED(R.raw.cue_disconnected_zh, R.raw.cue_disconnected_yue, "通话中断了，请再说一次。", "断咗线，请讲多次。"),
    DATA(R.raw.cue_data_zh, R.raw.cue_data_yue, "打不开资料，请家人帮忙看看。", "开唔到资料，揾屋企人睇一睇啦。"),
    ARCHIVE(R.raw.cue_archive_zh, R.raw.cue_archive_yue, "无法查看通话记录。", "睇唔到通话记录呀。"),
    REFRESH(R.raw.cue_refresh_zh, R.raw.cue_refresh_yue, "未能刷新通话记录。", "更新唔到通话记录呀。"),
    HELLO(R.raw.cue_hello_zh, R.raw.cue_hello_yue, "喂，我在听呢。", "喂，我听紧呀。"),
    BYE(R.raw.cue_bye_zh, R.raw.cue_bye_yue, "好啦，下次再聊。", "好喇，下次再倾吖。"),
    WAITING(R.raw.cue_waiting_zh, R.raw.cue_waiting_yue, "还在吗？", "仲喺唔喺度呀？");

    fun text(language: ConversationLanguage) = language.text(mandarin, cantonese)
}
