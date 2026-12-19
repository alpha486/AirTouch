package com.airtouch.pixel.vision

import com.airtouch.pixel.tracking.NormalizedPoint
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlin.math.hypot

data class GazeFrameOutput(
    val pointer: NormalizedPoint,
    val isBlinking: Boolean,
    val triggerBlinkClick: Boolean
)

/**
 * Stima il vettore sguardo combinando:
 * 1) Posizione relativa dell'iride dentro la rima palpebrale (landmark 468 / 473).
 * 2) Inclinazione della testa (naso landmark 1 rispetto al centro fra orecchie 234 / 454).
 * 3) Eye Aspect Ratio (EAR) per rilevare il battito prolungato volontario (>320ms).
 */
class GazeProcessor {
    private var blinkStartMs: Long? = null
    private var blinkClickFired = false

    fun process(
        result: FaceLandmarkerResult,
        timestampMs: Long,
        sensitivity: Float
    ): GazeFrameOutput? {
        val face = result.faceLandmarks().firstOrNull() ?: return null
        if (face.size < 478) return null

        // Occhio destro e sinistro (indici FaceMesh 478 landmark con refine/iris)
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

        val rightRatioX = safeRatio(rightIris.x(), rightOuter.x(), rightInner.x())
        val leftRatioX = safeRatio(leftIris.x(), leftInner.x(), leftOuter.x())
        val rightRatioY = safeRatio(rightIris.y(), rightTop.y(), rightBottom.y())
        val leftRatioY = safeRatio(leftIris.y(), leftTop.y(), leftBottom.y())

        val irisX = 1.0f - ((rightRatioX + leftRatioX) * 0.5f)
        val irisY = (rightRatioY + leftRatioY) * 0.5f

        // Compenso pose testa leggero per consentire movimenti naturali del collo
        val nose = face[1]
        val headOffsetX = ((1.0f - nose.x()) - 0.5f) * 0.65f
        val headOffsetY = (nose.y() - 0.52f) * 0.85f

        val combinedX = (0.5f + ((irisX - 0.5f) * 2.1f + headOffsetX) * sensitivity).coerceIn(0f, 1f)
        val combinedY = (0.5f + ((irisY - 0.5f) * 2.4f + headOffsetY) * sensitivity).coerceIn(0f, 1f)

        // Calcolo Eye Aspect Ratio (EAR) medio per distinguere blink naturale da click intenzionale
        val rightEar = eyeAspectRatio(rightOuter, rightInner, rightTop, rightBottom)
        val leftEar = eyeAspectRatio(leftOuter, leftInner, leftTop, leftBottom)
        val avgEar = (rightEar + leftEar) * 0.5f
        val isBlinking = avgEar < 0.165f

        var triggerBlinkClick = false
        if (isBlinking) {
            val start = blinkStartMs ?: timestampMs.also { blinkStartMs = it }
            if (!blinkClickFired && (timestampMs - start) in 320L..900L) {
                triggerBlinkClick = true
                blinkClickFired = true
            }
        } else {
            blinkStartMs = null
            blinkClickFired = false
        }

        return GazeFrameOutput(
            pointer = NormalizedPoint(combinedX, combinedY),
            isBlinking = isBlinking,
            triggerBlinkClick = triggerBlinkClick
        )
    }

    private fun safeRatio(value: Float, start: Float, end: Float): Float {
        val span = (end - start).takeIf { kotlin.math.abs(it) > 1e-4f } ?: return 0.5f
        return ((value - start) / span).coerceIn(0f, 1f)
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
