package cn.huachangzai.app

import kotlin.math.sqrt

internal enum class Pause(val early: Int, val fallback: Int, val maximum: Int) {
    QUICK(300, 700, 3000), NORMAL(600, 1000, 3500), PATIENT(1000, 1600, 5000)
}

/** 512 samples at 16 kHz per Silero frame. */
internal class SpeechGate(private val pause: Pause, private val timeoutMs: Int) {
    enum class State { WAITING, SPEECH, CHECK_END, COMPLETE, TIMEOUT }

    private var noise = 60.0
    private var consecutive = 0
    private var quiet = 0
    private var elapsed = 0
    private var startedAt = 0
    private var checked = false
    var useTimer = false

    fun accept(samples: ShortArray, probability: Float?): State {
        elapsed += 32
        val level = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)
        val voiced = if (probability != null) probability >= (if (startedAt == 0) 0.55f else 0.35f)
            else level >= maxOf(160.0, noise * 2.6)
        if (voiced) {
            consecutive++
            quiet = 0
            checked = false
        } else {
            consecutive = 0
            quiet += 32
            noise += (level - noise) * 0.04
        }
        if (startedAt == 0 && consecutive >= 3) startedAt = elapsed
        return when {
            startedAt == 0 && elapsed >= timeoutMs -> State.TIMEOUT
            startedAt == 0 -> State.WAITING
            quiet >= pause.maximum || elapsed - startedAt >= 89000 -> State.COMPLETE
            useTimer && quiet >= pause.fallback -> State.COMPLETE
            !useTimer && !checked && quiet >= pause.early -> {
                checked = true
                State.CHECK_END
            }
            else -> State.SPEECH
        }
    }
}
