# Testing

## Running the test suite

```bash
# Stage/full verification
./gradlew assembleDebug testDebugUnitTest lintDebug

# Final verification including release build (unsigned without a keystore)
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

JVM unit tests run on the host JDK (target bytecode 17). JUnit 4 XML reports are written to `<module>/build/test-results/testDebugUnitTest/TEST-*.xml` for Android modules (`:app`, `:core-obd`, `:core-data`) and `core-fuel/build/test-results/test/TEST-*.xml` for the pure-Kotlin `:core-fuel` module. The root `testDebugUnitTest` alias in `build.gradle.kts` depends on `:core-fuel:test`, so `./gradlew testDebugUnitTest` runs every module's unit tests.

**Latest verified result (4.0.0 Royal Obsidian rebuild, 2026-12-21): 313 tests, 0 failures, 0 errors, 0 skipped.**

Lint result for the same run: **0 errors**, 39 warnings (`:app` 33, `:core-obd` 3, `:core-data` 3:
31 unused legacy resources, inlined API 29 FGS constant and ChromeOS x86_64 ABI note in `:app`;
dependency/KAPT upgrade suggestions in core modules). Dependency/tooling upgrades were
intentionally not applied. All `DrawAllocation` and `UseCompatLoadingForDrawables` warnings from
the new Canvas views were eliminated (32 → 0 and 16 → 0).

Counts per module (from the final XML reports):

- `:core-obd` — **119**
- `:core-fuel` — **78**
- `:core-data` — **44**
- `:app` — **72**

Use `--rerun-tasks` (or delete build directories) when verifying launcher resources; incremental resource merging may miss changes in this Termux environment.

## Test inventory

### `:core-obd` — 119 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `Elm327ClientTest` | 13 | AT init sequence, adapter identity, protocol negotiation, `0100` ECU verification, `NO DATA`/`UNABLE TO CONNECT`/`SEARCHING` handling, malformed replies, timeouts, negative/robust parsing cases, concurrent command serialisation without overlap, protocol-code parsing/validation. |
| `PidDecoderTest` | 15 | Mode 01 byte/word decoding for RPM, speed, coolant, MAP, IAT, MAF, load, throttle, fuel rate, trims, lambda, voltage; range validation; malformed lengths; headerless/formatted multi-line responses, 11-bit CAN/ISO-TP reassembly, per-ECU payload selection and negative `7F` handling. |
| `SensorDiscoveryTest` | 5 | Supported-PID bitmap parsing, multi-bitmap chain following, unsupported ranges, malformed bitmap handling. |
| `MonitorEngineTest` | 7 | Polling cadence by priority, reliability transitions to `UNRELIABLE` after failures, recovery, stale timestamps, reliability/provenance propagation. |
| `DiagnosticsTest` | 5 | Mode 03/07/0A/02 requests and parsing, multiple codes/ECUs, empty/no-data responses, Mode 04 clear request/ack, warnings. |
| `AdapterDriverTest` | 8 | ELM327 init supported/unsupported commands, identity, optional STN `STI`/`STDI` probe, `0100` bitmap validation (including malformed/invalid), negative replies, `ATDPN` protocol reporting and stage sequence (including no protocol-detected stage when code is missing), detected-but-unimplemented protocol reported honestly. |
| `VehicleProtocolTest` | 5 | ELM code mapping for ISO 15765-4 CAN, ISO 9141-2, ISO 14230-4 KWP2000, SAE J1850 PWM/VPW; unsupported codes A/B/C; unknown/missing code; detection vs implementation vs ECU response vs hardware-tested flags. |
| `TcpAndFramingTest` | 9 | `WifiEndpoint` validation (private/public/loopback/link-local/IPv6/hostnames/ports/timeouts), `TcpObdTransport` over loopback TCP servers: refusing non-local hosts without opening a socket, partial reads and back-to-back prompt replies, partial-frame timeout with drain/recovery, EOF partial data plus socket close, typed connection failures with stage/recovery; `PromptAccumulator` framing/trailing bytes/clear/offset append. |
| `BleGattTransportTest` | 11 | BLE profile registry/normalisation and honest labels, known-profile/indication-only/heuristic resolution, generic-service exclusion, fake GATT client lifecycle: connect, discovery, MTU negotiation and fallback to 23, notification/indication CCCD flags, chunked writes (`MTU − 3`), partial notification reassembly, open failures cleaned up and typed, read timeout/partial frame then recovery, disconnect EOF, write failures mapped/closed, before-open/closed errors, GATT status recovery text. |
| `UsbSerialDriversTest` | 7 | Descriptor handling and chipset selection for CDC ACM, FTDI, CP210x, CH340/CH341; unknown VID/PID and non-matching descriptors UNSUPPORTED; all chipset labels not TESTED; vendor init/control sequences; single-interface DC ACM fallback; FTDI baud encoding/2-byte header; CP210x flow struct; CH34x multi-interface claims/sequence; bulk write failure. |
| `UsbSerialTransportTest` | 9 | USB transport open/init, partial writes reassembled, partial read chunks and back-to-back replies, timeout recovery, drain of trailing bytes, read/write failures typed and resources closed once, detach during read/before write, permission/unsupported/init failures not reusable, read/write before open disconnected, real FTDI driver over fake USB I/O. |
| `DiagnosticsToolsTest` | 8 | 2.1/3.0 diagnostics: ~10 s bounded adapter benchmark counts/statuses/notes; strict read-only terminal allowlist and blocked modes; custom Mode 21/22 PID validation, header/formula rules and echoed positive-response extraction. |
| `ObdSessionManagerTest` | 17 | Connect → monitoring flow, full connection stage sequence, target routing for BT/BLE/Wi-Fi/USB and missing-factory fatal error, permission/unsupported fatal errors, malformed bitmap retry, transport failure → reconnect with backoff using fresh transports, recovery, manual disconnect, diagnostic lock exclusion, reconnect counter, generation-token race suppression, unsupported detected protocol flags, `onWake`/`onHostResume`. |

### `:core-fuel` — 78 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `FuelCalculatorTest` | 22 | Priority chain (verified 5E → MAF → MAP speed-density → unavailable), no calibration on 5E, E0/E10/E20 stoich/density, lambda handling, VE and calibration validation, IDLE L/h + null km/L, fuel-cut inference, unavailable reasons, no double trim correction, non-petrol `FuelKind` unavailable without petrol assumptions. |
| `FuelScenarioMatrixTest` | 24 | Explicit 24-scenario matrix across the fuel hierarchy: ECU 5E, MAF with/without lambda, MAP speed-density, unavailable inputs, blends E0/E10/E20, sanitised VE/calibration/AFR overrides, stale/unreliable exclusion, idle/fuel-cut assumptions and no-double-trim invariants. |
| `TripTrackerTest` | 15 | Start/stop dwell and hysteresis, idle vs driving classification, distance/fuel integration, disconnect pauses without splitting or ending, restart/new-ignition detection, dominant method/provenance, valid-fuel fraction, cost, no smoothing of accumulators, speed unknown handling. |
| `HealthCalculatorTest` | 17 | Category weights and 0–100 bounds, missing-data confidence reduction, critical fault listing and score caps, unknown-code handling, optional unsupported sensors, disclaimer/informational flag, evidence gate requiring completed DTC scan + ≥3/4 live categories + confidence ≥45, unverified `--` display. |

`DriveLock` and `DisplaySmoother` behaviour is exercised inside `FuelCalculatorTest`/`TripTrackerTest` and through app-level tests (`AlertsAndSettingsTest`).

### `:core-data` — 44 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `BackupCodecTest` | 16 | Encode/decode round trip for trips, refuels, scans + records, health, maintenance, alerts and settings; schema-v2 vehicles/`vehicleId` round trip; schema-version/reject malformed/truncated JSON; unknown-field tolerance; planner duplicate handling and non-destructive merge preview; v2 restores apply only global settings and never rewrite existing vehicle profiles; v1 backups are marked legacy and keep full active-vehicle settings semantics. |
| `ReportExporterTest` | 6 | CSV headers/escaping/rows for all sections, PDF signature/xref/EOF/structure sanity, report summary statistics separate from consumed fuel, deterministic UTC ordering, pagination, empty reports. |
| `UpdateCheckerTest` | 2 | GitHub release JSON parsing (valid, drafts/prereleases, missing tag/assets) and semantic version comparison. |
| `EncryptedBackupTest` | 9 | Encrypted round-trip and decryption back to plaintext backup; random salt/IV per encryption; wrong password rejection; tampered header/ciphertext detection; malformed/unsupported/out-of-range envelope rejection; password length/iteration validation; plaintext backup compatibility. |
| `RoomMigrationTest` | 6 | Executes the exact production `V1_TO_V2`, `V2_TO_V3`, `V3_TO_V4`, `V4_TO_V5` and `V5_TO_V6` statements against committed schema fixtures with a real SQLite engine; verifies vehicle/app-state seeding, row preservation and `vehicleId` scoping, active-trip re-keying, indexes, v2 schema tables, catalogue columns, `custom_pids` table, `tripStatus`, the v5 `catalogue_cache` table and v6 additive `verifiedRedlineRpm`/`verifiedCoolantWarnC`/`verifiedCoolantCriticalC`/`localPhotoUri` columns without touching existing rows. |
| `BackupTextReaderTest` | 5 | 20,000,000-char import accepted, 20,000,001 rejected with the “limit 20 MB” message, smaller limits enforced and clean reads. |

### `:app` — 72 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `TelemetryMapperTest` | 9 | Freshness windows per priority, stale/unreliable exclusion and `staleKeys`, zero-value validity/future timestamps, drive-lock freshness/≤5 km/h rule, fuel-system status, health mapping from data/DTCs with critical-fault cap, DTC mapper freeze-frame/unknown-code preservation. |
| `AlertsAndSettingsTest` | 6 | Threshold alerts (coolant warn/critical, voltage low/high, RPM, critical stored DTC), alert ordering, edge-triggered alert tracker with hold window, display formatting never fabricates numbers, settings validation ranges and backup settings round trip, STEALTH palette 35% blend/wake math. |
| `PersistenceAndThemeTest` | 5 | Active-trip Room entity round trip, completed-trip entity mapping, health snapshot JSON content/escaping, empty JSON arrays, palette blend math/naming. |
| `VehicleProfileTest` | 3 | i20 profile facts vs assumptions separation, default values (1197 cc, 4 cylinders, E10, VE 82%, calibration 1.0), assumption caveats/range notes and non-fabricated provenance. |
| `BluetoothFacadeStateTest` | 2 | Transitional Bluetooth state detection (turning on/off and BLE turning on/off numeric states) without relying on API-31-only constants; normal on/off states are not flagged as transitioning. |
| `AdapterTargetSettingsTest` | 8 | Default settings have no launch target; round-trips/validation for Bluetooth Classic, BLE (profile fallback to auto), Wi-Fi (rejects invalid persisted endpoints/hosts/ports/timeouts) and USB (invalid descriptors/baud); preserving unrelated fields across targets; target and pairing data excluded from backup maps. |
| `SettingsStoreTest` | 5 | Defaults and one-time legacy migration flag; active-vehicle sync preserving globals/adapter target; v2 global-only backup map; v1 full backup map; invalid map entries; snapshot rollback. |
| `BackupSettingsTest` | 4 | Backup map whitelisting/round trip and vehicle-field scoping semantics. |
| `VehicleSettingsTest` | 4 | `VehicleEntity` ↔ `AppSettings` conversion, per-vehicle fuel assumptions, sanitised values, and manual/blank catalogue identity preservation without legacy i20 fallback. |
| `VehicleCatalogueTest` | 7 | Offline catalogue asset parsing (including schema-2 metadata, aliases, popularity and body style), brand/model cascade lookup, manual fallback, search/alias matching and collapsed duplicates, popular/recent ordering, no silent cross-spec fallback and provenance/validation checks. |
| `VehicleCatalogueRepositoryTest` | 7 | Hybrid repository bundled fallback, Room-cache override preference, explicit provider refresh caching, HTTPS-only URL and oversize/raw schema/provenance/duplicate-ID rejection leaving data untouched, provider failures, cached invalid payload fallback and recent stable ID cap/dedupe. |
| `VehicleArtworkResolverTest` | 2 | Model-specific (Hyundai i20 PB), body-style hint/inference, silhouette and VOLT default tier selection; offline deterministic resolution without invalid resources. |
| `InsightsAggregatorTest` | 4 | Trip totals respect `includedInTotals`, distance-weighted average economy and best/worst trip, refuel price/cost aggregates, latest diagnostics/health/maintenance/alerts and conservative empty/null `--` behavior. |
| `NavigationModelTest` | 2 | Exactly six primary destinations in order (DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY, SETTINGS), matching icon entries, no quick/mode pseudo-destinations, compact labels. |
| `InspectionAndSparklineTest` | 4 | 60 s `SparklineBuffer` ordering/window/pruning/dedupe/cap/non-finite rejection; used-car inspection evidence labels and non-verification of physical items. |

## Real-device validation performed

On a real **K2501** head unit (Android 10/API 29, ARMv7, 1024×600, 160 dpi, root ADB), the 1.0.1 debug APK was installed and exercised:

- Branded `SplashActivity` rendered and transitioned to `MainActivity` after the first-draw dwell.
- Dashboard, six-slot rail and full-screen edge-to-edge layout rendered without the previous blocking top panel or system-bar overlap at 1024×600.
- QUICK drawer, About dialog (new logo/branding + vehicle profile facts/assumptions) and encrypted-backup dialog including validation error were exercised; no crash/FATAL EXCEPTION in logcat.
- K2501 standard Bluetooth stack was confirmed broken at the ROM level (details/evidence in `DEVICE_VALIDATION.md`) — not an app test failure.

**4.0.0 Royal Obsidian UI (bottom dock, 1024×600 DRIVE layout, compact portrait, secondary
screens/dialogs, Canvas artwork rendering) has not been visually validated on a device or JVM
renderer; the visual gate is BLOCKED as described above.** The garage, per-vehicle settings, Room migrations on a real
install with data (including v4→v5), and v1/v2 backup restore with additive v3 fields also require
on-device validation. Provider catalogue refresh has only been tested with fake provider/cache
implementations and URL/size/schema validation; no live external provider was exercised.

## What is not covered by automated tests or this validation

- **All physical hardware validation (Checkpoint A and 3.0.x): NOT VERIFIED.** No physical Bluetooth Classic, BLE, Wi-Fi TCP or USB/OTG adapter has been exercised against an ECU/vehicle. Fake transports/fixtures cannot prove real adapter timing, firmware quirks or ECU compatibility; see [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md).
- Physical ELM327 Bluetooth Classic connection, adapter quirks (timing, clone firmware quirks, header formats, voltage sag, multi-ECU responses) and vehicle ECU communication — **not tested**; blocked on the tested K2501 by its ROM Bluetooth stack, and not yet tested on another phone/vehicle.
- BLE hardware/GATT framework behaviour (`BluetoothGatt`, `BluetoothLeScanner`, permissions, MTU/notification quirks across Android vendors), Wi-Fi no-internet network binding on real OEMs, and Android USB host/OTG permission/claim/detach flows are **not covered by JVM tests** (the app module has no Robolectric/instrumented tests for these facades) and are **not hardware-verified**.
- Real Wi-Fi adapter firmware behaviour, real USB serial clone revisions, OTG hubs/power, and Android 10 head-unit compatibility for BLE/Wi-Fi/USB remain untested.
- Actual fuel accuracy against real refuels; estimated `5E`/MAF/MAP values on a running i20 — **not tested**.
- Instrumented Android UI tests (fragments interaction on rotation, process death/instrumentation), Room DAO SQL execution on device beyond compile/KSP validation and the JVM migration-SQL check, real SAF document picker writes/reads, FileProvider share sheet, Bluetooth/BLE/USB permissions flows on API 29–35, FGS lifecycle across OEM battery managers, and notification delivery — require instrumentation/physical testing on a working device.
- **Multi-vehicle garage/scoping/delete/restore on device**: JVM tests cover migration SQL, settings sync/rollback, backup planner/codec and vehicle settings; Room DAO/vehicle-scoped flow/delete/restore integration and the garage UI require instrumentation/Robolectric or a real device.
- Backup encryption/decryption UI end-to-end write/restore on a working device: JVM codec tests pass and the K2501 dialog/validation path was observed, but a full encrypted save + restore cycle on device remains to be tested (including multi-vehicle and legacy schema-v1 files).
- Android API 36/37 runtime behaviour and API 24–35 device-specific permission/FGS flows are not verified; compilation/lint and JVM helpers only cover the guards. No speculative API 37 permission is declared.
- **Rendered visual verification is BLOCKED in this environment**: the mandatory real 1024×600 / 160 dpi Demo-preview capture compared with `docs/design/target_dashboard.png` (and compact portrait render) could not run. Bundled SDK `adb` is x86-64 (`Exec format error` on aarch64 Termux), no device is attached, and no Robolectric/Paparazzi artifacts exist in the offline Gradle cache. No screenshots were fabricated. Tag `v4.0.0` and GitHub Release were published under explicit
maintainer authorization with the visual gate still not passed.

See [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md) for the manual test matrix and current check-off status, and [ADAPTER_COMPATIBILITY.md](ADAPTER_COMPATIBILITY.md) for the adapter/transport verification matrix.
