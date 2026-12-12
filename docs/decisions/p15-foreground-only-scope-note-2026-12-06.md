# P15 — Foreground-Only Scope Note (Mic ForegroundService decision)

**Plan:** P15 (audit #3, Kotlin Android, §P15; finding k5). **Status: SCOPE NOTE —
no code.** This one-paragraph note is the deliverable the audit specifies for
the case where the foreground-only scope stands. It closes P15 and AU-P1
together (same decision: background listening yes/no — AU-P1 D3).

## Scope note

**LexiForge is foreground-only for microphone listening: the orb listens only
while the app is in the foreground, `MainActivity.onPause` stops voice capture,
and no `microphone`-typed ForegroundService exists — so no service, no
`FOREGROUND_SERVICE_MICROPHONE` permission, and no microphone notification
channel are built, because no background-listening need is on record anywhere.**

## Notes

- This is a scope decision, not a defect: for the current foreground-only
  design no FGS is needed, and handbook Template 2 / decoder row 10 ("keep
  mic/audio alive when screen locks → typed ForegroundService") has zero
  footing in the codebase.
- If Glenn ever wants the orb to keep listening with the screen locked, the
  build shape is already specced (audit #6 §R9 fold): a typed
  `VoiceCaptureService` with `foregroundServiceType="microphone"` +
  `FOREGROUND_SERVICE_MICROPHONE` permission + `RECORD_AUDIO` granted before
  launch (API 34+ `SecurityException` guard) + `ServiceCompat.startForeground`
  within 5 s + `NotificationChannel` + `POST_NOTIFICATIONS` request. That
  build needs Glenn's explicit yes first — do not build the service on spec
  alone.
- Verification for this note: docs-only CI green. If the service is ever
  built, its acceptance is: mic capture survives screen lock with a visible
  notification; stopping from the notification stops capture; no permission
  prompt on cold launch; device test on Moto G with the screen locked.

## Ratification addendum (11 Dec 2026)

**Foreground-only is ratified.** The `MicCaptureService` built by PR #221
(C2-B09) despite this note has been removed, together with its manifest
declaration and the `FOREGROUND_SERVICE_MICROPHONE` permission. That
interlude also confirmed the note's premise in practice: `onPause` stopped
capture on backgrounding anyway (the FGS bought no background survival),
and the service leaked after every normal turn because
`tearDownRecognizer()` never stopped it. No microphone
ForegroundService, permission, or notification channel exists in the app;
voice capture lives only for a foreground turn. Building one in future
still requires Glenn's explicit yes plus the acceptance legs above.
