# Tablets and adapting to your hardware

[한국어](ko/DEVICES.md)

## What you need

- **Android 12 (API 31) or newer** on every tablet. Bluetooth LE with
  extended advertising (most tablets from 2019 on).
- **One Hub tablet** for staff, and **1–254 patient tablets**.
- Chargers. The apps keep Bluetooth running all day; plan to charge overnight.

The apps were developed on low-cost Samsung tablets. Nothing in the
code is tied to one model, but Bluetooth stacks differ. The checklist below
is what to test on a new model.

## First-time setup per tablet

1. Settings → About → tap *Build number* 7 times → Developer options → enable
   **USB debugging**.
2. Connect over USB and run `tools/install.sh patient` (or `hub`). The `-g`
   flag grants the Bluetooth permissions; without it, the app asks on first start.
3. **Patient tablets:** enter the staff PIN, pick the tablet's number, and
   accept *Pin this app* (screen pinning keeps patients inside the survey app).
4. **Hub:** ⚙ Settings → *Choose work folder*.
5. Turn off battery optimisation for the app (Settings → Apps → SurveyHub →
   Battery → Unrestricted), or some vendors stop Bluetooth in the background.

Kiosk tip: Android's *screen pinning* is used because it needs no device-owner
provisioning. For a locked-down fleet, look at Android's
[dedicated device (lock task) mode](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode).

## Checklist for a new tablet model

Run these once with two tablets on a desk:

| Check | How | If it fails |
|---|---|---|
| Unit tests pass | `./gradlew :transport:test …` | Not hardware related; check JDK. |
| Hub sees the tablet | Hub dashboard → tablet panel shows the tablet within ~1 min | Bluetooth off? Permissions? Battery optimisation? |
| Roster arrives | Apply roster; tablet's staff screen shows the list | See *MTU* below. |
| Answers arrive | Fill in a survey; Hub dashboard turns green | See *MTU* below. |
| Survives Bluetooth restart | Toggle Bluetooth on the tablet, fill another survey | The apps re-register on `STATE_ON`; report the model in an issue. |
| Survives a night | Leave both on chargers, check next morning | Battery settings, vendor "sleeping apps" lists. |

**MTU.** Data is cut into frames to fit the Bluetooth packet size. Some stacks
deliver a few bytes less than they negotiate, which corrupts a frame (seen as
`AEADBadTagException` in logcat). The margin is set in
`transport/src/main/kotlin/org/surveyhub/transport/BleGatt.kt`
(`chunkSize(mtu) = mtu - 8`); increase it if you see that error.

**Range.** Expect roughly 10–30 m indoors, less through walls; plan for 10 m.
If tablets sit farther from the Hub, turn on the [relay mesh](MESH.md#when-to-use-it)
before buying a second Hub.

## Useful adb commands

```bash
adb devices                                    # list connected tablets
adb logcat -s PatientBle HubBle BleTransport   # Bluetooth logs
adb shell am force-stop org.surveyhub.patient  # restart the app
```

## Different screen sizes

The survey screen is HTML (`patient/src/main/assets/web/`). Colours are CSS
variables at the top of `survey.css`; font size and layout width follow just below. Preview
any size in a desktop browser with `python3 tools/preview.py` and your
browser's device toolbar.
