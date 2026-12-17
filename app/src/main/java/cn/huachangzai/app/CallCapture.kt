package cn.huachangzai.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import cn.huachangzai.app.services.monoPcm16Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal enum class CallPhase { LISTENING, SPEECH, MUTED, THINKING, PLAYING }

internal class CallCapture(private val context: Context, private val log: (String) -> Unit) {
    private var models: SpeechModels? = null
    private var attempted = false
    suspend fun close() = microphone.withLock {
        models?.close()
        models = null
        attempted = false
    }
    private val microphone = Mutex()

    @SuppressLint("MissingPermission") // MainActivity requests permission before starting a call.
    suspend fun listen(
        pause: Pause, timeoutMs: Int, interrupt: Boolean = false,
        semantic: Boolean = true, onSpeech: () -> Unit,
    ): ByteArray? = microphone.withLock {
        withContext(Dispatchers.IO) {
            val rate = 16_000
            val channel = AudioFormat.CHANNEL_IN_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val bufferSize = AudioRecord.getMinBufferSize(rate, channel, encoding)
            check(bufferSize > 0)
            if (!attempted) {
                attempted = true
                models = runCatching { SpeechModels(context, log) }
                    .onFailure { log("端侧模型不可用，使用音量检测") }.getOrNull()
            }
            val detector = models
            detector?.reset()
            val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, channel,
                encoding, maxOf(bufferSize, rate))
            val echo = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId) }.getOrNull()
            val suppression = runCatching { NoiseSuppressor.create(recorder.audioSessionId) }.getOrNull()
            try {
                runCatching { echo?.enabled = true }
                runCatching { suppression?.enabled = true }
                if (interrupt && echo?.enabled != true) {
                    log("回声消除不可用，请点按打断")
                    return@withContext null
                }
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                val gate = SpeechGate(pause, timeoutMs).apply { useTimer = detector == null || interrupt || !semantic }
                val samples = ShortArray(512)
                val frame = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                val pcm = ByteArrayOutputStream()
                val preRoll = ArrayDeque<ByteArray>(10)
                while (true) {
                    ensureActive()
                    var offset = 0
                    while (offset < samples.size) {
                        val read = recorder.read(samples, offset, samples.size - offset)
                        check(read > 0)
                        offset += read
                    }
                    frame.asShortBuffer().put(samples)
                    when (gate.accept(samples, detector?.speech(samples))) {
                        SpeechGate.State.TIMEOUT -> return@withContext null
                        SpeechGate.State.WAITING -> {
                            if (preRoll.size == 10) preRoll.removeFirst()
                            preRoll.addLast(frame.array().clone())
                        }
                        SpeechGate.State.SPEECH -> {
                            if (pcm.size() == 0) {
                                withContext(Dispatchers.Main) { onSpeech() }
                                preRoll.forEach { pcm.write(it) }
                            }
                            pcm.write(frame.array())
                        }
                        SpeechGate.State.CHECK_END -> {
                            val bytes = pcm.toByteArray()
                            val size = minOf(128000, bytes.size / 2)
                            val tail = ShortArray(size)
                            ByteBuffer.wrap(bytes, bytes.size - size * 2, size * 2)
                                .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(tail)
                            when (detector?.finished(tail)) {
                                true -> break
                                null -> gate.useTimer = true
                                false -> Unit
                            }
                            pcm.write(frame.array())
                        }
                        SpeechGate.State.COMPLETE -> break
                    }
                }
                monoPcm16Wav(pcm.toByteArray(), rate)
            } finally {
                echo?.release()
                suppression?.release()
                recorder.release()
            }
        }
    }
}
