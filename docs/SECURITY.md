# Security and data protection

[한국어](ko/SECURITY.md)

SurveyHub is designed for one room of tablets with no network. This page
says what it protects against, what it doesn't, and what you must set up.

## The deployment key

All Bluetooth traffic is encrypted and authenticated with AES-256-GCM using a
key shared by the Hub and every patient tablet.

- The **first build** on a fresh checkout writes `keys.properties` at the repo
  root with a random 32-byte key. Git ignores this file: **never commit it.**
- Build the Hub and every patient tablet from the same checkout, or copy
  `keys.properties` to the other build machine. Tablets built with a different
  key can't talk to the Hub (the Hub logs a failed blob and ignores it).
- Keep a backup of the file. If you lose it, rebuild and reinstall every
  tablet with a new key.
- To change the key, delete the file, rebuild, reinstall everything.
- CI generates a throwaway key on each run. That is fine for tests; never
  install a CI-built APK in clinic.

Nonces never repeat: each device persists a counter and writes it before use.
The device id is part of the nonce, so the Hub can tell who sealed a batch.

## What this protects against

| Threat | Protected? |
|---|---|
| Someone nearby listening to Bluetooth | Yes, everything is encrypted. |
| Someone nearby injecting or altering data | Yes, altered or foreign blobs fail authentication and are dropped. |
| A relay tablet altering another tablet's surveys | Yes, relays forward sealed blobs unchanged. |
| A replayed old message | Partly. A replayed batch is stored only once, by transaction id. |
| Someone with a stolen tablet or APK | **No.** The key is inside the app; it can be extracted. Wipe a lost tablet's key by rebuilding everything with a new key. |
| A patient leaving the survey app | Screen pinning plus the staff PIN. The PIN is in the app too: it stops curious hands, not attackers. |

## Where patient data lives, and for how long

| Place | What | Removed when |
|---|---|---|
| Patient tablet | Patient list (ID, name, survey set) | Replaced by the next list. |
| Patient tablet | Answers | **Deleted when the Hub confirms receipt.** |
| Relay tablet (mesh) | Sealed copies of other tablets' answers | Deleted when the Hub's confirmation arrives. |
| Hub | Patient list | Replaced by the next roster. |
| Hub | Answers and scores | You delete that day's folder in `exports/`. The Hub then purges that day. |
| Export folder | Workbooks | Your responsibility. Move them to approved storage (e.g. weekly to a desktop PC). |
| Compiled database (your storage) | All weeks' workbooks combined | Your institution's retention rules. |

Neither app requests the `INTERNET` permission, so they cannot reach a network; there are no analytics. Android backups are
off for both apps (`allowBackup="false"` in the manifests).

## Your checklist before clinic use

1. Change `adminPin` in `config/clinic.json`.
2. Keep `keys.properties` private and backed up.
3. Use a release build signed with your own key (Android Studio → *Generate
   Signed App Bundle / APK*). Debug builds are for testing.
4. Set a screen lock on the Hub tablet and enable device encryption (on by
   default on Android 10+).
5. Get your local approvals: ethics/IRB, data protection, and licences for
   any copyrighted questionnaires (see [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)).
6. Never put real patient data in issues, pull requests, test fixtures or
   screenshots. Use `tools/make_synthetic_roster.py`. `private/` is
   git-ignored for local files.

## Reporting a problem

Please report security issues privately via GitHub's *Report a vulnerability*
(Security tab) rather than in a public issue.
