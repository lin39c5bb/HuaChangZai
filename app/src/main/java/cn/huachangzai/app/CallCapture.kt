package cn.huachangzai.app

import android.annotation.SuppressLint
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

internal class CallCapture {
    private val microphone = Mutex()

    @SuppressLint("MissingPermission") // MainActivity requests permission before starting a call.
    suspend fun listen(onSpeech: suspend () -> Unit): ByteArray? = microphone.withLock {
        withContext(Dispatchers.IO) {
            val rate = 16_000
            val channel = AudioFormat.CHANNEL_IN_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val bufferSize = AudioRecord.getMinBufferSize(rate, channel, encoding)
            check(bufferSize > 0)
            val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, channel,
                encoding, maxOf(bufferSize, rate))
            try {
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                val gate = SpeechGate()
                val samples = ShortArray(rate / 50)
                val frame = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                val pcm = ByteArrayOutputStream()
                val preRoll = ArrayDeque<ByteArray>(15)
                while (true) {
                    ensureActive()
                    var offset = 0
                    while (offset < samples.size) {
                        val read = recorder.read(samples, offset, samples.size - offset)
                        check(read > 0)
                        offset += read
                    }
                    frame.asShortBuffer().put(samples)
                    when (gate.accept(samples)) {
                        SpeechGate.State.TIMEOUT -> return@withContext null
                        SpeechGate.State.WAITING -> {
                            if (preRoll.size == 15) preRoll.removeFirst()
                            preRoll.addLast(frame.array().clone())
                        }
                        SpeechGate.State.SPEECH -> {
                            if (pcm.size() == 0) {
                                withContext(Dispatchers.Main) { onSpeech() }
                                preRoll.forEach { pcm.write(it) }
                            }
                            pcm.write(frame.array())
                        }
                        SpeechGate.State.COMPLETE -> break
                    }
                }
                monoPcm16Wav(pcm.toByteArray(), rate)
            } finally {
                recorder.release()
            }
        }
    }
}
