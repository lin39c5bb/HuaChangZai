package cn.huachangzai.app

import kotlin.math.*

/** Whisper frontend for Smart Turn: 8 seconds, 400-point Hann windows, Slaney mel scale. */
internal object TurnFeatures {
    private const val size = 400
    private const val frames = 800
    private val cosine = FloatArray(size) { cos(2 * PI * it / size).toFloat() }
    private val sine = FloatArray(size) { -sin(2 * PI * it / size).toFloat() }
    private val window = FloatArray(size) { (1 - cosine[it]) * 0.5f }
    private val edges = DoubleArray(82) {
        val mel = (15 + ln(8.0) * 27 / ln(6.4)) * it / 81
        if (mel < 15) mel * 1000 / 15 else 1000 * exp((mel - 15) * ln(6.4) / 27)
    }
    private val filters = Array(80) { band ->
        val low = edges[band]
        val mid = edges[band + 1]
        val high = edges[band + 2]
        (0..200).mapNotNull { bin ->
            val hz = bin * 40.0
            val weight = min((hz - low) / (mid - low), (high - hz) / (high - mid))
            if (weight <= 0) null else bin to (weight * 2 / (high - low)).toFloat()
        }
    }

    fun extract(samples: ShortArray): FloatArray {
        val input = FloatArray(128000)
        val count = min(input.size, samples.size)
        for (i in 0 until count) input[input.size - count + i] = samples[samples.size - count + i] / 32768f
        val mean = input.average()
        val norm = sqrt(input.sumOf { (it - mean) * (it - mean) } / input.size + 1e-7)
        for (i in input.indices) input[i] = ((input[i] - mean) / norm).toFloat()
        val real = FloatArray(size)
        val imag = FloatArray(size)
        val data = FloatArray(size)
        val power = FloatArray(201)
        val output = FloatArray(80 * frames)
        for (frame in 0 until frames) {
            for (i in data.indices) {
                val index = abs(frame * 160 + i - 200)
                val reflected = if (index < input.size) index else 2 * input.size - 2 - index
                data[i] = input[reflected] * window[i]
            }
            // Split the 400-point DFT into two passes of length 20.
            for (k in 0 until 20) for (offset in 0 until 20) {
                var re = 0f
                var im = 0f
                for (n in 0 until 20) {
                    val phase = k * n % 20 * 20
                    val sample = data[offset + n * 20]
                    re += sample * cosine[phase]
                    im += sample * sine[phase]
                }
                real[k * 20 + offset] = re
                imag[k * 20 + offset] = im
            }
            for (bin in power.indices) {
                var re = 0f
                var im = 0f
                for (n in 0 until 20) {
                    val phase = bin * n % size
                    val index = bin % 20 * 20 + n
                    re += real[index] * cosine[phase] - imag[index] * sine[phase]
                    im += real[index] * sine[phase] + imag[index] * cosine[phase]
                }
                power[bin] = re * re + im * im
            }
            for (band in filters.indices) {
                var energy = 0f
                for ((bin, weight) in filters[band]) energy += power[bin] * weight
                output[band * frames + frame] = log10(max(energy, 1e-10f))
            }
        }
        val floor = output.max() - 8f
        for (i in output.indices) output[i] = (max(output[i], floor) + 4f) / 4f
        return output
    }
}
