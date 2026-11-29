# Glass Launcher 2.0 â€” Migration status

_Last updated: 2026-11-29 Â· `main` (2.0 promoted from `glasslauncher-2.0-full-native`, PR #5) Â· rollback baseline
`glasslauncher-1.5-phase7-baseline` (`452320a`) Â· app version `2.0.0-dev` (versionCode 7)_

## Current status

- Glass Launcher 2.0 is promoted to `main`; `glasslauncher-1.5-phase7-baseline` remains the rollback point at pre-merge commit `452320a`.
- The physical VIP7802 A/B test is deferred for now. There is no device performance data; verification remains CI, host tests, and emulator checks.
- The full-native build uses the Kotlin `NativeHomeActivity` as its sole HOME launcher. WebView, JavaScript, HTML, and CSS assets have been removed.
- PRs #2 and #4 are included in the full-native history. PR #3's rendering changes are not included and remain separate.
## Consolidation (2026-11-13)

- New working branch `glasslauncher-2.0-consolidated`, created on GitHub from the verified head of `glasslauncher-2.0-migration`.
  Starting SHA: `3522999a54f0e4aae6d6103d22d617ab0d7d8d65` (identical to `glasslauncher-2.0-migration`, so it contains every commit
  listed below). `main` stays at the baseline `452320a` (tag `glasslauncher-1.5-phase7-baseline`). The old branch and PR #2 are unchanged.
- CI at `3522999` (Actions run 43303322890, 2026-11-12 20:44â€“20:50 UTC): all six jobs succeeded: Rust fmt/clippy/tests/parity;
  Android build + JVM/JNI tests (includes the `libglass.so` armeabi-v7a/arm64-v8a packaging check); Instrumented test (x86_64 emulator,
  API 30); Native UI prototype (emulator, TV 1080p, API 30); Baseline APK; Benchmark harness on Windows PowerShell 5.1. The `NativeUiPrototypeTest`
  timeout seen at `2f056ef` is resolved at this head.
- CI now also runs on pushes to `glasslauncher-2.0-consolidated` (`.github/workflows/ci.yml`), because this branch has no PR of its own.
- Docs reconciled against the code (labels: implemented and JVM-tested / exercised on emulator / verified on physical hardware /
  intentionally different / historical). Stale Stage 1 statements that Search and the Control Centre Search tile were toasts, or that
  no emulator had run Search, are now marked *Historical* in `PROTOTYPE.md`, `SEARCH.md` and `PARITY_CHECKLIST.md`.
- Checked by code reading at `3522999`: native Search is wired into Home (`NativeHomeActivity.openSearch`) and into the Control Centre tile;
  settings shortcuts run on the `pm` executor; UI and key sounds are opened (`openFd`) on the worker; `NativeSearchView` and
  `NativeControlCentre` draw paths allocate nothing; `NativeHomeView` builds its two gradients once (lazy, cached). Release builds
  set `nativeUiExported=false` (debug `true`); package `com.glasslauncher`, minSdk 23, targetSdk 30, versionName `2.0.0-dev`, versionCode 7.
- Still unverified: everything on the VIP7802 (owner steps below).

## This session (2026-11-12, second half)

| Commit | What |
|---|---|
| `29a521d` | Kotlin Android plugin 2.3.21 (Java/Kotlin target 17). Version `2.0.0-dev` / code 7, so 2.0 is no longer indistinguishable from 1.5 (the cause of the smoke-run mix-up) |
| `f8a6fd6`, `5cba564` | `UiRouter`: opt-in native HOME through `MainActivity`, crash fallback, Back is a no-op when native is HOME. `NativeHomeActivity` is `exported` only in debug builds (release: reachable only through `MainActivity`) |
| `3629971` | Native prototype ported from Java to Kotlin, no behaviour change; date/clock in `HomeClock` with tests |
| `fc9e953` | Control Centre: every WebView tile, spatial focus, 2 s poll only while open and resumed, resume and volume-key sync, first-open location request |
| `f09ecd7`, `6b50fa8`, `b07d3af` | Home: Recently Used (persisted), header stops, card-art fallbacks (overrides, Android icons, placeholders, initials), Tab/pointer, package-change refresh, focus restore |
| `f0708b3`, `e3786af` | Search: catalog + Rust ranking (Kotlin fallback with parity tests), debounced off-thread engine, keyboard, results, wired into Home and the CC |
| `3375ae1`, `0846876` | Edge fade (N14), dark-wallpaper fallback (T5); the fade's offscreen layer exists only while rows scroll |
| `bc948bb` | `SettingsLauncher`, `FrameLatencyProbe`, `SystemControls` migrated to Kotlin |
| `3bb357a` | Emulator test of Search, Control Centre, theme, toast and HOME routing |

Verification for the head of this session: 114 JVM tests (incl. real-JNI Rust tests and Kotlin-vs-Rust ranking parity),
Rust fmt/clippy/tests, search/snapshot/config parity, harness tests (132 parser + 46 simulated-device checks, PowerShell
7 locally; 5.1 in CI), and the TV-emulator instrumented tests. The native-UI emulator test (`NativeUiPrototypeTest`, CI job `native-ui`) did **not** pass at `2f056ef`: it hit the job's 45-minute limit (see the follow-up session below). See the PR's checks for the CI run of the latest commit.

## Follow-up session (2026-11-13)

The previous agent's local workspace could not be reached, and GitHub had nothing newer than `2f056ef`, so any unpushed work from that session is lost. This session continued from the remote branch.

| Commit | What |
|---|---|
| `1bc1bc1` | Docs update for the session above |
| `e72e5e6`, `4f46a53`, `2f71ff9`, `2f056ef` | `NativeUiPrototypeTest` fixes for the emulator; `2f056ef` starts native Home with `am start -W --activity-clear-task` and logs more diagnostics. Its `native-ui` run was cancelled at the 45-minute job limit: the test's shell reads had no timeout, so one stuck `am start -W` hung the job |
| `7f0acd9` | Bounded shell reads in `NativeUiPrototypeTest`: 60 s per command, 20 s per `am start -W` (non-fatal), 8 min per test. A stuck command now ends the test with a `[sh timed out â€¦]` log line instead of hanging CI |
| `26f8055` | Search `onDraw` no longer allocates (font metrics were re-read per bar, row and key: about 50 objects per frame). Search's settings shortcuts call `startActivity` on the `pm` executor instead of the UI thread. Navigate/click sound `openFd` moved from `onCreate` to the worker |

Harness v5.1 (`tools/bench`): native runs also report the main `com.glasslauncher` process in `memory.main_process` (never summed). It can stay cached after the router hands over to native HOME, or be relaunched by Android when a WebView-mode Glass is the default HOME, and the PSS gate should not ignore it silently.

*Historical:* CI for `7f0acd9`/`26f8055` was still running when this was written. It has since passed at `3522999` (see "Consolidation" above). Nothing in this session ran on the VIP7802.

### Rendering and threading review (code reading only; change after a device trace)

Candidates for the owner's `-Trace` run, in rough order of expected cost on the box:

1. **Search dimming layer.** While Search is open, `NativeHomeView.onDraw` wraps the whole stage in a full-screen `saveLayerAlpha`, so every frame Search redraws (caret, typing, focus animation) also pays a 1920Ã—1080 offscreen pass for Home. Option: bound the layer to the rows and their shadows, or draw the stage with per-paint alpha.
2. **Backdrop overdraw.** Every frame draws the full-screen wallpaper and then a full-screen shade (three passes during the theme crossfade). Option: bake the shade into the wallpaper bitmaps at load, keeping the blur source unshaded.
3. **Memory (PSS gate).** Both themes' wallpapers stay decoded at 1920Ã—1080 ARGB (about 16 MB), plus card art for both themes. Option: after a crossfade, keep only the current theme's full-size wallpaper.
4. **Per key press.** `moved()` allocates a `ValueAnimator` and a listener (input path, not `onDraw`). Option: reuse one animator.

Checked and fine: Home, Control Centre and icon drawing preallocate paints, paths, shaders and rects; the docks' fade layer exists only while rows scroll; art is decoded off the UI thread at display size; Control Centre system calls and polling run on its worker. UI-thread file reads left on purpose: `NativeHomeConfig.load` (`home.json`) in `onCreate` and `UiRouter.mode` in `MainActivity`. Both are small and needed before the first frame or the routing decision.

## Full-native branch (`glasslauncher-2.0-full-native`)

Goal: a fully native launcher (Kotlin UI + Rust core over JNI; no WebView, HTML, CSS, JavaScript or Node in source, build
or APK). Branched from `glasslauncher-2.0-native-audit` @ `d513e24`. Nothing has been removed yet; the WebView UI is
still the default HOME and nothing on this branch has run on the VIP7802.

- **M1** (`025a21c`): Rust golden test (`rust/glass-core/tests/golden.rs`) reads `ranking-golden.json` without Node;
  Kotlin `SearchLoneSurrogateTest` (lone-surrogate queries are ranked by Kotlin, the Rust backend is never asked).
  The push had no CI run (CI runs on `main`, `glasslauncher-2.0-consolidated`, pull requests and manual dispatch).
- **M1 review fixes** (tests and docs only, no production change):
  - `golden.rs`: the hand-written parser accepted malformed input (any byte as separator, unknown escapes, unpaired
    surrogates via an overflowing subtraction, out-of-bounds panics). Replaced with a strict RFC 8259 parser that returns
    errors (bounds, escapes, surrogate pairs, number grammar, duplicate keys, trailing data, depth limit), with its own
    accept/reject tests. Kept dependency-free so `cargo test --locked` needs no lockfile change.
  - The fixture shape is now asserted: 228 entries, 2,522 cases, max 24, short limit 5, unique ids and queries, indices
    in range and not repeated.
  - Added `tools/parity/fixtures/PROVENANCE.md`, which `golden.rs` referenced but did not exist; it states the
    fixture was captured from `registry.js` `queryJs()` while the web UI is still present.
- **CI:** results come only from the draft PR's checks for this branch; see the PR. Device verification: **not performed**.
- **M2** (native search ranking authority; start `1e7394d`): Rust is the production ranker and the Kotlin port an explicit fallback.
  - Before: `NativeHomeActivity` -> `SearchEngine(RustBackend)` -> `RustCore`; any thrown error in `rank` was swallowed into an
    empty list, a throwing `prepare` left `usingRust` stale, the fallback was silent, and a cached preparation could be reused after
    another engine replaced the process-wide native index.
  - After: same path; `SearchEngine.fallback` (`RankFallback`: `NATIVE_UNAVAILABLE`, `CATALOG_NOT_WIRE_SAFE`, `PREPARE_FAILED`,
    `SEARCH_FAILED`, `INVALID_RESULT`) and `lastRanker` make the route observable; route changes are logged once (`GlassNative`).
    Native nulls, throws, bad/duplicate/over-limit indices fall back to Kotlin for the same query (never empty, never reordered).
    Index ownership is checked under a lock, so Rust never ranks another engine's or a previous catalog. Details: `docs/nativeui/SEARCH.md`.
  - Tests: `SearchEngineRoutingTest` (routing, each fallback, invalid indices, refresh/staleness, shared-index replacement, blank and
    lone-surrogate queries, debounce, all 2,522 golden queries through the engine with Rust and with Kotlin).
  - Unchanged: WebView, HTML/CSS/JS, `MainActivity.java`, `GlassBridge.java`, default HOME, UI, golden fixture.
  - Verification: no local Rust/Gradle toolchain was available; results come only from the PR #5 checks. Device: **not performed**.
  - CI: run [43341398658](https://github.com/TristanFialko/GlassLauncher/actions/runs/43341398658) on `80de992` passed all six jobs.
- **M3** (native Search reliability and lifecycle; start `80de992`): commits `e7ed2c9` (failure contract, activation fix, tests),
  `bb1c1f3` (lifecycle tests), plus this docs commit.
  - Before: an unexpected throw while ranking was delivered as an empty list (looked like "no match"); a throw in `prepare` escaped the
    executor task and left the previous session's catalog and references; route logs included exception messages; the static index owner
    kept the last engine alive; OK on a list row while a new query was ranking launched the previous query's result.
  - After: `SearchEngine.Listener.onFailed` / `Ranker.FAILED` / `failureCount`; `prepare` never throws and clears all state on failure;
    `SearchController.failed` drives a distinct message and toast; logs are once per stage and class, class name only; weak index owner;
    stale-row activation is ignored. Debounce, limits, ranking, golden fixture, UI layout, WebView and default HOME are unchanged.
  - Tests: `SearchEngineFailureTest`, `SearchEngineLifecycleTest`, `SearchControllerTest` (M3 cases). Details: `docs/nativeui/SEARCH.md`.
  - Verification: nothing was compiled or run locally (no Gradle/Kotlin/cargo in the agent sandbox); results come only from the PR #5
    checks on the M3 head. VIP7802 device testing: **pending**.
  - M3 head `efbe882` CI: "Android build + JVM/JNI tests" **failed** (run 43347316496; the other five jobs passed). Logs were not
    readable from the agent; the likely cause is `SearchEngineLifecycleTest` expecting `onFailed` when `installedApps()` throws while
    `prepareUnchecked` still swallowed it into an empty catalog.
- **M3 follow-up** (fact policy for `SearchEngine` preparation): installed apps essential (explicit failure, retried on next open);
  aliases, extra entries and per-kind `hasSettings` optional (left out for the session, reported once under `FACTS`, exposed as
  `omittedFacts`); a `hasSettings` failure now means unavailable and is not cached (was: available, cached). `AppDiscovery` gained
  `installedAppsJsonOrThrow()` for native Search; the WebView path is unchanged. Policy table: `docs/nativeui/SEARCH.md` "Fact policy".
  Tests: `SearchEngineFactsPolicyTest`. Verification: GitHub Actions only (no local Gradle/Kotlin/cargo). Device: **pending**.
  CI: run [43399600625](https://github.com/TristanFialko/GlassLauncher/actions/runs/43399600625) on `5f26378` passed all six jobs.
- **M4** (Stage 4 of `docs/nativeui/MIGRATION_PLAN.md`; start `5f26378`): only the device-independent part is authorised. 4a
  (opt-in native HOME + crash fallback) is already implemented; its gate is the owner's VIP7802 checklist. 4b (flip the default) needs
  4a to pass plus a week of use, and 4c (remove WebView/HTML/CSS/JS) one release of 4b, so neither was started.
  - Defect fixed (`2195d8f`): native Search's facts source called `SettingsLauncher.has`, which answers `false` on a PackageManager
    error. `SearchEngine` caches a `false` as a real answer for the engine's lifetime, so the M3 fact policy (unavailable for this session
    only, asked again on the next open) never applied in production; only a not-yet-created launcher (`settings!!`) threw. Now
    `SettingsLauncher.hasOrThrow` propagates the error and the facts source lives in `NativeSearchFacts` (JVM-testable). The WebView
    path (`GlassBridge.hasSettings` -> `has`) is unchanged.
  - Tests: `NativeSearchFactsTest` (error not cached, Wi-Fi offered after reopen, real answers cached; the old lenient wiring is shown
    to hide the shortcut; installed-apps failure still fails the session), `SettingsLauncherTest`, and 4a fallback contract cases in
    `UiRouterTest` (reason text, file round trip, WebView mode unaffected by crashes, malformed crash entries, newline in the reason).
  - Verification: no local Gradle/Kotlin/cargo; results come only from the PR #5 checks
    on the M4 head (no claim is made here). Device: **pending** (4a checklist below).
  - Owner decisions still open: removal-matrix step 2 (GlassBridge Kotlin fallback: lone-surrogate queries, `PERF.core:'js'`).
- **Stage 4a readiness** (2026-11-15, start `2bb54be`):
  - Blocker fixed (found by code reading): the crash fallback only counted JVM exceptions (`:native` uncaught-exception handler). A
    signal in `libglass.so` (armeabi-v7a has never run on the box), a Rust abort or the system killing a hung process never reached
    it, so a native HOME that died that way would be relaunched by Android forever with no fallback. Now every native HOME start
    writes `files/native-start.pending` (`UiRouter.recordNativeStart`); the native UI deletes it after 5 s (`markNativeHealthy`).
    A marker still present at the next start counts as a crash (`UncleanExit`) in the same 2-in-10-min budget, and at the limit
    the native UI hands HOME straight back to `MainActivity`. A JVM crash clears the marker, so it is not counted twice. An explicit
    `--es glass.ui ...` choice clears it. The marker is a separate file, so the healthy path never rewrites `ui-mode.properties`
    across processes. The benchmark harness starts `.NativeHomeActivity` directly (not as HOME), so it is not tracked.
  - Tests: 12 new `UiRouterTest` cases, including file-level sequences on a temporary directory (crash loop without a JVM
    exception falls back on the third start, healthy starts never count, no double count, re-opt-in resets, corrupt marker).
  - Residual risk (documented): an ANR after the first 5 s is not counted. Recovery is the WebView command below.
  - `tools/metrics/loc.py`: `rust/*/tests/` now counts as test (was "other"), recorded data under `tools/*/fixtures/` is its own
    `fixture` category, `.gitignore` is tooling, and the packaged `assets/ui/README.txt` is docs. Production numbers are unchanged
    apart from this commit's Kotlin.
  - Owner procedure: `docs/nativeui/STAGE4A_DEVICE_RUNBOOK.md` (exact commands and expected results). Device: **pending**.

## Native audit branch (2026-11-13, `glasslauncher-2.0-native-audit`)

Branched from `glasslauncher-2.0-consolidated` @ `f01f4637`. PR #3 (`glasslauncher-2.0-render-opt`) is separate, not merged,
not cherry-picked and not touched here; its CI result is not device verification. Gates below are unchanged.

- **Measured code split** (`python3 tools/metrics/loc.py`, production only): Kotlin 62.7 %, JavaScript 17.6 %, Rust 8.5 %,
  Java 5.7 %, CSS 3.4 %, HTML 0.8 % of 5957 code lines; all WebView assets (HTML/CSS/JS) 21.8 %. The "~45 % JS" figure is
  not what the tree shows. Method and full tables: `docs/nativeui/WEBVIEW_INVENTORY.md`.
- **WebView/JS inventory** (every `android.webkit` use, bridge method â†’ JS caller â†’ native equivalent, asset by asset):
  `docs/nativeui/WEBVIEW_INVENTORY.md`. **Removal matrix** (gap, contract, tests, whether it blocks 4c):
  `docs/nativeui/WEBVIEW_REMOVAL_MATRIX.md`.
- **Frozen JS ranking reference** (tests only, no production change): `tools/parity/fixtures/ranking-golden.json` is
  `registry.js` `queryJs()` on the parity fixture box (228 entries, 2522 queries, max 24 and 5), generated by
  `node tools/parity/ranking-golden.js --write`. CI (`rust` job) checks that registry.js still reproduces it and that Rust
  (`glass-cli`) matches it; `SearchRankingGoldenTest` checks the Kotlin fallback (no native library needed), the Kotlin catalog
  + ranking path, and Rust over JNI when built. This keeps a JS-derived ranking reference after Stage 4c deletes registry.js.
- **CI fix:** the parity steps piped into `tee` under GitHub's default `bash -e` (no `pipefail`), so a failing parity script
  could not fail the job. Those steps now use `shell: bash` (`-eo pipefail`).
- Locally observed only: `node tools/parity/ranking-golden.js` passes against the current registry.js (node 24). Kotlin, Rust and
  Android results come from this branch's PR checks only; see the PR for the run.

## Language and process layout

| Layer | Language | Files |
|---|---|---|
| Native UI (production candidate) | Kotlin | `app/src/main/kotlin/com/glasslauncher/*` â€” `NativeHomeActivity`, `NativeHomeView`, `NativeControlCentre`, `ControlCentreController/Logic`, `NativeSearchView`, `Search*`, `HomeLogic`, `HomeClock`, `NativeArt`, `NativeIcons`, `SvgIcons`, `UiRouter` |
| Android platform glue | Kotlin | `SettingsLauncher`, `SystemControls`, `FrameLatencyProbe` |
| Android platform glue | Java (kept) | `AppDiscovery` (shared by both UIs, icon serving for the WebView), `RustCore` (JNI symbol names/static loader; stable, tested) |
| WebView UI (fallback, to be removed) | Java + JS/HTML/CSS | `MainActivity` (also the HOME router), `GlassBridge`, `assets/index.html`, `assets/js/*`, `assets/css/*`, `assets/apps.js` |
| Core logic | Rust | `rust/glass-core` (search normalise/score/rank, snapshot preparation), `rust/glass-jni`, `rust/glass-cli` |

## Rust migration matrix

| Subsystem | Language now | Rust responsibility | Why / why not | Parity tests | Measured impact |
|---|---|---|---|---|---|
| Search normalisation, scoring, ranking, index | **Rust** (Kotlin fallback; JS fallback in the WebView UI) | all of it | pure, per keystroke | `search-parity.js` 8,832 rankings; emulator 1,668 queries; Rust unit; `SearchRankingParityTest` (Kotlin fallback == Rust) | emulator: âˆ’22â€¦33 % per query via bridge |
| Search snapshot preparation (registry rules) | **Rust** | show flag, Glass itself, hidden vendor prefixes, `available`, `supersededBy`, ordering, index | pure rules over plain data | `snapshot-parity.js` 8 cases; `SearchCatalogFixtureTest` (Kotlin catalog â†’ Rust == pre-migration `entries()`) | no measurable end-to-end gain (host ~249 â†’ ~217 Âµs); kept for one implementation of the rules |
| Native Search catalog gathering | Kotlin | none | Android facts (installed apps, settings availability) | fixture test above | â€” |
| Configured-card resolution | Kotlin (`NativeHomeConfig.resolve`) | none | ~10 cards once per load; a JNI hop costs more than it saves | `NativeHomeConfigTest` | not worth porting |
| Control Centre texts/focus tables | Kotlin (`ControlCentreLogic`) | none | trivial, UI-coupled | `ControlCentreLogicTest` | â€” |
| Recently Used, header/Tab rules | Kotlin (`HomeLogic`) | none | trivial | `HomeLogicTest` | â€” |
| App discovery, icons, settings, Wi-Fi/BT/volume | Java/Kotlin | none | Android APIs | emulator tests | discovery âˆ’76â€¦79 % (Java change) |

Audit result: no remaining pure, CPU-heavy logic justifies more Rust. The native UI removes the per-session JSâ†’Rust
bridge; Rust is called directly from Kotlin on a worker thread (`SearchEngine`). ABI: `armeabi-v7a` and `arm64-v8a`
(`libglass.so` in every Rust-enabled APK; CI checks both are packaged). JNI errors return null and fall back; panics are
caught at the JNI boundary (`glass-jni`).

## WebView / HTML / CSS / JS dependency inventory (for Stage 4 removal)

| Item | Class | Removal |
|---|---|---|
| `MainActivity` WebView setup, `BACK_JS`, `glassResume`/`glassVolumeSync` calls | production runtime (fallback UI) | Stage 4; keep `MainActivity` as the HOME entry that hosts/forwards to the native UI |
| `GlassBridge.java` (`@JavascriptInterface`) | production runtime | Stage 4 |
| `AppDiscovery.iconResponse` (`WebResourceResponse`) | production runtime | Stage 4 (native uses `iconPng`) |
| `assets/index.html`, `assets/js/*`, `assets/css/*`, `assets/apps.js` (18 APK entries) | production runtime | Stage 4; `apps.js` values already live in `assets/nativeui/home.json` (drift check in CI) |
| JS ranking fallback in `registry.js` | production runtime | Stage 4 (Kotlin fallback replaces it; frozen reference: `tools/parity/fixtures/ranking-golden.json`) |
| `app/src/main/assets_baseline`, `assets_phase1..3` | not packaged (not a source set) | historical reference; may be moved to `docs/` |
| `tools/parity/*.js`, fixtures | dev tooling / CI | keep (they become fixture-only once `registry.js` is gone) |
| `GlassEndToEndTest` (WebViewâ†”bridgeâ†”Rust) | test | remove with the WebView |
| `FrameLatencyProbe` `ui=webview` label, harness `-Activity .MainActivity` | tooling | keep until the A/B is finished |

## Performance (emulator/host unless stated â€” not hardware claims)

| Metric | Baseline | Current | Notes |
|---|---:|---:|---|
| Search per query (via bridge) | 184â€“325 Âµs | 123â€“254 Âµs | âˆ’22â€¦33 %, emulator, WebView UI |
| App discovery | 14.9â€“57.1 ms | 3.4â€“12.2 ms | âˆ’76â€¦79 %, emulator |
| 13 first-time icons, JS block | 55.1 ms | 0.7 ms | emulator, WebView UI |
| Background polling / 10 s | 5 calls | 0 | emulator |
| Native D-pad keyâ†’frame | â€” | 43â€“104 ms (earlier prototype) | software GPU; says nothing about the box |
| Cold/warm start, CPU, PSS, frame pacing on the VIP7802 | â€” | â€” | **no 2.0 device data yet** |

Native UI performance design (to be confirmed with device traces, not assumed): UI thread does keys and drawing only;
config, image decoding/scaling, wallpaper blur, package queries, icons, sounds and search run on worker executors; no
allocation in `onDraw`; artwork decoded once at display size; no live blur (pre-blurred wallpaper); the only
`saveLayer`s are the 450 ms row scroll through the fade band and Search's dimming.

## Owner smoke run (harness v4, earlier today): what it showed
It did **not** measure Glass 2.0: `primaryCpuAbi=null` (no `libglass.so`), so it was the 1.5 baseline or a Rust-disabled
build; both then reported `versionName 1.5`. None of its numbers are attributed to 2.0. It did validate the harness on
the box (3/3 warm samples valid, renderer attribution, background CPU). Harness v5 adds build identity (signing digest,
APK SHA-256, native-library presence), a discarded warm-up launch, per-sample rejection reasons, no fake percentiles for
empty histograms, and exact-package renderer matching. Its tests pass locally under PowerShell 7 (132 + 46) and in CI
under Windows PowerShell 5.1.

## Rollback
- Native UI â†’ WebView UI on the box: `adb shell am start -W --activity-clear-task -n com.glasslauncher/.MainActivity --es glass.ui webview` (also automatic after 2 native crashes in 10 min).
- Source: `git checkout glasslauncher-1.5-phase7-baseline`; APK: CI artifact `glasslauncher-baseline-1.5-debug-apk`. 2.0 is versionCode 7 and 1.5 is 6, so going back needs `adb install -r -d` (debug APKs) or `adb uninstall com.glasslauncher` first (clears Glass's settings).
- Partial: `-Pglass.rust=false` (no native library; search uses the Kotlin/JS fallbacks), `PERF.core:'js'` in `apps.js`.

## Deferred: physical VIP7802 validation

The physical VIP7802 A/B test is deferred for now. No device performance results are available. When resumed, use `docs/nativeui/STAGE4A_DEVICE_RUNBOOK.md`.

## Next engineering actions
Proceed with the UI redesign and app-list changes on `main`. Revisit physical VIP7802 validation when it is no longer deferred.

### Rendering changes from that review (branch `glasslauncher-2.0-render-opt`, not on a device yet)

All four candidates above are implemented on `glasslauncher-2.0-render-opt` (draft PR into `glasslauncher-2.0-consolidated`). They were written by code reading in a sandbox with no Gradle, Kotlin compiler or emulator, so **CI is the first compile**. They need the owner's `-Trace` run and the A/B/PSS bench before merging.

| Item | Change | Files |
|---|---|---|
| 1. Search dimming layer | The full-screen `saveLayerAlpha` is gone. `drawRowsMasked(c, alpha)` uses one layer for both the Search dimming and the scroll fade mask, limited to what the rows paint (60 px halo above; the baked dock shadow, 124 px, below), and only while the rows are dimmed or reach a fade band. At rest with Search closed there is still no layer. | `NativeHomeView` |
| 2. Backdrop overdraw | The home shade (`#bg::after`) is baked into each full-size wallpaper once (`NativeArt.shaded`), after the blurred glass backdrop is made from the unshaded image. `drawBackdrop` draws the shade only over the bare base colour (no wallpaper yet, or a failed decode). Source-over is affine in the destination, so the crossfade gives the same pixels as before. | `NativeArt`, `NativeHomeView`, `NativeHomeActivity` |
| 3. Memory (PSS gate) | Only the on-screen theme keeps its full-size wallpaper (about 8 MB at 1920x1080 instead of 16 MB). The other theme's wallpaper is decoded only to make its 240x135 blur, then recycled. A theme flip asks the activity (`Host.wallpaperNeeded`) to decode it on the worker, and the 700 ms crossfade starts when it arrives (`wallpaperLoaded`). After the crossfade settles, the hidden wallpaper is dropped (never `recycle()`d, since display lists may still hold it). Both blurred backdrops and both themes' card art stay loaded, so Search, Control Centre and the cards never wait. | `NativeHomeView`, `NativeHomeActivity` |
| 4. Per key press | `anim()` reuses each slot's `ValueAnimator` (`setFloatValues` + `start`) and every caller passes a preallocated `Setter`, so `moved()`, Control Centre, Search and toast animations no longer allocate an animator, value holder, listener and lambda per press. The interpolator is set explicitly (`ACCEL_DECEL`, ValueAnimator's default) because a reused animator keeps the previous one. | `NativeHomeView`, `NativeControlCentre` |

Smaller fixes in the same change:

- The bottom dock shadow was clipped at +60 px while the rows scrolled through the fade band (the layer used the 60 px halo, but the baked shadow reaches 124 px below the dock). The layer now covers it, so the shadow fades instead of being cut.
- The theme crossfade could stop a hair short of 1 (float lerp), leaving the dark wallpaper drawn at alpha 254 over the light one for good. Its end now snaps to the target, which also lets the hidden wallpaper be dropped.
- `loadAssets` takes the theme from `onCreate` instead of reading `view.dark` on the worker thread.

Trade-offs and what to check on the box:

- **Theme flip latency:** a manual flip (Control Centre > Appearance, Search theme toggle, or the day/night change) now waits for one 1920x1080 JPEG decode before the crossfade starts. Expected about 100-300 ms on the VIP7802; look for the `Glass:nativeWallpaper` section in the `-Trace` run. If it feels slow, keep both wallpapers again (revert item 3 only) and accept the extra 8 MB.
- **Frames with Search open:** `Glass:nativeDraw` should get cheaper while typing in Search; compare against `glasslauncher-2.0-consolidated` in the same harness run.
- **PSS:** the native process should be about 8 MB smaller from startup on, since the second theme's full-size wallpaper is no longer kept.
- `NativeUiPrototypeTest`'s Appearance check sleeps 800 ms after the toggle; the decode makes the crossfade start later, but any change in the backdrop still counts as a difference.

