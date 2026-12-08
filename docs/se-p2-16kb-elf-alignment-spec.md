# SE-P2 — 16 KB ELF alignment: CMake flags + `readelf` gate — build spec

**Status: PARTIALLY LANDED — CMake half on `main`, CI gate half still
workflow-scoped.** The CMake half landed in commit `2b5d70f` (PR #79,
merged 6 Dec 2026): the 16 KB page-size linker flags are live at
`android/app/src/main/cpp/CMakeLists.txt:33-46` (verified on `main`
`06cd7b06`, 8 Dec 2026), and the gate script `scripts/check_16kb.py`
landed in the same PR. The load-bearing half is still open: a CI release
job (`assembleRelease` + a `readelf` gate on the assembled APK) that can
only be added from Glenn's browser — the token on this VM 403s on
`.github/workflows/*` (no `16kb`/`readelf`/`check_16kb` reference in
`.github/workflows/ci.yml`, verified 8 Dec 2026; laptop spec §10.2).
Until that gate exists, the flags are unverified on-device in CI (the
prebuilt `libc++_shared.so` cannot take the flag, so only the gate on
the assembled APK proves the outcome). §2.1's SHA pin has since
landed: PR #181 (merged 8 Dec 2026, merge commit `461298e5`) pins
`CMakeLists.txt:19` to the full SHA
`b1b770d90d94cad9e9ea5b993bdbc383a522fb28` (verified live on `main`
`850ed573`, 8 Dec 2026).

**Source:** Android security 10-pack audit 2026-12-04, SE-P2 (SE-M1, SE-m4;
T1 SE-P1). **Rank 1, time-bound: land before the 1 Feb 2027 Play block**
(Play will block installs of apps whose native libraries are not 16 KB
aligned). **Sequencing:** first, with SE-P1. No dependency on any other SE-P.

## 1. Findings (verified)

- **SE-M1 — 16 KB page alignment.** **LANDED (commit `2b5d70f`, PR #79,
  merged 6 Dec 2026).** The flags are live at
  `android/app/src/main/cpp/CMakeLists.txt:33-46` (verified on `main`
  `06cd7b06`, 8 Dec 2026): `target_link_options(lexiforge_llama PRIVATE
  "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")`, with
  the prebuilt-`.so` scope caveat recorded in the comment at lines 33-42.
  The pre-6-Dec state this bullet used to record (no flags; only `-O3 -g`
  for Debug builds plus the `FetchContent` block) no longer holds.
  `android/app/build.gradle.kts` already passes
  `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` under NDK r27
  (`27.0.12077973`) — the CMake flags are the app-side complement,
  not a replacement. What remains open is the CI `readelf` gate on the
  assembled APK (workflow-scope; see Status above) — the flags alone do
  not prove the prebuilt `libc++_shared.so` is aligned.
- **SE-m4 — llama.cpp fetched by tag, not SHA.** **LANDED (PR #181,
  merged 8 Dec 2026, merge commit `461298e5`):** `CMakeLists.txt:19`
  now pins `GIT_TAG b1b770d90d94cad9e9ea5b993bdbc383a522fb28` with
  `GIT_SHALLOW TRUE` retained (verified live on `main` `850ed573`,
  8 Dec 2026). `-DANDROID_STL=c++_shared` pulls the NDK's prebuilt
  `libc++_shared.so` into the APK; the 16 KB flag cannot be applied to it
  (prebuilt) — only the `readelf` gate on the final APK covers it.

## 2. CMake half (code — apply verbatim, then verify via §3)

### 2.1 Pin `GIT_TAG` to the full commit SHA

**LANDED (PR #181, merged 8 Dec 2026, merge commit `461298e5`):**
`CMakeLists.txt:19` pins `GIT_TAG b1b770d90d94cad9e9ea5b993bdbc383a522fb28`
with `GIT_SHALLOW TRUE` retained (verified live on `main` `850ed573`,
8 Dec 2026) — the pin as specified below.

Resolved at spec time (6 Dec 2026, GitHub API
`repos/ggml-org/llama.cpp/git/ref/tags/v1.0.0-b12359-b1b770d`) — **do not
re-guess; re-verify at apply time** in case the tag has moved since:

```
GIT_TAG b1b770d90d94cad9e9ea5b993bdbc383a522fb28
```

```cmake
FetchContent_Declare(llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        b1b770d90d94cad9e9ea5b993bdbc383a522fb28
    GIT_SHALLOW    TRUE
)
```

Verification note: a shallow fetch of a bare commit SHA depends on the
server allowing fetch-by-SHA. If configure fails on the shallow fetch,
drop `GIT_SHALLOW` (full clone of a pinned SHA is still bit-identical)
rather than reverting to the tag. Record which shape landed in the PR body.

### 2.2 Hardening + 16 KB flags (Pack 7 §7.1, with H-SE-2 / H-SE-7)

**Landed in part (commit `2b5d70f`, PR #79):** only the two 16 KB
page-size link options landed (`CMakeLists.txt:43-46`). The hardening
compile options (`-fstack-protector-strong`, `-D_FORTIFY_SOURCE=2`,
`-Werror=format-security`) and the `relro` / `now` / `noexecstack` link
options below did **not** land in #79 (verified live on `main`
`06cd7b06`, 8 Dec 2026) — they remain spec-only, for a follow-up if
Glenn wants them.

Add to `android/app/src/main/cpp/CMakeLists.txt`, on the `lexiforge_llama`
target (or as `add_compile_options` / `add_link_options` if the project
grows a second native target — keep the flags scoped to what ships):

```cmake
target_compile_options(lexiforge_llama PRIVATE
    -fstack-protector-strong
    -D_FORTIFY_SOURCE=2
    -Werror=format-security
)
target_link_options(lexiforge_llama PRIVATE
    -Wl,-z,relro
    -Wl,-z,now
    -Wl,-z,noexecstack
    -Wl,-z,max-page-size=16384
    -Wl,-z,common-page-size=16384
)
```

Corrections to the book, already recorded in the audit (do not paste the
book's text unedited):

- **H-SE-2 — NDK r28 default.** The book says r28+ defaults to 16 KB; the
  Gradle book (and GD-M1) says pass `-Wl,-z,max-page-size=16384`
  explicitly on r28 too until a `readelf` gate proves the default. This
  spec passes it explicitly on r27, and the flag stays if the NDK is ever
  bumped.
- **H-SE-7 — `-fPIE` vs `-fPIC`.** The book's CMake example passes `-fPIE`
  on a `SHARED` library target; `-fPIC` is the conventional flag for
  shared libraries. Confirm before pasting any position-independence flag
  — and note the flags above deliberately do **not** add one: llama.cpp
  already builds position-independent, and adding a redundant flag is
  churn, not hardening.

### 2.3 NDK version — do NOT bump in this change

Keep NDK r27 (`27.0.12077973`, as in `build.gradle.kts` today). The r27 +
explicit-flag vs r28 + flag choice is **D4 — Glenn's call** (standing
Gradle D2, dated 1 Feb 2027). The flag is the fix either way; the bump is
its own decision and its own PR.

## 3. CI half (Glenn's browser — token lacks workflow scope)

Extend the M18 `ci-workflow.patch` base with a release job (stacks on
GD-P1 — do not redo the M18 base; SE-P2 is the CMake half, GD-P1 the gate
half):

- Job runs `assembleRelease` and then a `readelf -lW` gate over **every**
  `.so` in the unzipped APK — not the book's `lib/arm64-v8a/*.so` glob.
  The prebuilt `libc++_shared.so` must be checked too.
- Fail on any `LOAD` segment with `p_align < 0x4000`, or on any `.so`
  missing `BIND_NOW` / `GNU_RELRO`.
- Paste the `readelf` output in the PR body when the job first goes green.

Related, not this plan: SE-P5 folds GD-P2 (the `lintVitalRelease` +
`assembleRelease` job) plus Pack 9's additions — do not build SE-P5
separately, and do not fold it into this spec.

## 4. Acceptance

- Hosted CI green on the PR head (both jobs: `etl-tests` +
  `android-unit-tests`, plus the new release job once it exists).
- `readelf` output pasted in the PR body shows every `.so` in the APK at
  `p_align >= 0x4000` with `BIND_NOW` / `GNU_RELRO` present.
- Play 16 KB pre-launch check passes.
- Minified release smoke on Moto G / BLU (Glenn-side).

## 5. Decisions this spec does NOT make

- **D4 — NDK r27 + flag vs r28 + flag.** Glenn's call; see §2.3.
- **SE-D3 — LAN Ollama shape (https-only vs pinned-local-CA).** Untouched
  by SE-P2; no interaction with the CMake flags or the gate. Decided on
  the SE-P7 thread, not here.
- **Pack 5's `finally { passphraseBytes.fill(0) }`** is a confirmed trap
  (IndiOSINT SEC-H3 — `SupportFactory` retains the passphrase; wiping the
  caller's reference keys every database) and has no place in this plan;
  it belongs to SE-P10's spec, where wipe-on-close is the rule.
- **Play Integrity + key attestation (Pack 4)** is inapplicable to this
  app and is not part of SE-P2.

## 6. Traceability

- Audit: `android-sec-10pack-audit-2026-12-04.md`, §SE-P2, §SE-M1, §SE-m4,
  §H-SE-2, §H-SE-7, §D4.
- Current state re-verified 8 Dec 2026 against main `06cd7b06`:
  `CMakeLists.txt:33-46` carries the two 16 KB page-size link options
  (landed `2b5d70f` / PR #79); the §2.2 hardening options did not land
  in #79; `build.gradle.kts` (NDK `27.0.12077973`,
  `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`); no `readelf` gate in
  `.github/workflows/ci.yml`.
- §2.1 SHA pin re-verified 8 Dec 2026 against main `850ed573`: landed
  in PR #181 (merge commit `461298e5`) — `CMakeLists.txt:19` pins the
  full SHA `b1b770d90d94cad9e9ea5b993bdbc383a522fb28`.
- Original state verified 6 Dec 2026 against main `af315c4`:
  `CMakeLists.txt` (no hardening flags, tag-pinned fetch),
  `build.gradle.kts` (NDK `27.0.12077973`,
  `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`).
- Tag SHA resolved 6 Dec 2026 via the GitHub API; re-verify at apply time.
