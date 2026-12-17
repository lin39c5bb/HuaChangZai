package cn.huachangzai.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.speech.tts.TextToSpeech
import java.io.File

internal class PhoneMedia(private val context: Context, private val onRecordingLimit: () -> Unit) {
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var onProgress: ((Int, Int) -> Unit)? = null
    private var player: MediaPlayer? = null
    private var localSpeech: TextToSpeech? = null
    private var localSpeechReady = false
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull()

    init {
        localSpeech = TextToSpeech(context) { result ->
            localSpeechReady = result == TextToSpeech.SUCCESS
        }
    }

    @Suppress("DEPRECATION")
    fun startRecording() {
        check(recorder == null)
        stopPlayback()
        val output = File.createTempFile("voice-", ".m4a", context.cacheDir)
        val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioSamplingRate(16_000)
            next.setAudioEncodingBitRate(48_000)
            next.setAudioChannels(1)
            next.setOutputFile(output.absolutePath)
            next.setMaxDuration(95_000)
            next.setOnInfoListener { current, event, _ ->
                if (current === recorder && event == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                    onRecordingLimit()
                }
            }
            next.prepare()
            next.start()
            recorder = next
            recordingFile = output
        } catch (error: Exception) {
            next.release()
            output.delete()
            throw error
        }
    }

    fun finishRecording(): File? {
        val current = recorder ?: return null
        val output = recordingFile ?: return null
        recorder = null
        recordingFile = null
        val completed = try {
            current.stop()
            output.length() > 0
        } catch (_: RuntimeException) {
            false
        } finally {
            current.release()
        }
        if (!completed) output.delete()
        return output.takeIf { completed }
    }

    fun abortRecording() {
        val current = recorder
        recorder = null
        current?.release()
        recordingFile?.delete()
        recordingFile = null
    }

    fun play(file: File, onDone: () -> Unit = {}, progress: ((Int, Int) -> Unit)? = null, onFailure: () -> Unit) {
        stopPlayback()
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            next.setDataSource(file.absolutePath)
            val speed = file.nameWithoutExtension.substringAfterLast(".qwen-", "").toFloatOrNull()
            next.setOnPreparedListener { prepared ->
                if (player === prepared) {
                    if (speed != null && speed != 1f) {
                        runCatching { prepared.playbackParams = prepared.playbackParams.setSpeed(speed) }
                    }
                    onProgress = progress
                    prepared.start()
                }
            }
            next.setOnCompletionListener {
                if (player === it) {
                    onProgress?.invoke(-1, it.duration)
                    onProgress = null
                    stopPlayback()
                    onDone()
                }
            }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) {
                    stopPlayback()
                    onFailure()
                }
                true
            }
            next.prepareAsync()
        } catch (_: Exception) {
            stopPlayback()
            onFailure()
        }
    }

    fun duck(quiet: Boolean) {
        val volume = if (quiet) 0.16f else 1f
        runCatching { player?.setVolume(volume, volume) }
    }

    fun announce(text: String, language: ConversationLanguage) {
        val cue = VoiceCue.entries.firstOrNull { it.text(language) == text }
        if (cue != null) cue(cue, language) else tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 220)
    }

    fun cue(cue: VoiceCue, language: ConversationLanguage, done: () -> Unit = {}) {
        stopPlayback()
        val resource = if (language == ConversationLanguage.CANTONESE) cue.yue else cue.zh
        val sound = runCatching { MediaPlayer.create(context, resource) }.getOrNull()
        if (sound == null) {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 220)
            done()
            return
        }
        player = sound
        fun finish() {
            if (player === sound) {
                stopPlayback()
                done()
            }
        }
        sound.setOnCompletionListener { finish() }
        sound.setOnErrorListener { _, _, _ -> finish(); true }
        runCatching { sound.start() }.onFailure { finish() }
    }

    fun testOfflineVoice(text: String, language: ConversationLanguage): String {
        stopPlayback()
        if (localSpeech == null) return "系统语音引擎不可用"
        val engine = offlineSpeech(language)
            ?: return "离线${language.label}音色尚未就绪，请检查系统语音引擎和语音包。"
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "huachangzai-test")
        return if (result == TextToSpeech.SUCCESS) "已提交播放 · ${engine.voice?.name}" else "系统朗读失败"
    }

    fun stopPlayback() {
        val current = player
        player = null
        if (current != null) onProgress?.let { save ->
            save(runCatching { current.currentPosition }.getOrDefault(0), runCatching { current.duration }.getOrDefault(0))
        }
        onProgress = null
        current?.release()
        localSpeech?.stop()
        tone?.stopTone()
    }

    fun close() {
        abortRecording()
        stopPlayback()
        localSpeech?.shutdown()
        localSpeech = null
        tone?.release()
    }

    private fun offlineSpeech(language: ConversationLanguage): TextToSpeech? {
        val speech = localSpeech?.takeIf { localSpeechReady } ?: return null
        val voice = speech.voices?.firstOrNull {
            if (it.isNetworkConnectionRequired) return@firstOrNull false
            val locale = it.locale
            when (language) {
                ConversationLanguage.MANDARIN -> locale.language == "cmn" ||
                    (locale.language == "zh" && locale.country in setOf("CN", "TW", "SG", ""))
                ConversationLanguage.CANTONESE -> locale.language == "yue" ||
                    (locale.language == "zh" && locale.country == "HK")
            }
        } ?: return null
        return speech.takeIf { it.voice == voice || it.setVoice(voice) == TextToSpeech.SUCCESS }
    }
}
