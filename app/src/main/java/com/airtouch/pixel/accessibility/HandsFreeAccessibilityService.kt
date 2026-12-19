package com.airtouch.pixel.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.airtouch.pixel.tracking.GlobalNavAction
import com.airtouch.pixel.tracking.IntentPredictor
import com.airtouch.pixel.tracking.ScrollDirection
import com.airtouch.pixel.tracking.TrackingMode
import com.airtouch.pixel.tracking.TrackingStateBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * AccessibilityService che:
 * 1) Legge la gerarchia UI attiva (AccessibilityNodeInfo) e cachea i nodi cliccabili.
 * 2) Applica IntentPredictor + MagneticSnapEngine alle coordinate filtrate dal OneEuroFilter.
 * 3) Distingue lettura da intenzione reale di click (dwell adattivo + auto-calibrazione continua).
 * 4) Inietta tap, long-press, scroll e azioni globali (Indietro, Home, Recenti).
 */
class HandsFreeAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val snapEngine = MagneticSnapEngine()
    private val intentPredictor = IntentPredictor()
    private lateinit var overlayManager: CursorOverlayManager

    @Volatile
    private var cachedTargets: List<SnapTarget> = emptyList()
    private var lastTreeScanMs = 0L

    private var currentCursorX = 540f
    private var currentCursorY = 1100f
    private var lastRawCursorX = 540f
    private var lastRawCursorY = 1100f
    private var dwellTargetId: String? = null
    private var dwellAccumulatedMs = 0f
    private var lastLoopTickMs = 0L
    private var dwellClickFiredForTarget = false

    private var lastTrackedMode: TrackingMode? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlayManager = CursorOverlayManager(this)
        overlayManager.attach()

        TrackingStateBus.updateSnapshot { it.copy(isAccessibilityConnected = true) }
        TrackingStateBus.registerGestureHandlers(
            onPinchClick = {
                serviceScope.launch {
                    intentPredictor.learnFromConfirmedTap(lastRawCursorX, lastRawCursorY, currentCursorX, currentCursorY)
                    performTap(currentCursorX, currentCursorY)
                }
            },
            onLongPress = {
                serviceScope.launch {
                    performLongPress(currentCursorX, currentCursorY)
                }
            },
            onScroll = { direction ->
                serviceScope.launch {
                    performScrollGesture(direction)
                }
            },
            onGlobalAction = { action ->
                serviceScope.launch {
                    executeGlobalNav(action)
                }
            }
        )

        refreshInteractiveNodes(force = true)
        startCursorRenderLoop()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                refreshInteractiveNodes(force = false)
            }
        }
    }

    override fun onInterrupt() {
        snapEngine.reset()
        intentPredictor.reset()
    }

    private fun startCursorRenderLoop() {
        serviceScope.launch {
            lastLoopTickMs = SystemClock.uptimeMillis()
            while (isActive) {
                val now = SystemClock.uptimeMillis()
                val dtMs = (now - lastLoopTickMs).coerceIn(1L, 100L)
                lastLoopTickMs = now

                val snap = TrackingStateBus.snapshot.value
                val cfg = TrackingStateBus.settings.value

                if (lastTrackedMode != null && lastTrackedMode != cfg.mode) {
                    snapEngine.reset()
                    intentPredictor.reset()
                    resetDwell()
                }
                lastTrackedMode = cfg.mode

                if (snap.isRunning && snap.hasActiveDetection) {
                    val metrics = resources.displayMetrics
                    val rawPxX = snap.normalizedX * metrics.widthPixels
                    val rawPxY = snap.normalizedY * metrics.heightPixels
                    lastRawCursorX = rawPxX
                    lastRawCursorY = rawPxY

                    val (adjustedX, adjustedY) = intentPredictor.applyAutoBias(rawPxX, rawPxY)
                    intentPredictor.recordSample(adjustedX, adjustedY, now / 1000.0)
                    val radiusPx = cfg.magnetRadiusDp * metrics.density

                    val snapResult = snapEngine.resolve(adjustedX, adjustedY, cachedTargets, radiusPx)
                    currentCursorX = snapResult.cursorX
                    currentCursorY = snapResult.cursorY

                    val intent = intentPredictor.assess(
                        x = adjustedX,
                        y = adjustedY,
                        targetBounds = cachedTargets.map { it.id to it.bounds },
                        magnetRadiusPx = radiusPx,
                        isSnapped = snapResult.isSnapped,
                        snappedId = snapResult.lockedTarget?.id
                    )

                    // Dwell-click attivo SOLO quando la sorgente in uso è lo sguardo (niente doppi click mentre usi il dito)
                    val allowDwell = cfg.mode == TrackingMode.GAZE ||
                        (cfg.mode == TrackingMode.HYBRID && snap.activeSource == TrackingMode.GAZE)
                    val dwellProgress = if (allowDwell && snapResult.lockedTarget != null) {
                        updateDwellProgress(
                            targetId = snapResult.lockedTarget.id,
                            dwellTimeMs = cfg.dwellTimeMs,
                            dtMs = dtMs,
                            multiplier = intent.dwellSpeedMultiplier
                        )
                    } else {
                        resetDwell()
                        0f
                    }

                    overlayManager.updateCursor(
                        x = currentCursorX,
                        y = currentCursorY,
                        isSnapped = snapResult.isSnapped,
                        snappedBounds = snapResult.lockedTarget?.bounds,
                        dwellProgress = dwellProgress,
                        isPinching = snap.isPinching
                    )
                } else {
                    resetDwell()
                }
                delay(16L) // ~60 Hz aggiornamento overlay fluido
            }
        }
    }

    private fun updateDwellProgress(
        targetId: String,
        dwellTimeMs: Long,
        dtMs: Long,
        multiplier: Float
    ): Float {
        if (targetId != dwellTargetId) {
            dwellTargetId = targetId
            dwellAccumulatedMs = 0f
            dwellClickFiredForTarget = false
            return 0f
        }
        dwellAccumulatedMs = (dwellAccumulatedMs + dtMs * multiplier).coerceAtLeast(0f)
        val progress = (dwellAccumulatedMs / dwellTimeMs.coerceAtLeast(350L)).coerceIn(0f, 1f)
        if (progress >= 1f && !dwellClickFiredForTarget) {
            dwellClickFiredForTarget = true
            intentPredictor.learnFromConfirmedTap(lastRawCursorX, lastRawCursorY, currentCursorX, currentCursorY)
            performTap(currentCursorX, currentCursorY)
        }
        return progress
    }

    private fun resetDwell() {
        dwellTargetId = null
        dwellAccumulatedMs = 0f
        dwellClickFiredForTarget = false
    }

    private fun refreshInteractiveNodes(force: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!force && (now - lastTreeScanMs) < 90L) return
        lastTreeScanMs = now

        val collected = mutableListOf<SnapTarget>()
        val activeRoot = rootInActiveWindow ?: return
        traverseNode(activeRoot, collected, depth = 0)
        cachedTargets = collected
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo?,
        out: MutableList<SnapTarget>,
        depth: Int
    ) {
        if (node == null || depth > 28) return
        if (!node.isVisibleToUser) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val metrics = resources.displayMetrics
        val hasValidSize = rect.width() >= 24 && rect.height() >= 24
        val isGiantContainer = rect.width() > (metrics.widthPixels * 0.92f) &&
            rect.height() > (metrics.heightPixels * 0.60f)

        if (hasValidSize && !isGiantContainer && (node.isClickable || node.isCheckable || node.isLongClickable)) {
            val viewId = node.viewIdResourceName ?: "node"
            val stableId = "${viewId}_${rect.left}_${rect.top}_${rect.right}_${rect.bottom}"
            out.add(
                SnapTarget(
                    id = stableId,
                    bounds = rect,
                    isScrollable = node.isScrollable
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            traverseNode(child, out, depth + 1)
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                child?.recycle()
            }
        }
    }

    private fun performTap(x: Float, y: Float) {
        overlayManager.triggerClickPulse()
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 48L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performLongPress(x: Float, y: Float) {
        overlayManager.triggerClickPulse()
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 620L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performScrollGesture(direction: ScrollDirection) {
        val m = resources.displayMetrics
        val cx = m.widthPixels * 0.5f
        val cy = m.heightPixels * 0.52f
        val dy = m.heightPixels * 0.28f
        val dx = m.widthPixels * 0.32f

        val path = Path().apply {
            when (direction) {
                ScrollDirection.DOWN -> {
                    moveTo(cx, cy + dy)
                    lineTo(cx, cy - dy)
                }
                ScrollDirection.UP -> {
                    moveTo(cx, cy - dy)
                    lineTo(cx, cy + dy)
                }
                ScrollDirection.RIGHT -> {
                    moveTo(cx + dx, cy)
                    lineTo(cx - dx, cy)
                }
                ScrollDirection.LEFT -> {
                    moveTo(cx - dx, cy)
                    lineTo(cx + dx, cy)
                }
            }
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun executeGlobalNav(action: GlobalNavAction) {
        when (action) {
            GlobalNavAction.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            GlobalNavAction.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            GlobalNavAction.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        overlayManager.detach()
        TrackingStateBus.clearGestureHandlers()
        TrackingStateBus.updateSnapshot { it.copy(isAccessibilityConnected = false) }
    }
}
