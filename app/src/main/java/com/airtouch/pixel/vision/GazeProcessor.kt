package com.airtouch.pixel.vision

import com.airtouch.pixel.tracking.NormalizedPoint
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class GazeFrameOutput(
    val pointer: NormalizedPoint,
    val isBlinking: Boolean,
    val triggerBlinkClick: Boolean
)

/**
 * Stima stabile dello sguardo su frame GIA' raddrizzato in verticale e specchiato da VisionTrackingService.
 * Su fotocamera frontale smartphone i landmark verticali dell'iride sono molto rumorosi (pochi pixel),
 * quindi la direzione viene calcolata dando priorità alla posa della testa (75%) + iride smussata (25%),
 * con auto-centratura neutra iniziale così il cursore parte sempre dal centro rispetto alla tua postura.
 */
class GazeProcessor {
    private var blinkStartMs: Long? = null
    private var blinkClickFired = false
    private var neutralOffsetX: Float? = null
    private var neutralOffsetY: Float? = null
    private var calibrationSamples = 0
    private var accumX = 0f
    private var accumY = 0f
    private var smoothX = 0.5f
    private var smoothY = 0.5f
    private var hasSmooth = false

    fun recenter() {
        neutralOffsetX = null
        neutralOffsetY = null
        calibrationSamples = 0
        accumX = 0f
        accumY = 0f
        hasSmooth = false
    }

    fun process(
        result: FaceLandmarkerResult,
        timestampMs: Long,
        sensitivity: Float
    ): GazeFrameOutput? {
        val face = result.faceLandmarks().firstOrNull() ?: return null
        if (face.size < 478) return null

        // Occhio destro e sinistro (indici FaceMesh 478 con iride)
        val rightOuter = face[33]
        val rightInner = face[133]
        val rightTop = face[159]
        val rightBottom = face[145]
        val rightIris = face[468]

        val leftInner = face[362]
        val leftOuter = face[263]
        val leftTop = face[386]
        val leftBottom = face[374]
        val leftIris = face[473]

        // Usa min/max così il rapporto non si inverte mai con la specchiatura
        val rightRatioX = safeRatio(rightIris.x(), rightOuter.x(), rightInner.x())
        val leftRatioX = safeRatio(leftIris.x(), leftInner.x(), leftOuter.x())
        val rightRatioY = safeRatio(rightIris.y(), rightTop.y(), rightBottom.y())
        val leftRatioY = safeRatio(leftIris.y(), leftTop.y(), leftBottom.y())

        val irisX = ((rightRatioX + leftRatioX) * 0.5f) - 0.5f
        val irisY = ((rightRatioY + leftRatioY) * 0.5f) - 0.5f

        // Posa testa scala-invariante (naso rispetto a guance 234/454 e fronte/mento 10/152)
        val nose = face[1]
        val cheekA = face[234]
        val cheekB = face[454]
        val forehead = face[10]
        val chin = face[152]

        val faceWidth = abs(cheekB.x() - cheekA.x()).coerceAtLeast(0.08f)
        val faceHeight = abs(chin.y() - forehead.y()).coerceAtLeast(0.10f)
        val faceCenterX = (cheekA.x() + cheekB.x()) * 0.5f
        val faceCenterY = (forehead.y() + chin.y()) * 0.5f

        val headYaw = (nose.x() - faceCenterX) / faceWidth
        val headPitch = (nose.y() - faceCenterY) / faceHeight

        // Fusione stabile: testa precisa + piccolo contributo iride (evita salti verticali)
        val rawSignalX = headYaw * 2.4f + irisX * 0.75f
        val rawSignalY = headPitch * 2.2f + irisY * 0.35f

        // Auto-centratura neutra sui primi 15 frame stabili
        if (neutralOffsetX == null || neutralOffsetY == null) {
            accumX += rawSignalX
            accumY += rawSignalY
            calibrationSamples++
            if (calibrationSamples >= 15) {
                neutralOffsetX = accumX / calibrationSamples
                neutralOffsetY = accumY / calibrationSamples
            }
            return GazeFrameOutput(
                pointer = NormalizedPoint(0.5f, 0.5f),
                isBlinking = false,
                triggerBlinkClick = false
            )
        }

        val gain = sensitivity.coerceIn(0.6f, 2.0f)
        val targetX = (0.5f + (rawSignalX - neutralOffsetX!!) * 1.45f * gain).coerceIn(0f, 1f)
        val targetY = (0.5f + (rawSignalY - neutralOffsetY!!) * 1.60f * gain).coerceIn(0f, 1f)

        // Smoothing interno + deadzone contro micro-vibrazioni
        if (!hasSmooth) {
            smoothX = targetX
            smoothY = targetY
            hasSmooth = true
        } else {
            val delta = hypot(targetX - smoothX, targetY - smoothY)
            if (delta > 0.008f) {
                val alpha = 0.24f
                smoothX += (targetX - smoothX) * alpha
                smoothY += (targetY - smoothY) * alpha
            }
        }

        // Battito prolungato volontario (420..1100 ms) per evitare click sui blink naturali
        val rightEar = eyeAspectRatio(rightOuter, rightInner, rightTop, rightBottom)
        val leftEar = eyeAspectRatio(leftOuter, leftInner, leftTop, leftBottom)
        val avgEar = (rightEar + leftEar) * 0.5f
        val isBlinking = avgEar < 0.145f

        var triggerBlinkClick = false
        if (isBlinking) {
            val start = blinkStartMs ?: timestampMs.also { blinkStartMs = it }
            if (!blinkClickFired && (timestampMs - start) in 420L..1100L) {
                triggerBlinkClick = true
                blinkClickFired = true
            }
        } else {
            blinkStartMs = null
            blinkClickFired = false
        }

        return GazeFrameOutput(
            pointer = NormalizedPoint(smoothX, smoothY),
            isBlinking = isBlinking,
            triggerBlinkClick = triggerBlinkClick
        )
    }

    private fun safeRatio(value: Float, a: Float, b: Float): Float {
        val lo = min(a, b)
        val hi = max(a, b)
        val span = (hi - lo).takeIf { it > 1e-4f } ?: return 0.5f
        return ((value - lo) / span).coerceIn(0f, 1f)
    }

    private fun eyeAspectRatio(
        outer: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        inner: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        top: com.google.mediapipe.tasks.components.containers.NormalizedLandmark,
        bottom: com.google.mediapipe.tasks.components.containers.NormalizedLandmark
    ): Float {
        val vertical = hypot(top.x() - bottom.x(), top.y() - bottom.y())
        val horizontal = hypot(outer.x() - inner.x(), outer.y() - inner.y()).coerceAtLeast(1e-4f)
        return vertical / horizontal
    }
}
