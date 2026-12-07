# P13 — Hilt Adoption vs Codified Manual DI (SPEC)

**Plan:** P13 (audit #3, Kotlin Android, §P13; finding k1). **Status: SPEC-ONLY —
decision-grade. No code in this PR.** The audit is explicit: "Do not start this
PR on a 'maybe'." This document is the decision spec: options, a recommendation,
and the shape of each option. The build lands only after Glenn picks one.

## 1. The situation (verified on main)

- No Hilt anywhere in the tree. Manual DI in `LexiForgeApp` is currently clean:
  every long-lived holder is constructed with the `Application`
  (`LexiconRepository(this)`, `StudioDatabase.getInstance(this)`,
  `SoundscapeManager(this)`, `MetronomeEngine`, `AndroidVoiceInputEngine(this)`,
  `AndroidVoiceOutputEngine(this, …)`, `LexiconDownloadManager(this, …)`,
  `ModelDownloadManager(this)`, `PersonaMemoryStore(this)`,
  `LocalGgufLlmProvider(context = this)`).
- `StudioDatabase.getInstance()` additionally applies
  `context.applicationContext`. The only Activity reference is a local
  `LocalContext.current as? Activity` read of a DEBUG-only intent extra
  (`MainActivity.kt`).
- No leak observed. The gap is architectural, not a defect: **nothing
  compile-time prevents a future provider from taking an Activity `Context`
  into an app-scoped holder**, so Golden Rule 5 has no enforcement mechanism.
- Adopting Hilt is also the clean path to Template 2's `@HiltWorker` for
  Kotlin P3 (WorkManager downloads). P3's own plan says: manual
  `WorkerFactory` — "Hilt is absent; do not adopt Hilt just for this."

## 2. Decisions (Glenn's call)

| Option | Shape | Cost / effect |
|--------|-------|---------------|
| **(a) Adopt Hilt** | `@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel`, `@Module`/`@Provides`/`@Binds`, `@ApplicationContext` in `@Singleton`s, replacing the manual `LexiForgeApp` singletons. | Largest-scope plan in audit #3. Value is enforcement, not a defect fix. Unblocks `@HiltWorker` for P3. Every screen re-verified on device after the swap. |
| **(b) Codify manual DI (recommended)** | Document the manual-DI rules as a convention + add a lint/arch test that enforces them. Keeps the current shape. | Cheap. Keeps the clean manual DI. Revisit (a) only if P3 needs `@HiltWorker` or a second Activity-`Context` leak appears. |

**Recommendation: (b) codify manual DI.** The audit itself says Hilt's value
here is enforcement, not a defect fix, and the manual DI is currently clean.
Paying the largest-scope refactor in the report for enforcement alone is not
justified while the shape holds; the convention + arch test buys the same
enforcement at a fraction of the cost, and the revisit trigger is explicit.

## 3. The convention (draft, for Glenn to approve under option (b))

If (b) is picked, these rules become the documented convention
(`docs/` + a code comment in `LexiForgeApp.kt`):

1. **Application context only.** Every app-scoped holder takes
   `Application` (or `context.applicationContext`), never an Activity
   `Context`. The single exception is a local `LocalContext.current as?
   Activity` read of a DEBUG-only intent extra — it must stay local, never
   stored in a holder.
2. **Singletons live in `LexiForgeApp`.** All long-lived holders are
   constructed in `LexiForgeApp` (or a factory it owns) and nowhere else.
3. **No Activity references in app-scoped holders.** No holder constructed
   with the `Application` may retain an `Activity`, `View`, or
   `LifecycleOwner` reference.
4. **Database singletons apply `applicationContext`.** `StudioDatabase`
   (and any future Room DB) applies `context.applicationContext` at the
   `getInstance` boundary, as it already does.

## 4. The enforcement (draft arch-test shape, under option (b))

- A JVM test (`ManualDiConventionTest`) that fails if any app-scoped holder
  constructor takes an `Activity`/`Context` parameter that is not
  `Application` — implemented by asserting over the holder construction
  sites in `LexiForgeApp` (or, if the builder prefers, a lint check over the
  `LexiForgeApp` file for `Activity` references outside the DEBUG-only
  extra read).
- The test is the enforcement mechanism Hilt would have provided; it must
  fail loudly on a regression, not warn.

## 5. Acceptance (if (a) is picked instead)

- Compile-time scope enforcement: an Activity `Context` into a `@Singleton`
  fails to compile.
- All existing tests green; the `@HiltWorker` path unblocked for P3.
- Hosted CI green; device smoke of every screen (Glenn-side).

## 6. What this spec does not do

- No code, no dependency, no manifest change, no CI change.
- Does not adopt Hilt, does not add the convention doc or the arch test —
  those land in the build PR after Glenn picks (a) or (b).
- Does not touch P3: P3 proceeds with a manual `WorkerFactory` either way
  until/unless (a) is picked.
