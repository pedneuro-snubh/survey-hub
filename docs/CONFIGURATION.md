# Configuration

[한국어](ko/CONFIGURATION.md)

Everything a new site is expected to change lives in `config/`:

```
config/clinic.json         tablets, PIN, languages, roster columns, mesh
config/survey-sets.json    which surveys each kind of patient gets
config/surveys/*.json      one file per questionnaire (docs/ADDING_A_SURVEY.md)
```

Both apps package this folder at build time. After any change: rebuild,
reinstall on **every** tablet, and keep the Hub and the tablets on the same
build.

## clinic.json

```json
{
  "patientTablets": 4,
  "defaultLanguage": "en",
  "languages": ["en", "ko"],
  "exportLanguage": "en",
  "adminPin": "0000",
  "roster": { "patientId": ["patient_id", "mrn", "환자번호"], "...": [] },
  "mesh": { "enabled": false }
}
```

| Key | Meaning |
|---|---|
| `patientTablets` | Number of patient tablets. They are numbered 1..N; the Hub is 0. The Hub ignores ids above N. Up to 254. |
| `defaultLanguage` | Survey language when the roster row has none. |
| `languages` | Languages offered by the switch on the tablet. |
| `exportLanguage` | Language of item text and answer labels in the export's Codebook sheet. |
| `adminPin` | PIN for the staff screens on both apps. **Change it.** It is compiled into the app, so it keeps curious patients out; it is not strong security. |
| `roster` | Accepted header names per roster column (below). |
| `mesh` | Relay mesh settings; see [MESH.md](MESH.md). Off by default. |

Every key has a default, so you can delete the ones you don't need.

## The roster (patient list)

Each clinic day, export the appointment list from your EMR as `.csv` or
`.xlsx` and drop it into the Hub's `imports/` folder. Then tap **Apply roster**
on the Hub. The Hub sends the list to every tablet; a patient types their ID
on a tablet and gets their survey set.

| Column | Required | Example |
|---|---|---|
| `patient_id` | yes | `T0001` |
| `name` | yes | `Alice Test` |
| `survey_set` | yes | `child-6plus` (an `id` from survey-sets.json) |
| `clinic_date` | if not in file name | `2025-01-06` |
| `clinician` | no | `Dr. Kim` |
| `language` | no | `ko` (blank = `defaultLanguage`) |

See [examples/2025-01-06_roster.csv](../examples/2025-01-06_roster.csv), or
generate one with `python3 tools/make_synthetic_roster.py`.

Rules:

- **Header names are flexible.** Matching ignores case, spaces, `_` and `-`.
  If your EMR says `Chart No.`, add `"chart no."` to `roster.patientId` in
  clinic.json instead of renaming columns every week. Rows above the header
  (titles, export notes) are skipped.
- **Dates** may be `2025-01-06`, `2025/1/6`, `2025.1.6` or an Excel date
  cell. Without a date column, the date comes from the file name:
  `2025-01-06_anything.csv`, or `1.6 anything.xlsx` (current year).
- **CSV** may use `,`, `;` or tab, and quoted fields. Save as UTF-8.
- **One file, all or nothing.** If any row is bad (unknown survey set,
  missing ID, duplicate patient on the same date), the Hub rejects that whole
  file and lists every problem row, so a half-imported list can't hide patients.
- **Every file in imports/ is applied together** and replaces the previous
  roster. Keep several days (or several clinicians) as separate files; remove
  old ones when you no longer need them.

## Exports

The Hub writes `exports/<date>/surveyhub_<date>.xlsx` automatically a few
seconds after new surveys arrive. Sheets: Sessions, one per survey, Scores,
Codebook ([ADDING_A_SURVEY.md](ADDING_A_SURVEY.md#how-a-survey-is-exported)).

**Deleting a day's folder from `exports/` also deletes that day's answers from
the Hub.** Copy the workbook to your research storage first.

A routine that works: once a week, copy that week's export folders to approved
storage (for example a desktop PC), add them to one cumulative database
workbook, then delete them on the Hub.
