package com.airtouch.pixel.tracking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TrackingMode(val label: String) {
    HANDS("Dita"),
    GAZE("Sguardo"),
    HYBRID("Ibrida")
}

enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

enum class GlobalNavAction {
    BACK,
    HOME,
    RECENTS
}

data class CalibrationProfile(
    val scaleX: Float = 1.0f,
    val scaleY: Float = 1.0f,
    val offsetX: Float = 0.0f,
    val offsetY: Float = 0.0f,
    val meanError: Float = 0.0f
)

data class AirTouchSettings(
    val mode: TrackingMode = TrackingMode.HANDS,
    val sensitivity: Float = 1.15f,
    val magnetRadiusDp: Float = 32f,
    val dwellTimeMs: Long = 900L,
    val minCutoff: Float = 1.15f,
    val beta: Float = 0.032f,
    val calibration: CalibrationProfile = CalibrationProfile()
)

data class TrackingSnapshot(
    val isRunning: Boolean = false,
    val isAccessibilityConnected: Boolean = false,
    val activeSource: TrackingMode = TrackingMode.HANDS,
    val hasActiveDetection: Boolean = false,
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.5f,
    val rawNormalizedX: Float = 0.5f,
    val rawNormalizedY: Float = 0.5f,
    val isPinching: Boolean = false,
    val isBlinking: Boolean = false,
    val confidence: Float = 0f,
    val delegateUsed: String = "GPU",
    val timestampMs: Long = 0L
)

/**
 * Bus reattivo in-process a latenza zero (niente Binder IPC per frame 60Hz):
 * VisionTrackingService e HandsFreeAccessibilityService condividono lo stesso processo app.
 */
object TrackingStateBus {
    private val _snapshot = MutableStateFlow(TrackingSnapshot())
    val snapshot: StateFlow<TrackingSnapshot> = _snapshot.asStateFlow()

    private val _settings = MutableStateFlow(AirTouchSettings())
    val settings: StateFlow<AirTouchSettings> = _settings.asStateFlow()

    private var onPinchClick: (() -> Unit)? = null
    private var onLongPress: (() -> Unit)? = null
    private var onScroll: ((ScrollDirection) -> Unit)? = null
    private var onGlobalAction: ((GlobalNavAction) -> Unit)? = null
    private var onRecenter: (() -> Unit)? = null

    fun registerGestureHandlers(
        onPinchClick: () -> Unit,
        onLongPress: () -> Unit,
        onScroll: (ScrollDirection) -> Unit,
        onGlobalAction: (GlobalNavAction) -> Unit
    ) {
        this.onPinchClick = onPinchClick
        this.onLongPress = onLongPress
        this.onScroll = onScroll
        this.onGlobalAction = onGlobalAction
    }

    fun registerRecenterHandler(handler: () -> Unit) {
        this.onRecenter = handler
    }

    fun clearRecenterHandler() {
        this.onRecenter = null
    }

    fun clearGestureHandlers() {
        onPinchClick = null
        onLongPress = null
        onScroll = null
        onGlobalAction = null
    }

    fun updateSnapshot(transform: (TrackingSnapshot) -> TrackingSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    fun updateSettings(newSettings: AirTouchSettings) {
        _settings.value = newSettings
    }

    fun emitPinchClick() {
        onPinchClick?.invoke()
    }

    fun emitLongPress() {
        onLongPress?.invoke()
    }

    fun emitScroll(direction: ScrollDirection) {
        onScroll?.invoke(direction)
    }

    fun emitGlobalAction(action: GlobalNavAction) {
        onGlobalAction?.invoke(action)
    }

    fun emitRecenter() {
        onRecenter?.invoke()
    }
}
