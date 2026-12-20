# Changelog

## 4.0.0 — 2026-12-20 (Royal Obsidian — release candidate)

Release candidate on `feature/vehicle-catalog-smart-diagnostics` preserving the proven 3.0.1 OBD,
fuel, persistence, backup and diagnostics engines. `versionCode` 6, `versionName` 4.0.0;
`minSdk` 24, `compileSdk`/`targetSdk` 36 (AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21, JDK target 17).
**All physical adapter/ECU/vehicle paths remain NOT VERIFIED; on-device visual validation of the
4.0.0 UI remains pending.** Built and signed with the existing release keystore; not yet tagged
or published.

### Six destinations and responsive UI
- **Primary destinations are exactly DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY and SETTINGS.**
  Removed the old QUICK drawer/`DrawerLayout`/`GravityCompat` and duplicate quick/mode slots;
  `activity_main.xml` is now a simple column/row layout with six reusable rail slots.
- **HEALTH** wraps existing LIVE SENSORS (`EngineFragment`) and DIAGNOSTICS/health
  (`AdvancedFragment`) panels behind sub-tabs, preserving validator/scan/fuel logic.
- **GARAGE** adds inline add/edit/switch/delete vehicle management without speed gating; only
  manual Mode 04 DTC clear retains the fresh-parked (0–5 km/h) gate.
- **INSIGHTS** adds `InsightsAggregator`/`InsightsFragment`: conservative read-only aggregates of
  persisted trips, refuels, DTC scans, health snapshots, maintenance and alerts. Reset Totals
  exclusions are respected; average km/L is distance-weighted; unavailable values show `--` and
  Demo Mode data is never included.
- **SETTINGS** consolidates connection, notifications, appearance (NIGHT/DAY/STEALTH, accent,
  dashboard style, rail side), vehicle/fuel/threshold settings, refuel log, CSV/PDF reports,
  backup/restore, update check, About and optional catalogue update. No quick-drawer duplicates.
- **Adaptive navigation:** compact phone portrait (<600 dp smallest width) uses six-slot bottom
  navigation; landscape, tablets and 1024×600 K2501 use an 88 dp left/right rail. Rotation
  preserves the selected destination, fragment state, shell state and scroll position; no forced
  orientation lock. `HorizontalFuelEconomyView` and fragments continue to react to configuration
  changes in place.

### Royal Obsidian DRIVE dashboard and original artwork
- Dashboard composition preserves the Royal Obsidian palette (NIGHT `#070B14`/`#0F172A`/
  `#1E293B`, champagne gold `#D4AF37` / sapphire `#38BDF8`; DAY and STEALTH variants) and
  configuration thresholds. `HorizontalFuelEconomyView` now renders:
  - a 0–50 km/L horizontal fuel-economy scale with average-economy marker and instant economy;
  - honest status pill distinguishing `LIVE · ECU`, `CALCULATED`, `ESTIMATED`, `MANUAL`, `STALE`,
    `STANDBY`, `DEMO · SIMULATED` and `UNAVAILABLE`; missing values show `--`;
  - reliable range only when supported by data, plus trip distance, accumulated fuel and
    consumption/idle rate;
  - original vehicle illustration in the free band, with micro-meters for RPM, coolant, voltage
    and engine load.
- **22 original bundled VectorDrawables** under `res/drawable/vehicle_*.xml`: 12 model-specific
  illustrations (Hyundai i20 PB, Creta; Maruti Swift/Baleno/Alto; Tata Nexon/Punch; Mahindra
  Scorpio/Thar; Toyota Innova; Honda City; Kia Seltos), 8 body styles (hatchback, sedan, SUV,
  MPV, pickup, van, coupe, EV), a generic silhouette and VOLT default. `VehicleArtworkResolver`
  selects specific model → body style → silhouette → default; nothing is downloaded and no
  manufacturer logos or third-party images are used. Illustrations tint with the active palette.

### Hybrid vehicle catalogue
- Bundled asset `vehicle_catalog_v1.json` upgraded backward-compatibly to schema 2 metadata
  (`provider`, `version`, `updatedAt`, `sources`, update policy), brand/model aliases, popularity
  and body-style hints while preserving counts: **26 brands / 187 models / 471 variants /
  6,519 entries** (88,638 bytes). Metadata names NHTSA vPIC only as a non-bundled supplementary
  reference; it is not the sole source for Indian entries. No fabricated specs.
- Picker flow remains **Brand → Model → Year → Fuel Type → Engine Displacement → Confirm**, now
  with search across brands/models/aliases, recent entries, India-popular ranking, provenance/
  verification labels, stable IDs and manual entry/custom displacement fallback; selection
  records the recent stable entry ID.
- `VehicleCatalogueRepository` chooses a validated cached provider update when present, otherwise
  the bundled asset. Optional refresh is explicit/user-triggered, requires an `https://` URL
  (≤500 chars, no local/cleartext endpoints), caps payloads at 2 MB, validates schema/provenance/
  unique IDs before caching, and leaves bundled/cached data untouched on failure. No accounts or
  background catalogue network traffic.

### Persistence and backup
- **Room schema v5:** additive `catalogue_cache` entity/DAO for validated catalogue JSON and
  recent stable IDs, `MIGRATION_4_5`, committed `5.json`; existing trips, refuels, active-trip
  crash recovery (`INTERRUPTED`), custom PIDs and health snapshots unchanged. Real-SQLite
  migration tests extended to v4→v5.
- `BackupCodec.SCHEMA_VERSION` remains `2`; existing v1/v2 backup/restore and optional encrypted
  `.volt` envelopes remain compatible. Catalogue cache is local cache only and not required in
  backups.
- Preserved OBD/fuel/diagnostics behavior: ELM327 initialisation/validation, single-flight
  scheduling, controlled reconnect, tiered polling, passive alerts, evidence-gated health,
  `015E` → MAF → MAP speed-density → `UNAVAILABLE` fuel chain with non-petrol safety, sparklines,
  DTC plain language/urgency, used-car inspection, benchmark, read-only terminal and custom
  PIDs.

### Tests and verification (actual, 2026-12-20)
- `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease
  --offline --console=plain` — **BUILD SUCCESSFUL**.
- `./gradlew lintDebug --offline --console=plain` — **BUILD SUCCESSFUL**, 0 errors, 9 warnings
  (`:app` 3, `:core-obd` 3, `:core-data` 3; deliberate non-upgraded dependency/KAPT suggestions
  and existing API/ChromeOS/layout warnings).
- `testDebugUnitTest` — **312 tests, 0 failures, 0 errors, 0 skipped** (`:app` 72,
  `:core-obd` 119, `:core-fuel` 78, `:core-data` 43). New coverage: six-destination navigation
  contract (2), artwork resolver (2), insights aggregator (4), catalogue schema 2/search/
  validation (7 total, +4), hybrid repository cache/provider/refresh/oversize/recent IDs (7) and
  Room v4→v5 migration (5 total, +1).
- Signed release candidate `app/build/outputs/apk/release/app-release.apk`: `com.volt.autoscan`,
  `4.0.0` (`versionCode` 6), 6,111,116 bytes, SHA-256
  `35db1a7357078a2af30e81d5ace45ffeb0d8478fb030f0b24cf20e780bf88f0c`; APK Signature Scheme v2
  verified with existing release cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; no native `.so` libraries.
- Debug APK `app/build/outputs/apk/debug/app-debug.apk`: `com.volt.autoscan.debug`,
  `4.0.0-debug` (`versionCode` 6), 7,740,184 bytes, SHA-256
  `a3275da78a944089b3fcf084b4129ff70fd32ab07d901603e6b8eacd2705285e`; standard debug cert.
- Not verified: physical Bluetooth/BLE/Wi-Fi/USB adapters, ECU/vehicle communication, real
  fuel accuracy, on-device 4.0.0 layout/rotation/artwork rendering, Room v5 migration on an
  installed device, full backup restore UI and live provider catalogue refresh. All remain
  pending real-device/hardware testing.

## 3.0.1 — 2026-12-20 (Royal Obsidian — clean follow-up release)

Stable follow-up to 3.0.0 on `feature/vehicle-catalog-smart-diagnostics`. `versionCode` 5,
`versionName` 3.0.1; `minSdk` 24, `compileSdk`/`targetSdk` 36 (AGP 8.7.3, Gradle 8.9,
Kotlin 2.0.21, JDK 17). **All physical adapter/ECU/vehicle paths remain NOT VERIFIED.** Tagged
`v3.0.1`, signed with the existing release keystore and published as a GitHub Release with the
signed APK.

### Fixes and cleanup
- **Clean source tree at the release tag:** `.gitignore` now ignores only root `/backup/` instead
  of every `backup/` directory. The pure-Kotlin `core-data/src/main/java/com/volt/autoscan/data/
  backup/BackupBase64.kt` (needed for `minSdk 24` encrypted backups) is tracked and included in
  clean builds; the published `v3.0.0` tag was missing this file.
- **No legacy identity overwrite:** `VehicleSettings.applyToSettings` keeps the stored brand/model/
  modelYear (including blank values for manual or pre-catalogue vehicles) instead of silently
  substituting the sample i20 identity during Room → settings sync. `applyToVehicle` already
  preserved manual values; a regression test covers both paths.
- **Dead code removed:** unreferenced `ui/FuelGaugeView.kt`, `ui/MetricCardView.kt` and
  `res/layout/view_metric_card.xml` deleted after a repository-wide reference check;
  `DtcCatalog.normalize` simplified to the trimmed uppercase code (removed no-op branch).
- **Lint/resource cleanup:** removed unused platform fallback colours; replaced hard-coded
  dashboard strings with string resources and scoped `tools:ignore` where needed; cached shader and
  preallocated RectF in `HorizontalFuelEconomyView` and suppressed the intentional draw-time
  allocation annotation. `:app` lint dropped from 23 warnings to 3.

### Verification (actual, 2026-12-20)
- `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease
  --offline --rerun-tasks --console=plain` — **BUILD SUCCESSFUL**.
- `testDebugUnitTest` — **292 tests, 0 failures, 0 errors, 0 skipped** (`:app` 53, `:core-obd` 119,
  `:core-fuel` 78, `:core-data` 42).
- Lint — **0 errors**, **9 warnings** across modules (`:app` 3, `:core-obd` 3, `:core-data` 3:
  inlined API 29 FGS constant, ChromeOS x86_64 ABI note, nested weights, dependency/KAPT
  suggestions intentionally not upgraded). `:app:lintDebug` ran in the clean build;
  `:core-obd:lintDebug :core-data:lintDebug` passed separately with the same results.
- Release APK `app/build/outputs/apk/release/app-release.apk`: `com.volt.autoscan`, version
  `3.0.1` (`versionCode` 5), 6,016,170 bytes, SHA-256
  `b3eb5ee51316a75142fa04f08dc47cc33d3814eff355b86749ab6cb8036802bb`; APK Signature Scheme v2
  verified; signer cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; no native `.so` libraries.
- Debug APK `app/build/outputs/apk/debug/app-debug.apk`: `com.volt.autoscan.debug`, `3.0.1-debug`
  (`versionCode` 5), 7,610,702 bytes, SHA-256
  `d92e89401d26e6121c21cf2449c10bd8e4d5d4b2197fc6cb2ea571eb9b8c670a`; standard Android debug cert.
- APKs and checksum file copied to `/storage/emulated/0/Apk/Volt/` and `~/storage/downloads/`.

## 3.0.0 — 2026-12-20 (Royal Obsidian — historical release)

Major UI/diagnostics/fuel/health upgrade on `feature/vehicle-catalog-smart-diagnostics` (released on
top of 2.1.0 Checkpoint 1 `0aae277`). `versionCode` 4, `versionName` 3.0.0; `minSdk` lowered to 24;
`compileSdk`/`targetSdk` 36 (AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21). **All physical
adapter/ECU/vehicle paths remain NOT VERIFIED.** Tagged `v3.0.0`, signed with the existing release
keystore and published as a GitHub Release with the signed APK. Note: the `v3.0.0` tag source tree
is missing `BackupBase64.kt` due to the old `.gitignore`; use `v3.0.1` for clean builds from
source.

### Verified bug fixes
- **Vehicle management no longer speed-locked**: offline/unknown/stale speed does not block
  switching/adding/editing/deleting vehicles, settings, maintenance, reports or backup/restore.
  Only the explicit manual Mode 04 DTC clear retains the fresh-parked (0–5 km/h) safety gate and
  re-checks it at confirm time.
- **Health snapshots**: unverified assessments are never persisted; verified snapshots are
  deduplicated by signature and rate-limited to one per 60 s. Health UI shows `--` / `NOT VERIFIED`
  with missing-evidence explanation instead of a misleading unearned 100/100; HISTORY labels older
  snapshots as predating the gate.
- **Rail text clipping fixed**: slot labels/badges are single-line and shrink-to-fit; 11sp minimum.
- **Phone orientation**: forced landscape on phones removed; `MainActivity` is resizeable, with
  bottom navigation on portrait phones and side rail on landscape/tablet/K2501.
- **minSdk 24 guards**: display cutout mode (API 28/30 split), contrast-enforcement APIs (API 29+),
  `ValueAnimator.areAnimatorsEnabled` (API 26+). Replaced `java.util.Base64` (API 26) with pure-Kotlin
  strict `BackupBase64` in encrypted backups.

### Royal Obsidian UI
- Native Views/Canvas redesign: NIGHT canvas `#070B14`, cards `#0F172A`, borders `#1E293B`, top
  highlight `#14FFFFFF`, with Royal Champagne Gold default accent `#D4AF37` and Electric Sapphire
  alternative `#38BDF8`; DAY canvas `#F1F5F9` / white cards / `#CBD5E1` borders / `#0F172A` text;
  STEALTH fixed `#030508` with muted Deep Sapphire `#1E3A8A` and zero bright white (automatic alert
  wake). `AccentChoice` persisted in settings and backup/restore; MODE dialog switches accent live.
- Updated styles/colors/splash/platform-widget defaults; collision-free adaptive layouts and phone
  bottom navigation; accessibility content descriptions and preserved status/text contrast.

### Diagnostics and inspection
- **Evidence-based health**: `HealthAssessment` gains `HealthEvidence` (`VERIFIED` /
  `NOT VERIFIED`); numeric score only with completed DTC scan + at least 3 of 4 live evidence
  categories + confidence ≥45. Critical faults, missing data and confidence remain explicit.
- **DTC plain language + urgency**: offline catalogue entries include plain-language summaries and
  `IMMEDIATE`/`SOON`/`ROUTINE`/`UNKNOWN` urgency labels; ADVANCED and HISTORY display them while
  unknown codes stay raw.
- **Used-car inspection checklist** (`UsedCarInspection`): evidence-labelled PASS/ATTENTION/
  NOT VERIFIED items derived from stored scan, verified health categories, live sensor status and
  fuel availability; physical items remain NOT VERIFIED with a non-certification disclaimer.
- **Adapter benchmark** (`AdapterBenchmark`): ~10 s bounded real round-trip latency measurement
  through the single-flight ELM327 client, reporting attempted/successful/failed/timeout counts,
  average/max latency, commands/s and honest incomplete/interrupted notes.
- **Safe read-only raw terminal** (`RawTerminalPolicy`): strict allowlist for OBD read modes
  01/02/03/06/07/09/0A/21/22 and `ATI`/`ATRV`/`ATDP`/`ATDPN`; blocks adapter resets/settings,
  clear/actuator/write/security modes and multi-command syntax. Manual only, on IO dispatcher.
- **Custom manufacturer PIDs** (`CustomPidEngine`, Room `custom_pids` v3): Mode 21/22 only, 1–4
  hex-byte identifier, default header only, arithmetic A–D formulas with `+ - * / ( )`, positive
  response must echo `mode + 0x40` and identifier bytes. Per-vehicle saved definitions with
  `USER_ENTERED` provenance; manual reads only (never background-polled), verified reply status,
  add/edit/delete UI and result clearing on disconnect/non-monitoring states.
- Diagnostics actions block concurrent mutation during scans/benchmark/custom read and run blocking
  ELM I/O on `Dispatchers.IO` while preserving `withDiagnostic` single-flight scheduling.

### Fuel, trips and sensors
- **Fuel identity**: `FuelKind` separates petrol from diesel/CNG/LPG/hybrid/electric/other; non-
  petrol never inherits petrol AFR/density and returns `UNAVAILABLE`, `Confidence.NONE`,
  `FuelMethod.NONE` with an explicit reason. Petrol keeps priority `015E` → `0110` → MAP/IAT/RPM
  speed-density → `UNAVAILABLE`, E0 14.7 / E10 14.1 / E20 13.6, provenance/method/confidence.
- **60-second sparklines** in ENGINE: pure-Kotlin `SparklineBuffer` (timestamp order, 60 s window,
  240-sample cap, 60 s pruning, duplicate-timestamp replacement, rejects non-finite/out-of-order)
  and Canvas `SparklineView`. Fed only fresh numeric measurements; cleared/hidden on disconnect;
  stale captures display `--`/`STALE`.

### Catalogue, garage, storage and permissions
- **Offline vehicle catalogue** (2.1.0 Checkpoint 1): `vehicle_catalog_v1.json` with 26 brands,
  187 models, 471 variants, 6,519 entries, `THIRD_PARTY` provenance; four primary setup fields plus
  manual entry fallback; no VIN decoding or invented specs.
- **Room schema v4**: additive catalogue identity/fuel-kind columns, `custom_pids` table and
  `tripStatus` (crash-recovered `INTERRUPTED` trips with incremental persisted samples);
  `V3_TO_V4` migration plus the `V1_TO_V2`/`V2_TO_V3` chain; committed schemas `1.json`–`4.json`;
  real-SQLite migration tests. Backup envelope schemaVersion remains 2 with additive optional v3+
  fields; `accent_choice` is global-only on restore.
- **Version-aware permissions/FGS**: API 24–28 legacy Bluetooth (no location); API 29–30 legacy
  Bluetooth + location for BLE discovery; API 31+ `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN`
  (`neverForLocation`); API 33+ optional `POST_NOTIFICATIONS`; API 34+ connected-device foreground
  service with fail-closed start; API 37 `ACCESS_LOCAL_NETWORK` permission helper/declaration
  (runtime unverified). Foreground service notification/silent behavior handles missing
  notification permission without crashing.

### Verification (actual, 2026-12-20)
- `./gradlew :app:assembleRelease --console=plain --offline` — **BUILD SUCCESSFUL**; signed release
  APK 6,021,374 bytes, SHA-256 `12b8c941189a2f084a6397dc693bb68c860f0daf5040d98fc5d38d6f92001a1c`,
  version `3.0.0` (`versionCode` 4), `minSdk` 24, `compileSdk`/`targetSdk` 36, no native `.so`
  libraries (ABI-independent, `armeabi-v7a` + `arm64-v8a` supported); APK Signature Scheme v2
  verified, signer cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893` (same key as 2.0.0).
- `./gradlew testDebugUnitTest --console=plain --offline` — **BUILD SUCCESSFUL**; **291 tests,
  0 failures, 0 errors, 0 skipped**: `:app` 52, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42.
  Added coverage for fuel kinds, evidence gate, DTC urgency, benchmark/terminal/custom-PID
  validation, sparkline buffer, used-car inspection, catalogue, v3/v4 migrations, crash-safe trips,
  backup Base64 and accent restore behavior.
- `./gradlew lintDebug --console=plain --offline` — **BUILD SUCCESSFUL**, **0 errors**, 32 warnings
  (app 23, core-obd 3, core-data 3; dependency/KAPT suggestions and minor layout/API advisories).
- Signed release APK copied to `~/storage/downloads/VOLT-AutoScan-v3.0.0-release.apk`; debug APK in
  `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-3.0.0-debug.apk`. **Not device or hardware tested in
  this environment**; Android API 36/37 runtime behaviour not verified.

## 2.0.0 — 2026-12-18

Multi-vehicle garage, Room schema v2 with in-place v1 migration, backup schema v2, per-vehicle
settings/history isolation and the Checkpoint A universal-adapter work. Version bump:
`versionCode` 3, `versionName` 2.0.0. **All hardware paths remain NOT VERIFIED on physical
adapters/ECUs/vehicles**; see `docs/ADAPTER_COMPATIBILITY.md`.

### Multi-vehicle garage (`:core-data`, `:app`)
- Added Room schema v2: `vehicles` (per-vehicle profile, fuel assumptions, gauge/alert
  thresholds, timestamps) and `app_state` (persisted active vehicle). Every vehicle-scoped table
  (`trips`, `active_trip`, `refuels`, `dtc_scans`, `dtc_records`, `health_snapshots`,
  `maintenance_items`, `alert_events`) now carries a `vehicleId`; `active_trip` is keyed by
  `vehicleId`.
- Added `MIGRATION_1_2` (plain SQL in `VoltMigrations.V1_TO_V2`): seeds the default 2011 Hyundai
  i20 profile, maps every existing row to vehicle `id=1`, re-keys active trips, adds indexes and
  the `app_state` row. Verified in JVM tests against the committed v1 schema with a real SQLite
  engine (`RoomMigrationTest`); committed `2.json` schema export.
- Added repository operations for vehicle CRUD, active-vehicle persistence, per-vehicle scoped
  flows/queries and per-vehicle deletion; active-vehicle reconciliation runs under the telemetry
  coordinator's state mutex. The last vehicle cannot be deleted; deleting a vehicle removes only
  that vehicle's scoped history/active session and falls back to the earliest remaining vehicle.
- Added garage UI (`QUICK → Garage`): add/edit/delete/select vehicles with per-vehicle profile,
  fuel assumptions, gauge scale and alert thresholds; delete confirmation and "at least one
  vehicle" enforcement; drive-lock safeguards (fresh ≤5 km/h speed) for switching/adding/editing/
  deleting while the garage remains inspectable.
- Settings are split into global (theme, rail side, adapter target) and per-vehicle values.
  `SettingsStore` syncs the active vehicle profile into `AppSettings`, writes per-vehicle changes
  back to Room, imports legacy v1 SharedPreferences vehicle fields once, and supports restore
  snapshot rollback. Per-vehicle fuel assumptions flow through
  `VehicleEntity.applyToSettings`/`AppSettings.fuelAssumptions()`.
- `TelemetryCoordinator` reloads/switches vehicle state atomically: scopes DB writes to the
  vehicle active at operation start, persists the previous vehicle's active trip on switch only
  if it still exists, drops pending completions for deleted vehicles, bounds the pending
  completion queue (16), and resets smoother/health persistence on vehicle change while
  preserving alert dedupe.

### Backup and restore (`:core-data`, `:app`)
- Backup schema bumped to **v2**: the snapshot includes `vehicles` and a `vehicleId` on scoped
  rows. `VoltRepository.exportBackup` is the single all-vehicle snapshot helper; restore plans and
  applies rows transactionally, including the active-vehicle row update.
- **v1 backups remain readable** and merge into the active vehicle with legacy full-settings
  semantics; v2 restores apply only global settings (`theme`, `rail_side`) and never rewrite
  existing vehicle profiles. `BackupPlanner` marks `legacyBackup`; `SettingsStore.applyBackupMap`
  mirrors the distinction.
- MainActivity snapshots `AppSettings` before restore and restores the snapshot if the enclosing
  restore throws, keeping preferences aligned with Room rollback. Backup text reads are capped at
  20 MB (`BackupTextReader`, `MAX_BACKUP_CHARS`).
- Export cache now retains the 8 most recent reports / 7 days.

### App and UI audit fixes
- Retained fragment instances per tab (hide/show) so switching tabs no longer resets scroll/state;
  `onDestroy` stops BLE scanning only if the Activity owns the scan list.
- Mode dialog refreshes labels/colours/backgrounds/content descriptions in place without
  dismissing; BLE scan updates existing device rows by address and reads the latest seen device.
- Restore/overwrite-safe backup picker result handling, permission-continuation state restoration,
  success-only `coordinator.reloadActiveVehicle()`, and transaction-safe legacy restore
  transformer.
- Notifications acknowledge/clear actions re-check the drive lock immediately before mutation;
  settings fields opened while locked stay fail-closed for the dialog lifetime; maintenance dialog
  refreshes and re-checks the lock.
- Accessibility/layout fixes: `MetricCardView` minimum height, history rows, header layouts,
  status/text contrast ≥4.5:1 on stealth surfaces, and assorted core-obd/session/parser audit
  fixes carried in this release.

### Tests, release and docs
- **261 JVM unit tests pass**: `:app` 45, `:core-data` 36, `:core-obd` 109, `:core-fuel` 71 —
  0 failures, 0 errors, 0 skipped; Lint 0 errors. New tests cover Room v1→v2 migration against a
  real SQLite engine, backup schema v2/v1 planner semantics, settings-store migration/sync/
  rollback, vehicle settings, backup text limits and cross-vehicle isolation.
- **Release `v2.0.0`**: release APK signed with the user-confirmed external keystore (not
  committed) via environment variables; GitHub Release `v2.0.0` published with
  `VOLT-AutoScan-2.0.0.apk`, `VOLT-AutoScan-2.0.0-debug.apk` and `SHA256SUMS-2.0.0.txt`; copies in
  `/storage/emulated/0/Apk/Volt/`. The v1.0.1 pre-release assets are untouched.
- Updated README, CHANGELOG, PROJECT_STATUS, ARCHITECTURE, TESTING, RELEASE, SECURITY, BRANDING
  and device-validation docs for 2.0.0. **No physical adapter/ECU/vehicle validation** (physical
  verification paused); no hardware path is marked TESTED.

## Checkpoint A — universal adapter connectivity (included in 2.0.0)

Checkpoint A added real multi-transport adapter connectivity while preserving Bluetooth Classic
SPP, existing data/features and the 1.0.1 baseline. **All hardware paths remain NOT VERIFIED on
physical adapters/ECUs/vehicles**; see `docs/ADAPTER_COMPATIBILITY.md`.

### Architecture and adapter protocol (`:core-obd`)
- Added clean separation between `ObdTransport` (physical link), `AdapterDriver`
  (`Elm327AdapterDriver`, `AdapterRegistry`, `AdapterCapabilities`), `VehicleProtocol` and the
  shared ELM327/parser/discovery/monitor/diagnostics engines. All transports feed the same
  `ObdSessionManager`; no duplicated OBD engines.
- `Elm327AdapterDriver` implements ELM327-compatible init (`ATZ`, `ATE0`, `ATL0`, `ATS0`,
  `ATH0`, `ATSP0`), `ATI`, optional read-only `STI`/`STDI` STN probe, `0100` bitmap ECU
  verification and `ATDPN` protocol reporting. STN is `PARTIALLY SUPPORTED` (no STN-specific
  commands); OBDLink/vLinker/Veepeak have no brand-specific protocols (`NOT VERIFIED`);
  unknown/proprietary/J2534/DoIP/CAN FD/extended UDS/ECU programming are `UNSUPPORTED`.
- Added honest compatibility labels and adapter-family registry; identity is reported text
  only and never inferred from device names/manufacturer strings.
- Added `VehicleProtocol` model for ELM codes 1–9 (ISO 15765-4 CAN, ISO 9141-2, ISO 14230-4
  KWP2000, SAE J1850 PWM/VPW) and detected-only unsupported codes A/B/C; keeps detection,
  implementation, ECU response and hardware-tested status separate. Tightened
  `Elm327Client.parseProtocolCode` validation (rejects lone `A`, malformed/multi-code values).

### New transports (`:core-obd`)
- **BLE GATT**: `BleGattTransport`, `BleGattClient`, `AndroidBleGattClient`, `BleModels`,
  `BleProfileRegistry` with known interface profiles (`FFE0/FFE1`, `FFF0/FFF1/FFF2`, Nordic
  UART) and heuristic auto-discovery; no universal UUID assumed. Serialised GATT operations,
  per-operation timeouts, CCCD notifications/indications, MTU negotiation (default target 247,
  fallback 23), chunked writes (`MTU−3`), partial notification reassembly to the ELM prompt,
  disconnect cleanup, stale-callback suppression, API 33+ read/write guards and GATT status
  recovery guidance.
- **Wi-Fi TCP**: `TcpObdTransport` + `WifiEndpoint` validation (private/loopback/link-local
  numeric IPs or `localhost`, port 1–65535, timeout 500–30 000 ms), partial reads/writes,
  prompt framing, timeouts/EOF cleanup, typed errors and recovery hints. TCP only; UDP not
  implemented/advertised; no arbitrary network probing or subnet scan.
- **USB/OTG serial**: pure Kotlin/Java `UsbSerialTransport`, `UsbSerialIo`/chipset models and
  drivers for CDC ACM, FTDI (FT232R/FT2232H/FT4232H/FT232H/FT231X), CP210x and CH340/CH341;
  partial I/O, timeouts, detach handling, cleanup and unknown-device `UNSUPPORTED`. No root
  and no native `.so` (ABI-independent, supports `armeabi-v7a`/`arm64-v8a`).
- Added shared synchronized `PromptAccumulator` for partial/multiple/prompt-framed responses
  and preserved `BluetoothSppTransport` as the Bluetooth Classic transport.

### Session and lifecycle (`:core-obd`)
- `ObdSessionManager` supports both legacy `connect(address, name)`/transport factory and any
  `AdapterTarget` (Bluetooth Classic, BLE, Wi-Fi TCP, USB serial) via optional
  `targetTransportFactory`.
- Added required `ConnectionStage` values: adapter discovered → transport connecting/connected
  → adapter initializing/initialized → vehicle protocol detected → ECU responding → live data,
  plus reconnecting/failed. Socket/pairing success is never equated with ECU success.
- Typed per-stage errors/recovery hints; fatal permission-denied/unsupported-adapter/
  unsupported-protocol handling; fresh transport per reconnect attempt; automatic reconnect
  backoff; `onHostResume`/`onWake`; generation-token safety preserved.

### App integration (`:app`)
- Added `BleFacade` (bounded 12 s scan, permission checks, GATT transport factory, never
  auto-connects/infers identity), `WifiFacade` (validation + per-socket `Network.bindSocket`
  to Wi-Fi when not default; no process-wide routing change) and `UsbSerialFacade` (descriptor
  mapping, per-device permission with 60 s timeout, interface claim, detach receiver, managed
  cleanup, re-verification of reused device paths).
- Connection dialog now offers BT Classic, BLE, Wi-Fi TCP and USB/OTG tabs with inline
  validation, BLE scan/profile selection, stage/protocol/error/recovery display and honest
  compatibility text.
- Added target persistence (`AdapterTarget`, `lastAdapterTarget`, `rememberingTarget`) in
  SharedPreferences while keeping legacy Bluetooth Classic fields; target fields are excluded
  from backup files and preserved across restore.
- Manifest marks Bluetooth, BLE, Wi-Fi and USB host features optional; adds
  `ACCESS_NETWORK_STATE` for Wi-Fi binding; uses `BLUETOOTH_SCAN` for user-initiated BLE scan.
- Foreground service/connection lifecycle updated for multi-transport sessions.

### Tests and docs
- **238 JVM unit tests pass** (Checkpoint A clean build): `:core-obd` 109, `:core-fuel` 71,
  `:core-data` 25, `:app` 33 — 0 failures, 0 errors, 0 skipped; Lint 0 errors (`:app` no issues;
  core modules have dependency/KAPT update warnings only, intentionally no upgrades).
- Added fake-fixture tests for TCP/framing, BLE lifecycle, USB drivers/transport, adapter
  driver/STN probe, vehicle protocol mapping, session stages/targets/fatal errors/reconnects,
  concurrent command serialisation and adapter target settings/backup exclusion. Existing
  1.0.1 regression tests remain green.
- Added `docs/ADAPTER_COMPATIBILITY.md` with honest hardware/interface/protocol matrix and
  verification status; updated README, PROJECT_STATUS, CHANGELOG, ARCHITECTURE, TESTING,
  SECURITY and THIRD_PARTY_NOTICES (MIT attribution for `usb-serial-for-android` reference).
- **Not hardware-tested:** no physical adapter/ECU/vehicle validation for any transport; all
  hardware compatibility entries remain interface-level/NOT VERIFIED. New Android facades and
  connection UI have no instrumented/device tests yet.

## 1.0.1 — 2026-12-17

Production repair, engineering audit, original branding and release-readiness pass.

### UI and interaction repairs
- Full-screen edge-to-edge window: transparent system bars are hidden (transient by swipe), and insets are applied to the `DrawerLayout` children (`main_row` and `quick_drawer`) instead of being swallowed by the drawer itself. This fixes the blocking top panel on the K2501 1024×600 head unit.
- Dialog windows now also use edge-to-edge/immersive bar handling so opening a dialog never uncovers system bars behind it on Android 10.
- Branded splash screen (`SplashActivity` + `SplashTheme` + gradient drawable) with a first-draw-aware dwell and reduced-motion support; recreations skip the pause.
- Inline dialog validation errors with scroll-to-error, accessibility announcement and toast; validation no longer relies only on toasts.
- Dashboard metric-card click listeners are preserved across value rebinding; palette application is a no-op when the palette is unchanged.
- Connection dialog recognises stuck Bluetooth transitional states (`TURNING_ON`/`TURNING_OFF`/BLE transitional states) with an accurate warning and an Open Bluetooth settings shortcut instead of misleading “no paired devices” text.
- Accessibility/touch polish, unused resources removed and all Lint issues cleared.

### Branding (original artwork)
- New original VOLT AutoScan identity: deep black/graphite base, electric blue/cyan gradients, OBD-II connector framed by a radar sweep/scanning mark and a subtle diagnostic pulse cue; bold `VOLT` wordmark with `AUTOSCAN` descriptor.
- Adaptive launcher icon: `ic_launcher_background`, `ic_launcher_foreground`, `ic_launcher_monochrome` drawables, `mipmap-anydpi/{ic_launcher,ic_launcher_round}.xml`, plus legacy density PNGs for mdpi–xxxhdpi.
- In-app primary logo, wordmark and compact brand mark; updated notification icon; splash background; lightweight Canvas `ScanRadarView` animation (only active during splash/scanning, cached motion setting, static frame when system animations are disabled).
- Previews committed in `docs/branding/` (icon sizes 48/72/108 dp on dark/light, primary logo, 1024×600 landscape splash and portrait phone splash). Old `ic_launcher_volt.xml` removed.

### OBD-II and Bluetooth robustness (`:core-obd`)
- ELM327 response parsing made resilient to headerless lines, formatted multi-frame `N:` lines, 11-bit CAN headers with ISO-TP reassembly, per-ECU payload selection, multi-line DTC continuations, `SEARCHING`/`BUS INIT`/`NO DATA`/`UNABLE TO CONNECT`/`CAN ERROR` noise, and negative `7F` responses (`11`/`12` → unsupported command, others malformed).
- Bluetooth SPP transport closes the failed secure socket before attempting the insecure fallback, and cleans up sockets/streams on every failure or cancellation path.
- Session manager uses generation tokens and atomic locked state publication so superseded connection jobs cannot overwrite newer state; reconnect backoff, cancellation and manual disconnect are race-safe.
- Bluetooth facade exposes transitional-state detection without relying on API-31-only constants.

### Fuel, health and vehicle profile (`:core-fuel`, `:app`)
- Effective calibration/AFR overrides are sanitised (finite values within documented ranges) and the effective values propagate consistently into MAF and speed-density calculations; assumptions are shown only for valid overrides.
- Explicit 24-scenario fuel matrix tests cover PID 5E, MAF, MAP speed-density, unavailable, E0/E10/E20, lambda, VE/calibration, idle, fuel-cut and no-double-trim behaviour. PID 5E remains unaffected by calibration or trim corrections.
- Default 2011 Hyundai i20 PB 1.2 Kappa MPI profile separates supplied vehicle facts from editable calculation assumptions (fuel blend, VE 82%, calibration, gauge scale, alert thresholds). About and Vehicle profile dialogs expose this distinction.

### Data, backup and security (`:core-data`)
- Optional password-encrypted backup envelope (`volt-autoscan-backup-encrypted`, version 1): PBKDF2-HMAC-SHA256 (default 210,000 iterations, accepted 10,000–2,000,000), AES-256-GCM, random 16-byte salt, random 12-byte IV, 128-bit tag and authenticated envelope header as GCM AAD.
- Backup UI offers plain JSON or password-encrypted export; restore detects encrypted files, prompts for the password, validates password/confirmation on creation and reports wrong-password/tampered-file errors without touching local data. Plaintext JSON backups remain fully supported.
- Import size limit remains 20 MB; malformed/tampered files are rejected before any database mutation.
- Room schema/export/repository unchanged in compatibility; new tests cover the encryption envelope.

### Build, CI, tests and documentation
- Version bumped to **1.0.1** (`versionCode` 2).
- Release signing supports `VOLT_KEYSTORE_BASE64` (decoded under `app/build/signing/`, never committed), `VOLT_KEYSTORE_PATH`, fallback `~/keystores/volt-autoscan.jks`, `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` (default `volt-autoscan`) and `VOLT_KEY_PASSWORD`. Without secrets the release APK remains unsigned.
- Added `.github/workflows/android-ci.yml` (JDK 17, Android SDK, Gradle cache, tests, lint, debug/unsigned-release APKs, test/lint/APK artifacts, optional signing secrets). Local-only in this environment because the GitHub token lacks `workflow` scope.
- **168 JVM unit tests** pass: `:app` 25, `:core-data` 25, `:core-fuel` 71, `:core-obd` 47 — 0 failures, 0 errors, 0 skipped. Lint reports **0 issues**.
- Real K2501 Android 10 (API 29, ARMv7, 1024×600) UI validation: splash, dashboard/rail/full-screen layout, QUICK drawer, About/vehicle profile, encrypted-backup dialog + validation error and no crash. Physical ELM327/ECU/vehicle validation remains not tested.
- Added `docs/RELEASE.md`, `docs/SECURITY.md`, `docs/BRANDING.md`; updated README, project status, architecture, testing, device validation, signing and root security docs.
- Known environment blocker: the tested K2501 ROM's standard Android Bluetooth stack is stripped/broken (adaptor stuck in `BLE_TURNING_ON`/`TurningBleOnState`; missing `GattService`); vendor Bluetooth runs its own daemon over `/dev/ttyS1` and proprietary sockets. See `docs/DEVICE_VALIDATION.md`.

## 1.0.0 — 2026-12-17

First complete production implementation of VOLT AutoScan.

### Core OBD-II (`:core-obd`)
- Bluetooth Classic SPP transport with secure RFCOMM and insecure fallback, typed errors and timeouts.
- ELM327 initialisation, identity, protocol negotiation and `0100` ECU verification.
- 56-PID catalogue, multi-bitmap supported-PID discovery, Mode 01 decoding with validation, priority-based monitor engine with reliability tracking.
- Session manager with reconnect backoff, monitoring state machine and diagnostic lock.
- Diagnostics: Modes 03 / 07 / 0A / 02 and manual Mode 04, freeze-frame capture, 138-code offline DTC catalogue with unknown-code handling.

### Fuel, trips, health (`:core-fuel`)
- Fuel hierarchy: verified PID 5E → MAF → MAP speed-density → UNAVAILABLE, provenance and confidence, E0/E10/E20, VE/calibration, optional reliable lambda, IDLE L/h, inferred fuel-cut, display-only smoothing.
- Trip state machine with durable active trip, disconnect tolerance, new-ignition detection, dominant method/provenance, cost and data-quality notes.
- Drive lock (fresh ≤5 km/h speed) and transparent 0–100 health scoring with confidence and critical faults.

### Local data (`:core-data`)
- Room storage for trips, active trip, refuels, DTC scans/records, health snapshots, maintenance and alert events.
- Local CSV and PDF report generation.
- Versioned JSON backup/restore with merge preview and transactional restore.
- GitHub release JSON parser and semantic version comparison.

### App (`:app`)
- Native Views + ViewBinding UI with custom Canvas fuel gauge and rail icons.
- DRIVE dashboard (72dp top strip, Canvas hero, 92dp metric strip), ENGINE live sensors + fuel transparency, ADVANCED diagnostics/health/maintenance, HISTORY tabs (Trips/Refuels/DTC/Health/Maintenance/Data).
- Six-slot rail (right default, switchable left), QUICK drawer, MODE dialog.
- NIGHT / DAY / STEALTH palettes with automatic alert wake.
- Full dialogs: Connection, Refuel, Alert centre, Vehicle Health, Settings, Reset Current Session, Maintenance, restore preview, mode & rail.
- Foreground monitoring service (`connectedDevice`) and passive alert notifications with version-aware permissions.
- Backup/restore via system document pickers, report sharing via FileProvider, manual update check opening trusted GitHub links only.
- Safe-drive lockout enforced across UI, dialogs and coordinator actions.

### Tests
- 127 JVM unit tests across `:core-obd` (43), `:core-fuel` (47), `:core-data` (17), `:app` (20).

## 0.1.0 — Initial source foundation
- Native Android Views scaffold, basic ELM327 connection/PID decoding and fuel calculation components.
