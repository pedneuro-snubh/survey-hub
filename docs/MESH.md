# Relay mesh

[한국어](ko/MESH.md)

By default every patient tablet talks to the Hub directly (hub-and-spoke).
That only works while each tablet is within Bluetooth range of the Hub.
With the relay mesh on, a tablet that can't hear the Hub hands its surveys to
a tablet that can (or to one that is closer), and the patient list travels
the other way.

```
  Hub ── tablet 1 ── tablet 2 ── tablet 3        (hub-and-spoke reaches only tablet 1)
   0        1 hop       2 hops      3 hops
```

## When to use it

Bluetooth LE reaches roughly 10–30 m indoors,
depending on walls, people and the tablet model. Plan for **10 m**:

| Waiting area | Use |
|---|---|
| One open room, every patient tablet within about 10 m of the Hub and in its line of sight (e.g. a room up to about 20 m across, with the Hub in the middle) | **Hub-and-spoke** (default) |
| A longer room, or any tablet more than about 10 m from the Hub | **Relay mesh**. Every far tablet needs another tablet within about 10 m that is closer to the Hub. |
| Tablets in separate rooms, behind walls or along a corridor | **Relay mesh**, with a tablet near each doorway or corner |

These are starting points, not guarantees. Check on site with every tablet in
its final place: fill in a test survey on each tablet and confirm it reaches
the Hub dashboard within a minute or two.

## Turning it on

In `config/clinic.json`:

```json
"mesh": {
  "enabled": true,
  "maxHops": 4,
  "relayQueueLimit": 200,
  "routeTtlSeconds": 60,
  "ignoreHubBelowRssi": null
}
```

Rebuild and reinstall **all** tablets and the Hub. A mixed fleet (some with
the mesh, some without) still works over direct links, but only mesh-enabled
tablets relay.

| Key | Meaning |
|---|---|
| `maxHops` | Tablets farther than this from the Hub don't advertise a route. Fewer hops = faster delivery; more = more reach. |
| `relayQueueLimit` | Most relayed batches one tablet holds. When full it stops collecting; nothing is lost, the sender just keeps its data longer. |
| `routeTtlSeconds` | How long a neighbour's route counts without hearing it again. Lower = faster re-routing when a tablet leaves; higher = less flapping. |
| `ignoreHubBelowRssi` | **Testing only.** Ignore the Hub's signal below this strength (dBm, e.g. `-60`), so tablets on one desk form a chain. Leave `null` in clinic. |

## How it works

**Routing.** Every node's beacon (the small Bluetooth advertisement it already
sends) carries two more bytes: `hops`, its distance to the Hub (Hub = 0), and
`via`, the neighbour it routes through. A tablet listens to its neighbours and
sets its own hops to *best neighbour + 1*. It ignores neighbours whose `via`
is itself, so two tablets never route through each other. Routes not heard
for `routeTtlSeconds` expire. This is a minimal distance-vector protocol;
see `transport/…/mesh/MeshRouting.kt`.

**Surveys flow toward the Hub.** A tablet with a route collects from any
neighbour that is farther from the Hub (higher hops, or no route) and has
pending data. It does this the same way the Hub does: connect, read, disconnect.
When the Hub, or the next relay, drains it, it hands over its own surveys
plus everything it holds for others.

**Sealed end to end.** The tablet where the patient answered seals its batch
(AES-GCM, its own nonce). Relays forward that blob byte for byte inside a
*bundle*; they never re-seal it. The Hub opens each blob and rejects any that
were altered, without losing the rest of the bundle.

**No custody transfer.** A relay holds a *copy*. The original stays on the
patient's tablet until the **Hub's** acknowledgement travels back along the
mesh. So if a relay is switched off, runs out of battery, or walks away, no
survey is lost: the original tablet is simply collected again by whoever is
in range. The price is duplicates, which the Hub drops by transaction id.

**Acks and the roster flow outward.** When the Hub acknowledges a bundle, the
relay deletes those copies and remembers the acknowledged ids for 30 minutes,
passing them to tablets farther out on its next visit. Those tablets then
delete their originals. The Hub's sealed patient list is forwarded outward the
same way, unchanged, whenever a neighbour's version differs.

```
  Hub ◀─bundle(A's blob + B's blob)── A ◀─bundle(B's blob)── B
  Hub ──ack(A's + B's ids)──────────▶ A ──ack(B's ids)─────▶ B   (B deletes its originals)
  Hub ──roster v7──────────────────▶ A ──roster v7─────────▶ B
```

## Why not Bluetooth Mesh or Nearby Connections?

- **Bluetooth SIG Mesh** is built for small sensor messages (a few bytes,
  flooded), needs provisioning, and is not exposed by Android's public API.
- **Google Nearby Connections** depends on Play services and may use Wi-Fi.
  This project is meant to work fully offline, with no Google dependency.

Store-and-forward over the existing GATT link kept the code small: about 300
lines on top of hub-and-spoke, sharing the same encryption and framing.

## Testing without tablets

The mesh logic runs in a simulator on your laptop:

```bash
./gradlew :transport:test --tests '*mesh*'
```

`transport/src/test/…/mesh/MeshSim.kt` builds a Hub and N tablets on an
in-memory radio whose range is a graph you edit while the test runs. The
tablets run the same `MeshNode` class as the app. Scenarios in
`MeshSimTest.kt`:

| Scenario | Checks |
|---|---|
| Chain (Hub–1–2–3) | Surveys from 3 hops out arrive; every tablet ends empty. |
| Roster flood | A new patient list reaches the far end. |
| Star | One relay serves four tablets out of the Hub's range. |
| Relay drops out | A relay holding a copy is switched off; the survey still arrives via another relay. |
| Partition and heal | Data waits on the tablet while cut off, then arrives exactly once. |
| Duplicates | Two relays deliver the same survey; the Hub stores it once. |
| Max hops, full queue | Limits are respected and everything still arrives. |
| Forged blob | A tampered blob is rejected; the rest of the bundle is kept. |

To add a scenario, copy one and change the `link(a, b)` calls.

## On real tablets

1. Set `"ignoreHubBelowRssi": -55` (or so) and put three tablets at
   increasing distance from the Hub. Check logcat for `relay: collected`.
2. Fill a survey on the farthest tablet; it should reach the Hub dashboard
   within a minute or two.
3. Set the value back to `null` before clinic use.

**Known limits:**

- The Hub's tablet panel only shows tablets it hears directly. A tablet
  reached through a relay may show as silent while its surveys still arrive.
- Each extra hop adds roughly one scan-and-connect cycle (seconds to tens of
  seconds), and relays use more battery, because they also scan.
- A relay revisits the same neighbour at most every 15 s
  (`PatientBleController.COLLECT_COOLDOWN_MS`).
