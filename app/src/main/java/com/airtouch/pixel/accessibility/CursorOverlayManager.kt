package com.airtouch.pixel.accessibility

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Gestisce la View a schermo intero disegnata sopra ogni app tramite
 * TYPE_ACCESSIBILITY_OVERLAY (flag NOT_TOUCHABLE: tutti i tocchi passano sotto).
 */
class CursorOverlayManager(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: MagneticCursorView? = null

    fun attach() {
        if (overlayView != null) return

        val view = MagneticCursorView(service)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        runCatching {
            windowManager.addView(view, params)
            overlayView = view
        }
    }

    fun updateCursor(
        x: Float,
        y: Float,
        isSnapped: Boolean,
        snappedBounds: Rect?,
        dwellProgress: Float,
        isPinching: Boolean
    ) {
        overlayView?.updateState(x, y, isSnapped, snappedBounds, dwellProgress, isPinching)
    }

    fun triggerClickPulse() {
        overlayView?.triggerClickPulse()
    }

    fun detach() {
        overlayView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        overlayView = null
    }
}

private class MagneticCursorView(context: Context) : View(context) {

    private var cursorX = 540f
    private var cursorY = 1100f
    private var isSnapped = false
    private var snappedBounds: Rect? = null
    private var dwellProgress = 0f
    private var isPinching = false
    private var pulseScale = 0f

    private val arcRect = RectF()
    private val highlightRect = RectF()

    private val density = context.resources.displayMetrics.density

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
    }
    private val dwellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3.5f * density
        color = Color.parseColor("#D97706")
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val targetOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#059669")
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.parseColor("#0284C7")
    }

    fun updateState(
        x: Float,
        y: Float,
        snapped: Boolean,
        bounds: Rect?,
        dwell: Float,
        pinching: Boolean
    ) {
        cursorX = x
        cursorY = y
        isSnapped = snapped
        snappedBounds = bounds
        dwellProgress = dwell.coerceIn(0f, 1f)
        isPinching = pinching
        postInvalidateOnAnimation()
    }

    fun triggerClickPulse() {
        post {
            ValueAnimator.ofFloat(0.1f, 1f).apply {
                duration = 280L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    pulseScale = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Evidenzia il perimetro del pulsante agganciato magneticamente
        if (isSnapped && snappedBounds != null) {
            val pad = 4f * density
            highlightRect.set(
                snappedBounds!!.left - pad,
                snappedBounds!!.top - pad,
                snappedBounds!!.right + pad,
                snappedBounds!!.bottom + pad
            )
            targetOutlinePaint.alpha = 180
            canvas.drawRoundRect(highlightRect, 14f * density, 14f * density, targetOutlinePaint)
        }

        val baseColor = when {
            isPinching -> Color.parseColor("#0284C7")
            isSnapped -> Color.parseColor("#059669")
            else -> Color.parseColor("#0F172A")
        }

        val radius = when {
            isPinching -> 12f * density
            isSnapped -> 19f * density
            else -> 15f * density
        }

        // Alone traslucido
        haloPaint.color = baseColor
        haloPaint.alpha = if (isSnapped) 46 else 26
        canvas.drawCircle(cursorX, cursorY, radius, haloPaint)

        // Bordo principale
        ringPaint.color = baseColor
        ringPaint.alpha = 230
        canvas.drawCircle(cursorX, cursorY, radius, ringPaint)

        // Punto centrale
        dotPaint.color = baseColor
        dotPaint.alpha = 255
        canvas.drawCircle(cursorX, cursorY, 3.8f * density, dotPaint)

        // Anello di caricamento dwell-click (sguardo fisso)
        if (dwellProgress > 0.02f) {
            val arcR = radius + 6f * density
            arcRect.set(cursorX - arcR, cursorY - arcR, cursorX + arcR, cursorY + arcR)
            canvas.drawArc(arcRect, -90f, dwellProgress * 360f, false, dwellPaint)
        }

        // Onda espansiva sul pinch / click completato
        if (pulseScale in 0.05f..0.98f) {
            pulsePaint.alpha = ((1f - pulseScale) * 230).toInt()
            canvas.drawCircle(cursorX, cursorY, radius + pulseScale * 26f * density, pulsePaint)
        }
    }
}
