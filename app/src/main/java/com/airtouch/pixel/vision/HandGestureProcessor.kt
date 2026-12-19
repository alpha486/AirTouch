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
 * Estrae comandi ultra-precisi dai landmark MediaPipe HandLandmarker su frame raddrizzato e specchiato:
 * 1) Knuckle Anchor (Landmark 5 + 9, nocche indice/medio): resta IMMOBILE al millimetro mentre
 *    pollice (4) e punta indice (8) si chiudono per il pinch (zero spostamento del cursore durante il click!).
 * 2) Zona ergonomica selfie ribassata (centerY = 0.58): copre tutto lo schermo senza alzare il braccio.
 * 3) Rilevamento pinch istantaneo anche per tap rapidissimi da 1 singolo frame (30ms) con anti-rimbalzo.
 */
class HandGestureProcessor {
    private var wasPinching = false
    private var pinchStartMs = 0L
    private var lastTapTimeMs = 0L
    private var longPressFired = false
    private var lastScrollTimeMs = 0L
    private var prevWristX = 0.5f
    private var prevWristY = 0.5f
    private var hasPrevWrist = false
    private var lastStableX = 0.5f
    private var lastStableY = 0.5f
    private var anchoredX = 0.5f
    private var anchoredY = 0.5f
    private var isAnchored = false

    fun reset() {
        wasPinching = false
        pinchStartMs = 0L
        longPressFired = false
        hasPrevWrist = false
        isAnchored = false
    }

    fun process(
        result: HandLandmarkerResult,
        timestampMs: Long,
        sensitivity: Float
    ): HandFrameOutput? {
        val hand = result.landmarks().firstOrNull() ?: run {
            wasPinching = false
            hasPrevWrist = false
            isAnchored = false
            return null
        }
        if (hand.size < 21) return null

        val wrist = hand[0]
        val thumbTip = hand[4]
        val indexMcp = hand[5]
        val indexTip = hand[8]
        val middleMcp = hand[9]

        // Scala palmare invariante alla distanza dalla fotocamera frontale
        val palmScale = hypot(middleMcp.x() - wrist.x(), middleMcp.y() - wrist.y()).coerceAtLeast(0.05f)
        val pinchDist = hypot(thumbTip.x() - indexTip.x(), thumbTip.y() - indexTip.y()) / palmScale

        // Punto guida sulle nocche (5 + 9): non subisce alcuna flessione quando pieghi l'indice per il pinch!
        val knuckleX = indexMcp.x() * 0.72f + middleMcp.x() * 0.28f
        val knuckleY = indexMcp.y() * 0.72f + middleMcp.y() * 0.28f

        // Finestra ergonomica centrata dove la mano riposa naturalmente davanti al petto/mento
        val gain = sensitivity.coerceIn(0.6f, 2.2f)
        val normDx = ((knuckleX - 0.50f) / 0.34f) * gain
        val normDy = ((knuckleY - 0.58f) / 0.30f) * gain
        val mappedX = (0.5f + normDx * 0.5f).coerceIn(0f, 1f)
        val mappedY = (0.5f + normDy * 0.5f).coerceIn(0f, 1f)

        // Micro-deadzone leggera (solo contro rumore sensore a mano ferma, zero ritardo in movimento)
        val moveDist = hypot(mappedX - lastStableX, mappedY - lastStableY)
        val rawPointerX = if (moveDist > 0.0022f) mappedX else lastStableX
        val rawPointerY = if (moveDist > 0.0022f) mappedY else lastStableY

        // Pre-pinch Freeze: congela le coordinate appena pollice e indice iniziano ad avvicinarsi
        val approachingPinch = pinchDist < 0.46f
        if (approachingPinch && !isAnchored) {
            anchoredX = lastStableX
            anchoredY = lastStableY
            isAnchored = true
        } else if (!approachingPinch) {
            isAnchored = false
        }

        val pointerX = if (isAnchored) anchoredX else rawPointerX
        val pointerY = if (isAnchored) anchoredY else rawPointerY
        if (!isAnchored) {
            lastStableX = rawPointerX
            lastStableY = rawPointerY
        }

        // Isteresi pinch rapida e netta
        val isPinching = if (wasPinching) pinchDist < 0.43f else pinchDist < 0.31f

        var triggerTap = false
        var triggerLongPress = false

        if (isPinching && !wasPinching) {
            pinchStartMs = timestampMs
            longPressFired = false
        } else if (isPinching && !longPressFired && (timestampMs - pinchStartMs) > 640L) {
            triggerLongPress = true
            longPressFired = true
        } else if (!isPinching && wasPinching && !longPressFired) {
            val holdMs = timestampMs - pinchStartMs
            // Accetta anche tap velocissimi da 1 frame (30ms) evitando doppi click involontari
            if (holdMs <= 640L && (timestampMs - lastTapTimeMs) > 190L) {
                triggerTap = true
                lastTapTimeMs = timestampMs
            }
        }
        wasPinching = isPinching

        // Swipe in aria solo con mano aperta e movimento deciso
        var scrollDirection: ScrollDirection? = null
        if (!approachingPinch && hasPrevWrist && (timestampMs - lastScrollTimeMs) > 800L) {
            val dx = wrist.x() - prevWristX
            val dy = wrist.y() - prevWristY
            val threshold = 0.16f
            if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.6f) {
                scrollDirection = if (dy < 0) ScrollDirection.DOWN else ScrollDirection.UP
                lastScrollTimeMs = timestampMs
            } else if (abs(dx) > threshold * 1.2f && abs(dx) > abs(dy) * 1.6f) {
                scrollDirection = if (dx > 0) ScrollDirection.LEFT else ScrollDirection.RIGHT
                lastScrollTimeMs = timestampMs
            }
        }
        prevWristX = wrist.x()
        prevWristY = wrist.y()
        hasPrevWrist = true

        return HandFrameOutput(
            pointer = NormalizedPoint(pointerX, pointerY),
            isPinching = isPinching,
            triggerTap = triggerTap,
            triggerLongPress = triggerLongPress,
            scrollDirection = scrollDirection
        )
    }
}
