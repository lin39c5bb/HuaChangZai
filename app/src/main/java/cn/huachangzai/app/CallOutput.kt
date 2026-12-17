package cn.huachangzai.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import cn.huachangzai.app.memory.replyBody
import cn.huachangzai.app.services.MAX_WAV_BYTES
import cn.huachangzai.app.services.Services
import cn.huachangzai.app.services.monoPcm16Wav
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.ByteArrayOutputStream
import java.io.File

/** One producer per reply. The player consumes chunks independently of network reads. */
internal class CallOutput(
    scope: CoroutineScope,
    private val services: Services,
    private val onStart: () -> Unit,
) {
    private val sentences = Channel<String>(Channel.UNLIMITED)
    private val chunks = Channel<ByteArray>(Channel.UNLIMITED)
    private val pcm = ByteArrayOutputStream()
    private var sent = 0
    @Volatile var generated = ""
        private set
    private val boundaries = mutableListOf<Pair<Int, Int>>()
    @Volatile private var track: AudioTrack? = null
    @Volatile var played = 0
        private set
    @Volatile var complete = false
        private set
    @Volatile var duration = 0
        private set
    @Volatile var heardChars = 0
        private set

    fun offer(raw: String, final: Boolean = false) {
        val text = raw.trim().replyBody()
        generated = text
        for (i in sent until text.length) {
            if (text[i] in "。！？!?\n" || (final && i == text.lastIndex)) {
                val part = text.substring(sent, i + 1)
                if (part.isNotBlank()) sentences.trySend(part)
                sent = i + 1
            }
        }
        if (final) sentences.close()
    }

    private val job = scope.async(Dispatchers.IO) {
        coroutineScope {
            launch {
                var chars = 0
                var carry: Byte = 0
                for (part in sentences) {
                    val start = pcm.size()
                    val base = chars
                    services.streamVoice(part, boundary = { frame, index ->
                        synchronized(boundaries) { boundaries.add(start / 2 + frame to base + index) }
                    }) { bytes, count ->
                        check(pcm.size() + count <= MAX_WAV_BYTES - 44)
                        val previous = pcm.size()
                        pcm.write(bytes, 0, count)
                        duration = pcm.size() / 48
                        if (previous % 2 == 0 && count % 2 == 0) chunks.trySend(bytes.copyOf(count))
                        else {
                            val prefix = previous % 2
                            val aligned = ByteArray((count + prefix) / 2 * 2)
                            if (prefix != 0) aligned[0] = carry
                            bytes.copyInto(aligned, prefix, 0, aligned.size - prefix)
                            if (pcm.size() % 2 != 0) carry = bytes[count - 1]
                            if (aligned.isNotEmpty()) chunks.trySend(aligned)
                        }
                    }
                    check(pcm.size() > start && pcm.size() % 2 == 0)
                    chars += part.length
                    synchronized(boundaries) { boundaries.add(pcm.size() / 2 to chars) }
                }
                chunks.close()
            }
            val channel = AudioFormat.CHANNEL_OUT_MONO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val player = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setChannelMask(channel).setEncoding(encoding).build())
                .setBufferSizeInBytes(maxOf(12000, AudioTrack.getMinBufferSize(24000, channel, encoding))).build()
            try {
                track = player
                if (services.callRate != 1f) player.playbackParams = player.playbackParams.setSpeed(services.callRate)
                var written = 0
                for (chunk in chunks) {
                    if (written == 0) {
                        withContext(Dispatchers.Main) { onStart() }
                        player.play()
                    }
                    var offset = 0
                    while (offset < chunk.size) {
                        ensureActive()
                        val n = player.write(chunk, offset, minOf(4800, chunk.size - offset))
                        check(n > 0)
                        offset += n
                        written += n
                    }
                }
                check(written > 0)
                check(withTimeoutOrNull(15000) {
                    while (player.playbackHeadPosition < written / 2) delay(20)
                    true
                } == true)
                complete = true
            } finally {
                track = null
                val position = player.playbackHeadPosition
                played = position / 24
                heardChars = synchronized(boundaries) { boundaries.lastOrNull { it.first <= position }?.second ?: 0 }
                player.release()
            }
        }
    }

    fun duck(quiet: Boolean) {
        runCatching { track?.setVolume(if (quiet) 0.16f else 1f) }
    }

    suspend fun save(file: File) {
        job.await()
        withContext(Dispatchers.IO) { file.writeBytes(monoPcm16Wav(pcm.toByteArray(), 24000)) }
    }

    fun stop() {
        runCatching {
            track?.let {
                it.pause()
                val position = it.playbackHeadPosition
                played = position / 24
                heardChars = synchronized(boundaries) { boundaries.lastOrNull { it.first <= position }?.second ?: 0 }
            }
        }
        job.cancel()
    }
}
