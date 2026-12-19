package com.airtouch.pixel.tracking

import android.graphics.Rect
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class UserIntentState {
    READING,
    MOVING,
    AIMING,
    CONFIRMED_INTENT
}

data class IntentAssessment(
    val state: UserIntentState,
    val confidence: Float,
    val speedPxPerSec: Float,
    val predictedX: Float,
    val predictedY: Float,
    val suggestedTargetId: String?,
    val dwellSpeedMultiplier: Float
)

private data class MotionSample(val x: Float, val y: Float, val tSec: Double)

/**
 * Motore locale di comprensione dell'intenzione per il Pixel 10 Pro:
 * 1) Distingue uno sguardo di lettura da un'intenzione reale di pressione.
 * 2) Stima la traiettoria a 110 ms per anticipare il pulsante di destinazione.
 * 3) Applica un'auto-calibrazione silenziosa ad ogni click confermato dall'utente.
 */
class IntentPredictor(
    private val maxWindowSec: Double = 0.22
) {
    private val history = ArrayDeque<MotionSample>()
    private var autoBiasPxX = 0f
    private var autoBiasPxY = 0f

    fun recordSample(x: Float, y: Float, timestampSec: Double) {
        history.addLast(MotionSample(x, y, timestampSec))
        val cutoff = timestampSec - maxWindowSec
        while (history.size > 2 && history.first().tSec < cutoff) {
            history.removeFirst()
        }
    }

    /**
     * Corregge silenziosamente lo scostamento naturale tra dove l'utente guarda/punta
     * e il centro del pulsante effettivamente premuto.
     */
    fun learnFromConfirmedTap(rawX: Float, rawY: Float, targetCenterX: Float, targetCenterY: Float) {
        val dist = hypot(targetCenterX - rawX, targetCenterY - rawY)
        if (dist > 42f) return
        val lr = 0.05f
        val dx = (targetCenterX - rawX).coerceIn(-24f, 24f)
        val dy = (targetCenterY - rawY).coerceIn(-24f, 24f)
        autoBiasPxX = (autoBiasPxX + dx * lr).coerceIn(-20f, 20f)
        autoBiasPxY = (autoBiasPxY + dy * lr).coerceIn(-20f, 20f)
    }

    fun applyAutoBias(x: Float, y: Float): Pair<Float, Float> = (x + autoBiasPxX) to (y + autoBiasPxY)

    fun reset() {
        history.clear()
        autoBiasPxX = 0f
        autoBiasPxY = 0f
    }

    fun assess(
        x: Float,
        y: Float,
        targetBounds: List<Pair<String, Rect>>,
        magnetRadiusPx: Float,
        isSnapped: Boolean,
        snappedId: String?
    ): IntentAssessment {
        val (vx, vy, speed) = estimateVelocity()
        val horizonSec = if (speed > 40f) 0.11f else 0f
        val predX = x + (vx * horizonSec).coerceIn(-90f, 90f)
        val predY = y + (vy * horizonSec).coerceIn(-90f, 90f)

        var suggestedId = snappedId
        if (suggestedId == null && speed > 70f) {
            var bestDist = magnetRadiusPx * 1.65f
            for ((id, rect) in targetBounds) {
                val dist = distanceToRect(predX, predY, rect)
                if (dist < bestDist) {
                    bestDist = dist
                    suggestedId = id
                }
            }
        }

        // Spostamento veloce: nessuna pressione accidentale durante il passaggio
        if (speed > 520f) {
            return IntentAssessment(
                state = UserIntentState.MOVING,
                confidence = if (suggestedId != null) 0.45f else 0.2f,
                speedPxPerSec = speed,
                predictedX = predX,
                predictedY = predY,
                suggestedTargetId = suggestedId,
                dwellSpeedMultiplier = 0f
            )
        }

        // Fuori da elementi cliccabili: lettura rilassata
        if (!isSnapped || snappedId == null) {
            return IntentAssessment(
                state = if (suggestedId != null && speed > 90f) UserIntentState.AIMING else UserIntentState.READING,
                confidence = if (suggestedId != null) 0.62f else 0.90f,
                speedPxPerSec = speed,
                predictedX = predX,
                predictedY = predY,
                suggestedTargetId = suggestedId,
                dwellSpeedMultiplier = 0f
            )
        }

        // Stabilizzazione sul pulsante: conferma adattiva leggermente più rapida
        return if (speed <= 130f) {
            IntentAssessment(
                state = UserIntentState.CONFIRMED_INTENT,
                confidence = 0.94f,
                speedPxPerSec = speed,
                predictedX = x,
                predictedY = y,
                suggestedTargetId = snappedId,
                dwellSpeedMultiplier = 1.15f
            )
        } else {
            IntentAssessment(
                state = UserIntentState.AIMING,
                confidence = 0.76f,
                speedPxPerSec = speed,
                predictedX = predX,
                predictedY = predY,
                suggestedTargetId = snappedId,
                dwellSpeedMultiplier = 0.65f
            )
        }
    }

    private fun estimateVelocity(): Triple<Float, Float, Float> {
        if (history.size < 2) return Triple(0f, 0f, 0f)
        val first = history.first()
        val last = history.last()
        val dt = (last.tSec - first.tSec).toFloat()
        if (dt < 0.01f) return Triple(0f, 0f, 0f)
        val vx = (last.x - first.x) / dt
        val vy = (last.y - first.y) / dt
        return Triple(vx, vy, hypot(vx, vy))
    }

    private fun distanceToRect(px: Float, py: Float, rect: Rect): Float {
        val nx = max(rect.left.toFloat(), min(px, rect.right.toFloat()))
        val ny = max(rect.top.toFloat(), min(py, rect.bottom.toFloat()))
        return hypot(px - nx, py - ny)
    }
}
