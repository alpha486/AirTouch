package com.airtouch.pixel

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airtouch.pixel.data.SettingsRepository
import com.airtouch.pixel.tracking.CalibrationProfile
import com.airtouch.pixel.tracking.TrackingStateBus
import com.airtouch.pixel.ui.theme.AirTouchTheme
import com.airtouch.pixel.ui.CalibrationScreen
import com.airtouch.pixel.ui.DashboardScreen
import com.airtouch.pixel.ui.PermissionStatus
import com.airtouch.pixel.vision.VisionTrackingService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settingsRepository = SettingsRepository(applicationContext)

        setContent {
            AirTouchTheme {
                Surface(modifier = Modifier.safeDrawingPadding()) {
                    AirTouchAppRoot(
                        activity = this,
                        repository = settingsRepository
                    )
                }
            }
        }
    }
}

@Composable
private fun AirTouchAppRoot(
    activity: ComponentActivity,
    repository: SettingsRepository
) {
    val scope = rememberCoroutineScope()
    val savedSettings by repository.settingsFlow.collectAsStateWithLifecycle(
        initialValue = TrackingStateBus.settings.value
    )
    val snapshot by TrackingStateBus.snapshot.collectAsStateWithLifecycle()
    var showCalibration by remember { mutableStateOf(false) }

    LaunchedEffect(savedSettings) {
        TrackingStateBus.updateSettings(savedSettings)
    }

    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> cameraGranted = granted }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> notificationsGranted = granted }

    val lifecycleOwner = LocalLifecycleOwner.current
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(activity)) }

    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cameraGranted = ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                overlayGranted = Settings.canDrawOverlays(activity)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissions = PermissionStatus(
        cameraGranted = cameraGranted,
        notificationGranted = notificationsGranted,
        overlayGranted = overlayGranted,
        accessibilityGranted = snapshot.isAccessibilityConnected
    )

    if (showCalibration) {
        CalibrationScreen(
            snapshot = snapshot,
            onCalibrationComplete = { profile ->
                scope.launch {
                    repository.saveCalibration(profile)
                    TrackingStateBus.updateSettings(savedSettings.copy(calibration = profile))
                }
                showCalibration = false
            },
            onCancel = { showCalibration = false }
        )
    } else {
        DashboardScreen(
            settings = savedSettings,
            snapshot = snapshot,
            permissions = permissions,
            onToggleService = {
                if (snapshot.isRunning) {
                    VisionTrackingService.stop(activity)
                } else {
                    VisionTrackingService.start(activity)
                }
            },
            onSettingsChange = { updated ->
                TrackingStateBus.updateSettings(updated)
                scope.launch { repository.saveSettings(updated) }
            },
            onRequestCameraPermission = {
                cameraLauncher.launch(Manifest.permission.CAMERA)
            },
            onRequestNotificationsPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onOpenOverlaySettings = {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
            },
            onOpenAccessibilitySettings = {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            onOpenCalibration = { showCalibration = true },
            onRecenter = { TrackingStateBus.emitRecenter() },
            onResetCalibration = {
                val neutral = CalibrationProfile()
                TrackingStateBus.updateSettings(savedSettings.copy(calibration = neutral))
                TrackingStateBus.emitRecenter()
                scope.launch { repository.saveCalibration(neutral) }
            },
            onTriggerGlobalAction = { action ->
                TrackingStateBus.emitGlobalAction(action)
            }
        )
    }
}
