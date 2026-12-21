package com.minituner.feature.presets

import com.minituner.core.data.PresetJsonSerializer
import com.minituner.core.data.PresetRepository
import com.minituner.core.data.SettingsRepository
import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.NotePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PresetsUiState(
    val presets: List<NotePreset> = emptyList(),
    val notation: NoteNotation = NoteNotation.SHARPS,
    val statusMessage: String? = null
)

class PresetsViewModel(
    private val presetRepository: PresetRepository,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<PresetsUiState> = combine(
        presetRepository.presets,
        settingsRepository.settings,
        _statusMessage
    ) { presets, settings, message ->
        PresetsUiState(
            presets = presets,
            notation = settings.noteNotation,
            statusMessage = message
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PresetsUiState()
    )

    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun createPreset(name: String): NotePreset? {
        val result = presetRepository.createPreset(name)
        return result.fold(
            onSuccess = {
                _statusMessage.value = "Created preset '${it.name}'."
                it
            },
            onFailure = {
                _statusMessage.value = it.message ?: "Could not create preset."
                null
            }
        )
    }

    fun renamePreset(presetId: String, newName: String) {
        presetRepository.renamePreset(presetId, newName).fold(
            onSuccess = { _statusMessage.value = "Preset renamed." },
            onFailure = { _statusMessage.value = it.message ?: "Could not rename preset." }
        )
    }

    fun deletePreset(presetId: String) {
        presetRepository.deletePreset(presetId)
        _statusMessage.value = "Preset deleted."
    }

    fun duplicatePreset(presetId: String) {
        val copy = presetRepository.duplicatePreset(presetId)
        _statusMessage.value = if (copy != null) "Duplicated as '${copy.name}'." else "Could not duplicate preset."
    }

    fun movePresetUp(presetId: String) {
        presetRepository.movePreset(presetId, -1)
    }

    fun movePresetDown(presetId: String) {
        presetRepository.movePreset(presetId, +1)
    }

    fun addNote(presetId: String, midiNote: Int, customLabel: String): Boolean {
        val res = presetRepository.addNote(presetId, midiNote, customLabel)
        res.fold(
            onSuccess = { _statusMessage.value = "Note added." },
            onFailure = { _statusMessage.value = it.message ?: "Could not add note." }
        )
        return res.isSuccess
    }

    fun updateNoteLabel(presetId: String, noteId: String, label: String) {
        presetRepository.updateNoteLabel(presetId, noteId, label)
    }

    fun deleteNote(presetId: String, noteId: String) {
        presetRepository.deleteNote(presetId, noteId)
        _statusMessage.value = "Note removed."
    }

    fun moveNoteUp(presetId: String, noteId: String) {
        presetRepository.moveNote(presetId, noteId, -1)
    }

    fun moveNoteDown(presetId: String, noteId: String) {
        presetRepository.moveNote(presetId, noteId, +1)
    }

    fun exportAllJson(): String = presetRepository.exportAllJson()

    fun importJson(rawJson: String) {
        when (val result = presetRepository.importFromJson(rawJson)) {
            is PresetJsonSerializer.ImportResult.Success -> {
                _statusMessage.value = "Imported ${result.presets.size} preset(s)."
            }
            is PresetJsonSerializer.ImportResult.Error -> {
                _statusMessage.value = "Import failed: ${result.message}"
            }
        }
    }

    fun reportMessage(message: String) {
        _statusMessage.value = message
    }

    fun clearMessage() {
        _statusMessage.value = null
    }

    fun selectPresetForTuner(presetId: String) {
        scope.launch {
            settingsRepository.setLastSelectedPresetId(presetId)
        }
    }

    fun clear() {
        scope.cancel()
    }
}
