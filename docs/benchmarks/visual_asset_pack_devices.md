# Visual asset pack: cancellation stability and device verification

- Date: 2026-12-05
- Branch: `feat/visual-asset-pack`
- Base: `main` at `269d193`
- Implementation: `d4f84bd`; cancellation-test stabilization: `a8e187a`

## Automated checks

| Check | Result |
| --- | --- |
| `python -m pytest etl -q` | 50 passed |
| JDK 17 `:app:testDebugUnitTest :app:assembleDebug --no-daemon` | Successful |
| Android JUnit XML totals | 249 tests, zero failures/errors, one existing gated cloud test skipped |
| Visual-resource and background-preference regression tests | 10 passed |
| Targeted HTTP-provider test class stability | Three successful runs, 3 tests each |
| Cancellation negative control | Removing the production cancel hook caused the test to fail as intended |

On this Windows machine the user-level Gradle configuration overrides
`JAVA_HOME`, so validation explicitly selected JDK 17 without changing global
settings:

```powershell
$env:JAVA_HOME='C:\Users\612co\.gradle\jdks\eclipse_adoptium-17-amd64-windows.2'
.\gradlew.bat "-Dorg.gradle.java.home=$env:JAVA_HOME" :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

No workflows, security files, dependencies, or production HTTP-provider code
were changed.

## HTTP-cancellation fix

The reviewer reproduced the Windows failure: OkHttp delivered
`java.net.SocketException: Socket closed`, not an exception whose English
message contained `Canceled`. The production cancellation hook already worked.

`OpenAiCompatibleLlmProviderTest` now:

1. Waits for the actual request and holds the response behind a gate, rather
   than polling or racing fixed two-second delays.
2. Requires the request to be an in-flight POST to `/v1/chat/completions`.
3. Verifies `canceled`, `isCanceled()`, and `callFailed` on the **same OkHttp
   Call** after cancelling the coroutine.
4. Requires the coroutine to terminate with `CancellationException`.
5. Releases the response gate and cleans up the client on every exit.

The negative control temporarily omitted `invokeOnCancellation { call.cancel() }`.
The test then failed waiting for the call-cancellation signal. Production code
was restored byte-for-byte before final validation. No test was disabled or
quarantined, and no network exception was broadly accepted as success.

Phoenix was not available in the session's agent/model catalog; the user
approved the available general-purpose review agent instead.

## Installed APK

Both phones were updated with `adb install -r`, without clearing app data.
The installed `base.apk` on each phone independently matched the local APK:

```text
SHA-256: 6ca0e81281d0c4e76b22b2810734d3742df5784c3f5c95740637822f3eef89a0
Size:    29,200,017 bytes
```

| Visual check | Moto G 2025 (`ZT4222BMWN`) | BLU B160V (`7040016025040287`) |
| --- | --- | --- |
| Updated adaptive icon / supplied emblem | Verified | Verified |
| Golden tree splash with serif title in dark headroom | Verified | Verified |
| Velvet-filigree Settings background | Verified | Verified |
| Appearance picker and selected Obsidian Parchment option | Verified | Verified |
| Parchment applied live behind Dossier | Verified | Verified |
| Inter body, serif dialog title, monospaced IPA/syllables | Verified | Verified |
| Offline font-license viewer opens and scrolls | Verified | Verified |
| Parchment preference read back after force-stop | `OBSIDIAN_PARCHMENT` | `OBSIDIAN_PARCHMENT` |

SHA-256 checks of all installed model and persona files were identical before
and after installation/theme verification. The pre-existing engine mode,
Flow pattern, and speech-rate preferences were unchanged. No inference,
model download, cloud request, or database replacement was performed.

## Known device limitation — deliberately outside this PR

**Both phones' platform SQLite reports `no such module: fts5` during the
existing strict lexicon readiness check**, while compiling:

```sql
SELECT COUNT(*) FROM lexicon_fts
```

The system splash releases to the custom splash failure/recovery UI, which
renders the new artwork correctly. For visual verification the built-in
**Continue anyway** action was used, then Dossier/Settings/theme/license
checks were performed normally.

The user explicitly chose to keep the visual-assets PR focused and document
this separate SQLite compatibility issue rather than change the database
layer in this PR. Green JVM/CI checks must **not** be read as proof that the
device's FTS5 readiness issue is fixed. The splash screenshots intentionally
include the real error/recovery state.

## Fresh device screenshots

| State | Moto | BLU |
| --- | --- | --- |
| New splash and existing FTS5 recovery | [Splash](../screenshots/visual_assets_splash_moto.png) | [Splash](../screenshots/visual_assets_splash_blu.png) |
| Appearance picker / Settings chrome | [Picker](../screenshots/visual_assets_picker_moto.png) | [Picker](../screenshots/visual_assets_picker_blu.png) |
| Parchment applied live | [Dossier](../screenshots/visual_assets_parchment_moto.png) | [Dossier](../screenshots/visual_assets_parchment_blu.png) |
| Bundled font notices and OFL viewer | [Licenses](../screenshots/visual_assets_licenses_moto.png) | [Licenses](../screenshots/visual_assets_licenses_blu.png) |
