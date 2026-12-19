package com.airtouch.pixel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.airtouch.pixel.tracking.AirTouchSettings
import com.airtouch.pixel.tracking.GlobalNavAction
import com.airtouch.pixel.tracking.TrackingMode
import com.airtouch.pixel.tracking.TrackingSnapshot
import java.util.Locale
import kotlin.math.roundToInt

data class PermissionStatus(
    val cameraGranted: Boolean,
    val notificationGranted: Boolean,
    val overlayGranted: Boolean,
    val accessibilityGranted: Boolean
) {
    val allReady: Boolean
        get() = cameraGranted && overlayGranted && accessibilityGranted
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    settings: AirTouchSettings,
    snapshot: TrackingSnapshot,
    permissions: PermissionStatus,
    onToggleService: () -> Unit,
    onSettingsChange: (AirTouchSettings) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestNotificationsPermission: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenCalibration: () -> Unit,
    onRecenter: () -> Unit,
    onResetCalibration: () -> Unit,
    onTriggerGlobalAction: (GlobalNavAction) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "AirTouch Pixel",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Controllo locale con dita e sguardo · Pixel 10 Pro (Android 16+)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Card stato servizio e avvio rapido
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (snapshot.isRunning) "Tracking attivo" else "Tracking in pausa",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                !snapshot.isRunning -> "Accelerazione: ${snapshot.delegateUsed}"
                                snapshot.hasActiveDetection -> "In uso: ${snapshot.activeSource.label} · ${String.format(Locale.US, "%.2f, %.2f", snapshot.normalizedX, snapshot.normalizedY)}"
                                else -> "In attesa di mano o viso davanti alla camera..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onToggleService,
                        enabled = snapshot.isRunning || permissions.allReady
                    ) {
                        Text(if (snapshot.isRunning) "Ferma" else "Avvia")
                    }
                }

                Text(
                    text = "Modalità di input",
                    style = MaterialTheme.typography.labelLarge
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    TrackingMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index, TrackingMode.entries.size),
                            selected = settings.mode == mode,
                            onClick = { onSettingsChange(settings.copy(mode = mode)) }
                        ) {
                            Text(mode.label)
                        }
                    }
                }
            }
        }

        // Permessi richiesti da Android 16+
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Permessi di sistema",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                PermissionRow(
                    title = "Fotocamera frontale",
                    granted = permissions.cameraGranted,
                    onAction = onRequestCameraPermission
                )
                HorizontalDivider()
                PermissionRow(
                    title = "Notifiche Foreground",
                    granted = permissions.notificationGranted,
                    onAction = onRequestNotificationsPermission
                )
                HorizontalDivider()
                PermissionRow(
                    title = "Overlay sopra le app",
                    granted = permissions.overlayGranted,
                    onAction = onOpenOverlaySettings
                )
                HorizontalDivider()
                PermissionRow(
                    title = "Servizio di Accessibilità",
                    granted = permissions.accessibilityGranted,
                    onAction = onOpenAccessibilitySettings
                )
            }
        }

        // Slider di taratura fine
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Parametri cursore magnetico",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                LabeledSlider(
                    label = "Sensibilità",
                    valueText = String.format(Locale.US, "%.2fx", settings.sensitivity),
                    value = settings.sensitivity,
                    range = 0.6f..2.4f,
                    onValueChange = { onSettingsChange(settings.copy(sensitivity = it)) }
                )

                LabeledSlider(
                    label = "Raggio magnete",
                    valueText = "${settings.magnetRadiusDp.roundToInt()} dp",
                    value = settings.magnetRadiusDp,
                    range = 16f..88f,
                    onValueChange = { onSettingsChange(settings.copy(magnetRadiusDp = it)) }
                )

                LabeledSlider(
                    label = "Tempo dwell-click",
                    valueText = "${settings.dwellTimeMs} ms",
                    value = settings.dwellTimeMs.toFloat(),
                    range = 400f..2000f,
                    onValueChange = { onSettingsChange(settings.copy(dwellTimeMs = it.roundToInt().toLong())) }
                )

                OutlinedButton(
                    onClick = onOpenCalibration,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Avvia calibrazione 5 punti")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onRecenter,
                        modifier = Modifier.weight(1f)
                    ) { Text("Ricentra") }
                    OutlinedButton(
                        onClick = onResetCalibration,
                        modifier = Modifier.weight(1f)
                    ) { Text("Azzera taratura") }
                }
            }
        }

        // Azioni globali rapide
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = { onTriggerGlobalAction(GlobalNavAction.BACK) },
                modifier = Modifier.weight(1f)
            ) { Text("Indietro") }
            OutlinedButton(
                onClick = { onTriggerGlobalAction(GlobalNavAction.HOME) },
                modifier = Modifier.weight(1f)
            ) { Text("Home") }
            OutlinedButton(
                onClick = { onTriggerGlobalAction(GlobalNavAction.RECENTS) },
                modifier = Modifier.weight(1f)
            ) { Text("Recenti") }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) "Concesso" else "Da abilitare",
                style = MaterialTheme.typography.bodySmall,
                color = if (granted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!granted) {
            OutlinedButton(onClick = onAction) {
                Text("Configura")
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            valueRange = range,
            onValueChange = onValueChange
        )
    }
}
