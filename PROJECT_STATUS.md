# Project status — VOLT AutoScan 3.0.0 “Royal Obsidian”

Updated: 2026-12-20

> **Branch/release state:** 3.0.0 “Royal Obsidian” is committed on
> `feature/vehicle-catalog-smart-diagnostics`, tagged `v3.0.0` and published as GitHub Release
> `v3.0.0` with the signed APK. `main` still holds released 2.0.0 (`9da4b22`, tag `v2.0.0`);
> 2.1.0 Checkpoint 1 is `0aae277`. Local signed APK:
> `~/storage/downloads/VOLT-AutoScan-v3.0.0-release.apk`. Final on-device UI and physical
> hardware validation remain pending user testing.

## Current version and toolchain

| Item | Value |
| --- | --- |
| `versionName` / `versionCode` | `3.0.0` / `4` (debug suffix `-debug`, application ID `com.volt.autoscan.debug`) |
| `minSdk` | 24 (Android 7.0) in `:app`, `:core-obd`, `:core-data` and `:core-fuel` consumers |
| `compileSdk` / `targetSdk` | 36 / 36 with `android.suppressUnsupportedCompileSdk=36` (AGP 8.7.3, Gradle wrapper 8.9, Kotlin 2.0.21, JDK 17) |
| API 36/37 | API 36 compile/target; API 37 `ACCESS_LOCAL_NETWORK` helper/declaration exists conservatively. API 36/37 runtime behaviour is **not verified** on device. |
| Backups | `BackupCodec.SCHEMA_VERSION` remains `2`; v3+ fields are additive optional |
| Room database | Schema v4; committed `1.json`–`4.json`; in-place migrations v1→v2→v3→v4 |

## Implemented in 3.0.0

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
- Native Views/Canvas redesign: royal obsidian near-black palette (`#07080B` background,
  `#101218` surface, `#F1ECE1` text) with champagne-gold default accent (`#D8B26A`) and sapphire
  alternative (`#5AA9FF`), across NIGHT, DAY (`#EEF2F6`) and STEALTH (~35% emphasis, automatic
  alert wake).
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
- Fuel: priority `015E` → MAF `0110` → MAP/IAT/RPM speed-density → `UNAVAILABLE`; E0 14.70, E10
  14.13, E20 13.56; non-petrol `FuelKind` returns `UNAVAILABLE`/`Confidence.NONE`/`FuelMethod.NONE`
  and never uses petrol assumptions; provenance/method/confidence preserved.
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
| `./gradlew :app:assembleRelease` | **BUILD SUCCESSFUL** — signed `app/build/outputs/apk/release/app-release.apk`, 6,021,374 bytes, SHA-256 `12b8c941189a2f084a6397dc693bb68c860f0daf5040d98fc5d38d6f92001a1c`; v2 signature verified; cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; version `3.0.0` (`versionCode` 4), `minSdk` 24, `compileSdk`/`targetSdk` 36; no native `.so` libraries (ABI-independent). |
| `./gradlew testDebugUnitTest` | **BUILD SUCCESSFUL** — **291 tests, 0 failures, 0 errors, 0 skipped** (`:app` 52, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42) |
| `./gradlew lintDebug` | **BUILD SUCCESSFUL** — **0 errors**, 32 warnings (`:app` 23, `:core-obd` 3, `:core-data` 3) |

Release artifacts:
- `~/storage/downloads/VOLT-AutoScan-v3.0.0-release.apk` (signed release APK)
- `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-3.0.0-debug.apk` (debug APK from earlier test build)
- GitHub Release `v3.0.0` published with the signed APK.

`compileSdk`/`targetSdk` are 36 with `android.suppressUnsupportedCompileSdk=36` because AGP 8.7.3
officially advertises 35; API 36/37 runtime/platform behaviour remains unverified on device.

## Open validation items / limitations

- **User device testing pending.** 3.0.0 UI, adaptive portrait/landscape layout, dialogs, custom
  PID CRUD/read flows and K2501 rendering were compiled, unit-tested and linted here but have not
  been visually/experientially tested on device in this environment. `uiautomator dump` fails on
  the test K2501 ROM (“could not get idle state”); previous 1.0.1 baseline was installed there,
  but 3.0.0 still needs user review on the car/OBD and K2501.
- **Physical hardware remains NOT VERIFIED** for all transports and vehicles: Bluetooth Classic,
  BLE, Wi-Fi TCP, USB/OTG, ECU responses, protocols, Mode 21/22 custom PIDs and benchmark on a real
  adapter. All transport/diagnostic tests use fakes/fixtures/loopback only.
- K2501 Bluetooth Classic/BLE remains blocked by the ROM's stripped Bluetooth stack; Wi-Fi ADB was
  used only for install/log checks.
- Room DAO/instrumentation and full end-to-end UI interaction coverage are unavailable in this
  environment; JVM tests cover migration SQL against real SQLite, planning, mapping and parsing.
- `.github/workflows/android-ci.yml` remains local/un-pushed because the available `gh` token lacks
  `workflow` scope.
- `main` has not been merged with `feature/vehicle-catalog-smart-diagnostics`; release `v3.0.0` was
  tagged and published from the feature branch as authorized.

## Historical state

### 2.1.0 Checkpoint 1 — offline catalogue and simplified garage
- Committed at `0aae277` on `feature/vehicle-catalog-smart-diagnostics`; local backup
  `backup/pre-v2.1.0` exists.
- Added the offline catalogue, separate `VehicleFuelKind`, Room schema v3 `custom_pids` table and
  migration tests, backup extension inside the v2 envelope, removal of vehicle-management speed
  lock, dashboard Switch/Garage controls, and tests (267 total at that checkpoint: `:core-obd` 109,
  `:core-fuel` 71, `:core-data` 39, `:app` 48).
- Included in the released 3.0.0 tag `v3.0.0`.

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
