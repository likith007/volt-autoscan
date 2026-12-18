# Project status — VOLT AutoScan 2.1.0 (Checkpoint 1, in progress)

Updated: 2026-12-18

> **2.0.0 remains the stable released version** (`9da4b22`, tag `v2.0.0`). All 2.1.0 work is on
> `feature/vehicle-catalog-smart-diagnostics` with local backup `backup/pre-v2.1.0`. Nothing has
> been merged to `main`, published or released. No release APK is signed or distributed for 2.1.0.

## Checkpoint 1 — offline catalogue + simplified garage (uncommitted work)

### Implemented

- **Bundled offline catalogue**: `app/src/main/assets/vehicle_catalog_v1.json` (79,791 bytes JSON;
  3,840 bytes gzip): 26 brands (India first), 187 models, 471 variants, 6,519 year/fuel/cc entries.
  Provenance is `THIRD_PARTY` with sources in the asset metadata; no VIN dump, scraping, network,
  VIN decoding or invented specifications. `VehicleCatalogueLoader` parses it offline and exposes
  case-insensitive brand/model helpers plus exact matching; no silent fallback to a different spec.
- **Exactly four primary setup fields**: Brand, Model + Year, Fuel Type and Engine Displacement.
  The add/edit dialog offers a 4-step catalogue cascade, "Other/manual" at every step, custom
  displacement, and "Restore from offline catalogue" on existing catalogue-backed vehicles.
  Advanced assumptions (VE, calibration, price, thresholds) remain separately editable and are
  not silently overwritten by a catalogue pick.
- **Fuel identity separated from petrol blend**: `VehicleFuelKind` (petrol/diesel/CNG/LPG/hybrid/
  electric/other) is stored per vehicle and in `AppSettings`; only petrol keeps an explicit E0/E10/
  E20 blend. Non-petrol identity is preserved honestly and does **not** receive petrol-based fuel
  estimates (`FuelProvenance.UNAVAILABLE`, `Confidence.NONE`, `FuelMethod.NONE`).
- **Room schema v3 (additive, non-destructive)**: identity/fuel-kind columns on `vehicles`,
  `custom_pids` table + DAO, `V2_TO_V3` SQL, committed schema export `3.json`, repository cascade
  delete for custom PIDs, backup/restore v3 extensions inside the unchanged v2 envelope
  (`BackupCodec.SCHEMA_VERSION` stays 2, so v1/v2 files and deterministic tests remain compatible).
- **Vehicle-management speed lock completely removed** from garage, vehicle editor, settings,
  history edits, restore and dashboard navigation. The intentional Mode 04 DTC-clear fresh-parked
  safety gate is preserved and relabelled "CLEAR: PARK / CLEAR: READY" with a clear explanation.
- **Dashboard selector + Manage Vehicles**: active vehicle label displays catalogue fuel kind,
  "Switch (n)" and "Garage" buttons switch/select without speed gating; switching saves the
  previous session before reloading per-vehicle state and never cross-attributes data.
- **Tests**: new catalogue asset/loader/fuel-kind tests, v1→v2→v3 and direct v2→v3 migration tests
  (preserving ids, trips, settings, the default i20 profile including E10/calibration, and creating
  `custom_pids`), v3 backup round-trip/legacy-decode tests and mapping tests.

### Checkpoint 1 verification

- `./gradlew :app:assembleDebug lintDebug --console=plain --offline` — **BUILD SUCCESSFUL**,
  lint 0 errors.
- `./gradlew testDebugUnitTest --console=plain --offline --rerun-tasks` — **BUILD SUCCESSFUL**.
- `./gradlew :core-fuel:test --console=plain --offline` — see final pre-commit verification below.
- JVM unit tests after this checkpoint: **267 tests, 0 failures/errors/skipped**
  (`:core-obd` 109, `:core-fuel` 71, `:core-data` 39, `:app` 48 including 4 new catalogue tests).
- Debug APK installed on K2501 (`192.168.29.69:5555`, 1024×600); `MainActivity` resumed with no
  FATAL exception in logcat. Screenshot-based inspection is available, but `uiautomator dump`
  fails on this ROM ("could not get idle state"), so full visual/UX validation remains outstanding.

### Checkpoint 1 limitations

- Physical adapter/ECU/vehicle validation remains **NOT VERIFIED** for every transport.
- Room DAO flows, catalogue dialog interaction and backup restore still lack Android
  instrumentation coverage; JVM tests cover SQL, mapping, planning and parsing only.
- The bundled catalogue is compact and explicitly not exhaustive; every spec is third-party/
  compiled and must be confirmed against the actual vehicle.

## Historical state — 2.0.0 (Checkpoint B)

### Current state

| Area | Status |
| --- | --- |
| Multi-module Gradle project (`:app`, `:core-obd`, `:core-fuel`, `:core-data`), Gradle wrapper 8.9, minSdk 29, compile/target 35, JVM 17 | Done; version **2.0.0** (`versionCode` 3) |
| OBD-II stack: ELM327 init/robust parsing, adapter driver/registry, vehicle protocol model, Bluetooth Classic SPP, BLE GATT, Wi-Fi TCP, USB/OTG serial, PID catalogue (56 PIDs), bitmap discovery, monitor engine, generation-token reconnect/session manager, DTC decoding (Modes 03/07/0A/02/04) + 138-code offline catalogue | Done; **109 unit tests** |
| Fuel/trip/health engines: verified PID 5E → MAF → MAP speed-density → unavailable hierarchy, E0/E10/E20, sanitised VE/calibration/AFR overrides, 24-scenario matrix tests, IDLE L/h, no accumulator smoothing, trip state machine, 3 s parked lock, health scoring | Done; 71 unit tests |
| Multi-vehicle garage: Room schema v2 (`vehicles`, `app_state`), per-vehicle scoped rows, v1→v2 in-place migration, add/edit/delete/select UI, per-vehicle profiles/fuel assumptions/thresholds, persisted active vehicle, drive-lock safeguards, last-vehicle protection | Implemented; JVM migration/settings tests pass; **not device-tested** |
| Local data: Room database (10 tables), DAOs, repository, CSV/PDF reports, backup/restore **schema v2** (v1 compatible) with merge preview, optional PBKDF2-SHA256/AES-256-GCM encrypted backup, GitHub release JSON parser | Done; **36 unit tests** |
| App UI: native Views + ViewBinding, original branding + splash, custom Canvas views, DRIVE/ENGINE/ADVANCED/HISTORY tabs, right/left rail, QUICK drawer, MODE, About, Garage, Connection, encrypted-backup dialog | 1.0.1 baseline UI validated on real K2501; 2.0.0 garage/connection UI compiled/linted but **not yet visually validated on device** |
| Universal adapter connectivity (Checkpoint A) | Implemented; **fake-fixture JVM tests only** |
| Safe-drive lockout enforced in UI, dialogs, garage and coordinator (edits re-checked at confirm) | Unit-tested; not vehicle-tested |
| Foreground monitoring service (`connectedDevice`), ongoing notification + Disconnect action, passive alert notifications, version-aware permissions | Done; not device-tested with adapter |
| Reports export/share, backup/restore document pickers, manual update check with trusted-URL browser open | Implemented; end-to-end adapter flows not tested |
| Unit tests | **261 passing, 0 failures/errors/skipped** (`:core-obd` 109, `:core-fuel` 71, `:core-data` 36, `:app` 45) |
| Debug and release builds, lint | See final 2.0.0 verification below |
| Physical adapter / ECU / vehicle validation | **NOT VERIFIED for all transports** (Bluetooth Classic, BLE, Wi-Fi TCP, USB) — no physical hardware available in this environment |
| K2501 Bluetooth Classic pairing | **BLOCKED by ROM firmware** (stripped/broken AOSP stack, vendor proprietary daemon) |
| Release signing | **DONE for 2.0.0** — release-key signed using the user-confirmed external keystore (keystore not committed); debug key for debug APK |
| GitHub Release | **v2.0.0 published** (signed release APK + debug APK + checksums); v1.0.1 pre-release unchanged |
| Checkpoints C/D | **NOT STARTED — awaiting user approval after Checkpoint B** |

## Checkpoint B — multi-vehicle garage (2.0.0)

### Implemented

- **Room schema v2**: added `VehicleEntity` (`vehicles`) and `AppStateEntity` (`app_state`), and
  `vehicleId` scoping on trips, active trips, refuels, DTC scans/records, health snapshots,
  maintenance and alert events. `active_trip` is keyed by `vehicleId`. Committed schema export
  `core-data/schemas/.../2.json`.
- **v1 → v2 migration**: `VoltMigrations.V1_TO_V2` executes the production SQL (create tables,
  indexes and `app_state`, add/default `vehicleId`, rebuild `active_trip`, seed default vehicle
  id=1, copy legacy settings-derived values). Verified in JVM tests against the committed v1
  schema fixture using a real SQLite engine, including row preservation and re-keying.
- **Repository**: vehicle CRUD, active vehicle persistence, per-vehicle scoped flows/queries,
  transactional restore with active-vehicle row update, per-vehicle delete, `ensureInitialized()`
  for every vehicle-sensitive entry point, and `exportBackup(...)` as the single schema-v2
  all-vehicle snapshot helper.
- **Settings**: global values (theme, rail side, adapter target) vs per-vehicle profile/fuel/
  gauge/alert values; `SettingsStore` syncs the active vehicle into `AppSettings`, persists edits
  to Room, imports legacy v1 preference fields once (`KEY_LEGACY_VEHICLE_MIGRATED`), applies v2
  backups as global-only and v1 backups with legacy full-vehicle semantics, and supports snapshot
  rollback if restore fails.
- **Telemetry**: `TelemetryCoordinator` serialises vehicle switch/delete/reload under
  `stateMutex`; scopes writes to the vehicle active at operation start; persists the previous
  vehicle's active trip on switch only if it still exists; drops completions for deleted vehicles;
  bounds pending completions to 16; reloads settings/scans/smoother/health on reload while
  preserving alert dedupe.
- **UI**: `QUICK → Garage` list/selection and add/edit/delete dialogs with drive-lock checks,
  delete confirmation, last-vehicle protection, per-vehicle profile and fuel assumptions. Header/
  dashboard show the active vehicle. Settings copy explains global vs per-vehicle scope.
- **Backup**: schema v2 stores `vehicles` and `vehicleId`; v1 files remain readable and merge
  into the active vehicle; v2 restore never rewrites existing vehicle profiles and applies only
  global settings. 20 MB import cap via `BackupTextReader`.
- **Docs**: README/CHANGELOG/PROJECT_STATUS/ARCHITECTURE/TESTING/RELEASE/SECURITY/BRANDING and
  validation docs updated for 2.0.0; no hardware or signing claims added.

### Checkpoint B verification

Environment: Termux on Android (aarch64 host), JDK 21 toolchain targeting JVM 17, no root, AAPT2
local override and memory-conscious Gradle settings preserved; no emulator/desktop.

Command:

```bash
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Result: **BUILD SUCCESSFUL in 2m 12s** (286 tasks executed, `--offline`).

Unit tests: **261 tests, 0 failures, 0 errors, 0 skipped** (from final XML reports):

- `:core-obd` **109**: AdapterDriver 8, BleGattTransport 11, Diagnostics 5, Elm327Client 12, MonitorEngine 6, ObdSessionManager 17, PidDecoder 15, SensorDiscovery 5, TcpAndFraming 9, UsbSerialDrivers 7, UsbSerialTransport 9, VehicleProtocol 5
- `:core-fuel` **71**: FuelCalculator 20, FuelScenarioMatrix 24, HealthCalculator 13, TripTracker 14
- `:core-data` **36**: BackupCodec 14, BackupTextReader 5, EncryptedBackup 8, ReportExporter 6, RoomMigration 1, UpdateChecker 2
- `:app` **45**: AdapterTargetSettings 8, AlertsAndSettings 6, BackupSettings 4, BluetoothFacadeState 2, PersistenceAndTheme 5, SettingsStore 5, TelemetryMapper 9, VehicleProfile 3, VehicleSettings 3

Lint (`lintDebug`, `abortOnError = true`): **0 errors**. `:app` reports **“No issues found.”**;
`:core-obd` reports 0 errors/3 `GradleDependency` warnings; `:core-data` reports 0 errors/3 warnings
(2 `GradleDependency` + 1 `KaptUsageInsteadOfKsp`). No dependency/AGP/Kotlin upgrades were made.

Artifacts verified with the AAPT2 override (`aapt2 dump badging`), `apksigner`, `unzip -l`,
`sha256sum`:

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `2.0.0-debug` (`versionCode` 3) | 15,966,302 | `edcd2f2bb9ed257fdddd3fb7af2cd34fdf322e28d9ccdb7059780592605b8ad3` | Android Debug key, APK Signature Scheme v2 verified (`CN=Android Debug`) |
| `app/build/outputs/apk/release/app-release.apk` | `com.volt.autoscan` / `2.0.0` (`versionCode` 3) | 13,166,526 | `b3825e2ea4565a9053f90bb86b22e71ebd5281503e2f53bf796ac9d9a5640957` | Release key, APK Signature Scheme v2 verified (`CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) |

- No native `.so` entries in either APK; pure Kotlin/Java, installable on `armeabi-v7a`,
  `arm64-v8a` and other ABIs. minSdk 29, targetSdk 35.
- Copies of the signed release APK (`VOLT-AutoScan-2.0.0.apk`), debug APK
  (`VOLT-AutoScan-2.0.0-debug.apk`) and `SHA256SUMS-2.0.0.txt` are in
  `/storage/emulated/0/Apk/Volt/` and attached to GitHub Release `v2.0.0`. The 2.0.0 release APK
  was signed with the user-confirmed external keystore (not committed); the earlier v1.0.1
  pre-release assets were not touched.

### Honest limitations after Checkpoint B

- **No physical adapter, ECU or vehicle has been tested** with any transport. Unit tests use
  deterministic fakes/fixtures and a real SQLite engine for migration SQL only; passing them
  proves logic/framing/migration SQL, not hardware compatibility or Android Room DAO behaviour.
  No compatibility entry is labelled `TESTED`.
- **Room DAO/repository vehicle-scoping, delete and restore integration** require Android
  instrumentation/Robolectric, which are unavailable here; only pure migration SQL and settings/
  planner logic are JVM-tested. On-device garage CRUD and backup/restore across vehicles remain
  unverified.
- **2.0.0 UI** (garage, per-vehicle settings, updated restore preview) is compiled/linted but not
  visually validated on a device; the last real-device UI validation was the 1.0.1 baseline on
  K2501.
- **K2501 Bluetooth** remains blocked by the ROM's stripped standard Bluetooth stack; no ROM
  patching or vendor-socket integration is attempted. BLE is similarly unavailable on that ROM.
- **Release signing:** 2.0.0 is signed with the user-confirmed external release keystore
  (not committed); the keystore/passwords must be preserved to sign future updates. The 2.0.0
  GitHub release is published; v1.0.1 pre-release assets remain unchanged.
- Fuel/health/safe-drive/diagnostics remain untested against a running vehicle; fuel defaults are
  explicit assumptions.

## Checkpoint A — universal adapter connectivity (included in 2.0.0)

- Physical transport layer: Bluetooth Classic SPP preserved; BLE GATT (bounded 12 s scan, known
  interface profiles + heuristic, CCCD/MTU/chunking/reassembly/timeouts); Wi-Fi TCP (local-only
  validation, per-socket `Network.bindSocket`, no UDP/subnet scan); pure-Java USB serial for
  CDC ACM, FTDI, CP210x and CH340/CH341.
- Adapter/protocol layer: `Elm327AdapterDriver`, `AdapterRegistry`, honest compatibility labels,
  `VehicleProtocol` mapping for ELM codes 1–9 with detected-only unsupported A/B/C, required
  connection stages (adapter → transport → init → protocol → ECU `0100` → live data).
- Session lifecycle: target-based transport factory, typed per-stage errors/recovery, fatal
  permission/unsupported handling, generation-token reconnect safety with fresh transports.
- App integration: Connection dialog tabs for all transports, BLE scan/profile selection, USB
  permission flow, target persistence excluded from backups.
- Verified by the Checkpoint A clean build at `7e7fa03`; source tagged `v1.0.1-checkpoint-a`.
  The v1.0.1 GitHub pre-release assets remain untouched.

## Prior 1.0.1 baseline verification (historical)

The 1.0.1 baseline was verified with 168 tests (`:core-obd` 47, `:core-fuel` 71, `:core-data` 25,
`:app` 25), Lint 0 issues, debug APK signed with the Android debug key and unsigned release APK.
Details, sizes/SHA-256 and the K2501 UI validation are in `docs/RELEASE.md`,
`docs/DEVICE_VALIDATION.md` and git history at `1e358dd`.

## Commit history

- Baseline and 1.0.1 history are preserved on `main` through `1e358dd`.
- Checkpoint A source is tagged `v1.0.1-checkpoint-a` at `7e7fa03`; cleanup/docs at `0ade4e2`.
- Checkpoint B (2.0.0) code/tests/docs are committed on `main` after Checkpoint A; see
  `git log --oneline`.

## Repository and CI

- Remote: `https://github.com/likith007/volt-autoscan` (public), branch `main`.
- `gh` authenticated as `likith007` without `workflow` scope; `.github/workflows/android-ci.yml`
  is excluded locally via `.git/info/exclude` and cannot be pushed until auth is refreshed with
  `workflow` scope. No GitHub Actions runs exist.
- GitHub Release **v1.0.1 pre-release** remains as published; 2.0.0 does not overwrite or publish
  release assets, and production signing material is unavailable.

## Known limitations and remaining work

1. **Physical hardware validation (highest priority)** — test Bluetooth Classic, BLE, Wi-Fi TCP
   and USB/OTG adapters on real phones/head units and ECU/vehicle or bench simulator before
   labelling anything `TESTED`.
2. **K2501 Bluetooth** — blocked by the head-unit ROM's stripped standard Bluetooth stack; use a
   working-BT phone/head unit or Wi-Fi TCP/USB (USB host support on K2501 itself is unverified).
   Do not patch system partitions or integrate proprietary vendor sockets.
3. **Android framework/instrumentation coverage** — add instrumented/Robolectric tests for Room
   vehicle scoping/delete/restore, garage UI, backup/restore end-to-end, `BleFacade`,
   `WifiFacade`, `UsbSerialFacade` and permission callbacks.
4. **2.0.0 device UI validation** — install the 2.0.0 debug APK on a working device and exercise
   garage CRUD/switching, per-vehicle isolation, migration from a v1 install with data, and v1/v2
   backup restore.
5. **Fuel calibration** — default i20 profile is an explicit assumption; calibrate against real
   refuels.
6. **Background operation is best-effort** — foreground service may be stopped by OEM battery
   managers; disclosed in UI.
7. **Release signing** — 2.0.0 was signed with the user-confirmed external keystore; keep that
   keystore and its passwords safe for future updates (they are not stored in the repo).
8. **CI on GitHub** — workflow file cannot be pushed without `workflow` token scope.
9. **`WAKE_LOCK`** permission is declared but no app code acquires a wake lock directly.

## Next actions

- Commit Checkpoint 1 on `feature/vehicle-catalog-smart-diagnostics` as
  `feat(vehicle): add offline catalogue and simplified garage`; do not merge or release.
- Implement Checkpoint 2: type-aware fuel architecture, honest sensor statuses, used-car
  inspection, DTC plain language/urgency, adapter benchmark, safe raw terminal, sparklines,
  verified-only custom manufacturer PIDs (Mode 21/22), UI/docs polish.
- Perform real hardware tests per `docs/ADAPTER_COMPATIBILITY.md` and record evidence before
  promoting any compatibility label.
- Add instrumented/Robolectric coverage for Room DAO flows, garage/catalogue dialogs and backup
  end-to-end; validate migration from a real v1 install with data.
- Refresh `gh` auth with `workflow` scope to push CI; do not sign or publish 2.1.0 without
  explicit user approval.
- Calibrate fuel/VE on the vehicle with real refuels.
