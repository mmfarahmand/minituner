package com.minituner.core.data

import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.PresetNote
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Versioned JSON serializer and validator for Minituner local preset import/export.
 *
 * Schema v1:
 * {
 *   "schemaVersion": 1,
 *   "presets": [
 *     {
 *       "id": "unique-id",
 *       "name": "My Guitar",
 *       "notes": [
 *         { "midiNote": 40, "label": "Low E", "order": 0 }
 *       ]
 *     }
 *   ]
 * }
 */
object PresetJsonSerializer {

    const val CURRENT_SCHEMA_VERSION = 1

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    @Serializable
    data class PresetExportDocument(
        val schemaVersion: Int,
        val presets: List<SerializedPreset>
    )

    @Serializable
    data class SerializedPreset(
        val id: String,
        val name: String,
        val notes: List<SerializedNote>
    )

    @Serializable
    data class SerializedNote(
        val midiNote: Int,
        val label: String = "",
        val order: Int
    )

    sealed interface ImportResult {
        data class Success(val presets: List<NotePreset>) : ImportResult
        data class Error(val message: String) : ImportResult
    }

    fun encode(presets: List<NotePreset>): String {
        val doc = PresetExportDocument(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            presets = presets.map { preset ->
                SerializedPreset(
                    id = preset.id,
                    name = preset.name,
                    notes = preset.orderedNotes
                        .sortedBy { it.order }
                        .mapIndexed { index, note ->
                            SerializedNote(
                                midiNote = note.midiNote,
                                label = note.customLabel,
                                order = index
                            )
                        }
                )
            }
        )
        return json.encodeToString(doc)
    }

    /**
     * Strictly parses and validates an imported preset JSON document.
     *
     * Rejects:
     * - Malformed JSON or unexpected fields
     * - Unsupported schema versions
     * - Blank preset names
     * - Invalid MIDI note numbers outside Minituner's supported range
     * - Duplicate MIDI notes inside the same preset
     *
     * Always assigns fresh unique IDs if [assignNewIds] is true so existing
     * user presets are never silently overwritten on import.
     */
    fun decodeAndValidate(rawJson: String, assignNewIds: Boolean = true): ImportResult {
        if (rawJson.isBlank()) {
            return ImportResult.Error("Preset file is empty.")
        }

        val doc = try {
            json.decodeFromString<PresetExportDocument>(rawJson)
        } catch (e: Exception) {
            return ImportResult.Error("Invalid preset JSON format: ${e.message ?: "malformed structure"}")
        }

        if (doc.schemaVersion != CURRENT_SCHEMA_VERSION) {
            return ImportResult.Error(
                "Unsupported schema version ${doc.schemaVersion}. Expected version $CURRENT_SCHEMA_VERSION."
            )
        }

        val parsedPresets = mutableListOf<NotePreset>()
        for ((presetIndex, serializedPreset) in doc.presets.withIndex()) {
            val cleanName = serializedPreset.name.trim()
            if (cleanName.isEmpty()) {
                return ImportResult.Error("Preset at position ${presetIndex + 1} has an empty name.")
            }
            if (serializedPreset.id.isBlank()) {
                return ImportResult.Error("Preset '$cleanName' is missing a valid ID.")
            }

            val seenMidi = mutableSetOf<Int>()
            val parsedNotes = mutableListOf<PresetNote>()
            for (note in serializedPreset.notes.sortedBy { it.order }) {
                if (note.midiNote !in NoteCalculator.MIN_SUPPORTED_MIDI..NoteCalculator.MAX_SUPPORTED_MIDI) {
                    return ImportResult.Error(
                        "Preset '$cleanName' contains unsupported MIDI note ${note.midiNote}."
                    )
                }
                if (!seenMidi.add(note.midiNote)) {
                    return ImportResult.Error(
                        "Preset '$cleanName' contains duplicate MIDI note ${note.midiNote}."
                    )
                }
                parsedNotes.add(
                    PresetNote(
                        id = UUID.randomUUID().toString(),
                        midiNote = note.midiNote,
                        customLabel = note.label.trim(),
                        order = parsedNotes.size
                    )
                )
            }

            parsedPresets.add(
                NotePreset(
                    id = if (assignNewIds) UUID.randomUUID().toString() else serializedPreset.id,
                    name = cleanName,
                    orderedNotes = parsedNotes
                )
            )
        }

        return ImportResult.Success(parsedPresets)
    }
}
