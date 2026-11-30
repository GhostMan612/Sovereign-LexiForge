> **Legacy planning document** — superseded by [03_UI_UX_AND_CANVAS_SPEC.md](03_UI_UX_AND_CANVAS_SPEC.md). Kept for historical context only.

# 04 — UI/UX Chrome, Juice & Spatial Canvas Spec

## Obsidian Ink & Living Gold Design Tokens

| Token | Hex | Semantic Meaning |
| :--- | :--- | :--- |
| `ObsidianBg` | `#0B0D12` | Primary canvas & deep background |
| `SlateSurface` | `#151923` | Elevated cards, frosted bottom pill, lyric drawer |
| `HairlineBorder` | `#2A3142` | 1dp glassmorphic card & node stroke |
| `LivingGold` | `#F2C14E` | Headwords, PIE roots, etymology lineage, active syllable pulse |
| `RhymeCyan` | `#38BDF8` | Perfect & multisyllabic rhymes |
| `SlantViolet` | `#A855F7` | Slant rhymes, assonance, AI Voice Orb aura |
| `OntologyEmerald` | `#34D399` | Synonyms, hypernyms, hyponyms |
| `DoubletCoral` | `#FB7185` | Antonyms & etymological doublets |
| `InkPrimary` | `#F3F5F9` | Primary body text (WCAG AAA on Obsidian) |
| `InkMuted` | `#94A3B8` | IPA, stress meters, era subtitles |

## The 4 Core Surfaces

1. **Word Dossier (`WordDossierScreen.kt`)**: Predictive FTS5 search + Reverse Dictionary toggle, Hero Card with tappable pulsing syllable pills + stress dots (`● ○ ◐ ○`) + Pronounce / Sound-It-Out buttons, and swipeable tabs (*Meanings*, *Rhymes*, *Ontology*, *Roots & Doublets*).
2. **Etymology Root Map (`EtymologyMapScreen.kt`)**: Infinite pan/zoom Compose `Canvas` with concentric/vertical historical era rings. Tap any ancestor node to spring-bloom its modern English cousin words (`sfx_node_bloom.ogg` pitch-shifted by depth); long-press to flick/pin into the active Mind Map.
3. **Poem & Song Mind Map (`MindMapStudioScreen.kt`)**: Freeform spatial board backed by Room (`studio.db`). Long-press any node for a **Radial Quick-Spawn Wheel** (*+ Rhymes*, *+ Synonyms*, *+ Cousins*, *+ AI Bridge*, *Speak*). Drag nodes to weave curved color-coded Bezier threads. Pull up the docked **Lyric Scratchpad** for live per-line syllable counts, rhyme-scheme color tags, and **Read Cadence** playback.
4. **Voice & AI Orb Overlay (`VoiceOrbOverlay.kt`)**: Audio-reactive glowing orb docked in the bottom thumb-zone. Streams live STT transcript, flashes tool-call activity pills, speaks the short 1–3 sentence answer, and renders tappable word chips you can drag directly onto the Mind Map.
