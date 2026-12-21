# Minituner Preset JSON Format (Schema v1)

Minituner ships with no built-in presets. Users create, edit, reorder, duplicate, and locally export/import their own presets using Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`).

## Schema Version 1

```json
{
  "schemaVersion": 1,
  "presets": [
    {
      "id": "unique-id",
      "name": "My Guitar",
      "notes": [
        {
          "midiNote": 40,
          "label": "Low E",
          "order": 0
        },
        {
          "midiNote": 45,
          "label": "A",
          "order": 1
        }
      ]
    }
  ]
}
```

## Validation Rules

- `schemaVersion` must be `1`.
- `presets`: array of preset objects.
  - `id`: non-blank string.
  - `name`: non-blank string after trimming.
  - `notes`: ordered array of note objects.
    - `midiNote`: integer in range `16..96`. Target frequencies are always recalculated from the active A4 reference.
    - `label`: optional custom label string.
    - `order`: zero-based integer ordering.
    - Duplicate `midiNote` values inside the same preset are rejected.
- Unknown/unexpected JSON keys and malformed JSON are rejected.
- Importing assigns fresh unique UUIDs so existing presets are not overwritten.
