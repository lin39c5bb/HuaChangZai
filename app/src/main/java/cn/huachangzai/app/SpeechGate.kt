package cn.huachangzai.app

import kotlin.math.sqrt

/** One frame is 20 ms of mono PCM. Keep short pauses inside a sentence. */
internal class SpeechGate {
    enum class State { WAITING, SPEECH, COMPLETE, TIMEOUT }

    private var noise = 60.0
    private var consecutive = 0
    private var quiet = 0
    private var frames = 0
    private var startedAt = 0

    fun accept(samples: ShortArray): State {
        frames++
        val level = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)
        val threshold = if (startedAt == 0) maxOf(180.0, noise * 3) else maxOf(120.0, noise * 2)
        if (level >= threshold) {
            consecutive++
            quiet = 0
        } else {
            consecutive = 0
            quiet++
            noise += (level - noise) * 0.04
        }
        if (startedAt == 0 && consecutive >= 5) startedAt = frames
        return when {
            startedAt == 0 && frames >= 90 * 50 -> State.TIMEOUT
            startedAt == 0 -> State.WAITING
            quiet >= 80 || frames - startedAt >= 89 * 50 -> State.COMPLETE
            else -> State.SPEECH
        }
    }
}
