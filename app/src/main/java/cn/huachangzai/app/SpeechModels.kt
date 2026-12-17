package cn.huachangzai.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import java.nio.LongBuffer

internal class SpeechModels(private val context: Context, private val log: (String) -> Unit) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private fun load(name: String) = runCatching {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            env.createSession(context.assets.open(name).use { it.readBytes() }, options)
        }
    }.onFailure { log("加载 $name 失败：${it.javaClass.simpleName}") }.getOrNull()

    private var vad = load("silero.onnx")
    private var turn = load("turn.onnx")
    private val state = FloatArray(256)
    private val input = FloatArray(576)
    fun reset() {
        input.fill(0f)
        state.fill(0f)
    }

    fun speech(frame: ShortArray): Float? {
        val session = vad ?: return null
        for (i in frame.indices) input[64 + i] = frame[i] / 32768f
        return runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1,576)).use { audio ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2,1,128)).use { memory ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(16000)), longArrayOf()).use { rate ->
                        session.run(mapOf("input" to audio, "state" to memory, "sr" to rate)).use { result ->
                            (result[1] as OnnxTensor).floatBuffer.get(state)
                            input.copyInto(input, 0, 512, 576)
                            (result[0] as OnnxTensor).floatBuffer.get()
                        }
                    }
                }
            }
        }.onFailure {
            log("人声检测回退到音量：${it.javaClass.simpleName}")
            vad = null
            session.close()
        }.getOrNull()
    }

    fun finished(samples: ShortArray): Boolean? {
        val session = turn ?: return null
        return runCatching {
            val features = TurnFeatures.extract(samples)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(features), longArrayOf(1,80,800)).use { tensor ->
                session.run(mapOf("input_features" to tensor)).use { output ->
                    (output[0] as OnnxTensor).floatBuffer.get() > 0.5f
                }
            }
        }.onFailure {
            log("语义判停回退到静音时长：${it.javaClass.simpleName}")
            turn = null
            session.close()
        }.getOrNull()
    }

    override fun close() {
        vad?.close()
        turn?.close()
    }
}
