package com.airtouch.pixel.accessibility

import android.graphics.Rect
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class SnapTarget(
    val id: String,
    val bounds: Rect,
    val isScrollable: Boolean
)

data class MagneticSnapResult(
    val visualX: Float,
    val visualY: Float,
    val actionX: Float,
    val actionY: Float,
    val lockedTarget: SnapTarget?,
    val isSnapped: Boolean
)

/**
 * Magnetismo morbido ispirato a puntatori spaziali di nuova generazione (stile iPadOS / VisionOS):
 * - Quando ti muovi veloce (> 360 px/s), disattiva l'attrazione: il cursore scorre libero
 *   come seta sopra liste e icone senza mai incastrarsi o fare scatti!
 * - Quando rallenti per mirare, attira dolcemente il cursore (~58%) verso il pulsante
 *   evidenziandone il bordo, mentre il click effettivo (actionX/actionY) colpisce sempre
 *   il centro esatto del pulsante agganciato (100% precisione, zero teletrasporti bruschi).
 */
class MagneticSnapEngine(
    private val hysteresisMultiplier: Float = 1.22f
) {
    private var lastLockedId: String? = null

    fun resolve(
        rawX: Float,
        rawY: Float,
        speedPxPerSec: Float,
        targets: List<SnapTarget>,
        magnetRadiusPx: Float
    ): MagneticSnapResult {
        // Niente calamita durante gli spostamenti rapidi attraverso lo schermo
        if (targets.isEmpty() || magnetRadiusPx <= 0f || speedPxPerSec > 360f) {
            lastLockedId = null
            return MagneticSnapResult(rawX, rawY, rawX, rawY, null, false)
        }

        var bestTarget: SnapTarget? = null
        var bestScore = Float.MAX_VALUE

        for (target in targets) {
            val distToEdge = distanceToRect(rawX, rawY, target.bounds)
            val isCurrentlyLocked = target.id == lastLockedId
            val effectiveRadius = if (isCurrentlyLocked) {
                magnetRadiusPx * hysteresisMultiplier
            } else {
                magnetRadiusPx
            }

            if (distToEdge <= effectiveRadius) {
                val centerX = target.bounds.exactCenterX()
                val centerY = target.bounds.exactCenterY()
                val distToCenter = hypot(rawX - centerX, rawY - centerY)

                // Privilegia nettamente i pulsanti piccoli/specifici rispetto a righe o card grandi
                val area = (target.bounds.width() * target.bounds.height()).coerceAtLeast(1)
                val areaPenalty = min(area.toFloat(), 300000f) * 0.00018f
                val insideBonus = if (distToEdge == 0f) -magnetRadiusPx * 0.35f else 0f
                val hysteresisBonus = if (isCurrentlyLocked) -magnetRadiusPx * 0.16f else 0f

                val score = distToEdge * 1.6f + distToCenter * 0.30f + areaPenalty + insideBonus + hysteresisBonus
                if (score < bestScore) {
                    bestScore = score
                    bestTarget = target
                }
            }
        }

        if (bestTarget == null) {
            lastLockedId = null
            return MagneticSnapResult(rawX, rawY, rawX, rawY, null, false)
        }

        lastLockedId = bestTarget.id
        val centerX = bestTarget.bounds.exactCenterX()
        val centerY = bestTarget.bounds.exactCenterY()

        // Attrazione elastica progressiva: più rallenti sul bersaglio, più ti accompagna al centro
        val calmFactor = (1f - (speedPxPerSec / 360f)).coerceIn(0.18f, 1f)
        val pullStrength = 0.58f * calmFactor
        val softVisualX = rawX + (centerX - rawX) * pullStrength
        val softVisualY = rawY + (centerY - rawY) * pullStrength

        return MagneticSnapResult(
            visualX = softVisualX,
            visualY = softVisualY,
            actionX = centerX,
            actionY = centerY,
            lockedTarget = bestTarget,
            isSnapped = true
        )
    }

    fun reset() {
        lastLockedId = null
    }

    private fun distanceToRect(px: Float, py: Float, rect: Rect): Float {
        val nearestX = max(rect.left.toFloat(), min(px, rect.right.toFloat()))
        val nearestY = max(rect.top.toFloat(), min(py, rect.bottom.toFloat()))
        return hypot(px - nearestX, py - nearestY)
    }
}
