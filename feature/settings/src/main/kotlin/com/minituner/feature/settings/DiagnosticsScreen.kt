package com.minituner.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val PureBlack = Color(0xFF000000)
private val CardDark = Color(0xFF141414)
private val HighContrastWhite = Color(0xFFFFFFFF)
private val MutedSilver = Color(0xFFBDBDBD)

/**
 * Displays microphone capture health, active source/encoding, audio-effect states,
 * non-zero sample validity, and a normalized input-level indicator.
 */
@Composable
fun DiagnosticsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    var testAnnouncementCount by remember { mutableIntStateOf(0) }
    var testAnnouncementText by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.semantics {
                    contentDescription = "Back"
                    role = Role.Button
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = HighContrastWhite)
            }
            Text(
                text = "Microphone Diagnostics",
                color = HighContrastWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = diagnostics.statusMessage,
            color = HighContrastWhite,
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark, RoundedCornerShape(10.dp))
                .padding(14.dp)
        )

        Spacer(Modifier.height(14.dp))

        // Simple input-level indicator (NO spectrum, NO frequency in Hz)
        Text(
            text = "Microphone Input Level",
            color = HighContrastWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { diagnostics.inputLevelNormalized },
            color = HighContrastWhite,
            trackColor = Color(0xFF333333),
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .semantics {
                    contentDescription = "Input level ${(diagnostics.inputLevelNormalized * 100).toInt()} percent"
                }
        )

        Spacer(Modifier.height(16.dp))

        DiagnosticRow("Permission granted", if (diagnostics.permissionGranted) "Yes" else "No")
        DiagnosticRow("AudioRecord initialized", if (diagnostics.isInitialized) "Yes" else "No")
        DiagnosticRow("Currently capturing", if (diagnostics.isCapturing) "Yes" else "No")
        DiagnosticRow("Active microphone source", diagnostics.activeSource)
        DiagnosticRow(
            "Advertised UNPROCESSED support",
            if (diagnostics.advertisedUnprocessedSupport) "Yes" else "No"
        )
        DiagnosticRow("Active PCM encoding", diagnostics.activePcmEncoding)
        DiagnosticRow(
            "Sample rate",
            if (diagnostics.sampleRateHz > 0) "${diagnostics.sampleRateHz} Hz" else "Unknown"
        )
        DiagnosticRow("AutomaticGainControl (AGC)", diagnostics.agcState.label)
        DiagnosticRow("NoiseSuppressor", diagnostics.noiseSuppressorState.label)
        DiagnosticRow("AcousticEchoCanceler", diagnostics.acousticEchoCancelerState.label)
        DiagnosticRow(
            "Valid non-zero samples received",
            if (diagnostics.receivingValidNonZeroSamples) "Yes" else "No"
        )
        DiagnosticRow(
            "Screen-reader speech detected",
            if (diagnostics.screenReaderSpeechDetected) "Yes" else "No"
        )

        Spacer(Modifier.height(16.dp))

        // Allows testing screen-reader compatibility while AudioRecord is active
        Button(
            onClick = {
                testAnnouncementCount++
                testAnnouncementText =
                    "Minituner screen reader test $testAnnouncementCount. Microphone active: ${diagnostics.isCapturing}."
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = HighContrastWhite,
                contentColor = PureBlack
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Test Screen Reader Announcement", fontWeight = FontWeight.Bold)
        }

        if (testAnnouncementText.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = testAnnouncementText,
                color = MutedSilver,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                }
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Note: Minituner never uses VOICE_RECOGNITION, VOICE_COMMUNICATION, or VOICE_CALL. Some Android devices may still apply OEM preprocessing or omit playback attributes for screen readers.",
            color = MutedSilver,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(CardDark, RoundedCornerShape(8.dp))
            .padding(12.dp)
            .semantics(mergeDescendants = true) {}
    ) {
        Text(text = label, color = MutedSilver, fontSize = 13.sp)
        Text(text = value, color = HighContrastWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}
