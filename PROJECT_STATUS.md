# Project status — VOLT AutoScan 3.0.1 “Royal Obsidian”

Updated: 2026-12-20

> **Branch/release state:** 3.0.1 “Royal Obsidian” is committed on
> `feature/vehicle-catalog-smart-diagnostics`, tagged `v3.0.1` and published as GitHub Release
> `v3.0.1` with the signed APK. `main` still holds released 2.0.0 (`9da4b22`, tag `v2.0.0`);
> `v3.0.0` remains published as a historical release (its tag tree is missing `BackupBase64.kt`).
> Local signed APK: `~/storage/downloads/VOLT-AutoScan-v3.0.1-release.apk` (also
> `/storage/emulated/0/Apk/Volt/`). Final on-device UI and physical hardware validation remain
> pending user testing.

## Current version and toolchain

| Item | Value |
| --- | --- |
| `versionName` / `versionCode` | `3.0.1` / `5` (debug suffix `-debug`, application ID `com.volt.autoscan.debug`) |
| `minSdk` | 24 (Android 7.0) in `:app`, `:core-obd`, `:core-data` and `:core-fuel` consumers |
| `compileSdk` / `targetSdk` | 36 / 36 with `android.suppressUnsupportedCompileSdk=36` (AGP 8.7.3, Gradle wrapper 8.9, Kotlin 2.0.21, JDK 17) |
| API 36/37 | API 36 compile/target; API 37 `ACCESS_LOCAL_NETWORK` helper/declaration exists conservatively. API 36/37 runtime behaviour is **not verified** on device. |
| Backups | `BackupCodec.SCHEMA_VERSION` remains `2`; v3+ fields are additive optional |
| Room database | Schema v4; committed `1.json`–`4.json`; in-place migrations v1→v2→v3→v4 |

## Implemented in 3.0.1

- **Self-contained release source:** `.gitignore` ignores only root `/backup/`, so
  `core-data/.../data/backup/BackupBase64.kt` is tracked and clean builds work from the tag.
- **Identity safety:** manual/pre-catalogue vehicles keep blank brand/model/year through Room →
  settings sync; `applyToSettings` no longer substitutes the sample i20 identity.
- **Dead code removed:** unreferenced `FuelGaugeView.kt`, `MetricCardView.kt`,
  `view_metric_card.xml`; `DtcCatalog.normalize` no-op branch removed.
- **Lint/resource cleanup:** unused platform colours removed, string resources/tools ignore for
  dashboard layout, cached shader/RectF in `HorizontalFuelEconomyView`; app lint 23 → 3 warnings.
- Documentation reconciled with actual palette/stoich/test/lint/artifact facts.

## Implemented in 3.0.0 (included)

### Bug fixes and reliability
- Vehicle management (garage switch/add/edit/delete), settings, maintenance, reports and backups are
  no longer speed-locked. Only the explicit manual Mode 04 DTC clear keeps the fresh-parked
  (0–5 km/h) gate with confirm-time re-check.
- Health assessments require a completed DTC scan, at least 3 of 4 live evidence categories and
  confidence ≥45 to be marked `VERIFIED` and show a numeric score; otherwise UI shows `--` /
  `NOT VERIFIED` and snapshots are **not persisted**. Verified snapshots are deduplicated and
  rate-limited to one per 60 s. HISTORY notes older snapshots predate the gate.
- Rail slot clipping fixed with single-line shrink-to-fit labels/badges (11sp minimum).
- Phone orientation lock removed; phone portrait uses bottom navigation, landscape/tablet/K2501
  use the side rail.
- minSdk 24 guards for display cutout, contrast enforcement and `areAnimatorsEnabled`; custom strict
  `BackupBase64` replaces `java.util.Base64` in encrypted backup handling.
- `withDiagnostic` single-flight scheduling preserved; blocking diagnostics I/O (scan, Mode 04
  clear, benchmark, terminal, custom-PID read) executes on `Dispatchers.IO`; concurrent diagnostic
  actions are disabled while one runs.

### Royal Obsidian UI
- Native Views/Canvas redesign: NIGHT canvas `#070B14`, cards `#0F172A`, borders `#1E293B`, top
  highlight `#14FFFFFF`, Royal Champagne Gold default accent `#D4AF37` or Electric Sapphire
  `#38BDF8`; DAY canvas `#F1F5F9`, white cards, `#CBD5E1` borders, `#0F172A` text; STEALTH fixed
  `#030508` with muted Deep Sapphire `#1E3A8A` and zero bright white (automatic alert wake).
- `AccentChoice` in settings/core models/backup, globally restored, switchable live in MODE dialog.
- Platform colors/styles updated for Royal Obsidian; adaptive phone/K2501 layouts retained with
  no Compose/WebView/cloud/ads/tracking.

### Diagnostics and fuel
- `core-obd/DiagnosticsTools.kt`: `AdapterBenchmark` (~10 s bounded latency run with honest
  counts/statuses), strict read-only `RawTerminalPolicy` (OBD read modes 01/02/03/06/07/09/0A/21/22
  and adapter queries ATI/ATRV/ATDP/ATDPN; clears/resets/actuators/writes/security blocked),
  `CustomPidEngine`/`FormulaEvaluator` (Mode 21/22 only, 1–4 hex-byte identifier, default header,
  A–D arithmetic formula, echoed positive response validation).
- Custom PIDs persisted per vehicle in Room `custom_pids` with `USER_ENTERED` provenance, CRUD and
  manual read UI in ADVANCED; never background-polled; results cleared when not monitoring.
- DTC urgency (`IMMEDIATE`/`SOON`/`ROUTINE`/`UNKNOWN`) and plain-language summaries in ADVANCED and
  HISTORY; unknown codes remain raw and unguessed.
- `UsedCarInspection` evidence-labelled checklist wired into ADVANCED with disclaimer; physical
  items remain `NOT VERIFIED`.
- Fuel: priority `015E` → MAF `0110` → MAP/IAT/RPM speed-density → `UNAVAILABLE`; E0 14.7, E10
  14.1, E20 13.6; non-petrol `FuelKind` returns `UNAVAILABLE`/`Confidence.NONE`/`FuelMethod.NONE`
  and never uses petrol assumptions; MAP correction applied once by STFT/LTFT; provenance/method/
  confidence preserved.
- ENGINE 60 s sparklines: pure-Kotlin `SparklineBuffer` (time order, pruning, duplicate replacement,
  cap, rejects non-finite/out-of-order) and Canvas `SparklineView`; only fresh numeric samples;
  cleared/hidden on disconnect; stale values show `--`/`STALE`.

### Catalogue, data and permissions
- Offline vehicle catalogue asset (79,791 bytes; 26 brands, 187 models, 471 variants, 6,519
  entries; `THIRD_PARTY` provenance) with four primary setup fields, manual fallback and no VIN
  decoding/invented specs.
- Room schema v4 migration chain plus real-SQLite migration tests; crash-safe K2501 trips persisted
  incrementally as `INTERRUPTED` without fabricated totals; backup/restore remains v1/v2 compatible
  with additive identity/fuel-kind/custom-PID/accent data.
- Version-aware permissions: API 24–28 legacy Bluetooth; API 29–30 legacy Bluetooth + location for
  BLE discovery; API 31+ `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN` (`neverForLocation`); API 33+ optional
  `POST_NOTIFICATIONS`; API 34+ connected-device foreground service fail-closed; API 37
  `ACCESS_LOCAL_NETWORK` helper/declaration (runtime unverified).

## Verification (actual, 2026-12-20)

Run in `/data/data/com.termux/files/home/volt-autoscan/volt-autoscan` with `--console=plain
--offline`:

| Command | Result |
| --- | --- |
| `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease --offline --rerun-tasks` | **BUILD SUCCESSFUL** — 271 tasks executed; debug and signed release APKs built |
| `./gradlew :core-obd:lintDebug :core-data:lintDebug --offline` | **BUILD SUCCESSFUL** — 0 errors, 3 warnings each (dependency/KAPT suggestions) |
| `./gradlew testDebugUnitTest` (within clean build) | **BUILD SUCCESSFUL** — **292 tests, 0 failures, 0 errors, 0 skipped** (`:app` 53, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42) |
| Lint total | **0 errors**, **9 warnings** (`:app` 3, `:core-obd` 3, `:core-data` 3) |
| Release APK | `app/build/outputs/apk/release/app-release.apk`, `com.volt.autoscan` / `3.0.1` (`versionCode` 5), 6,016,170 bytes, SHA-256 `b3eb5ee51316a75142fa04f08dc47cc33d3814eff355b86749ab6cb8036802bb`; APK Signature Scheme v2 verified; cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; minSdk 24, compile/targetSdk 36; no native `.so` libraries (ABI-independent, `armeabi-v7a` + `arm64-v8a` configured) |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk`, `com.volt.autoscan.debug` / `3.0.1-debug` (`versionCode` 5), 7,610,702 bytes, SHA-256 `d92e89401d26e6121c21cf2449c10bd8e4d5d4b2197fc6cb2ea571eb9b8c670a`; APK Signature Scheme v2 verified; standard Android debug cert SHA-256 `d8124c32ab984bc0b9c8f94ac1aeeca41f0283fd241f9408caa0e3fa7deca567` |

Release artifacts:
- `~/storage/downloads/VOLT-AutoScan-v3.0.1-release.apk` (signed release APK)
- `~/storage/downloads/VOLT-AutoScan-v3.0.1-debug.apk` (debug APK)
- `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-v3.0.1-release.apk` and
  `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-v3.0.1-debug.apk` (same files)
- `SHA256SUMS-3.0.1.txt` alongside the downloads
- GitHub Release `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.1` with the signed
  release APK, debug APK and checksums.

`compileSdk`/`targetSdk` are 36 with `android.suppressUnsupportedCompileSdk=36` because AGP 8.7.3
officially advertises 35; API 36/37 runtime/platform behaviour remains unverified on device.

## Open validation items / limitations

- **User device testing pending.** 3.0.1 UI, adaptive portrait/landscape layout, dialogs, custom
  PID CRUD/read flows and K2501 rendering were compiled, unit-tested and linted here but have not
  been visually/experientially tested on device in this environment. `uiautomator dump` fails on
  the test K2501 ROM (“could not get idle state”); previous 1.0.1 baseline was installed there,
  but 3.0.x still needs user review on the car/OBD and K2501.
- **Physical hardware remains NOT VERIFIED** for all transports and vehicles: Bluetooth Classic,
  BLE, Wi-Fi TCP, USB/OTG, ECU responses, protocols, Mode 21/22 custom PIDs and benchmark on a real
  adapter. All transport/diagnostic tests use fakes/fixtures/loopback only.
- K2501 Bluetooth Classic/BLE remains blocked by the ROM's stripped Bluetooth stack; Wi-Fi ADB was
  used only for install/log checks.
- Room DAO/instrumentation and full end-to-end UI interaction coverage are unavailable in this
  environment; JVM tests cover migration SQL against real SQLite, planning, mapping and parsing.
- `.github/workflows/android-ci.yml` remains local/un-pushed because the available `gh` token lacks
  `workflow` scope.
- `main` has not been merged with `feature/vehicle-catalog-smart-diagnostics`; release `v3.0.1` was
  tagged and published from the feature branch as authorized.

## Historical state

### 3.0.0 — Royal Obsidian (historical release)
- Committed at `c8d331e`, tagged `v3.0.0`, published with signed APK; 291 tests at release, lint 32
  warnings. **Source caveat:** `BackupBase64.kt` was omitted from the tag by the old `.gitignore`;
  fixed and released as 3.0.1.
- Includes 2.1.0 Checkpoint 1 at `0aae277` (offline catalogue and simplified garage, 267 tests at
  that checkpoint: `:core-obd` 109, `:core-fuel` 71, `:core-data` 39, `:app` 48).

### 2.0.0 — multi-vehicle garage and universal adapter connectivity (released)
- Release `v2.0.0` at `9da4b22` on `main`; tag and GitHub Release published with signed release
  APK, debug APK and `SHA256SUMS-2.0.0.txt`; copies in `/storage/emulated/0/Apk/Volt/`.
- Signed with the user-confirmed external keystore (`POCO-DEV/VOLT/keys/volt-release.jks`, alias
  `volt`, cert `CN=VOLT Launcher`, SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`); keystore/passwords not in
  the repository.
- Delivered Room schema v2 multi-vehicle garage with per-vehicle scoped history/settings,
  `MIGRATION_1_2`, backup schema v2 with v1 compatibility, encrypted backups, and Checkpoint A
  multi-transport adapter architecture (BT Classic SPP, BLE GATT, Wi-Fi TCP, USB/OTG serial) with
  honest compatibility labels, staged connection verification, reconnect/lifecycle safety and
  261 passing JVM tests at release.
- **All physical hardware paths remained NOT VERIFIED**; v1.0.1 pre-release assets were unchanged.
  See the detailed historical entry in [CHANGELOG.md](CHANGELOG.md).
