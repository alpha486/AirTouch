package com.airtouch.pixel.vision

import com.airtouch.pixel.tracking.NormalizedPoint
import com.airtouch.pixel.tracking.ScrollDirection
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import kotlin.math.abs
import kotlin.math.hypot

data class HandFrameOutput(
    val pointer: NormalizedPoint,
    val isPinching: Boolean,
    val triggerTap: Boolean,
    val triggerLongPress: Boolean,
    val scrollDirection: ScrollDirection?
)

/**
 * Estrae comandi affidabili dai landmark MediaPipe HandLandmarker:
 * - Landmark 8: punta dell'indice (controllo cursore).
 * - Landmark 4: punta del pollice (distanza normalizzata per pinch).
 * - Landmark 0 -> 9: scala palmare per rendere il pinch invariante alla distanza dalla camera.
 */
class HandGestureProcessor {
    private var wasPinching = false
    private var pinchStartMs = 0L
    private var longPressFired = false
    private var lastScrollTimeMs = 0L
    private var prevWristX = 0.5f
    private var prevWristY = 0.5f
    private var hasPrevWrist = false

    fun process(
        result: HandLandmarkerResult,
        timestampMs: Long,
        sensitivity: Float
    ): HandFrameOutput? {
        val hand = result.landmarks().firstOrNull() ?: run {
            wasPinching = false
            hasPrevWrist = false
            return null
        }
        if (hand.size < 21) return null

        val wrist = hand[0]
        val thumbTip = hand[4]
        val indexTip = hand[8]
        val middleMcp = hand[9]

        // Normalizzazione rispetto alla lunghezza del palmo (evita falsi pinch vicino alla lente)
        val palmScale = hypot(middleMcp.x() - wrist.x(), middleMcp.y() - wrist.y()).coerceAtLeast(0.05f)
        val pinchDist = hypot(thumbTip.x() - indexTip.x(), thumbTip.y() - indexTip.y()) / palmScale

        // Isteresi: aggancia a 0.34, rilascia solo oltre 0.46
        val isPinching = if (wasPinching) pinchDist < 0.46f else pinchDist < 0.34f

        var triggerTap = false
        var triggerLongPress = false

        if (isPinching && !wasPinching) {
            pinchStartMs = timestampMs
            longPressFired = false
        } else if (isPinching && !longPressFired && (timestampMs - pinchStartMs) > 650L) {
            triggerLongPress = true
            longPressFired = true
        } else if (!isPinching && wasPinching && !longPressFired) {
            val holdMs = timestampMs - pinchStartMs
            if (holdMs in 45L..649L) {
                triggerTap = true
            }
        }
        wasPinching = isPinching

        // Swipe in aria con mano aperta (non durante un pinch)
        var scrollDirection: ScrollDirection? = null
        if (!isPinching && hasPrevWrist && (timestampMs - lastScrollTimeMs) > 520L) {
            val dx = wrist.x() - prevWristX
            val dy = wrist.y() - prevWristY
            val threshold = 0.085f
            if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.4f) {
                // La fotocamera frontale è specchiata orizzontalmente
                scrollDirection = if (dy < 0) ScrollDirection.DOWN else ScrollDirection.UP
                lastScrollTimeMs = timestampMs
            } else if (abs(dx) > threshold * 1.25f && abs(dx) > abs(dy) * 1.5f) {
                scrollDirection = if (dx > 0) ScrollDirection.LEFT else ScrollDirection.RIGHT
                lastScrollTimeMs = timestampMs
            }
        }
        prevWristX = wrist.x()
        prevWristY = wrist.y()
        hasPrevWrist = true

        // Specchiatura X per movimento naturale da camera frontale + guadagno sensibilità attorno al centro
        val mirroredX = 1.0f - indexTip.x()
        val rawY = indexTip.y()
        val mappedX = (0.5f + (mirroredX - 0.5f) * sensitivity * 1.35f).coerceIn(0f, 1f)
        val mappedY = (0.5f + (rawY - 0.5f) * sensitivity * 1.35f).coerceIn(0f, 1f)

        return HandFrameOutput(
            pointer = NormalizedPoint(mappedX, mappedY),
            isPinching = isPinching,
            triggerTap = triggerTap,
            triggerLongPress = triggerLongPress,
            scrollDirection = scrollDirection
        )
    }
}
