# Root sync and accordion Mind Map verification

- Date: 2026-12-04
- Branch: `feat/accordion-mindmap-and-root-sync`
- Base: `main` at `ae61e60` (includes merged persona PR #6).

## Automated checks

| Check | Result |
| --- | --- |
| `python -m pytest etl -q` | 33 passed |
| `gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon` (JDK 17) | Successful |
| Android JUnit XML totals | 155 tests, zero failures/errors, one gated cloud test skipped |
| New JVM coverage | 6 EtymologyViewModel tests and 8 StudioViewModel tests |

The tests cover empty cold start, asynchronous Dossier Word of the Day binding,
later lemma changes, explicit/voice overrides, cancellation and stale lineage
clearing, one-open-node expansion, background collapse, direct dispatch of all
three `QuickSpawnAction` values without modal state, invalid targets, movement
persistence, and local/external deletion.

Debug APK SHA-256:

```text
3155ea978bea580250b2441c65a5bb091d5860ead8e6462658f6160710d165bc
```

No workflows, security files, dependencies, database schema, or native runtime
were changed.

## Physical devices

Both devices were updated using `adb install -r`, without clearing app data or
changing model files, persona files, lyrics, BPM, or Flow targets.
Each installed `base.apk` independently hashed to the APK SHA-256 above.
No `AndroidRuntime` errors were recorded for either QA app process.

| Check | Moto G 2025 (`ZT4222BMWN`) | BLU B160V (`7040016025040287`) |
| --- | --- | --- |
| Cold-start Dossier Word of the Day | `sale` (installed larger lexicon) | `light` (seed lexicon) |
| Bottom-navigation Root Map without pressing the Dossier Root Map button | `sale` | `light` |
| Selecting `cordial` in Dossier then opening Roots via bottom navigation | Roots updates to `cordial` | Roots updates to `cordial` |
| Closed chamfered badge, `+` tap, inline vertical card with five actions | Pass | Pass |
| Switch between expanded nodes; only one action list visible | Pass | Pass |
| Tap empty board to collapse | Pass | Pass |
| Short drag of expanded and collapsed nodes | Pass | Pass |
| Coordinates retained after force-stop/relaunch | Pass | Pass |
| Background pan and two-pointer pinch out/in | Pass | Pass |
| Rhymes button, without dialog | 6 nodes/edges added | 4 nodes/edges added |
| Synonyms button, without dialog | 6 nodes/edges added | No indexed matches for `light` |
| Cousins button, without dialog | No additional nodes for `light` | No additional nodes for `light` |
| Speak button | Dispatched inline, no modal | Dispatched inline, no modal |
| Delete seed button | Seed and its 12 edges removed | Seed and its 4 edges removed |
| Shared Dossier, Root detail/ancestor, Pocket & Flow, Mind & Soul accordions | Pass | Pass |

Root Map and Voice Orb explicit navigation callbacks still call `load(word)`.
The active-word synchronizer only reacts to a changed, nonblank Dossier lemma;
repeated emissions do not undo an explicit override. Voice `open_word` override
behavior is covered by JVM tests; live GGUF tool navigation was not repeated in
this UI-focused pass.

### Drag persistence evidence

The QA `light` seed started at `(360, 440)` on both phones. Read-only snapshots
of `studio.db` showed these persisted board coordinates:

| Gesture | Moto | BLU |
| --- | --- | --- |
| Expanded-card drag | `(689.79, 262.96)` | `(673.51, 271.69)` |
| Subsequent closed-card drag | `(452.19, 167.57)` | `(472.38, 180.41)` |

After restarting the process, the badge appeared at the corresponding default
pan/zoom anchor. Background pan/pinch changed the visible anchor, not those
stored coordinates. Two-pointer gestures were injected with a temporary
UI Automator harness outside the repository; node drags used ordinary short
ADB swipes, not long presses.

All QA-created nodes were subsequently removed through the inline Delete
button (including the remaining spawned nodes). Final read-only database
snapshots matched the original node/edge contents: BLU remained empty; Moto's
pre-existing `aranzada` node, including its original coordinates, was preserved.
Temporary device-side automation jars/dumps were removed.

## Shared-card audit

`ui/components/ExpandableSectionCard.kt` provides the common `+`/`−` header,
expanded/collapsed accessibility state, saved expansion state, and
`AnimatedVisibility`. It is used by:

- Dossier: Etymology, Meanings, Morphemes, Doublets, Rhymes, Ontology; Listen
  remains an independent header action.
- Root Map: selected-node detail and each ancestor detail card.
- Mind Map: Pocket & Flow.
- Settings: Mind & Soul, initially collapsed; editor drafts and Save/Reset
  behavior are unchanged.

Studio node cards use the same indicators and animated disclosure, with a
chamfered border keyed to `nodeType`, direct action buttons, and a half-slop
`detectDragGestures` handler on the whole card. Curved, type-colored Bezier
edges remain on the Canvas below the cards. Card labels stay readable while
pinch zoom changes their board anchors; existing saved positions are not
automatically rearranged.

## Fresh screenshots

| State | Moto | BLU |
| --- | --- | --- |
| Cold-start Dossier | [Word of the Day](../screenshots/root_sync_wotd_dossier_moto.png) | [Word of the Day](../screenshots/root_sync_wotd_dossier_blu.png) |
| Cold-start Roots | [Root Map](../screenshots/root_sync_wotd_roots_moto.png) | [Root Map](../screenshots/root_sync_wotd_roots_blu.png) |
| Closed node | [Pill](../screenshots/mindmap_pill_moto.png) | [Pill](../screenshots/mindmap_pill_blu.png) |
| Expanded node | [Card](../screenshots/mindmap_expanded_moto.png) | [Card](../screenshots/mindmap_expanded_blu.png) |
| Dragged expanded node | [Drag](../screenshots/mindmap_drag_moto.png) | [Drag](../screenshots/mindmap_drag_blu.png) |
| Inline spawn and colored edges | [Branches](../screenshots/mindmap_edges_moto.png) | [Branches](../screenshots/mindmap_edges_blu.png) |
| Root detail and ancestors | [Accordions](../screenshots/root_accordions_moto.png) | [Accordions](../screenshots/root_accordions_blu.png) |
| Settings Mind & Soul | [Expanded](../screenshots/shared_accordion_settings_moto.png) | [Expanded](../screenshots/shared_accordion_settings_blu.png) |
