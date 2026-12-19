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
    val cursorX: Float,
    val cursorY: Float,
    val lockedTarget: SnapTarget?,
    val isSnapped: Boolean
)

/**
 * Aggancia il cursore al centro dell'elemento cliccabile più vicino
 * quando entra nel raggio magnetico configurato dall'utente.
 * Usa un fattore di isteresi (1.28x) per impedire oscillazioni sui bordi.
 */
class MagneticSnapEngine(
    private val hysteresisMultiplier: Float = 1.28f
) {
    private var lastLockedId: String? = null

    fun resolve(
        rawX: Float,
        rawY: Float,
        targets: List<SnapTarget>,
        magnetRadiusPx: Float
    ): MagneticSnapResult {
        if (targets.isEmpty() || magnetRadiusPx <= 0f) {
            lastLockedId = null
            return MagneticSnapResult(rawX, rawY, null, false)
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

                // Privilegia pulsanti compatti contenuti in contenitori cliccabili più grandi
                val area = (target.bounds.width() * target.bounds.height()).coerceAtLeast(1)
                val areaTieBreaker = min(area.toFloat(), 250000f) * 0.00005f
                val hysteresisBonus = if (isCurrentlyLocked) -magnetRadiusPx * 0.20f else 0f

                val score = distToEdge * 1.4f + distToCenter * 0.35f + areaTieBreaker + hysteresisBonus
                if (score < bestScore) {
                    bestScore = score
                    bestTarget = target
                }
            }
        }

        if (bestTarget == null) {
            lastLockedId = null
            return MagneticSnapResult(rawX, rawY, null, false)
        }

        lastLockedId = bestTarget.id
        return MagneticSnapResult(
            cursorX = bestTarget.bounds.exactCenterX(),
            cursorY = bestTarget.bounds.exactCenterY(),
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
