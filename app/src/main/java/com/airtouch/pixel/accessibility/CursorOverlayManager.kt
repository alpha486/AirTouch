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
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Gestisce l'overlay TYPE_ACCESSIBILITY_OVERLAY a 120Hz e il feedback aptico lineare
 * del Pixel 10 Pro (tick leggero sull'aggancio magnetico, click netto sulla pressione).
 */
class CursorOverlayManager(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val vibrator = service.getSystemService(VibratorManager::class.java)?.defaultVibrator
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
        isPinching: Boolean,
        isTrackingActive: Boolean
    ) {
        overlayView?.updateState(x, y, isSnapped, snappedBounds, dwellProgress, isPinching, isTrackingActive)
    }

    fun vibrateTick() {
        runCatching {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    fun vibrateClick(heavy: Boolean = false) {
        runCatching {
            val effectId = if (heavy) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_CLICK
            vibrator?.vibrate(VibrationEffect.createPredefined(effectId))
        }
    }

    fun triggerClickPulse(heavy: Boolean = false) {
        vibrateClick(heavy)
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
    private var isTrackingActive = false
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

    private val targetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#059669")
    }

    fun updateState(
        x: Float,
        y: Float,
        snapped: Boolean,
        bounds: Rect?,
        dwell: Float,
        pinching: Boolean,
        trackingActive: Boolean
    ) {
        cursorX = x
        cursorY = y
        isSnapped = snapped
        snappedBounds = bounds
        dwellProgress = dwell.coerceIn(0f, 1f)
        isPinching = pinching
        isTrackingActive = trackingActive
        invalidate()
    }

    fun triggerClickPulse() {
        post {
            ValueAnimator.ofFloat(0.1f, 1f).apply {
                duration = 240L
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

        // Quando il tracking è spento non mostrare alcun cursore fantasma
        if (!isTrackingActive && !isSnapped && !isPinching && dwellProgress <= 0.01f) {
            // Mostra solo un anello tenue di attesa così sai subito se la mano è uscita dall'inquadratura
            ringPaint.color = Color.parseColor("#64748B")
            ringPaint.alpha = 85
            canvas.drawCircle(cursorX, cursorY, 12f * density, ringPaint)
            return
        }

        // Evidenzia il pulsante agganciato con alone morbido + bordo nitido
        if (isSnapped && snappedBounds != null) {
            val pad = 3f * density
            highlightRect.set(
                snappedBounds!!.left - pad,
                snappedBounds!!.top - pad,
                snappedBounds!!.right + pad,
                snappedBounds!!.bottom + pad
            )
            targetFillPaint.alpha = 24
            canvas.drawRoundRect(highlightRect, 12f * density, 12f * density, targetFillPaint)
            targetOutlinePaint.alpha = 195
            canvas.drawRoundRect(highlightRect, 12f * density, 12f * density, targetOutlinePaint)
        }

        val baseColor = when {
            isPinching -> Color.parseColor("#0284C7")
            isSnapped -> Color.parseColor("#059669")
            else -> Color.parseColor("#0F172A")
        }

        val radius = when {
            isPinching -> 10.5f * density
            isSnapped -> 16f * density
            else -> 13.5f * density
        }

        // Alone traslucido
        haloPaint.color = baseColor
        haloPaint.alpha = if (isSnapped) 44 else 24
        canvas.drawCircle(cursorX, cursorY, radius, haloPaint)

        // Bordo principale ad alto contrasto
        ringPaint.color = baseColor
        ringPaint.alpha = 235
        canvas.drawCircle(cursorX, cursorY, radius, ringPaint)

        // Punto centrale chirurgico
        dotPaint.color = baseColor
        dotPaint.alpha = 255
        canvas.drawCircle(cursorX, cursorY, 3.4f * density, dotPaint)

        // Anello di caricamento dwell-click (sguardo fisso)
        if (dwellProgress > 0.02f) {
            val arcR = radius + 5.5f * density
            arcRect.set(cursorX - arcR, cursorY - arcR, cursorX + arcR, cursorY + arcR)
            canvas.drawArc(arcRect, -90f, dwellProgress * 360f, false, dwellPaint)
        }

        // Onda espansiva sul pinch / click completato
        if (pulseScale in 0.05f..0.98f) {
            pulsePaint.alpha = ((1f - pulseScale) * 230).toInt()
            canvas.drawCircle(cursorX, cursorY, radius + pulseScale * 24f * density, pulsePaint)
        }
    }
}
