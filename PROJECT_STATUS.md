# Project status — VOLT AutoScan 4.0.0 “Royal Obsidian” (release candidate)

Updated: 2026-12-20

> **Branch/release state:** 4.0.0 (`versionCode` 6) is a **built, signed release candidate** on
> `feature/vehicle-catalog-smart-diagnostics`. It is not yet tagged or published. The backup branch
> `backup/pre-volt-4-refactor` remains at baseline `10f025b` (`v3.0.1`). Published GitHub Releases
> remain `v3.0.1` (latest), `v3.0.0` (historical, its tag tree is missing `BackupBase64.kt`) and
> `v2.0.0` (`main` at `9da4b22`). Final on-device UI validation and all physical hardware
> validation remain pending user testing.

## Current version and toolchain

| Item | Value |
| --- | --- |
| `versionName` / `versionCode` | `4.0.0` / `6` (debug suffix `-debug`, application ID `com.volt.autoscan.debug`) |
| `minSdk` | 24 (Android 7.0) in `:app`, `:core-obd`, `:core-data` and `:core-fuel` consumers |
| `compileSdk` / `targetSdk` | 36 / 36 with `android.suppressUnsupportedCompileSdk=36` (AGP 8.7.3, Gradle wrapper 8.9, Kotlin 2.0.21, JVM target 17) |
| API 36/37 runtime | Not verified on device. API 37 `ACCESS_LOCAL_NETWORK` helper/declaration remains conservative/unverified. |
| Backups | `BackupCodec.SCHEMA_VERSION` remains `2`; v3+ fields additive optional |
| Room database | Schema v5; committed `1.json`–`5.json`; in-place migrations v1→v2→v3→v4→v5 |
| ABI packaging | Pure Kotlin/Java, no native `.so`; `armeabi-v7a` + `arm64-v8a` configured |

## Implemented in 4.0.0 (release candidate)

### Six destinations and adaptive UI
- **Exactly six primary destinations:** DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY and SETTINGS.
  The old QUICK drawer/`DrawerLayout`/`GravityCompat` and duplicate quick/mode pseudo-slots are
  removed. `MainActivity.Tab` and `NavIcon` each have six entries.
- **HEALTH** wraps the existing `EngineFragment` (live validated sensors/sparklines/fuel
  transparency) and `AdvancedFragment` (diagnostics/health/used-car/benchmark/terminal/custom
  PIDs/maintenance) behind LIVE SENSORS and DIAGNOSTICS sub-tabs, preserving child state on
  rotation.
- **GARAGE** provides inline add/edit/switch/delete (reusing the single validated vehicle editor
  dialog) and is never speed-locked. **INSIGHTS** renders conservative read-only aggregates from
  persisted trips, refuels, scans, health snapshots, maintenance and alerts. **SETTINGS**
  consolidates connection, notifications, appearance, vehicle/fuel/threshold editor, refuel log,
  reports, backup/restore, updates, About and optional catalogue update.
- **Responsive navigation:** compact portrait (<600 dp smallest width) uses six-slot bottom
  navigation; landscape, tablets and the 1024×600 K2501 use an 88 dp left/right side rail. No
  forced orientation lock; in-place configuration changes preserve the active destination, shell
  state, fragment state and scroll position.

### Royal Obsidian DRIVE dashboard and original artwork
- `HorizontalFuelEconomyView` retains the Royal Obsidian palette (NIGHT obsidian/navy surfaces,
  champagne gold `#D4AF37` / sapphire `#38BDF8`, DAY and STEALTH themes) and draws the 0–50 km/L
  scale, average marker, instant economy, reliable range (or `--`), trip distance, accumulated
  fuel/idle consumption and honest status pill (`LIVE · ECU`, `CALCULATED`, `ESTIMATED`, `MANUAL`,
  `STALE`, `STANDBY`, `DEMO · SIMULATED`, `UNAVAILABLE`). Missing data never shows fabricated
  numbers.
- **22 original bundled VectorDrawables (`vehicle_*.xml`)**: 12 model-specific illustrations
  (Hyundai i20 PB and Creta, Maruti Swift/Baleno/Alto, Tata Nexon/Punch, Mahindra Scorpio/Thar,
  Toyota Innova, Honda City, Kia Seltos), 8 body styles (hatchback, sedan, SUV, MPV, pickup, van,
  coupe, EV), generic silhouette and VOLT default. `VehicleArtworkResolver` selects
  model-specific → body style (catalogue hint or inferred) → silhouette → default, tinted by the
  active palette. No internet image loading, manufacturer logos or unlicensed artwork.

### Hybrid vehicle catalogue
- Bundled `vehicle_catalog_v1.json` (88,638 bytes) upgraded backward-compatibly to schema 2
  metadata (`provider`, `version`, `updatedAt`, `sources`, update policy), aliases, popularity and
  body-style hints; counts preserved: **26 brands / 187 models / 471 variants / 6,519 entries**.
  Sources are compiled from public manufacturer/specification listings; NHTSA vPIC appears only as
  a non-bundled supplementary reference, not as sole Indian source. No fabricated specs.
- Brand → Model → Year → Fuel Type → Engine Displacement → Confirm picker now supports search across
  models/aliases, recent and popular entries, provenance labels, stable IDs, custom displacement
  and manual fallback; selections record recent stable IDs.
- `VehicleCatalogueRepository` prefers a validated Room-cached provider payload otherwise falls back
  to the bundled asset. Refresh is explicit, HTTPS-only (≤500-char URL), capped at 2 MB, validates
  schema/provenance/unique IDs before caching, stores recent IDs locally, and never replaces
  existing data on failure. No accounts or background network usage.

### Persistence and preserved engines
- **Room schema v5:** additive `catalogue_cache` table (`CatalogueCacheEntity`,
  `CatalogueCacheDao`), `MIGRATION_4_5`, committed `5.json`; all existing tables and crash-safe
  `INTERRUPTED` trip semantics preserved. Backup codec schema stays v2 with additive optional v3+
  fields, v1/v2 compatibility and optional encrypted `.volt` envelopes unchanged.
- Preserved 3.0.1 engines unchanged: ELM327 single-flight initialisation/validation and robust
  transport framing; reconnect/generation-token safety; tiered polling; MAF/MAP/fuel-rate
  provenance chain with non-petrol safety; evidence-gated health; passive alerts/Demo isolation;
  DTC plain language/urgency; 60 s sparklines; used-car checklist; benchmark; read-only terminal
  allowlist; custom Mode 21/22 PIDs; maintenance and reports.

## Verification (actual, 2026-12-20)

Run in `/data/data/com.termux/files/home/volt-autoscan/volt-autoscan` with `--offline --console=plain`:

| Command | Result |
| --- | --- |
| `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease --offline --console=plain` | **BUILD SUCCESSFUL** — debug and signed release APKs built |
| `./gradlew lintDebug --offline --console=plain` | **BUILD SUCCESSFUL** — covers remaining modules; 0 errors |
| `testDebugUnitTest` | **BUILD SUCCESSFUL** — **312 tests, 0 failures, 0 errors, 0 skipped** (`:app` 72, `:core-obd` 119, `:core-fuel` 78, `:core-data` 43) |
| Lint total | **0 errors**, **9 warnings** (`:app` 3, `:core-obd` 3, `:core-data` 3; deliberate non-upgraded dependency/KAPT suggestions, inlined API 29 FGS constant, ChromeOS x86_64 ABI note and nested weights) |
| Release candidate APK | `app/build/outputs/apk/release/app-release.apk`, `com.volt.autoscan` / `4.0.0` (`versionCode` 6), 6,111,116 bytes, SHA-256 `35db1a7357078a2af30e81d5ace45ffeb0d8478fb030f0b24cf20e780bf88f0c`; APK Signature Scheme v2 verified; cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; minSdk 24, compile/targetSdk 36; no native `.so` libraries |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk`, `com.volt.autoscan.debug` / `4.0.0-debug` (`versionCode` 6), 7,740,184 bytes, SHA-256 `a3275da78a944089b3fcf084b4129ff70fd32ab07d901603e6b8eacd2705285e`; APK Signature Scheme v2 verified; standard debug cert SHA-256 `d8124c32ab984bc0b9c8f94ac1aeeca41f0283fd241f9408caa0e3fa7deca567` |

New 4.0.0 tests: navigation model (2), artwork resolver (2), insights aggregator (4), catalogue
schema 2/search/popular/recent/validation (7 total in `VehicleCatalogueTest`), hybrid repository
cache/provider/refresh/oversize/recent IDs (7), Room v4→v5 migration (5 total in
`RoomMigrationTest`).

Release-candidate artifacts:
- Local build output `app/build/outputs/apk/release/app-release.apk` (signed) and
  `app/build/outputs/apk/debug/app-debug.apk`.
- Copies and `SHA256SUMS-4.0.0-rc.txt` in `/storage/emulated/0/Apk/Volt/` and
  `~/storage/downloads/`.
- **Not tagged and not published**; publishing is a separate deliberate step.

## Open validation items / limitations

- **On-device 4.0.0 validation pending.** The six-destination navigation, responsive rail/bottom
  layouts at compact/medium/expanded widths, artwork rendering, dashboard scale/status pills,
  catalogue search/recent flows, settings/garage/insights screens and rotation state preservation
  have been compiled, JVM-tested/unit-tested and linted, but not visually validated on a phone,
  tablet or K2501 in this environment. Only the 1.0.1 baseline was installed and inspected on the
  real K2501; `uiautomator dump` is unavailable on that ROM.
- **Physical hardware remains NOT VERIFIED** for Bluetooth Classic, BLE, Wi-Fi TCP and USB/OTG
  adapters, ECU responses, protocols, Mode 21/22 custom PIDs, benchmark, fuel accuracy or real
  vehicle data. All transport tests use fakes/fixtures/loopback only. The K2501 ROM has a
  stripped/broken standard Bluetooth stack, so its Bluetooth Classic/BLE path is blocked by ROM.
- **Room DAO/instrumentation and full UI integration** are unavailable in Termux; JVM tests cover
  migration SQL against real SQLite (incl. v4→v5), catalogue cache repository behavior, mapping,
  backup/encryption, navigation contract, artwork resolver and insights aggregation. Room v5
  migration on an installed device with real data and full backup restore UI remain to be tested.
- **Live provider catalogue refresh** is covered by unit tests with fake/HTTPS validation paths;
  no real external provider endpoint/credentials were supplied or exercised. Bundled offline
  catalogue is the default fallback.
- Android API 36/37 runtime behavior remains unverified on device; `compileSdk`/`targetSdk` are 36
  with the AGP 8.7.3 compatibility flag.

## Historical releases

### 3.0.1 — Royal Obsidian clean follow-up (published)
- `versionCode` 5, tag `v3.0.1`, published GitHub Release with signed APK; 292 tests, 9 lint
  warnings, 0 errors. Fixed `.gitignore` so `BackupBase64.kt` is tracked, preserved manual/blank
  vehicle identity, removed dead UI files and reconciled docs. All hardware paths remained NOT
  VERIFIED; 3.0.x UI was not visually validated on device.

### 3.0.0 — Royal Obsidian (historical)
- `versionCode` 4, tag `v3.0.0`; its tag tree omitted `BackupBase64.kt` due to the old
  `.gitignore`; use 3.0.1 or later for clean builds. Introduced the Royal Obsidian UI, evidence-gated
  health, DTC urgency/plain language, used-car inspection, benchmark, read-only terminal, custom
  PIDs, crash-safe `INTERRUPTED` trips, encrypted backups and the multi-transport architecture.

### 2.0.0 — Multi-vehicle garage and universal adapter connectivity (published)
- `versionCode` 3, `9da4b22` on `main`, tag `v2.0.0`; Room v2 multi-vehicle garage, backup schema
  v2, encrypted backups, multi-transport OBD facade architecture with honest compatibility labels;
  261 JVM tests at release. All physical hardware remained NOT VERIFIED.

### 1.0.1 — Pre-release baseline
- Only version visually installed/exercised on the physical K2501 head unit (Android 10, API 29,
  ARMv7, 1024×600); Bluetooth Classic blocked by the ROM's stripped Bluetooth stack. See
  [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).
