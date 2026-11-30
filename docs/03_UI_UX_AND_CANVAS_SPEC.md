# 03 — UI/UX Design System & Interactive Canvas Spec

## Obsidian Ink & Living Gold Tokens (`ui/theme/Theme.kt`)

| Token | Hex | Usage |
| :--- | :--- | :--- |
| `ObsidianBg` | `#0B0D12` | Primary dark studio canvas |
| `SlateSurface` | `#151923` | Elevated cards, framed canvases, bottom navigation, modal sheets |
| `HairlineBorder` | `#2A3142` | 1dp glassmorphic outlines and concentric era rings |
| `LivingGold` | `#F2C14E` | Headwords, PIE roots, etymology lineage, pulsing active syllable |
| `RhymeCyan` | `#38BDF8` | Perfect & tail rhymes, rhyme edges |
| `SlantViolet` | `#A855F7` | Slant rhymes, assonance, Voice Orb aura |
| `OntologyEmerald` | `#34D399` | Synonyms & ontological neighbors |
| `DoubletCoral` | `#FB7185` | Antonyms & etymological doublets |

## The 4 Core Surfaces

1. **Word Dossier (`WordDossierScreen.kt`)**: Debounced search bar, Explore chips on miss/empty, Hero Card with pulsing syllable pills synced to Sound-It-Out TTS, Pronounce / Sound It Out / Root Map actions, and live tabs for Meanings, Rhymes, Ontology (`SYN/ANT/HYPER/HYPO/MERO`), and Morphemes/Doublets.
2. **Etymology Root Map (`EtymologyMapScreen.kt`)**: Framed, `clipToBounds()` pan/zoom Compose `Canvas` with faint `bg_parchment_grain` texture, concentric era rings, node labels, `EraCrests` icons, and radial glow halos. Tap ancestor → bloom/collapse modern English cousins (`findRootCousins`) + spring pulse; tap English word → open Dossier; long-press → pin to Mind Map.
3. **Poem & Song Mind Map Studio (`MindMapStudioScreen.kt`)**: Framed dot-grid spatial Canvas backed by `studio.db`. Drag nodes to persist `(x, y)` coordinates, inspect curved color-coded Bezier edges, long-press for the Quick-Spawn dialog (`+ Rhymes`, `+ Synonyms`, `+ Root Cousins`, `Speak`, `Delete`), and draft in the debounced Lyric Scratchpad with live syllable count badge and **Read Cadence** playback.
4. **Voice Orb & Settings (`VoiceOrbOverlay.kt`, `SettingsSheet.kt`)**: Breathing violet/gold FAB opening live STT transcript, tool-call event pills, spoken reply, and tappable word chips. Top-right gear icon opens Settings for Lexicon Status/Download, On-Device GGUF / Optional Cloud Hybrid config, and Sound-It-Out speed.

## Chrome Restraint Rules (Product Direction)
- Keep the top chrome ultra-clean: **no SFX or Ambient toggle chips** on the main screen; keep only the subtle Settings gear icon.
- UI button/node clicks and haptics are seamless background polish (toggleable quietly inside Settings); dedicate splash/title/loading chrome to `SplashOverlay`.
