package com.minituner.app

import android.content.Context
import com.minituner.core.audio.AudioSessionController
import com.minituner.core.data.PresetRepository
import com.minituner.core.data.SettingsRepository
import java.io.File

/**
 * Simple manual dependency container for Minituner (no DI framework needed).
 */
class AppContainer(context: Context) {
    val settingsRepository = SettingsRepository(context.applicationContext)
    val presetRepository = PresetRepository(
        storageFile = File(context.applicationContext.filesDir, "presets.json")
    )
    val audioSessionController = AudioSessionController(context.applicationContext)
}
