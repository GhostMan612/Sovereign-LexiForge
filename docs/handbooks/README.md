# Local AI Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `local_ai_complete_masterbook_3_ib7k.pdf` — Local AI Complete 10-Pack Masterbook, all 10 packs, 24 pp. Packs 1–3 reproduced VERBATIM (same sections, numbers, examples; only visible change is a "KV Cache Preservation Rule" callout on Pack 3 p.1). All four 4-pack errors carried over unchanged: Ollama 11434 in the chooser, "nomic (384d)", "pin n_threads to your 4 performance cores", 3B "mobile sweet spot". Packs 4–9 NEW (2 pp each): 4 KV-Prefix Caching & Sessions; 5 Android NDK llama.cpp (atomic abort, single-slot JNI Mutex, onTrimMemory(), 16 KB ELF); 6 Structured Output & Speculative Decode; 7 Embeddings, VLMs & Rerankers; 8 Model Delivery & SHA-256 (Range resume, .part, atomic rename, 1.5x free-space check); 9 Benchmarking & CI (llama-bench -r 3 -o json, VmHWM, zero-GPU SHA-pinned CI gate). Pack 10 revised gallery: 4 blueprints rewritten; 18-row strict-superset decoder — all 10 original rows preserved + 8 new, no regression; tier chooser unchanged; 2 new templates (hardened Android JNI engine; hostile read-only audit).

Fit here: Pack 5 (Android NDK llama.cpp — K3 fix shape with Pack 8), Pack 8 (Model Delivery & SHA-256 — LexiForge ModelDownloadManager.kt:44 says a left-behind .tmp "is never resumable" — no Range resume, no visible SHA-256 gate, free-space rule sizeMb + 250 MB vs Pack 8's 1.5x), Pack 9 (benchmarking), Pack 4 (KV caching — LexiForge's GGUF engine). Pack 10 Template 1 is the engine work order.

Corrections: Pack 5 is wrong for Glenn's phone twice ("1B–4B on mid-range phones" + "n_threads typically 2–4": Dimensity 6300 has exactly 2 performance cores — 2× A76 + 6× A55 — so n_threads = 2; and Pack 5's "<1.2 GB peak RSS for 1B–3B" contradicts Pack 1's own 2.2 GB figure for 3B — the <1.2 GB budget only works for ~1.5B). Pack 8 is missing in LexiForge (the Tagger already built it — WhisperModel.isReady() SHA-256 + .part + installVerifiedPart). Pack 2 still shows 11434; 11450 wins (Pack 7 gets the port right). Pack 6 is GPU-shaped and one generation behind (example model qwen3:8b, not Qwen3.5; Latitude is CPU-only, -ngl 0).

Decisions for Glenn: D5 LexiForge downloader Pack 8 adoption (K3); D6 Pack 10 Template 1 as the LexiForge/Tagger engine work order; D10 llama-bench acceptance run on Moto G + Latitude (still unrun).

Working notes (tuned to this repo): `~/workspace/research_notes/local-ai-master-handbook-notes.md` (580 → 1,509 lines) on Phoenix's side.
