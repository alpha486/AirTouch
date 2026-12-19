package com.airtouch.pixel.tracking

import kotlin.math.hypot

data class NormalizedPoint(val x: Float, val y: Float)

data class CalibrationSample(
    val target: NormalizedPoint,
    val measured: NormalizedPoint
)

object CalibrationSolver {
    val FIVE_POINT_TARGETS: List<NormalizedPoint> = listOf(
        NormalizedPoint(0.50f, 0.50f), // Centro
        NormalizedPoint(0.16f, 0.18f), // Alto sinistra
        NormalizedPoint(0.84f, 0.18f), // Alto destra
        NormalizedPoint(0.16f, 0.82f), // Basso sinistra
        NormalizedPoint(0.84f, 0.82f)  // Basso destra
    )

    private fun fitAxis(measured: List<Float>, target: List<Float>): Pair<Float, Float> {
        val n = measured.size
        if (n < 2) return 1.0f to 0.0f

        val meanM = measured.average().toFloat()
        val meanT = target.average().toFloat()

        var cov = 0f
        var variance = 0f
        for (i in 0 until n) {
            val dm = measured[i] - meanM
            cov += dm * (target[i] - meanT)
            variance += dm * dm
        }

        if (variance < 1e-6f) {
            return 1.0f to (meanT - meanM).coerceIn(-0.35f, 0.35f)
        }

        val scale = (cov / variance).coerceIn(0.55f, 1.85f)
        val offset = (meanT - scale * meanM).coerceIn(-0.35f, 0.35f)
        return scale to offset
    }

    fun solve(samples: List<CalibrationSample>): CalibrationProfile {
        if (samples.size < 2) return CalibrationProfile()

        val (scaleX, offsetX) = fitAxis(
            measured = samples.map { it.measured.x },
            target = samples.map { it.target.x }
        )
        val (scaleY, offsetY) = fitAxis(
            measured = samples.map { it.measured.y },
            target = samples.map { it.target.y }
        )

        val meanError = samples.map { sample ->
            val px = sample.measured.x * scaleX + offsetX
            val py = sample.measured.y * scaleY + offsetY
            hypot(px - sample.target.x, py - sample.target.y)
        }.average().toFloat()

        return CalibrationProfile(
            scaleX = scaleX,
            scaleY = scaleY,
            offsetX = offsetX,
            offsetY = offsetY,
            meanError = meanError
        )
    }

    fun apply(raw: NormalizedPoint, profile: CalibrationProfile): NormalizedPoint {
        val x = (raw.x * profile.scaleX + profile.offsetX).coerceIn(0f, 1f)
        val y = (raw.y * profile.scaleY + profile.offsetY).coerceIn(0f, 1f)
        return NormalizedPoint(x, y)
    }
}
