package com.airtouch.pixel.vision

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.airtouch.pixel.MainActivity
import com.airtouch.pixel.R
import com.airtouch.pixel.tracking.CalibrationSolver
import com.airtouch.pixel.tracking.OneEuroFilter2D
import com.airtouch.pixel.tracking.TrackingMode
import com.airtouch.pixel.tracking.TrackingStateBus
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground Service (foregroundServiceType="camera") che mantiene attiva
 * la fotocamera frontale del Pixel 10 Pro con bassa latenza e basso impatto termico.
 * Raddrizza e specchia ogni frame secondo rotationDegrees prima di passarlo a MediaPipe.
 */
class VisionTrackingService : LifecycleService() {

    private lateinit var cameraExecutor: ExecutorService
    private var handLandmarker: HandLandmarker? = null
    private var faceLandmarker: FaceLandmarker? = null
    private var activeDelegateName: String = "GPU"

    private val handProcessor = HandGestureProcessor()
    private val gazeProcessor = GazeProcessor()
    private val cursorFilter = OneEuroFilter2D(minCutoff = 1.15f, beta = 0.032f)

    @Volatile
    private var lastAnalyzedTimestampMs = 0L
    @Volatile
    private var lastHandSeenTimestampMs = 0L
    @Volatile
    private var lastValidDetectionMs = 0L
    @Volatile
    private var lastPublishedSource: TrackingMode? = null
    // 12ms evita di scartare i frame a 30fps che arrivano a 31-32ms (niente più dimezzamento a 15fps!)
    private val minFrameIntervalMs = 12L

    override fun onCreate() {
        super.onCreate()
        cameraExecutor = Executors.newSingleThreadExecutor()
        createNotificationChannel()
        startForegroundCompat()
        initMediaPipeModels()
        TrackingStateBus.registerRecenterHandler {
            handProcessor.reset()
            gazeProcessor.recenter()
            cursorFilter.reset()
        }
        bindFrontCamera()
        TrackingStateBus.updateSnapshot {
            it.copy(isRunning = true, hasActiveDetection = false, delegateUsed = activeDelegateName)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initMediaPipeModels() {
        // Prova GPU delegate (ottimizzato su Tensor G5 del Pixel 10 Pro);
        // fallback automatico su CPU se un driver o emulatore non supporta OpenCL/GPU.
        handLandmarker = createHandLandmarker(Delegate.GPU) ?: run {
            activeDelegateName = "CPU"
            createHandLandmarker(Delegate.CPU)
        }
        faceLandmarker = createFaceLandmarker(Delegate.GPU) ?: createFaceLandmarker(Delegate.CPU)
    }

    private fun createHandLandmarker(delegate: Delegate): HandLandmarker? = runCatching {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(HAND_MODEL_PATH)
            .setDelegate(delegate)
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.55f)
            .setMinHandPresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.50f)
            .setResultListener { result, _ ->
                val settings = TrackingStateBus.settings.value
                if (settings.mode == TrackingMode.GAZE) return@setResultListener

                val nowMs = SystemClock.uptimeMillis()
                val output = handProcessor.process(result, nowMs, settings.sensitivity)
                if (output == null) {
                    if (settings.mode == TrackingMode.HANDS && (nowMs - lastValidDetectionMs) > 550L) {
                        TrackingStateBus.updateSnapshot { it.copy(hasActiveDetection = false, isPinching = false) }
                    }
                    return@setResultListener
                }
                lastHandSeenTimestampMs = nowMs
                lastValidDetectionMs = nowMs
                publishFilteredPointer(
                    rawX = output.pointer.x,
                    rawY = output.pointer.y,
                    source = TrackingMode.HANDS,
                    isPinching = output.isPinching,
                    isBlinking = false,
                    timestampMs = nowMs
                )

                if (output.triggerTap) TrackingStateBus.emitPinchClick()
                if (output.triggerLongPress) TrackingStateBus.emitLongPress()
                output.scrollDirection?.let { TrackingStateBus.emitScroll(it) }
            }
            .setErrorListener { err ->
                Log.w(TAG, "Errore HandLandmarker: ${err.message}")
            }
            .build()

        HandLandmarker.createFromOptions(this, options)
    }.getOrElse {
        Log.w(TAG, "Impossibile inizializzare HandLandmarker con delegate $delegate", it)
        null
    }

    private fun createFaceLandmarker(delegate: Delegate): FaceLandmarker? = runCatching {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(FACE_MODEL_PATH)
            .setDelegate(delegate)
            .build()

        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.60f)
            .setMinFacePresenceConfidence(0.60f)
            .setMinTrackingConfidence(0.60f)
            .setResultListener { result, _ ->
                val settings = TrackingStateBus.settings.value
                if (settings.mode == TrackingMode.HANDS) return@setResultListener

                val nowMs = SystemClock.uptimeMillis()
                // In modalità HYBRID, se la mano è stata vista negli ultimi 1.4s, non teletrasportare mai allo sguardo
                val handIsActive = settings.mode == TrackingMode.HYBRID &&
                    (nowMs - lastHandSeenTimestampMs) < 1400L
                if (handIsActive) return@setResultListener

                val output = gazeProcessor.process(result, nowMs, settings.sensitivity)
                if (output == null) {
                    if ((nowMs - lastValidDetectionMs) > 550L) {
                        TrackingStateBus.updateSnapshot { it.copy(hasActiveDetection = false, isBlinking = false) }
                    }
                    return@setResultListener
                }
                lastValidDetectionMs = nowMs
                publishFilteredPointer(
                    rawX = output.pointer.x,
                    rawY = output.pointer.y,
                    source = TrackingMode.GAZE,
                    isPinching = false,
                    isBlinking = output.isBlinking,
                    timestampMs = nowMs
                )
                if (output.triggerBlinkClick) {
                    TrackingStateBus.emitPinchClick()
                }
            }
            .setErrorListener { err ->
                Log.w(TAG, "Errore FaceLandmarker: ${err.message}")
            }
            .build()

        FaceLandmarker.createFromOptions(this, options)
    }.getOrElse {
        Log.w(TAG, "Impossibile inizializzare FaceLandmarker con delegate $delegate", it)
        null
    }

    private fun publishFilteredPointer(
        rawX: Float,
        rawY: Float,
        source: TrackingMode,
        isPinching: Boolean,
        isBlinking: Boolean,
        timestampMs: Long
    ) {
        // Quando cambia sorgente (Mano <-> Sguardo), azzera il filtro per evitare salti interpolati
        if (lastPublishedSource != null && lastPublishedSource != source) {
            cursorFilter.reset()
        }
        lastPublishedSource = source

        val settings = TrackingStateBus.settings.value
        cursorFilter.updateParameters(settings.minCutoff, settings.beta)

        val calibrated = CalibrationSolver.apply(
            com.airtouch.pixel.tracking.NormalizedPoint(rawX, rawY),
            settings.calibration
        )
        // Filtra nello spazio virtuale [0..1000] così il guadagno dinamico beta risponde
        // alla velocità reale (fermo = 1.15 Hz super stabile; movimento = 35+ Hz zero ritardo!)
        val (smooth1000X, smooth1000Y) = cursorFilter.filter(
            calibrated.x * 1000f,
            calibrated.y * 1000f,
            timestampMs / 1000.0
        )

        TrackingStateBus.updateSnapshot {
            it.copy(
                isRunning = true,
                activeSource = source,
                hasActiveDetection = true,
                rawNormalizedX = rawX,
                rawNormalizedY = rawY,
                normalizedX = (smooth1000X / 1000f).coerceIn(0f, 1f),
                normalizedY = (smooth1000Y / 1000f).coerceIn(0f, 1f),
                isPinching = isPinching,
                isBlinking = isBlinking,
                confidence = 1f,
                delegateUsed = activeDelegateName,
                timestampMs = timestampMs
            )
        }
    }

    private fun bindFrontCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val cameraProvider = providerFuture.get()
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(480, 360),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processFrame(imageProxy)
            }

            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
            }.onFailure {
                Log.e(TAG, "Errore binding fotocamera frontale", it)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toUprightMirroredBitmap(imageProxy: ImageProxy): Bitmap {
        val raw = imageProxy.toBitmap()
        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
        val matrix = Matrix().apply {
            // Raddrizza il sensore landscape (es. 270° su Pixel 10 Pro in verticale)
            if (rotation != 0f) {
                postRotate(rotation)
            }
            // Specchia orizzontalmente come uno specchio selfie: destra fisica = destra schermo
            postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    private fun processFrame(imageProxy: ImageProxy) {
        try {
            val rawNowMs = SystemClock.uptimeMillis()
            if ((rawNowMs - lastAnalyzedTimestampMs) < minFrameIntervalMs) return
            // Garantisce timestamp strettamente crescente richiesto da MediaPipe LIVE_STREAM
            val frameTimestampMs = maxOf(rawNowMs, lastAnalyzedTimestampMs + 1L)
            lastAnalyzedTimestampMs = frameTimestampMs

            val uprightBitmap = toUprightMirroredBitmap(imageProxy)
            val mpImage = BitmapImageBuilder(uprightBitmap).build()

            val mode = TrackingStateBus.settings.value.mode
            if (mode == TrackingMode.HANDS || mode == TrackingMode.HYBRID) {
                handLandmarker?.detectAsync(mpImage, frameTimestampMs)
            }
            if (mode == TrackingMode.GAZE || mode == TrackingMode.HYBRID) {
                faceLandmarker?.detectAsync(mpImage, frameTimestampMs)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Frame scartato durante inferenza locale", t)
        } finally {
            imageProxy.close()
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VisionTrackingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.notification_tracking_title))
            .setContentText(getString(R.string.notification_tracking_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        TrackingStateBus.clearRecenterHandler()
        TrackingStateBus.updateSnapshot { it.copy(isRunning = false, hasActiveDetection = false) }
        handLandmarker?.close()
        faceLandmarker?.close()
        cameraExecutor.shutdownNow()
    }

    companion object {
        private const val TAG = "VisionTrackingService"
        private const val CHANNEL_ID = "airtouch_vision_channel"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.airtouch.pixel.action.STOP_TRACKING"
        private const val HAND_MODEL_PATH = "hand_landmarker.task"
        private const val FACE_MODEL_PATH = "face_landmarker.task"

        fun start(context: Context) {
            val intent = Intent(context, VisionTrackingService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VisionTrackingService::class.java))
        }
    }
}
