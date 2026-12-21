package com.minituner.core.data

import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.PresetNote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * Local-only repository managing user-created tuning presets.
 *
 * Fresh installation invariant: starts completely EMPTY (zero built-in presets).
 * Enforces unique MIDI notes within each preset and never silently overwrites
 * existing presets during import.
 */
class PresetRepository(
    private val storageFile: File? = null
) {
    private val _presets = MutableStateFlow<List<NotePreset>>(loadFromDisk())
    val presets: StateFlow<List<NotePreset>> = _presets.asStateFlow()

    private val lock = Any()

    fun getById(id: String): NotePreset? = _presets.value.firstOrNull { it.id == id }

    fun createPreset(name: String): Result<NotePreset> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Preset name cannot be empty."))
        }
        val preset = NotePreset(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            orderedNotes = emptyList()
        )
        mutate { it + preset }
        return Result.success(preset)
    }

    fun renamePreset(presetId: String, newName: String): Result<Unit> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Preset name cannot be empty."))
        }
        var found = false
        mutate { list ->
            list.map { preset ->
                if (preset.id == presetId) {
                    found = true
                    preset.copy(name = cleanName)
                } else {
                    preset
                }
            }
        }
        return if (found) Result.success(Unit)
        else Result.failure(NoSuchElementException("Preset not found."))
    }

    fun deletePreset(presetId: String) {
        mutate { list -> list.filterNot { it.id == presetId } }
    }

    /**
     * Duplicates a preset using brand-new UUIDs for both the preset and every note.
     */
    fun duplicatePreset(presetId: String): NotePreset? {
        val original = getById(presetId) ?: return null
        val copy = NotePreset(
            id = UUID.randomUUID().toString(),
            name = "${original.name} Copy",
            orderedNotes = original.orderedNotes
                .sortedBy { it.order }
                .mapIndexed { index, note ->
                    PresetNote(
                        id = UUID.randomUUID().toString(),
                        midiNote = note.midiNote,
                        customLabel = note.customLabel,
                        order = index
                    )
                }
        )
        mutate { list ->
            val index = list.indexOfFirst { it.id == presetId }
            if (index >= 0) {
                list.toMutableList().apply { add(index + 1, copy) }
            } else {
                list + copy
            }
        }
        return copy
    }

    fun movePreset(presetId: String, direction: Int) {
        mutate { list ->
            val idx = list.indexOfFirst { it.id == presetId }
            val target = idx + direction
            if (idx < 0 || target !in list.indices) return@mutate list
            list.toMutableList().apply {
                val item = removeAt(idx)
                add(target, item)
            }
        }
    }

    fun addNote(presetId: String, midiNote: Int, customLabel: String = ""): Result<PresetNote> {
        if (midiNote !in NoteCalculator.MIN_SUPPORTED_MIDI..NoteCalculator.MAX_SUPPORTED_MIDI) {
            return Result.failure(IllegalArgumentException("Unsupported MIDI note $midiNote."))
        }
        val preset = getById(presetId)
            ?: return Result.failure(NoSuchElementException("Preset not found."))

        if (preset.orderedNotes.any { it.midiNote == midiNote }) {
            return Result.failure(IllegalArgumentException("This note is already in the preset."))
        }

        val newNote = PresetNote(
            id = UUID.randomUUID().toString(),
            midiNote = midiNote,
            customLabel = customLabel.trim(),
            order = preset.orderedNotes.size
        )
        mutate { list ->
            list.map { p ->
                if (p.id == presetId) {
                    p.copy(orderedNotes = p.orderedNotes + newNote)
                } else {
                    p
                }
            }
        }
        return Result.success(newNote)
    }

    fun updateNoteLabel(presetId: String, noteId: String, customLabel: String) {
        mutate { list ->
            list.map { p ->
                if (p.id == presetId) {
                    p.copy(
                        orderedNotes = p.orderedNotes.map { note ->
                            if (note.id == noteId) note.copy(customLabel = customLabel.trim()) else note
                        }
                    )
                } else {
                    p
                }
            }
        }
    }

    fun deleteNote(presetId: String, noteId: String) {
        mutate { list ->
            list.map { p ->
                if (p.id == presetId) {
                    p.copy(
                        orderedNotes = p.orderedNotes
                            .filterNot { it.id == noteId }
                            .mapIndexed { idx, note -> note.copy(order = idx) }
                    )
                } else {
                    p
                }
            }
        }
    }

    fun moveNote(presetId: String, noteId: String, direction: Int) {
        mutate { list ->
            list.map { p ->
                if (p.id != presetId) return@map p
                val sorted = p.orderedNotes.sortedBy { it.order }.toMutableList()
                val idx = sorted.indexOfFirst { it.id == noteId }
                val target = idx + direction
                if (idx < 0 || target !in sorted.indices) return@map p
                val item = sorted.removeAt(idx)
                sorted.add(target, item)
                p.copy(orderedNotes = sorted.mapIndexed { i, note -> note.copy(order = i) })
            }
        }
    }

    fun exportAllJson(): String = PresetJsonSerializer.encode(_presets.value)

    fun exportPresetJson(presetId: String): String? {
        val preset = getById(presetId) ?: return null
        return PresetJsonSerializer.encode(listOf(preset))
    }

    /**
     * Imports presets from JSON string, validating strictly and appending with new IDs
     * so existing presets are never silently overwritten.
     */
    fun importFromJson(rawJson: String): PresetJsonSerializer.ImportResult {
        val result = PresetJsonSerializer.decodeAndValidate(rawJson, assignNewIds = true)
        if (result is PresetJsonSerializer.ImportResult.Success) {
            mutate { existing -> existing + result.presets }
        }
        return result
    }

    private fun mutate(transform: (List<NotePreset>) -> List<NotePreset>) {
        synchronized(lock) {
            val updated = transform(_presets.value)
            _presets.value = updated
            saveToDisk(updated)
        }
    }

    private fun loadFromDisk(): List<NotePreset> {
        val file = storageFile ?: return emptyList()
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            when (val res = PresetJsonSerializer.decodeAndValidate(raw, assignNewIds = false)) {
                is PresetJsonSerializer.ImportResult.Success -> res.presets
                is PresetJsonSerializer.ImportResult.Error -> emptyList()
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveToDisk(list: List<NotePreset>) {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val encoded = PresetJsonSerializer.encode(list)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Avoid crashing UI on transient storage errors
        }
    }
}
