# Adding a survey

[한국어](ko/ADDING_A_SURVEY.md)

A survey is one JSON file, `config/surveys/<CODE>.json`. Both apps read it:
the patient tablet draws the questions from it, and the Hub scores, labels
and exports from it. You do not write any Kotlin or JavaScript.

## Five steps

1. Copy the closest example, e.g. `cp config/surveys/HA-DAYS.json config/surveys/MOOD.json`.
2. Edit it (format below). Set `"code": "MOOD"`; the file name must match the code.
3. Add `"MOOD"` to one or more sets in `config/survey-sets.json`.
4. Check it:
   ```bash
   python3 tools/check_surveys.py            # 1 second: JSON, codes, sets
   ./gradlew :core:testDebugUnitTest         # full validation + scoring tests
   python3 tools/preview.py                  # then open …/survey.html?surveys=MOOD
   ```
5. Rebuild and reinstall both apps.

If the unit tests fail, the message names the file and item that is wrong,
e.g. `MOOD: item '7': unknown scale 'agree5'`.

## A minimal file

```json
{
  "schema": 1,
  "code": "MOOD",
  "version": "1.0",
  "title": { "en": "Mood check", "ko": "기분 점검" },
  "citation": ["Your reference here"],
  "scales": {
    "agree4": { "options": [
      { "value": "0", "label": { "en": "Not at all", "ko": "전혀 아니다" } },
      { "value": "1", "label": { "en": "A little",   "ko": "조금" } },
      { "value": "2", "label": { "en": "Quite a bit","ko": "꽤" } },
      { "value": "3", "label": { "en": "Very much",  "ko": "매우" } }
    ]}
  },
  "sections": [{ "id": "main", "items": [
    { "id": "1", "number": "1.", "type": "choice", "scale": "agree4",
      "text": { "en": "I felt cheerful.", "ko": "기분이 좋았다." }, "reverse": true },
    { "id": "2", "number": "2.", "type": "choice", "scale": "agree4",
      "text": { "en": "I felt worried.", "ko": "걱정이 되었다." } }
  ]}],
  "scores": [{ "key": "total", "label": { "en": "Total (0-6)", "ko": "총점 (0-6)" } }]
}
```

## Text and languages

Every piece of text is a map from language code to string:
`{"en": "Always", "ko": "항상"}`. English is required; other languages are
optional and fall back to English. To add a language, add its code to each map
and to `languages` in `config/clinic.json`. Add UI strings for the tablet in
`patient/src/main/assets/web/i18n.js`.

## Top-level fields

| Field | Meaning |
|---|---|
| `schema` | Format version, `1`. |
| `code` | Short unique id used in payloads, exports and survey sets. |
| `version` | Free text, e.g. the form version or translation date. |
| `title`, `instructions` | Shown at the top of the survey. |
| `citation` | List of references. Required. |
| `license` | `textIncluded`, `note`, `url`. See [Licensed instruments](#licensed-instruments). |
| `scales` | Named answer scales shared by many items. |
| `sections` | Groups of items, each with an `id`, optional `title`, and `items`. |
| `constraints` | Cross-item limits (below). |
| `scores` | Scores computed on the Hub (below). |

## Items

| `type` | The patient sees | Stored value |
|---|---|---|
| `choice` | one-of buttons | the option's `value` |
| `multi` | checkboxes (`maxSelect` optional) | values joined by commas: `"1,5,12"` |
| `number` | number field (`min`, `max`, `unit`) | `"7"` |
| `time` | clock time | `"21:30"` |
| `duration` | hours + minutes | total minutes: `"570"` |
| `text` | free text | the text |
| `note` | a heading or explanation | nothing |

Other item fields:

- `id`: answer key, unique in the file. Use plain strings ("1", "2a", "Q14").
- `number`: label shown before the text, e.g. `"3."`.
- `scale` or `options`: answer choices. `options` on the item overrides `scale`.
- `reverse: true`: reverse-scored (`min + max − value`). Choice items with numeric values only.
- `required`: default `true`. The tablet won't move on until it is answered.
- `noneOption`: adds a checkbox like "no pain" beside a number or text field. Ticking it stores its `value`.
- `export`: column header in the spreadsheet (default `<CODE>_<id>`).

Option `value`s are strings on the wire but must be numbers if the item is
scored. They are what you analyse; labels are only for display and the codebook.

## Scores

```json
"scores": [
  { "key": "total", "method": "sum" },
  { "key": "anxiety", "label": {"en": "Anxiety"}, "method": "mean", "items": ["2", "5", "9"] },
  { "key": "MHD", "method": "value", "items": ["1"], "export": "HA_MHD" }
]
```

- `method`: `sum` (default), `mean`, or `value` (one item's answer as-is).
- `items`: item ids; `["*"]` (default) means every choice and number item.
- Reverse scoring is applied before summing.
- Unanswered items are skipped. A score with **no** answered items is left
  empty, not 0, so "not answered" is never confused with "no symptoms".
- An item may belong to several scores. The Hub's dashboard headline is the
  first score whose key starts with `total`.

Scores appear on the Hub dashboard and in the export. They are never shown to
the patient.

## Constraints

```json
"constraints": [
  { "id": "school", "items": ["1", "2", "3"], "maxSum": 90,
    "label": { "en": "Items 1-3 together cannot exceed 90 days" } }
]
```

The tablet shows the label and won't continue while the sum is over `maxSum`.

## Survey sets

`config/survey-sets.json` lists which surveys a patient gets, in order. The
roster's `survey_set` column names a set:

```json
{ "sets": [
  { "id": "adult-mood", "label": {"en": "Adult, mood"}, "surveys": ["MOOD", "HA-DAYS"] }
]}
```

## Licensed instruments

Many validated questionnaires are copyrighted. This repo ships four of them
(CSHQ, PDSS, SDQ, PedMIDAS) with `"textIncluded": false`: the structure,
value codes and official scoring are there, the wording is not, and the
tablet shows those items by number only. `license.url` says where to get the
form. See [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

Once you have permission:

1. Fill in `text` for each item and `label` for each option (all languages you hold).
2. Set `"textIncluded": true`.
3. Remove the code from the list in `SurveyConfigTest.licensed_instruments_ship_no_item_text`
   (`core/src/test/…/survey/SurveyConfigTest.kt`). That test exists to stop
   licensed wording being pushed to a public fork by accident. Keep your
   licensed copy in a private repository.

## How a survey is exported

Each day's workbook (`exports/<date>/surveyhub_<date>.xlsx`) has:

- **Sessions**: one row per patient visit.
- **one sheet per survey**: one column per item, with raw values.
- **Scores**: every score per patient.
- **Codebook**: every column, its item text and its value labels.
