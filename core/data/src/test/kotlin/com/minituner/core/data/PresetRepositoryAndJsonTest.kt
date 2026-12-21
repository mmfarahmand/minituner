package com.minituner.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetRepositoryAndJsonTest {

    @Test
    fun freshRepository_startsCompletelyEmpty() {
        val repo = PresetRepository(storageFile = null)
        assertTrue("Minituner must ship with zero default presets", repo.presets.value.isEmpty())
    }

    @Test
    fun presetCrud_duplicateCreatesNewIds_andBlocksDuplicateMidi() {
        val repo = PresetRepository(storageFile = null)
        val created = repo.createPreset("My Custom Tuning").getOrThrow()
        assertTrue(repo.addNote(created.id, 40, "Low E").isSuccess)
        assertTrue(repo.addNote(created.id, 45, "A").isSuccess)

        // Duplicate MIDI note must be rejected
        assertTrue(repo.addNote(created.id, 40, "Duplicate E").isFailure)

        val copy = repo.duplicatePreset(created.id)
        assertNotNull(copy)
        assertNotEquals(created.id, copy!!.id)
        assertNotEquals(
            repo.getById(created.id)!!.orderedNotes.first().id,
            copy.orderedNotes.first().id
        )

        repo.moveNote(created.id, repo.getById(created.id)!!.orderedNotes[1].id, -1)
        assertEquals(45, repo.getById(created.id)!!.orderedNotes[0].midiNote)

        repo.deletePreset(copy.id)
        assertEquals(1, repo.presets.value.size)
    }

    @Test
    fun jsonRoundTrip_exportsAndImportsWithoutOverwriting() {
        val repo = PresetRepository(storageFile = null)
        val preset = repo.createPreset("My Guitar").getOrThrow()
        repo.addNote(preset.id, 40, "Low E")
        repo.addNote(preset.id, 45, "A")

        val exported = repo.exportAllJson()
        val importResult = repo.importFromJson(exported)
        assertTrue(importResult is PresetJsonSerializer.ImportResult.Success)
        assertEquals("Import should append without overwriting existing presets", 2, repo.presets.value.size)
        assertNotEquals(repo.presets.value[0].id, repo.presets.value[1].id)
    }

    @Test
    fun jsonValidation_rejectsBadSchemaDuplicatesAndMalformedJson() {
        val badSchema = """{"schemaVersion": 99, "presets": []}"""
        assertTrue(PresetJsonSerializer.decodeAndValidate(badSchema) is PresetJsonSerializer.ImportResult.Error)

        val duplicateMidi = """
            {
              "schemaVersion": 1,
              "presets": [
                {
                  "id": "p1",
                  "name": "Dup",
                  "notes": [
                    {"midiNote": 60, "label": "C4", "order": 0},
                    {"midiNote": 60, "label": "C4 again", "order": 1}
                  ]
                }
              ]
            }
        """.trimIndent()
        assertTrue(PresetJsonSerializer.decodeAndValidate(duplicateMidi) is PresetJsonSerializer.ImportResult.Error)

        val malformed = "{not valid json"
        assertTrue(PresetJsonSerializer.decodeAndValidate(malformed) is PresetJsonSerializer.ImportResult.Error)

        val invalidMidi = """
            {
              "schemaVersion": 1,
              "presets": [
                {
                  "id": "p1",
                  "name": "BadMidi",
                  "notes": [{"midiNote": 200, "label": "Invalid", "order": 0}]
                }
              ]
            }
        """.trimIndent()
        assertTrue(PresetJsonSerializer.decodeAndValidate(invalidMidi) is PresetJsonSerializer.ImportResult.Error)
    }
}
