package com.airtouch.pixel.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.airtouch.pixel.tracking.CalibrationProfile
import com.airtouch.pixel.tracking.CalibrationSample
import com.airtouch.pixel.tracking.CalibrationSolver
import com.airtouch.pixel.tracking.NormalizedPoint
import com.airtouch.pixel.tracking.TrackingSnapshot

@Composable
fun CalibrationScreen(
    snapshot: TrackingSnapshot,
    onCalibrationComplete: (CalibrationProfile) -> Unit,
    onCancel: () -> Unit
) {
    val targets = CalibrationSolver.FIVE_POINT_TARGETS
    var stepIndex by remember { mutableIntStateOf(0) }
    val samples = remember { mutableStateListOf<CalibrationSample>() }
    val currentTarget = targets[stepIndex]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF8FAFC))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Mostra punti già acquisiti
            targets.forEachIndexed { idx, pt ->
                val center = Offset(pt.x * size.width, pt.y * size.height)
                when {
                    idx < stepIndex -> {
                        drawCircle(color = Color(0xFF059669), radius = 14f, center = center)
                    }
                    idx == stepIndex -> {
                        drawCircle(color = Color(0x330284C7), radius = 58f, center = center)
                        drawCircle(
                            color = Color(0xFF0284C7),
                            radius = 34f,
                            center = center,
                            style = Stroke(width = 6f)
                        )
                        drawCircle(color = Color(0xFF0284C7), radius = 11f, center = center)
                    }
                    else -> {
                        drawCircle(
                            color = Color(0xFFCBD5E1),
                            radius = 16f,
                            center = center,
                            style = Stroke(width = 4f)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Punto ${stepIndex + 1} di ${targets.size}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Guarda o punta il cerchio blu con la tua postura abituale, poi conferma.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
            ) {
                OutlinedButton(onClick = onCancel) {
                    Text("Annulla")
                }
                Button(
                    onClick = {
                        samples.add(
                            CalibrationSample(
                                target = currentTarget,
                                measured = NormalizedPoint(snapshot.rawNormalizedX, snapshot.rawNormalizedY)
                            )
                        )
                        if (stepIndex == targets.lastIndex) {
                            val profile = CalibrationSolver.solve(samples.toList())
                            onCalibrationComplete(profile)
                        } else {
                            stepIndex++
                        }
                    }
                ) {
                    Text(if (stepIndex == targets.lastIndex) "Salva calibrazione" else "Registra punto")
                }
            }
        }
    }
}
