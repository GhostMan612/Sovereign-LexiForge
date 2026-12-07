# AU-P1 / P15 decision: foreground-only voice — no background listening

Status: **recommendation adopted as written, awaiting Glenn's ratification.**
No code in this PR — the scope note is the deliverable.

## The scope note

LexiForge's voice orb is foreground-only by design: screen-off / background
listening is intentionally unsupported, and `MainActivity.onPause()` stopping
voice (mic, TTS, metronome) is the design, not a gap. There is no microphone
ForegroundService, and none is to be built on spec alone.

## Source and consequences

- Source: audio audit #8, §AU-P1 (decision spec, D3) and Kotlin audit #3,
  §P15 (mic ForegroundService, only if background listening is wanted).
  Both plans specify the same deliverable — this one-paragraph scope note —
  and the re-verification queue records the recommendation as option (a),
  foreground-only, on the grounds that no background-listening need is on
  record anywhere. Adopted as written.
- Closes the decision half of AU-M1 (no mic FGS: background listening
  impossible by design) and P15.
- Blocks: AU-P10 (mic ForegroundService) and AU-P11 (native capture path)
  both require background = yes, which this decision declines; they stay
  unbuilt unless Glenn revisits this note. AU-P11 additionally depends on
  the ASR-consumer decision (MM-P7), which is itself still open.
- What does NOT change: foreground voice behaviour is untouched; the
  `onPause` stop is already the shipped behaviour, confirmed in code
  (`MainActivity.onPause` stops voice) and in the manifest (no service).

## If Glenn disagrees

If Glenn later wants background listening, this note is superseded by a new
decision record, and AU-P10's device leg — whether the system
`SpeechRecognizer` keeps listening from a `microphone`-typed FGS with the
screen locked on the Moto G — becomes the explicit acceptance item for
that build.
