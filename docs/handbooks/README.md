# Multimedia Tagging, Android MediaStore, FFmpeg & On-Device Speech / Whisper Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `multimedia_mediastore_ffmpeg_whisper_complete_masterbook_6_g07d.pdf` — Multimedia Tagging, Android MediaStore, FFmpeg & On-Device Speech / Whisper — Complete 10-Pack Masterbook, all 10 packs, 12 pp. Packs: 1 Audio Tag Formats; 2 EXIF, XMP & Privacy; 3 Scoped Storage & MediaStore; 4 Thumbnail Resilience; 5 FFmpeg & ffprobe LGPL; 6 On-Device Whisper & VAD; 7 Cancellation & Delivery; 8 Art, LUFS & Batch Safety; 9 Golden Fixtures & CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, 10 Golden Rules).

Fit here: narrow but real. LexiForge has still zero AudioRecord and zero mic foreground service (re-confirmed 5 Dec) — platform STT only, no mic FGS — so Packs 6–7 do not apply to shipped code. The LexiForge-relevant delivery spec is the Local AI book's Pack 8 downloader (Range resume + SHA-256 + 1.5x free-space check); this book's Pack 7 StatFs 2x check competes with it (E3 — Glenn's call, D5). Pack 9's synthetic-fixture pattern is the adjacent fit for the ETL. The book's Pack 4 thumbnail work order is Tagger B2's fix, not a LexiForge item.

Corrections: E1 — Golden Rule 10 is mis-numbered "0." in the book. E2 — NDK floor r28+ here vs r27+ in the audio book; cite the 16 KB flag (`-Wl,-z,max-page-size=16384`), not the version. E3 — StatFs disk check 2x here vs 1.5x in the Local AI book (for LexiForge's PRO model the gap is larger than the Tagger's 282 vs 212 MB). E4 — `detectPerformanceCoreCount()` is not a real Android API (pseudo-code; read /sys cpu topology, or hardcode 2 for the Dimensity 6300 — which is what LA-P1 does). E6 — the book's Q5_1 ~60 MB model pick is unverified against the FFmpegKit `whisper` filter. C-M7 — LexiForge: still zero AudioRecord, zero mic FGS.

Decisions for Glenn: D5 disk-space rule 2x (this book) vs 1.5x (Local AI Pack 8) — recommend 2x, fails safe; D6 FFmpegKit build policy per repo — Tagger = GPL build, all other apps = LGPL build (record as a standing rule).

Working notes (tuned to this repo): `~/workspace/research_notes/multimedia-mediastore-ffmpeg-whisper-master-handbook-notes.md` on Phoenix's side.
