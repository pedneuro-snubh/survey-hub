# SurveyHub

**Offline questionnaires on Android tablets, collected over Bluetooth.**

[한국어](README.ko.md)

Patients fill in questionnaires on kiosk tablets in the waiting room. Each
finished survey is stored on the tablet, sent to a staff **Hub** tablet over
Bluetooth Low Energy, scored there, and exported as a spreadsheet. The system
uses no Wi-Fi, no internet and no server, so patient data never leaves the
room's tablets and the export folder you choose.

This repository is the reference implementation that accompanies our paper.
It is meant as a **starting point you adapt**, not a
finished product: any department, any questionnaires, any Android tablets.

![A. Data path: rosters go from a desktop PC to the Hub by USB, the Hub sends them to patient tablets over Bluetooth, questionnaires come back over Bluetooth, and daily files go back to the desktop PC weekly. B. Hub-and-spoke: patient tablets in the Hub's range connect directly. C. Mesh relay: tablets out of range pass data through other tablets](docs/images/fig_overview.png)

*A. Data path (1 rosters in, 2 roster to tablets, 3 questionnaires to the Hub, 4 daily files out).
B. Hub-and-spoke, the default. C. Mesh relay, the alternative option. Blue: questionnaires toward the
Hub; orange dashed: roster and acknowledgements toward the tablets; dashed circle: the Hub's Bluetooth range.*

## What you get

- **Surveys as JSON.** One file per questionnaire in [`config/surveys/`](config/surveys)
  holds the items, answer options, languages and scoring. The tablet renders it,
  the Hub scores it, and the export labels it. Adding a survey means adding a file.
- **Two languages.** English and Korean throughout (UI, surveys, docs). More
  languages are a key away in each file.
- **Two apps.** `patient` (kiosk) and `hub` (staff dashboard), Kotlin and Jetpack Compose.
- **End-to-end encrypted transfer** (AES-GCM) with a key generated per deployment.
- **Optional relay mesh.** Tablets out of the Hub's range pass data through
  other tablets ([docs/MESH.md](docs/MESH.md)).
- **Tests that need no hardware.** Scoring, roster import, export, the
  Bluetooth protocol and multi-hop mesh scenarios all run on a laptop.

Six example questionnaires (pediatric sleep and headache) are included. Two
ship with their wording. Four are licensed, so only their structure and
official scoring are included, with links to obtain them. See
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Screens

<img src="docs/images/fig_screens.png" width="520" alt="A. Patient questionnaire screen. B. Physician dashboard. C. Nurse synchronization check">

*A. Patient questionnaire. B. Physician dashboard. C. Nurse synchronization check. From the clinic
deployment described in our paper; fictional patients, user-interface text translated from Korean.*

## How it works

**Pipeline.** One JSON file per questionnaire drives every step:

1. **Roster in.** Staff drop the day's patient list (`.csv`/`.xlsx`) into the
   Hub's `imports/` folder and tap *Apply roster*.
2. **Roster out.** The Hub sends the encrypted list to every patient tablet
   over Bluetooth LE.
3. **Survey.** A patient enters their ID. The tablet shows that patient's
   surveys, rendered from `config/surveys/*.json`, in their language.
4. **Store first.** Each finished survey is saved on the tablet *before* any
   radio activity, under a unique transaction id.
5. **Collect.** The Hub drains the tablet, stores each survey once, and sends
   an acknowledgement. The tablet then deletes its copy.
6. **Score and export.** The Hub scores each survey with the instrument's
   official rules, shows per-patient status on a dashboard, and writes one
   workbook per day: raw answers, scores and a codebook.
7. **Archive and compile (staff, outside the apps).** Each week, staff copy the
   export folders to approved storage such as a desktop PC, compile them into
   one database workbook, and delete them on the Hub, which purges the Hub's
   copy. In the clinic described in our paper, a nurse does this by hand.

**Bluetooth.** Every patient tablet advertises a 5-byte beacon (id, flags,
roster version, and two route fields used by the mesh). The Hub connects only
when a beacon signals work, one tablet at a time. Everything sent is
encrypted and authenticated with AES-256-GCM, using a key generated for your
deployment, and is cut into frames that fit the Bluetooth packet size.

![Hub-and-spoke: the Hub connects to each patient tablet in range; one session pushes the roster, reads the sealed surveys and writes an acknowledgement](docs/images/fig_ble_hub_spoke.png)

**Relay mesh (optional).** When some tablets are out of the Hub's range,
turn on the mesh. Tablets then pass sealed surveys toward the Hub through
other tablets, and acknowledgements and the roster travel outward. Relays
forward the original encrypted blob unchanged and only keep copies. The
patient's tablet deletes its answers only after the Hub's acknowledgement
comes back, so a relay that switches off loses nothing. Details:
[docs/MESH.md](docs/MESH.md).

![Relay mesh: tablets out of the Hub's range route through neighbours by hop count; surveys flow inward as sealed blobs, acknowledgements and roster flow outward](docs/images/fig_ble_mesh_relay.png)

**Which one should I use?** Bluetooth LE reaches roughly 10–30 m indoors,
depending on walls, people and the tablet model. Plan for **10 m**:

| Waiting area | Use |
|---|---|
| One open room, every patient tablet within about 10 m of the Hub and in its line of sight (e.g. a room up to about 20 m across, with the Hub in the middle) | **Hub-and-spoke** (default) |
| A longer room, or any tablet more than about 10 m from the Hub | **Relay mesh**. Every far tablet needs another tablet within about 10 m that is closer to the Hub. |
| Tablets in separate rooms, behind walls or along a corridor | **Relay mesh**, with a tablet near each doorway or corner |

These are starting points, not guarantees. Check on site with every tablet in
its final place: fill in a test survey on each tablet and confirm it reaches
the Hub dashboard within a minute or two.

More: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Quick start

You need [Android Studio](https://developer.android.com/studio) (or JDK 17+
and the Android SDK) and, for the real thing, two or more Android 12+ tablets.

```bash
git clone https://github.com/pedneuro-snubh/survey-hub.git
cd survey-hub

# 1. Run the tests (no tablets needed)
./gradlew :protocol:test :transport:test :core:testDebugUnitTest :hub:testDebugUnitTest

# 2. See the survey screens in your browser
python3 tools/preview.py      # open the printed URL

# 3. Build both apps
./gradlew :patient:assembleDebug :hub:assembleDebug
```

The first build creates `keys.properties` with a random encryption key for your
deployment. Build the Hub and all patient tablets **from the same checkout**,
and keep a backup of that file ([docs/SECURITY.md](docs/SECURITY.md)).

Then, with tablets connected over USB:

1. Install the apps: `tools/install.sh hub`, then `tools/install.sh patient`.
2. On each patient tablet, enter the staff PIN (`0000` until you change it in
   `config/clinic.json`) and pick the tablet's number (1, 2, 3, …).
3. On the Hub, open ⚙ Settings and tap **Choose work folder**. The Hub uses
   `imports/` and `exports/` inside it.
4. Copy a roster into `imports/`. For a test run, make a synthetic one:
   `python3 tools/make_synthetic_roster.py --out examples/`
   ([example](examples/2025-01-06_roster.csv)).
5. On the Hub, tap **Apply roster**. Within about a minute every tablet has the list.
   Enter a patient ID on a tablet, fill in the surveys, and watch the Hub
   dashboard turn green.

## Make it yours

| I want to… | Change | Guide |
|---|---|---|
| Use my own questionnaires | add `config/surveys/<CODE>.json` | [ADDING_A_SURVEY](docs/ADDING_A_SURVEY.md) |
| Group surveys per patient type | `config/survey-sets.json` | [CONFIGURATION](docs/CONFIGURATION.md) |
| Match my EMR's roster columns | `roster` in `config/clinic.json` | [CONFIGURATION](docs/CONFIGURATION.md) |
| Change tablet count, PIN, languages | `config/clinic.json` | [CONFIGURATION](docs/CONFIGURATION.md) |
| Use different tablets | | [DEVICES](docs/DEVICES.md) |
| Cover a bigger area | `mesh` in `config/clinic.json` | [MESH](docs/MESH.md) |
| Understand the code | | [ARCHITECTURE](docs/ARCHITECTURE.md) |

Everything under `config/` is packaged into both apps at build time, so
rebuild and reinstall after changing it.

## Repository layout

```
config/       surveys, survey sets, clinic settings (shared by both apps)
protocol/     wire messages, encryption, chunking (pure Kotlin)
transport/    Bluetooth LE + in-memory loopback, relay mesh
core/         survey model and scoring, roster import, export, database
patient/      kiosk app: login, survey WebView, Bluetooth peripheral
hub/          staff app: dashboard, roster import, export, Bluetooth central
tools/        browser preview, synthetic roster, installer, checks
examples/     synthetic roster (made-up patients only)
docs/         guides (English; Korean in docs/ko/)
```

## Data protection

Answers are stored on the tablet first, sent encrypted, and **deleted from the
tablet once the Hub confirms receipt**. The Hub keeps them until you delete
that day's export folder, at which point the Hub purges them too. After that,
the only copy is the one staff moved to approved storage (see step 7). Scores are
computed and shown only on the Hub, never to patients. Only use synthetic data
in issues and pull requests. Details are in [docs/SECURITY.md](docs/SECURITY.md).
This software is not a certified medical device; you are responsible for your
local approvals (IRB, data protection, licences for the questionnaires).

## Licence

Code: [MIT](LICENSE). Questionnaire wording belongs to its authors; see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
