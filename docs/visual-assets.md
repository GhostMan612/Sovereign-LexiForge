# Visual asset pack integration

The supplied `Sovereign-LexiForge-Assets-Pack/ASSET_PACK_README.md` is implemented
on top of the existing Asset Pack 13 integration from PR #22. The unpacked
source directory and full-resolution originals are not needed to build the app.

## In the app

- **Splash:** the golden root-tree background and supplied LexiForge emblem.
  The title uses Noto Serif in the artwork's dark upper area. Short screens can
  scroll the splash content so retry/settings/download actions stay reachable.
  The existing lexicon/model readiness gate and failure recovery are preserved.
- **Loading:** the supplied orbital-ring background during the initial
  Dossier load.
- **Settings:** velvet-filigree background and **Appearance** picker.
- **Background choices:** Pure Obsidian, Obsidian Parchment, Cosmic Roots,
  Midnight Soundwave, and Velvet Filigree. Selection applies immediately and
  persists across launches; unknown saved values fall back to Pure Obsidian.
- **Typography:** Inter for body/labels, Noto Serif for Material title/headline
  roles, Noto Sans Mono for IPA/syllable/technical text.
- **Root Map:** the six supplied language-era vector crests.
- **Launcher:** adaptive standard/round icons use the supplied bitmap foreground
  and obsidian color. The old default-density vector has been removed so it
  cannot shadow the new density-qualified artwork. Legacy PNG density variants
  remain packaged, and the manifest references the distinct round resource.

The ten original font files are unchanged. Copyright notices and the full
SIL Open Font License 1.1 are packaged at
`android/app/src/main/assets/licenses/fonts-OFL-1.1.txt`, readable offline from
**Settings → Appearance → Font licenses**.

## Google Play

The store-ready files are committed at:

- `docs/play-store/play_store_icon_512x512.png`
- `docs/play-store/play_store_feature_graphic_1024x500.png`

They are not Android runtime resources. Upload them manually in Google Play
Console when publishing; the integration does not publish or upload anything.
`docs/assets-pack-13-manifest.json` records the supplied resource inventory.

## Regression checks

`AssetPackResourcesTest` validates background resources, adaptive/round launcher
wiring, absence of the shadowing vector, all ten font signatures and packaged
license notices, six vector crests, and Play Store PNG dimensions. It reads
committed files only, so CI does not require the unpacked source pack.

`BackgroundThemeSettingsTest` validates the default/fallback choices, every
picker option's persistence, and isolation from AI/model/Flow preferences and
the secret store.

Run:

```text
python -m pytest etl -q
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
