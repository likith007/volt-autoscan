# Testing

## Running the test suite

```bash
# Stage/full verification
./gradlew assembleDebug testDebugUnitTest lintDebug

# Final verification including release build (unsigned without a keystore)
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

JVM unit tests run on the host JDK (target bytecode 17). JUnit 4 XML reports are written to `<module>/build/test-results/testDebugUnitTest/TEST-*.xml` for Android modules (`:app`, `:core-obd`, `:core-data`) and `core-fuel/build/test-results/test/TEST-*.xml` for the pure-Kotlin `:core-fuel` module. The root `testDebugUnitTest` alias in `build.gradle.kts` depends on `:core-fuel:test`, so `./gradlew testDebugUnitTest` runs every module's unit tests.

**Latest verified result (final 1.0.1 clean forced build): 168 tests, 0 failures, 0 errors, 0 skipped.**

For reference, counts per module (from the final XML reports):

- `:core-obd` — **47**
- `:core-fuel` — **71**
- `:core-data` — **25**
- `:app` — **25**

Use `--rerun-tasks` (or delete build directories) when verifying launcher resources; incremental resource merging has previously missed added/deleted `mipmap-anydpi` directories in this Termux environment.

## Test inventory

### `:core-obd` — 47 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `Elm327ClientTest` | 9 | AT init sequence, adapter identity, protocol negotiation, `0100` ECU verification, `NO DATA`/`UNABLE TO CONNECT`/`SEARCHING` handling, malformed replies, timeouts, negative/robust parsing cases. |
| `PidDecoderTest` | 15 | Mode 01 byte/word decoding for RPM, speed, coolant, MAP, IAT, MAF, load, throttle, fuel rate, trims, lambda, voltage; range validation; malformed lengths; headerless/formatted multi-line responses, 11-bit CAN/ISO-TP reassembly, per-ECU payload selection and negative `7F` handling. |
| `SensorDiscoveryTest` | 5 | Supported-PID bitmap parsing, multi-bitmap chain following, unsupported ranges, malformed bitmap handling. |
| `MonitorEngineTest` | 6 | Polling cadence by priority, reliability transitions to `UNRELIABLE` after failures, recovery, stale timestamps, reliability/provenance propagation. |
| `ObdSessionManagerTest` | 7 | Connect → monitoring flow, transport failure → reconnect with backoff, recovery, manual disconnect, diagnostic lock exclusion, reconnect counter, generation-token race suppression (stale connection jobs cannot publish over newer state). |
| `DiagnosticsTest` | 5 | Mode 03/07/0A/02 requests and parsing, multiple codes/ECUs, empty/no-data responses, Mode 04 clear request/ack, warnings. |

### `:core-fuel` — 71 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `FuelCalculatorTest` | 20 | Priority chain (verified 5E → MAF → MAP speed-density → unavailable), no calibration on 5E, E0/E10/E20 stoich/density, lambda handling, VE and calibration validation, IDLE L/h + null km/L, fuel-cut inference, unavailable reasons, no double trim correction. |
| `FuelScenarioMatrixTest` | 24 | Explicit 24-scenario matrix across the fuel hierarchy: ECU 5E, MAF with/without lambda, MAP speed-density, unavailable inputs, blends E0/E10/E20, sanitised VE/calibration/AFR overrides, stale/unreliable exclusion, idle/fuel-cut assumptions and no-double-trim invariants. |
| `TripTrackerTest` | 14 | Start/stop dwell and hysteresis, idle vs driving classification, distance/fuel integration, disconnect pauses without splitting or ending, restart/new-ignition detection, dominant method/provenance, valid-fuel fraction, cost, no smoothing of accumulators, speed unknown handling. |
| `HealthCalculatorTest` | 13 | Category weights and 0–100 bounds, missing-data confidence reduction, critical fault listing and score caps, unknown-code handling, optional unsupported sensors, disclaimer/informational flag. |

`DriveLock` and `DisplaySmoother` behaviour is exercised inside `FuelCalculatorTest`/`TripTrackerTest` and through app-level tests (`AlertsAndSettingsTest`).

### `:core-data` — 25 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `BackupCodecTest` | 9 | Encode/decode round trip for trips, refuels, scans + records, health, maintenance, alerts and settings; schema-version/reject malformed/truncated JSON; unknown-field tolerance; planner duplicate handling and non-destructive merge preview. |
| `ReportExporterTest` | 6 | CSV headers/escaping/rows for all sections, PDF signature/xref/EOF/structure sanity, report summary statistics separate from consumed fuel, deterministic UTC ordering, pagination, empty reports. |
| `UpdateCheckerTest` | 2 | GitHub release JSON parsing (valid, drafts/prereleases, missing tag/assets) and semantic version comparison. |
| `EncryptedBackupTest` | 8 | Encrypted round-trip and decryption back to plaintext backup; random salt/IV per encryption; wrong password rejection; tampered header/ciphertext detection; malformed/unsupported/out-of-range envelope rejection; password length/iteration validation; plaintext backup compatibility. |

### `:app` — 25 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `TelemetryMapperTest` | 9 | Freshness windows per priority, stale/unreliable exclusion and `staleKeys`, zero-value validity/future timestamps, drive-lock freshness/≤5 km/h rule, fuel-system status, health mapping from data/DTCs with critical-fault cap, DTC mapper freeze-frame/unknown-code preservation. |
| `AlertsAndSettingsTest` | 6 | Threshold alerts (coolant warn/critical, voltage low/high, RPM, critical stored DTC), alert ordering, edge-triggered alert tracker with hold window, display formatting never fabricates numbers, settings validation ranges and backup settings round trip, STEALTH palette 35% blend/wake math. |
| `PersistenceAndThemeTest` | 5 | Active-trip Room entity round trip, completed-trip entity mapping, health snapshot JSON content/escaping, empty JSON arrays, palette blend math/naming. |
| `VehicleProfileTest` | 3 | i20 profile facts vs assumptions separation, default values (1197 cc, 4 cylinders, E10, VE 82%, calibration 1.0), assumption caveats/range notes and non-fabricated provenance. |
| `BluetoothFacadeStateTest` | 2 | Transitional Bluetooth state detection (turning on/off and BLE turning on/off numeric states) without relying on API-31-only constants; normal on/off states are not flagged as transitioning. |

## Real-device validation performed

On a real **K2501** head unit (Android 10/API 29, ARMv7, 1024×600, 160 dpi, root ADB), the 1.0.1 debug APK was installed and exercised:

- Branded `SplashActivity` rendered and transitioned to `MainActivity` after the first-draw dwell.
- Dashboard, six-slot rail and full-screen edge-to-edge layout rendered without the previous blocking top panel or system-bar overlap at 1024×600.
- QUICK drawer, About dialog (new logo/branding + vehicle profile facts/assumptions) and encrypted-backup dialog including validation error were exercised; no crash/FATAL EXCEPTION in logcat.
- K2501 standard Bluetooth stack was confirmed broken at the ROM level (details/evidence in `DEVICE_VALIDATION.md`) — not an app test failure.

## What is not covered by automated tests or this validation

- Physical ELM327 Bluetooth Classic connection, adapter quirks (timing, clone firmware quirks, header formats, voltage sag, multi-ECU responses) and vehicle ECU communication — **not tested**; blocked on the tested K2501 by its ROM Bluetooth stack, and not yet tested on another phone/vehicle.
- Actual fuel accuracy against real refuels; estimated `5E`/MAF/MAP values on a running i20 — **not tested**.
- Instrumented Android UI tests (fragments interaction on rotation, process death/instrumentation), Room DAO SQL execution on device beyond compile/KSP validation, real SAF document picker writes/reads, FileProvider share sheet, Bluetooth permissions flows on API 31+/33+, FGS lifecycle across OEM battery managers, and notification delivery — require instrumentation/physical testing on a working-Bluetooth device.
- Backup encryption/decryption UI end-to-end write/restore on a working device: JVM codec tests pass and the K2501 dialog/validation path was observed, but a full encrypted save + restore cycle on device remains to be tested.

See [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md) for the manual test matrix and current check-off status.
