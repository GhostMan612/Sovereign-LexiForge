# GX-m11 — Pack 8 surfaces fit check (recorded 8 Dec 2026, C2-B10)

**Verdict: nothing in this app needs a `SurfaceView`, `TextureView`, or
Vulkan path.** This note records the check so the row is closed by evidence,
not by the absence of a finding.

## What was checked (live main `850ed573`)

- Repo-wide grep for `SurfaceView`, `TextureView`, `SurfaceHolder`,
  `GLSurfaceView`: **zero hits** in `android/` production code (the only
  hits are the words in `CONTRIBUTING.md` / handbook / triage docs).
  `Vulkan` appears exactly once in code — `GGML_VULKAN OFF` in
  `android/app/src/main/cpp/CMakeLists.txt:30`, i.e. explicitly disabled
  in the llama.cpp build, not a render path. No surface-backed view
  exists anywhere in the app.
- Every drawing surface in the app is a Compose `Canvas`:
  - Root Map (`ui/etymology/EtymologyMapScreen.kt`) — nodes, edges, era
    rings, labels via `drawText`.
  - Mind Map (`ui/mindmap/MindMapStudioScreen.kt`) — edges via `drawWithCache`
    + `withTransform`.
  - Voice Orb halo (`ui/voice/VoiceOrbHalo.kt`) — `drawWithCache`, AGSL
    shader on API 33+, radial-gradient fallback below.
- None of these draws needs what a surface buys: there is no camera
  preview, no video playback, no game loop, no sustained 60 fps
  full-screen animation, and no cross-process buffer producer. The
  Compose canvas path already carries JankStats telemetry (GX-P1) on the
  gesture paths, so frame health is measured where it matters.

## Re-check trigger

Re-open this row if any of these land: a camera or video surface, a
Filament scene (the book's Pack 6 IBL path), a Lottie/complex animation
that misses frames under JankStats, or a sustained animation loop that
the Compose canvas cannot hold at 60 fps on the Moto G.
