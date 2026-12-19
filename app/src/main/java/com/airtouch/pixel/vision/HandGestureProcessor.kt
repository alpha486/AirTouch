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
 * Estrae comandi affidabili dai landmark MediaPipe HandLandmarker.
 * Riceve un frame GIA' raddrizzato in verticale e specchiato (selfie) da VisionTrackingService:
 * - x=0 è il lato sinistro dello schermo, x=1 è il lato destro.
 * - y=0 è in alto, y=1 è in basso.
 *
 * Ottimizzazioni per precisione reale sul Pixel 10 Pro:
 * 1) Pinch Anchor: quando pollice e indice si avvicinano, il cursore viene ancorato
 *    per evitare che il gesto di click trascini il puntatore fuori dal pulsante.
 * 2) Area attiva ergonomica con deadzone anti-tremolio.
 * 3) Scroll in aria solo con movimento ampio e deciso del polso (niente falsi scroll).
 */
class HandGestureProcessor {
    private var wasPinching = false
    private var pinchStartMs = 0L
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
        val indexTip = hand[8]
        val middleMcp = hand[9]

        // Normalizzazione rispetto alla lunghezza del palmo (invariante alla distanza)
        val palmScale = hypot(middleMcp.x() - wrist.x(), middleMcp.y() - wrist.y()).coerceAtLeast(0.05f)
        val pinchDist = hypot(thumbTip.x() - indexTip.x(), thumbTip.y() - indexTip.y()) / palmScale

        // Mappatura ergonomica sul frame già raddrizzato e specchiato
        val gain = sensitivity.coerceIn(0.6f, 2.0f)
        val mappedX = (0.5f + ((indexTip.x() - 0.50f) / 0.44f) * 0.5f * gain).coerceIn(0f, 1f)
        val mappedY = (0.5f + ((indexTip.y() - 0.50f) / 0.42f) * 0.5f * gain).coerceIn(0f, 1f)

        // Deadzone anti-tremolio per dito fermo
        val moveDist = hypot(mappedX - lastStableX, mappedY - lastStableY)
        val rawPointerX = if (moveDist > 0.0055f) mappedX else lastStableX
        val rawPointerY = if (moveDist > 0.0055f) mappedY else lastStableY

        // Pinch Anchor: blocca leggermente la mira quando le dita si avvicinano per cliccare
        val approachingPinch = pinchDist < 0.54f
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

        // Isteresi pinch: aggancia a 0.33, rilascia oltre 0.47
        val isPinching = if (wasPinching) pinchDist < 0.47f else pinchDist < 0.33f

        var triggerTap = false
        var triggerLongPress = false

        if (isPinching && !wasPinching) {
            pinchStartMs = timestampMs
            longPressFired = false
        } else if (isPinching && !longPressFired && (timestampMs - pinchStartMs) > 680L) {
            triggerLongPress = true
            longPressFired = true
        } else if (!isPinching && wasPinching && !longPressFired) {
            val holdMs = timestampMs - pinchStartMs
            if (holdMs in 60L..679L) {
                triggerTap = true
            }
        }
        wasPinching = isPinching

        // Swipe in aria solo con mano ben aperta e spostamento deciso (evita scroll accidentali)
        var scrollDirection: ScrollDirection? = null
        if (!approachingPinch && hasPrevWrist && (timestampMs - lastScrollTimeMs) > 820L) {
            val dx = wrist.x() - prevWristX
            val dy = wrist.y() - prevWristY
            val threshold = 0.16f
            if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.6f) {
                scrollDirection = if (dy < 0) ScrollDirection.DOWN else ScrollDirection.UP
                lastScrollTimeMs = timestampMs
            } else if (abs(dx) > threshold * 1.2f && abs(dx) > abs(dy) * 1.6f) {
                // Frame già specchiato: muovere la mano a destra (dx > 0) scorre verso sinistra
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
