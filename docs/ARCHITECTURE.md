# Architecture

[한국어](ko/ARCHITECTURE.md)

## Modules

```
protocol   pure Kotlin    wire messages (CBOR), AES-GCM, nonces, transaction ids, chunking
transport  Android lib    BLE peripheral/central, in-memory loopback, session logic, relay mesh
core       Android lib    survey model + scoring, roster import, xlsx export, Room database, config
patient    app            kiosk UI (Compose + WebView), BLE peripheral service
hub        app            dashboard, roster import, export, BLE central service
config/    data           surveys, survey sets, clinic settings (packaged into both apps)
```

Dependencies point downward only: `patient`/`hub` → `core`, `transport` → `protocol`.
Everything that can be tested without Android is: `protocol` and most of
`transport` and `core` run as plain JVM unit tests.

## A clinic day, end to end

1. **Roster in.** Staff drop the day's list into `imports/` and tap
   *Apply roster*. `RosterImport` parses it (`core/roster/`), the Hub stores
   it and bumps the roster version.
2. **Roster out.** Each patient tablet advertises a 5-byte beacon:
   `deviceId, flags, rosterVersion, hops, via`. The Hub scans, sees a version
   that differs from its own, connects and writes the sealed roster.
3. **Survey.** A patient enters their ID. The tablet looks up their survey
   set (`config/survey-sets.json`) and opens `web/survey.html` in a WebView.
   The renderer (`survey.js`) draws each survey from its JSON file and returns
   `{"lang":"ko","answers":{"1":"2",…}}` per survey through a JavaScript
   bridge (`KioskBridge`).
4. **Store first.** Each finished survey is saved in Room *before* any radio
   activity, as a `Submission` with a unique 11-byte transaction id
   (device, time, counter). The beacon's *pending* flag goes up.
5. **Drain.** The Hub connects, reads a sealed bundle of pending submissions,
   stores each once (dedup by transaction id), and writes back a sealed ack.
   The tablet deletes the acknowledged rows.
6. **Score and show.** The Hub scores with `SurveyScoring` using the same JSON
   file and shows a per-patient status: green (all surveys in), yellow (some),
   grey (none).
7. **Export.** A few seconds after new data, the Hub rewrites
   `exports/<date>/surveyhub_<date>.xlsx` (`ExportWorkbooks`, pure-Kotlin xlsx writer).
8. **Archive (staff).** Staff copy the export folders to approved storage,
   typically weekly, and compile them into one database workbook. This step is
   outside the apps.
9. **Purge.** Deleting that folder purges that day from the Hub.

## Bluetooth session

The patient tablet is a GATT **server** (peripheral) with three characteristics:

| Characteristic | Direction | Content |
|---|---|---|
| `ROSTER` | Hub → tablet (write) | sealed `Roster` |
| `SUBMISSION` | tablet → Hub (read, many frames) | CBOR `SubmissionBundle` of sealed blobs |
| `ACK` | Hub → tablet (write) | sealed `Ack(txnIds)` |

Values larger than one Bluetooth packet are split by `Chunking` into numbered
frames and reassembled; a lost frame fails the transfer loudly, never silently.
The tablet seals its pending batch **once** per drain and serves every frame
from that one sealing (`SubmissionFrameCache`), because frames from two
sealings would not authenticate.

The Hub runs one session at a time (`HubBleController`): scan until a beacon
has work, stop scanning, connect, push/drain/ack, disconnect, short cooldown,
repeat. Every session has a hard timeout, so one stuck tablet can't block the
rest. The policy that decides "has work" is plain Kotlin
(`SessionPolicy.kt`) with unit tests.

With the [relay mesh](MESH.md) on, every patient tablet also runs a small
version of this loop to collect from tablets farther from the Hub.

## The survey file is the contract

`SurveyDefinition` (Kotlin) and `survey.js` read the same JSON. That one file
decides:

- what the tablet shows (items, options, languages, validation),
- how the Hub scores it (`scores`, `reverse`, `constraints`),
- how it is labelled and exported (`export`, option labels, the Codebook).

`SurveyRegistry.load` validates every file at startup and in the unit tests,
so a typo fails the build's tests rather than a clinic morning.

## Database

Both apps use the same Room schema (`core/db/`); each uses the tables it needs.

| Table | Patient tablet | Hub |
|---|---|---|
| `submissions` | pending answers (deleted on ack) | all received answers |
| `roster_patients`, `roster_meta` | current list + version | current list + version |
| `nonce_counter` | AES-GCM nonce counter | AES-GCM nonce counter |
| `relay_*` | mesh only: relayed blobs, forwarded acks, forwarded roster | unused |

Schema changes reset the database (`fallbackToDestructiveMigration`). Add
real Room migrations before you hold data you can't re-collect.

## Testing

| Layer | Where | Runs on |
|---|---|---|
| Scoring, config validation, roster, export, dashboard | `core/src/test` | JVM |
| Wire format, crypto, chunking, transaction ids | `protocol/src/test` | JVM |
| Session policy, handshake over loopback, mesh simulator | `transport/src/test` | JVM |
| Room, WebView bridge, full Hub↔tablet session with Room | `*/src/androidTest` | device or emulator |

```bash
./gradlew :protocol:test :transport:test :core:testDebugUnitTest :hub:testDebugUnitTest
./gradlew connectedDebugAndroidTest     # with a device or emulator attached
```

The scoring tests check every shipped questionnaire against its published
scoring rules (e.g. CSHQ all-1 answers → subscale and total values from Owens
et al., 2000), so you can change the engine with confidence.
