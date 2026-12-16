package cn.huachangzai.app.services

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

private const val WAV_SAMPLE_RATE = 16_000
private const val MAX_PCM_BYTES = WAV_SAMPLE_RATE * 2 * 120
private const val MAX_SOURCE_BYTES = 16L * 1024 * 1024
private const val DECODE_TIMEOUT_MS = 30_000L

internal fun decodeAsWav(audio: File, context: CoroutineContext): ByteArray {
    context.ensureActive()
    if (!audio.isFile || audio.length() <= 0L) throw ServiceException("未能读取录音")
    if (audio.length() > MAX_SOURCE_BYTES) throw ServiceException("录音太长，请分几段讲")
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    var started = false
    try {
        extractor.setDataSource(audio.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC
        } ?: throw ServiceException("未能读取 AAC 录音")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        requireWavFormat(format)
        if (format.containsKey(MediaFormat.KEY_DURATION) &&
            format.getLong(MediaFormat.KEY_DURATION) > 120_000_000L
        ) throw ServiceException("录音太长，请分几段讲")
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec = decoder
        decoder.configure(format, null, null, 0)
        decoder.start()
        started = true
        val pcm = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.elapsedRealtime() + DECODE_TIMEOUT_MS
        var inputEnded = false
        var outputEnded = false
        while (!outputEnded) {
            context.ensureActive()
            if (SystemClock.elapsedRealtime() >= deadline) throw ServiceException("录音处理等得太耐，请再试一次")
            if (!inputEnded) {
                val inputIndex = decoder.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val input = decoder.getInputBuffer(inputIndex)
                        ?: throw ServiceException("未能处理录音")
                    input.clear()
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        if (size == 0 || size > input.capacity()) throw ServiceException("录音格式不受支援")
                        decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                        extractor.advance()
                    }
                }
            }
            val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> requireWavFormat(decoder.outputFormat)
                outputIndex >= 0 -> {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            if (info.size > MAX_PCM_BYTES - pcm.size()) throw ServiceException("录音太长，请分几段讲")
                            val output = decoder.getOutputBuffer(outputIndex)
                                ?: throw ServiceException("未能处理录音")
                            if (info.offset < 0 || info.size > output.capacity() - info.offset) {
                                throw ServiceException("录音解码结果不完整")
                            }
                            output.clear()
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            output.get(chunk)
                            pcm.write(chunk)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally {
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
        }
        context.ensureActive()
        val samples = pcm.toByteArray()
        if (samples.isEmpty() || samples.size % 2 != 0) throw ServiceException("录音解码结果不完整")
        return monoPcm16Wav(samples, WAV_SAMPLE_RATE)
    } finally {
        try {
            if (started) {
                try {
                    codec?.stop()
                } catch (_: IllegalStateException) {
                    Unit
                }
            }
        } finally {
            try {
                codec?.release()
            } finally {
                extractor.release()
            }
        }
    }
}

internal fun monoPcm16Wav(samples: ByteArray, sampleRate: Int): ByteArray =
    ByteBuffer.allocate(44 + samples.size).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray(Charsets.US_ASCII))
        putInt(36 + samples.size)
        put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        putInt(16)
        putShort(1)
        putShort(1)
        putInt(sampleRate)
        putInt(sampleRate * 2)
        putShort(2)
        putShort(16)
        put("data".toByteArray(Charsets.US_ASCII))
        putInt(samples.size)
        put(samples)
    }.array()

private fun requireWavFormat(format: MediaFormat) {
    if (format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != WAV_SAMPLE_RATE ||
        format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 1 ||
        (format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
    ) throw ServiceException("请使用 16kHz 单声道录音")
}
