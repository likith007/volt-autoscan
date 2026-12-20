# Release 4.0.0 — VOLT AutoScan “Royal Obsidian” (release candidate)

Prepared: 2026-12-20
`versionCode`: **6** · `versionName`: **4.0.0** · `minSdk`: 24 (Android 7.0) · `compileSdk`/`targetSdk`: 36 · JVM target: 17
Branch: `feature/vehicle-catalog-smart-diagnostics` · Tag: **none yet (not published)**

**Status:** built, tested, linted and **release-key signed** with the existing keystore as
2.0.0/3.0.0/3.0.1. This is a **release candidate**, not yet tagged or published to GitHub Releases.
Signed APK copies and checksums: `/storage/emulated/0/Apk/Volt/` and `~/storage/downloads/`.
**Physical adapter/ECU/vehicle validation remains NOT VERIFIED; on-device visual validation of
the 4.0.0 UI remains pending.**

## What is in this candidate

- **Exactly six primary destinations** — DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY, SETTINGS —
  with old QUICK drawer/duplicate slots removed; HEALTH sub-tabs wrap live sensors/diagnostics,
  GARAGE is inline vehicle management, INSIGHTS adds conservative local aggregates, SETTINGS
  consolidates connection/appearance/vehicle/data/update/about controls.
- **Royal Obsidian DRIVE cluster** with honest status pills (`LIVE · ECU`, `CALCULATED`,
  `ESTIMATED`, `MANUAL`, `STALE`, `STANDBY`, `DEMO · SIMULATED`, `UNAVAILABLE`), 0–50 km/L scale,
  average marker, instant economy, reliable range or `--`, trip distance, accumulated fuel and
  micro-meters. Original offline vehicle artwork (22 VectorDrawables, 12 model-specific including
  Hyundai i20 PB, 8 body styles, silhouette, default) selected by `VehicleArtworkResolver`.
- **Responsive navigation:** six-slot bottom navigation on compact portrait (<600 dp) and 88 dp
  left/right rail on landscape/tablet/wide (K2501 1024×600); rotation preserves destination,
  fragment state and live session.
- **Hybrid catalogue:** bundled schema-2 asset (88,638 bytes; 26 brands, 187 models, 471
  variants, 6,519 entries) with aliases, popularity, body style, recent entries, search,
  provenance and manual fallback; optional user-triggered HTTPS-only provider refresh capped at
  2 MB with schema/provenance/unique-ID validation and Room `catalogue_cache`.
- **Room schema v5** with additive `catalogue_cache`, `MIGRATION_4_5`, committed `5.json`;
  backup/restore remains schema v2 with additive optional fields and v1/v2 compatibility.
- Preserves the 3.0.1 OBD/fuel/health/trip/backup engines without rewriting them.

Full itemised list: [../CHANGELOG.md](../CHANGELOG.md) · Product doc: [../DOCUMENT.md](../DOCUMENT.md).

## Build verification (this environment, 2026-12-20)

- `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease
  --offline --console=plain` — **BUILD SUCCESSFUL**.
- `./gradlew testDebugUnitTest --offline --console=plain` (within clean build) — **BUILD
  SUCCESSFUL**: **312 tests, 0 failures, 0 errors, 0 skipped** (`:app` 72, `:core-obd` 119,
  `:core-fuel` 78, `:core-data` 43).
- `./gradlew lintDebug --offline --console=plain` — **BUILD SUCCESSFUL**: **0 errors**, **9
  warnings** across modules (`:app` 3, `:core-obd` 3, `:core-data` 3; deliberate non-upgraded
  dependency/KAPT suggestions, inlined API 29 FGS constant, ChromeOS x86_64 ABI note and nested
  weights; `:app:lintDebug` ran in the clean build and root `lintDebug` covered the remaining
  modules).

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/release/app-release.apk` | `com.volt.autoscan` / `4.0.0` (`versionCode` 6) | 6,111,116 | `35db1a7357078a2af30e81d5ace45ffeb0d8478fb030f0b24cf20e780bf88f0c` | Existing release key, APK Signature Scheme v2 verified (`CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `4.0.0-debug` (`versionCode` 6) | 7,740,184 | `a3275da78a944089b3fcf084b4129ff70fd32ab07d901603e6b8eacd2705285e` | Standard Android debug key, APK Signature Scheme v2 verified (`CN=Android Debug`, cert SHA-256 `d8124c32ab984bc0b9c8f94ac1aeeca41f0283fd241f9408caa0e3fa7deca567`) |

- APK metadata: `versionCode 6`, `minSdk 24`, `compileSdk`/`targetSdk` 36, no native `.so`
  libraries (`armeabi-v7a` + `arm64-v8a` in `abiFilters`); bundled `assets/vehicle_catalog_v1.json`
  present in the APK.
- Signed with the existing external keystore via gitignored `keystore.properties`; see
  [SIGNING.md](SIGNING.md).

## Candidate distribution

- Local copies: `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-v4.0.0-rc-release.apk` and
  `-debug.apk` with `SHA256SUMS-4.0.0-rc.txt`; same files under `~/storage/downloads/`.
- No git tag or GitHub Release has been created for 4.0.0 yet. Publishing/tagging is a separate
  deliberate step after review.

## Not verified

No physical Bluetooth Classic, BLE, Wi-Fi TCP or USB/OTG adapter/ECU/vehicle has been tested;
no 4.0.0 UI, rotation/layout, artwork rendering, Room v5 migration on an installed device or
live provider catalogue refresh has been validated on device. See
[../PROJECT_STATUS.md](../PROJECT_STATUS.md) and [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md).

---

# Release 3.0.1 — VOLT AutoScan “Royal Obsidian” (historical)

Released: 2026-12-20
`versionCode`: **5** · `versionName`: **3.0.1** · `minSdk`: 24 (Android 7.0) · `compileSdk`/`targetSdk`: 36 · JVM target: 17
Branch: `feature/vehicle-catalog-smart-diagnostics` · Tag: **`v3.0.1`**
GitHub Release: `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.1`

**Status:** built, tested, linted, **release-key signed** with the same existing keystore as
2.0.0/3.0.0, tagged `v3.0.1` and published to GitHub Releases. Signed APK copy:
`~/storage/downloads/VOLT-AutoScan-v3.0.1-release.apk` (also in `/storage/emulated/0/Apk/Volt/`).
**Physical adapter/ECU/vehicle validation remains NOT VERIFIED; final on-device 3.0.1 UI
validation is pending user testing.**

## What is in this release

- Clean follow-up to 3.0.0: `.gitignore` fixed (`/backup/` root only) so
  `core-data/.../data/backup/BackupBase64.kt` is tracked and clean builds work from the tag
  (the published `v3.0.0` tag was missing that file).
- Manual/pre-catalogue vehicle identity preserved during Room → settings sync (no legacy i20
  brand/model/year fallback in `applyToSettings`).
- Removed dead UI files (`FuelGaugeView.kt`, `MetricCardView.kt`, `view_metric_card.xml`) and
  redundant `DtcCatalog.normalize` branch; lint warnings reduced from 32 to 9 (app 23 → 3).
- All 3.0.0 Royal Obsidian features remain: native Views/Canvas redesign, `#070B14`/`#0F172A`/
  `#1E293B`/`#D4AF37`/`#38BDF8` palette, DEMO mode, evidence-gated health, crash-safe
  `INTERRUPTED` trips, `.volt` backup/restore, Adapter & PID Health with sanitised log, tiered
  polling + `ATAT1`, fuel trim-corrected MAP, API 24–37 compatibility work, offline catalogue and
  four-field garage editor. Includes 2.1.0 Checkpoint 1 (`0aae277`).

Full itemised list: [../CHANGELOG.md](../CHANGELOG.md) · Product doc: [../DOCUMENT.md](../DOCUMENT.md).

## Build verification (this environment, 2026-12-20)

- `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease
  --offline --rerun-tasks --console=plain` — **BUILD SUCCESSFUL**.
- `./gradlew testDebugUnitTest --console=plain --offline` — **BUILD SUCCESSFUL**: **292 tests,
  0 failures, 0 errors, 0 skipped** (`:app` 53, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42).
- Lint — **0 errors**, **9 warnings** across modules (`:app` 3, `:core-obd` 3, `:core-data` 3);
  `:app:lintDebug` ran in the clean build and `:core-obd:lintDebug :core-data:lintDebug` passed
  separately.

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/release/app-release.apk` | `com.volt.autoscan` / `3.0.1` | 6,016,170 | `b3eb5ee51316a75142fa04f08dc47cc33d3814eff355b86749ab6cb8036802bb` | Release key, APK Signature Scheme v2 verified (`CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `3.0.1-debug` | 7,610,702 | `d92e89401d26e6121c21cf2449c10bd8e4d5d4b2197fc6cb2ea571eb9b8c670a` | Android debug key, APK Signature Scheme v2 verified (`CN=Android Debug`, cert SHA-256 `d8124c32ab984bc0b9c8f94ac1aeeca41f0283fd241f9408caa0e3fa7deca567`) |

- APK metadata: `versionCode 5`, `minSdk 24`, `compileSdk`/`targetSdk` 36, no native `.so`
  libraries (ABI-independent; `armeabi-v7a` + `arm64-v8a` configured in `abiFilters`).
- Signed with the existing external keystore via gitignored `keystore.properties`; see
  [SIGNING.md](SIGNING.md).

## Distribution

- GitHub Release **v3.0.1** with `VOLT-AutoScan-v3.0.1-release.apk`,
  `VOLT-AutoScan-v3.0.1-debug.apk` and `SHA256SUMS-3.0.1.txt`.
- Local copies: `~/storage/downloads/VOLT-AutoScan-v3.0.1-release.apk` / `-debug.apk` and
  `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-v3.0.1-release.apk` / `-debug.apk`.
- Physical adapter/ECU/vehicle communication remains **NOT VERIFIED**.

---

# Release 3.0.0 — VOLT AutoScan “Royal Obsidian” (historical)

Released: 2026-12-20
`versionCode`: **4** · `versionName`: **3.0.0** · `minSdk`: 24 (Android 7.0) · `compileSdk`/`targetSdk`: 36 · JVM target: 17
Branch: `feature/vehicle-catalog-smart-diagnostics` · Tag: **`v3.0.0`**
GitHub Release: `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.0`

**Status:** built, tested, linted, **release-key signed** with the same existing keystore as 2.0.0,
tagged `v3.0.0` and published to GitHub Releases. Signed APK copy:
`~/storage/downloads/VOLT-AutoScan-v3.0.0-release.apk`. **Tag source caveat:** the `v3.0.0` tag is
missing `core-data/.../backup/BackupBase64.kt` (old `.gitignore`), so a clean build from that tag
fails; use **v3.0.1** for reproducible source builds. **Physical adapter/ECU/vehicle validation
remains NOT VERIFIED; final on-device 3.0.x UI validation is pending user testing.**

## What is in this release

- Royal Obsidian native Views/Canvas redesign with Obsidian Night + Champagne Gold default/Sapphire
  accent, Day/Stealth modes, Micro-Meters/Minimal Numbers toggle, critical alert chime + banner,
  ~8 s post-persistence Trip Summary and isolated DEMO mode.
- Drive centerpiece OEM horizontal fuel-economy cluster, four dynamic micro-meter tiles, Advanced
  cockpit with vector icons, status badges and centre-zero STFT/LTFT gauges.
- Tiered polling + `ATAT1`, Adapter & PID Health screen with sanitised diagnostic log.
- Fuel-trim-corrected MAP/IAT/RPM speed-density, `dt`-integrated average km/L, Range `012F`/trip
  fallback, ±20% calibration slider, non-petrol honest unavailability.
- Evidence-gated health (`-- / NOT VERIFIED` offline), crash-safe `INTERRUPTED` trips (Room schema
  v4), `.volt` JSON backup/restore, clean PDF/CSV reports.
- Android API 24–37 compatibility fixes: pinned dialog footers (~85% max height), offline speed lock
  removed (only manual Mode 04 keeps the fresh parked gate), RHD rail clipping fixed, 2-col Quick
  Actions, compact Adapter dialog, adaptive portrait/landscape, `minSdk 24`, `resizeableActivity`,
  `connectedDevice` FGS, API 37 `ACCESS_LOCAL_NETWORK` declaration/helper, clean Bluetooth EOF.
- Includes 2.1.0 Checkpoint 1 (`0aae277`): offline vehicle catalogue and simplified garage.

Full itemised list: [../CHANGELOG.md](../CHANGELOG.md) · Product doc: [../DOCUMENT.md](../DOCUMENT.md).

## Build verification (this environment, 2026-12-20)

- `./gradlew :app:assembleRelease --console=plain --offline` — **BUILD SUCCESSFUL**.
- `./gradlew testDebugUnitTest --console=plain --offline` — **BUILD SUCCESSFUL**: **291 tests,
  0 failures, 0 errors, 0 skipped** (`:app` 52, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42).
- `./gradlew lintDebug --console=plain --offline` — **BUILD SUCCESSFUL**, **0 errors**, 32 warnings.

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/release/app-release.apk` | `com.volt.autoscan` / `3.0.0` | 6,021,374 | `12b8c941189a2f084a6397dc693bb68c860f0daf5040d98fc5d38d6f92001a1c` | Release key, APK Signature Scheme v2 verified (`CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) |

- APK metadata: `minSdk 24`, `compileSdk`/`targetSdk` 36, no native `.so` libraries
  (ABI-independent; `armeabi-v7a` + `arm64-v8a` supported and configured in `abiFilters`).
- Signed with the existing external keystore via gitignored `keystore.properties`; see
  [SIGNING.md](SIGNING.md).

## Distribution

- GitHub Release **v3.0.0** with `VOLT-AutoScan-v3.0.0-release.apk`.
- Local copy: `~/storage/downloads/VOLT-AutoScan-v3.0.0-release.apk` (also works via
  `~/volt-releases/`).
- Physical adapter/ECU/vehicle communication remains **NOT VERIFIED**.

---

# Release 2.0.0 — VOLT AutoScan (historical)

Released: 2026-12-18
`versionCode`: **3** · `versionName`: **2.0.0** · `minSdk`: 29 (Android 10) · `compileSdk`/`targetSdk`: 35 · JVM target: 17

**Status:** built, tested and **release-key signed** in this environment and published as GitHub
Release `v2.0.0` (tag `v2.0.0` on `main`). Copies are in `/storage/emulated/0/Apk/Volt/`. The
published v1.0.1 pre-release assets remain unchanged. **Physical adapter/ECU/vehicle validation is
paused/not done and remains NOT VERIFIED.**

## What is in this release

- Multi-vehicle garage: persistent vehicles/active vehicle, add/edit/delete/select, per-vehicle
  profile/fuel assumptions/gauge/alert thresholds, isolated trips/refuels/DTC/health/maintenance/
  alerts/active sessions, drive-lock safeguards, last-vehicle protection and safe deletion.
- Room schema v2 with in-place v1→v2 migration preserving all existing data (existing rows map to
  the seeded default i20 vehicle) and committed `2.json` schema.
- Backup/restore schema v2 (all vehicles + `vehicleId`); v1 backups remain readable and merge into
  the active vehicle; v2 restores apply only global settings and preserve vehicle profiles.
- Settings split into global (theme, rail side, adapter target) and per-vehicle values with legacy
  preference import and restore rollback.
- Checkpoint A universal adapter connectivity (BT Classic, BLE GATT, Wi-Fi TCP, USB/OTG serial).
- App/UI/core-obd audit fixes (retained fragments, in-place mode dialog refresh, BLE scan row
  updates, guarded notification writes, fail-closed locked dialogs, contrast/layout fixes, report
  cache pruning).

Full itemised list: [../CHANGELOG.md](../CHANGELOG.md).

## Build verification (this environment)

Command:

```bash
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Result: **BUILD SUCCESSFUL in 2m 12s** (286 tasks executed, `--offline`).

- Unit tests: **261 tests, 0 failures, 0 errors, 0 skipped**
  - `:core-obd` 109, `:core-fuel` 71, `:core-data` 36, `:app` 45 (per-class breakdown in [TESTING.md](TESTING.md))
- Lint: `lintDebug` — **0 errors**. `:app` reports “No issues found.”; `:core-obd` 3 `GradleDependency` warnings; `:core-data` 3 warnings (2 `GradleDependency` + 1 `KaptUsageInsteadOfKsp`). No dependency/AGP/Kotlin upgrades were applied.
- APK metadata (`aapt2 dump badging` via the local AAPT2 override):
  - Debug: `com.volt.autoscan.debug`, `versionCode=3`, `versionName=2.0.0-debug`, label `VOLT AutoScan`, launcher `com.volt.autoscan.SplashActivity`.
  - Release: `com.volt.autoscan`, `versionCode=3`, `versionName=2.0.0`, label `VOLT AutoScan`.
- No native `.so` libraries in either APK; pure Kotlin/Java (ABI-independent).

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `2.0.0-debug` | 15,966,302 | `edcd2f2bb9ed257fdddd3fb7af2cd34fdf322e28d9ccdb7059780592605b8ad3` | Android debug key, APK Signature Scheme v2 verified (`CN=Android Debug`) |
| `app/build/outputs/apk/release/app-release.apk` | `com.volt.autoscan` / `2.0.0` | 13,166,526 | `b3825e2ea4565a9053f90bb86b22e71ebd5281503e2f53bf796ac9d9a5640957` | Release key, APK Signature Scheme v2 verified (`CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) |

## Signing status

- **Debug APK:** signed with the standard Android debug key (`CN=Android Debug`) — sideload/testing only.
- **Release APK:** signed with the user-confirmed external release keystore
  (`POCO-DEV/VOLT/keys/volt-release.jks`, alias `volt`) via environment variables at build time.
  The keystore and passwords are not committed to the repository; back them up safely for future
  updates. `apksigner verify` passes with APK Signature Scheme v2.
- The earlier v1.0.1 `com.volt.autoscan` testing copy was debug-key-signed, so uninstall it (after
  backing up data) before installing the 2.0.0 release APK.

## Distribution and GitHub remote status

- Repository: `https://github.com/likith007/volt-autoscan` (remote `origin`), branch `main`.
- Release tag **`v2.0.0`** pushed; GitHub Release **v2.0.0** published with
  `VOLT-AutoScan-2.0.0.apk`, `VOLT-AutoScan-2.0.0-debug.apk` and `SHA256SUMS-2.0.0.txt`.
- Device storage copies (`/storage/emulated/0/Apk/Volt/`):
  `VOLT-AutoScan-2.0.0.apk`, `VOLT-AutoScan-2.0.0-debug.apk`, `SHA256SUMS-2.0.0.txt`.
- CI workflow file `.github/workflows/android-ci.yml` remains local-only because the authenticated
  `gh` token lacks `workflow` scope; no GitHub Actions runs exist.
- GitHub Release **v1.0.1 pre-release** remains as published; 2.0.0 did not overwrite it.
- **Physical device/vehicle caveat:** UI was validated on a real K2501 for the 1.0.1 baseline only;
  2.0.0 garage/migration/backup flows are not device-validated. No physical adapter/ECU/vehicle
  communication has been validated; physical verification is explicitly paused.

## Known limitations / status

| Item | Status |
| --- | --- |
| Debug APK build, packaging and debug signature | PASS (local) |
| 261 JVM unit tests | PASS |
| Lint (0 errors) | PASS |
| Room v1→v2 migration SQL against real SQLite | PASS (JVM) |
| 2.0.0 garage/scoping/backup flows on device | NOT TESTED |
| Physical adapter/ECU/vehicle validation | NOT VERIFIED (paused) |
| Release signing | PASS (user-confirmed external keystore) |
| 2.0.0 GitHub release publication | PASS — `v2.0.0` with signed release + debug APKs + SHA-256 sums |
| Storage copies `/storage/emulated/0/Apk/Volt/` | PASS |
| Push CI workflow to GitHub / verify Actions run | BLOCKED by missing `workflow` token scope |

---

# Release 1.0.1 — VOLT AutoScan (published pre-release; unchanged)

This section documents the previously published 1.0.1 pre-release and remains historical; 2.0.0
does not modify those assets.

Release date: 2026-12-17
`versionCode`: **2** · `versionName`: **1.0.1** · `minSdk`: 29 (Android 10) · `compileSdk`/`targetSdk`: 35 · JVM target: 17

## What is in this release

A production-repair, audit and branding release over 1.0.0. Highlights:

- Fixed the K2501 full-screen/blocking top-panel layout with proper edge-to-edge insets on the drawer and immersive dialog windows.
- Original OBD-II/radar branding: adaptive + monochrome launcher, legacy density icons, primary logo/wordmark/mark, branded splash and lightweight scan animation with reduced-motion support.
- Hardened ELM327 parsing, Bluetooth SPP socket cleanup/secure→insecure fallback, generation-token reconnect/session state and Bluetooth transitional-state UI.
- Sanitised fuel overrides/effective AFR and 24-scenario fuel matrix tests; facts-vs-assumptions vehicle profile for the 2011 Hyundai i20 PB 1.2 Kappa MPI.
- Optional password-encrypted backup (PBKDF2-HMAC-SHA256 + AES-256-GCM) with legacy plaintext JSON compatibility and 20 MB import cap.
- Version bump to 1.0.1, environment/base64 release signing support, CI workflow, documentation and 168 passing JVM tests with 0 Lint issues.

Full itemised list: [../CHANGELOG.md](../CHANGELOG.md).

## Build verification (this environment)

Command:

```bash
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Result: **BUILD SUCCESSFUL** (286 tasks executed).

- Unit tests: **168 tests, 0 failures, 0 errors, 0 skipped**
  - `:app` 25: AlertsAndSettings 6, BluetoothFacadeState 2, PersistenceAndTheme 5, TelemetryMapper 9, VehicleProfile 3
  - `:core-data` 25: BackupCodec 9, ReportExporter 6, UpdateChecker 2, EncryptedBackup 8
  - `:core-fuel` 71: FuelCalculator 20, FuelScenarioMatrix 24, HealthCalculator 13, TripTracker 14
  - `:core-obd` 47: Diagnostics 5, Elm327Client 9, MonitorEngine 6, ObdSessionManager 7, PidDecoder 15, SensorDiscovery 5
- Lint: `lintDebug` — **No issues found** (0 errors, 0 warnings; `abortOnError = true`).
- APK metadata verified with `aapt2 dump badging`:
  - Debug: `com.volt.autoscan.debug`, `versionCode=2`, `versionName=1.0.1-debug`, label `VOLT AutoScan`, launcher `com.volt.autoscan.SplashActivity`.
  - Release: `com.volt.autoscan`, `versionCode=2`, `versionName=1.0.1`, label `VOLT AutoScan`, launcher `com.volt.autoscan.SplashActivity`.
- Adaptive launcher XML (`res/mipmap-anydpi-v21/ic_launcher.xml`, `ic_launcher_round.xml`), density PNGs, `ic_launcher_{background,foreground,monochrome}`, `ic_brand_{logo,mark,wordmark}`, `bg_splash` and `ic_stat_volt` are present in the debug APK; old `ic_launcher_volt` is absent. Release packaging uses the same resources.

## Artifacts

| Artifact | Package / version | Size (bytes) | SHA-256 |
| --- | --- | ---: | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `1.0.1-debug` | 15,384,842 | `94c5c8219aa7653449b2d46eb9a830d69fa3e12cf08b8a0b584479485598d2fc` |
| `app/build/outputs/apk/release/app-release-unsigned.apk` | `com.volt.autoscan` / `1.0.1` | 12,696,374 | `6e300b5230161d56ab5f423ea9c1f18c15781708a225b1f6299bf0dcee672b2c` |

During 1.0.1 release preparation, copies were placed on the build host at
`/storage/emulated/0/Apk/Volt/` (`VOLT-AutoScan-1.0.1-debug.apk`,
`VOLT-AutoScan-1.0.1-release-debug-signed.apk` and
`VOLT-AutoScan-1.0.1-release-unsigned.apk`). Those old device-storage copies were removed during
post-Checkpoint-A cleanup; the v1.0.1 GitHub pre-release assets above remain unchanged.

## Signing status

- **Debug APK:** signed with the standard Android debug key (`CN=Android Debug`), verified by `apksigner verify --verbose` using APK Signature Scheme v2 (v1/v3 false); signer certificate SHA-256 `d8124c32ab984bc0b9c8f94ac1aeeca41f0283fd241f9408caa0e3fa7deca567`. For sideload/testing only, not store distribution.
- **Release APK (Gradle output):** **unsigned** — `apksigner verify` reports `DOES NOT VERIFY: Missing META-INF/MANIFEST.MF`. No `~/keystores/volt-autoscan.jks` exists and no production key was generated or guessed.
- **Testing-only release copy:** `VOLT-AutoScan-1.0.1-release-debug-signed.apk` (12,776,453 bytes, SHA-256 `a178ff86b9a0354dc7faa8125e6d93532bffb4a28b61c0680941885534a97853`) is the unsigned release build signed locally with the **standard Android debug key** (`CN=Android Debug`, APK Signature Scheme v3) so it is installable for testing. Package `com.volt.autoscan`, version `1.0.1`. It is **not** a production-signed release; installing it occupies the `com.volt.autoscan` app ID with the debug key, so a later production-signed release requires uninstalling it first (app data is lost; back up first). Prefer the `.debug` APK for ordinary testing.
- To produce a production-signed release, follow [SIGNING.md](SIGNING.md) using real secrets (`VOLT_KEYSTORE_BASE64` or `VOLT_KEYSTORE_PATH`/keystore file, `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS`/`VOLT_KEY_PASSWORD`). Never commit a keystore.

## Install notes

```bash
# Debug (separate application ID; can coexist with release)
adb install -r VOLT-AutoScan-1.0.1-debug.apk

# Release (only after signing; app ID com.volt.autoscan)
adb install -r VOLT-AutoScan-1.0.1-release-signed.apk
```

The debug build (`com.volt.autoscan.debug`) and release build (`com.volt.autoscan`) have different application IDs and can be installed side by side. They cannot replace one another in place. Back up data before switching/uninstalling.

## GitHub remote, CI and release status

- Repository: `https://github.com/likith007/volt-autoscan` (remote `origin`).
- Remote status (2026-12-17): 1.0.1 commits `f658ae9` (core-obd), `7c64e83` (core-fuel), `d3d3614` (core-data), `f745fab` (app), `5ba16a3` (build) and `f3dc8ed` (docs) were pushed from `main` over baseline `889c9d8` (push succeeded: `889c9d8..f3dc8ed main -> main`).
- `gh run list --repo likith007/volt-autoscan` returned no workflow runs.
- GitHub Release published: **v1.0.1 pre-release** — https://github.com/likith007/volt-autoscan/releases/tag/v1.0.1
  - Title: `VOLT AutoScan 1.0.1 — debug-signed testing builds`
  - Assets: `VOLT-AutoScan-1.0.1-debug.apk` (15,384,842 bytes, SHA-256 `94c5c8219aa7653449b2d46eb9a830d69fa3e12cf08b8a0b584479485598d2fc`), `VOLT-AutoScan-1.0.1-release-debug-signed.apk` (12,776,453 bytes, SHA-256 `a178ff86b9a0354dc7faa8125e6d93532bffb4a28b61c0680941885534a97853`, testing-only release copy signed with the debug key) and `SHA256SUMS-1.0.1.txt`.
  - Marked pre-release because both APKs are debug-key-signed; no production-signed release APK exists and the unsigned Gradle release APK is intentionally not attached as an installable asset.
- CI workflow file: `.github/workflows/android-ci.yml` (JDK 17 Temurin, Android SDK setup, Gradle caching, `./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease`, test/lint/APK artifacts, optional signing secrets `VOLT_KEYSTORE_BASE64`, `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`).
- **Blocker:** the authenticated `gh` token (`likith007`) has scopes `repo`, `delete_repo`, `gist`, `read:org` but **not `workflow`**. GitHub rejects pushes containing `.github/workflows/*`, so the workflow file is kept locally (untracked/excluded) and could not be pushed. Until `gh auth refresh -s workflow` is run or the file is added via the GitHub web UI, GitHub Actions will not run the new workflow.
- No production signing secrets are configured on the repository.
- **Physical device/vehicle caveat:** UI validated on a real K2501 (Android 10, API 29, ARMv7, 1024×600). No physical ELM327 adapter/ECU/vehicle communication was validated. The tested K2501 ROM has a stripped/broken standard Android Bluetooth stack (stuck `BLE_TURNING_ON`; missing `GattService`); vendor Bluetooth uses `/dev/ttyS1` and proprietary sockets with no `/dev/rfcomm*`. See [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md).
- Track the remote commit and Actions status in `PROJECT_STATUS.md` and the repository history.

## Known limitations / blocked items

| Item | Status |
| --- | --- |
| Debug APK build, packaging and debug signature | PASS |
| 168 JVM unit tests | PASS |
| Lint (0 issues) | PASS |
| K2501 UI (splash, dashboard/rail, full-screen dialogs, About/profile, encrypted-backup dialog/validation) | PASS (real device) |
| Physical ELM327 Bluetooth connection + ECU/vehicle data on K2501 | BLOCKED by K2501 ROM Bluetooth stack |
| Physical ELM327 + ECU/vehicle data on a phone with working Bluetooth Classic | NOT TESTED |
| Release signing | BLOCKED / NOT CONFIGURED (no production keystore/secrets; Gradle release APK unsigned) |
| Testing-only debug-key-signed release copy | **PASS** — `VOLT-AutoScan-1.0.1-release-debug-signed.apk` published (not production signing) |
| Push CI workflow to GitHub / verify Actions run | BLOCKED by missing `workflow` token scope |
| GitHub Release publication | **PASS as pre-release** — v1.0.1 debug-signed debug APK + debug-key-signed release copy published; production-signed release **BLOCKED** (no keystore/secrets) |
