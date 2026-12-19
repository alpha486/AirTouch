package com.airtouch.pixel.tracking

import kotlin.math.PI
import kotlin.math.abs

/**
 * Filtro passa-basso esponenziale del primo ordine usato internamente
 * dal One Euro Filter.
 */
private class LowPassFilter {
    private var lastRawValue: Float = 0f
    private var lastFilteredValue: Float = 0f
    private var isInitialized: Boolean = false

    fun filter(value: Float, alpha: Float): Float {
        if (!isInitialized) {
            isInitialized = true
            lastRawValue = value
            lastFilteredValue = value
            return value
        }
        val clampedAlpha = alpha.coerceIn(0.0001f, 1.0f)
        val filtered = clampedAlpha * value + (1.0f - clampedAlpha) * lastFilteredValue
        lastRawValue = value
        lastFilteredValue = filtered
        return filtered
    }

    fun previousRaw(): Float = lastRawValue

    fun hasValue(): Boolean = isInitialized

    fun reset() {
        isInitialized = false
        lastRawValue = 0f
        lastFilteredValue = 0f
    }
}

/**
 * Implementazione del One Euro Filter (Casiez, Roussel, Vogel — CHI 2012).
 *
 * Ideale per il tracking di dita e iride:
 * - Quando la mano o l'occhio sono quasi fermi, usa un cutoff basso (minCutoff)
 *   per sopprimere il rumore dei landmark MediaPipe.
 * - Quando il movimento accelera, la derivata aumenta dinamicamente il cutoff
 *   grazie al coefficiente beta, azzerando la percezione di latenza.
 */
class OneEuroFilter(
    private var minCutoff: Float = 1.1f,
    private var beta: Float = 0.025f,
    private var dCutoff: Float = 1.0f
) {
    private val valueFilter = LowPassFilter()
    private val derivativeFilter = LowPassFilter()
    private var lastTimestampSec: Double? = null

    private fun smoothingFactor(dtSec: Float, cutoffHz: Float): Float {
        val r = (2.0 * PI * cutoffHz * dtSec).toFloat()
        return r / (r + 1.0f)
    }

    fun updateParameters(minCutoff: Float, beta: Float, dCutoff: Float = 1.0f) {
        this.minCutoff = minCutoff.coerceAtLeast(0.05f)
        this.beta = beta.coerceAtLeast(0.0f)
        this.dCutoff = dCutoff.coerceAtLeast(0.05f)
    }

    fun filter(rawValue: Float, timestampSec: Double): Float {
        val prevTime = lastTimestampSec
        if (prevTime == null) {
            lastTimestampSec = timestampSec
            derivativeFilter.filter(0f, 1f)
            return valueFilter.filter(rawValue, 1f)
        }

        // Clamping di dt per gestire eventuali pause di frame o calo FPS termico
        val dt = (timestampSec - prevTime).toFloat().coerceIn(0.0001f, 0.5f)
        lastTimestampSec = timestampSec

        val rawDerivative = if (valueFilter.hasValue()) {
            (rawValue - valueFilter.previousRaw()) / dt
        } else {
            0f
        }

        val alphaD = smoothingFactor(dt, dCutoff)
        val filteredDerivative = derivativeFilter.filter(rawDerivative, alphaD)

        val adaptiveCutoff = minCutoff + beta * abs(filteredDerivative)
        val alphaX = smoothingFactor(dt, adaptiveCutoff)
        return valueFilter.filter(rawValue, alphaX)
    }

    fun reset() {
        lastTimestampSec = null
        valueFilter.reset()
        derivativeFilter.reset()
    }
}

/**
 * Wrapper bidimensionale thread-safe per filtrare coordinate schermo (X, Y).
 */
class OneEuroFilter2D(
    minCutoff: Float = 1.1f,
    beta: Float = 0.025f,
    dCutoff: Float = 1.0f
) {
    private val filterX = OneEuroFilter(minCutoff, beta, dCutoff)
    private val filterY = OneEuroFilter(minCutoff, beta, dCutoff)

    @Synchronized
    fun updateParameters(minCutoff: Float, beta: Float, dCutoff: Float = 1.0f) {
        filterX.updateParameters(minCutoff, beta, dCutoff)
        filterY.updateParameters(minCutoff, beta, dCutoff)
    }

    @Synchronized
    fun filter(rawX: Float, rawY: Float, timestampSec: Double): Pair<Float, Float> {
        val sx = filterX.filter(rawX, timestampSec)
        val sy = filterY.filter(rawY, timestampSec)
        return sx to sy
    }

    @Synchronized
    fun reset() {
        filterX.reset()
        filterY.reset()
    }
}
