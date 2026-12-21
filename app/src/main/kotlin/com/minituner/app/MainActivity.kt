package com.minituner.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.minituner.app.ui.theme.MinitunerTheme
import com.minituner.feature.presets.PresetEditorScreen
import com.minituner.feature.presets.PresetsScreen
import com.minituner.feature.presets.PresetsViewModel
import com.minituner.feature.settings.DiagnosticsScreen
import com.minituner.feature.settings.SettingsScreen
import com.minituner.feature.settings.SettingsViewModel
import com.minituner.feature.tuner.TunerScreen
import com.minituner.feature.tuner.TunerViewModel

class MainActivity : ComponentActivity() {

    private lateinit var container: AppContainer
    private lateinit var tunerViewModel: TunerViewModel
    private lateinit var presetsViewModel: PresetsViewModel
    private lateinit var settingsViewModel: SettingsViewModel

    private var isResumed = false
    private var hasWindowFocusState = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC

        container = (application as MinitunerApplication).container
        tunerViewModel = TunerViewModel(
            audioSession = container.audioSessionController,
            settingsRepository = container.settingsRepository,
            presetRepository = container.presetRepository
        )
        presetsViewModel = PresetsViewModel(
            presetRepository = container.presetRepository,
            settingsRepository = container.settingsRepository
        )
        settingsViewModel = SettingsViewModel(
            settingsRepository = container.settingsRepository,
            audioSession = container.audioSessionController
        )

        val initiallyGranted = hasRecordAudioPermission()
        tunerViewModel.onPermissionResult(initiallyGranted)

        setContent {
            MinitunerTheme {
                val navController = rememberNavController()
                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    tunerViewModel.onPermissionResult(granted)
                    updateAudioLifecycle()
                }

                LaunchedEffect(Unit) {
                    if (!hasRecordAudioPermission()) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }

                Surface(
                    color = Color.Black,
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.TUNER
                    ) {
                        composable(Routes.TUNER) {
                            TunerScreen(
                                viewModel = tunerViewModel,
                                onRequestPermission = {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onOpenPresets = { navController.navigate(Routes.PRESETS) },
                                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                            )
                        }

                        composable(Routes.PRESETS) {
                            PresetsScreen(
                                viewModel = presetsViewModel,
                                onBack = { navController.popBackStack() },
                                onEditPreset = { presetId ->
                                    navController.navigate(Routes.presetEditor(presetId))
                                },
                                onUsePreset = { presetId ->
                                    tunerViewModel.selectPreset(presetId)
                                    navController.popBackStack(Routes.TUNER, inclusive = false)
                                }
                            )
                        }

                        composable(
                            route = Routes.PRESET_EDITOR,
                            arguments = listOf(navArgument("presetId") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val presetId = backStackEntry.arguments?.getString("presetId").orEmpty()
                            PresetEditorScreen(
                                presetId = presetId,
                                viewModel = presetsViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(Routes.SETTINGS) {
                            SettingsScreen(
                                viewModel = settingsViewModel,
                                onBack = { navController.popBackStack() },
                                onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) }
                            )
                        }

                        composable(Routes.DIAGNOSTICS) {
                            DiagnosticsScreen(
                                viewModel = settingsViewModel,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        tunerViewModel.onPermissionResult(hasRecordAudioPermission())
        updateAudioLifecycle()
    }

    override fun onPause() {
        isResumed = false
        updateAudioLifecycle()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        hasWindowFocusState = hasFocus
        updateAudioLifecycle()
    }

    override fun onDestroy() {
        container.audioSessionController.stopForegroundSession()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tunerViewModel.clear()
        presetsViewModel.clear()
        settingsViewModel.clear()
        super.onDestroy()
    }

    private fun updateAudioLifecycle() {
        val shouldRun = isResumed && hasWindowFocusState && hasRecordAudioPermission()
        if (shouldRun) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            container.audioSessionController.startForegroundSession()
        } else {
            container.audioSessionController.stopForegroundSession()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private object Routes {
        const val TUNER = "tuner"
        const val PRESETS = "presets"
        const val PRESET_EDITOR = "preset_editor/{presetId}"
        const val SETTINGS = "settings"
        const val DIAGNOSTICS = "diagnostics"

        fun presetEditor(presetId: String): String = "preset_editor/$presetId"
    }
}
