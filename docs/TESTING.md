# Testing

## Running the test suite

```bash
# Full stage/final verification
./gradlew assembleDebug testDebugUnitTest lintDebug

# Final verification including release build (unsigned without a keystore)
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease
```

JVM unit tests run on the host JDK (target bytecode 17). JUnit 4 XML reports are written to `<module>/build/test-results/testDebugUnitTest/TEST-*.xml` for Android modules and `core-fuel/build/test-results/test/TEST-*.xml` for the pure-Kotlin `:core-fuel` module. A root `testDebugUnitTest` alias in `build.gradle.kts` depends on `:core-fuel:test`, so the command `./gradlew testDebugUnitTest` runs every module's unit tests (127 total).

Latest verified result: **127 tests, 0 failures, 0 errors, 0 skipped**.

## Test inventory

### `:core-obd` — 43 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `Elm327ClientTest` | 9 | AT init sequence, adapter identity, protocol negotiation, `0100` ECU verification, `NO DATA` / `UNABLE TO CONNECT` / `SEARCHING` handling, malformed replies, timeouts. |
| `PidDecoderTest` | 12 | Mode 01 byte/word decoding for RPM, speed, coolant, MAP, IAT, MAF, load, throttle, fuel rate, trims, lambda, voltage; range validation; malformed lengths; multi-line responses. |
| `SensorDiscoveryTest` | 5 | Supported-PID bitmap parsing, multi-bitmap chain following, unsupported ranges, malformed bitmap handling. |
| `MonitorEngineTest` | 6 | Polling cadence by priority, reliability transitions to `UNRELIABLE` after failures, recovery, stale timestamps, reliability/provenance propagation. |
| `ObdSessionManagerTest` | 6 | Connect → monitoring flow, transport failure → reconnect with backoff, recovery, manual disconnect, diagnostic lock exclusion, reconnect counter. |
| `DiagnosticsTest` | 5 | Mode 03/07/0A/02 requests and parsing, multiple codes, empty/no-data responses, Mode 04 clear request/ack, warnings. |

### `:core-fuel` — 47 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `FuelCalculatorTest` | 20 | Priority chain (verified 5E → MAF → MAP speed-density → unavailable), no calibration on 5E, E0/E10/E20 stoich/density, lambda handling, VE and calibration validation, IDLE L/h + null km/L, fuel-cut inference, unavailable reasons, no double trim correction. |
| `TripTrackerTest` | 14 | Start/stop dwell and hysteresis, idle vs driving classification, distance/fuel integration, disconnect pauses without splitting or ending, restart/new-ignition detection, dominant method/provenance, valid-fuel fraction, cost, no smoothing of accumulators, speed unknown handling. |
| `HealthCalculatorTest` | 13 | Category weights and 0–100 bounds, missing-data confidence reduction, critical fault listing and score caps, unknown-code handling, optional unsupported sensors, disclaimer/informational flag. |

`DriveLock` and `DisplaySmoother` behaviour is exercised inside `FuelCalculatorTest`/`TripTrackerTest` and through app-level tests (`AlertsAndSettingsTest`).

### `:core-data` — 17 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `BackupCodecTest` | 9 | Encode/decode round trip for trips, refuels, scans + records, health, maintenance, alerts and settings; schema-version rejection; malformed/truncated JSON rejection; unknown-field tolerance. |
| `ReportExporterTest` | 6 | CSV headers/escaping/rows for all sections, PDF signature/structure sanity, report summary statistics, deterministic ordering, vehicle/app metadata. |
| `UpdateCheckerTest` | 2 | GitHub release JSON parsing (valid, drafts/prereleases, missing tag/assets) and semantic version comparison. |

### `:app` — 20 tests

| Class | Tests | Coverage |
| --- | --- | --- |
| `TelemetryMapperTest` | 9 | Freshness windows per priority, stale/unreliable exclusion and `staleKeys`, drive-lock freshness/3 s window/≤5 km/h rule, engine-running detection, fuel-input mapping, health mapping from DTCs, DTC mapper freeze-frame attachment. |
| `AlertsAndSettingsTest` | 6 | Threshold alerts (coolant warn/critical, voltage low/high, RPM, critical stored DTC), alert ordering, edge-triggered alert tracker behaviour, settings validation ranges, backup settings round trip, currency/price handling. |
| `PersistenceAndThemeTest` | 5 | Active-trip Room entity round trip, completed-trip entity mapping, health snapshot JSON content/escaping, empty JSON arrays, STEALTH palette blend math (35% emphasis toward `#0A0D12`) and palette names. |

## What is not covered by automated tests here

- Android framework UI (fragments, dialogs, drawer, custom Canvas drawing) — compiled, linted and manually reviewed, but not executed on a device or emulator in this environment.
- Room DAO SQL execution on device — SQL is compiled and validated by KSP/Room at build time; repository behaviour relies on Room's generated code.
- Bluetooth RFCOMM, permission dialogs, SAF document pickers, FileProvider sharing, foreground service lifecycle, notifications — require instrumentation or physical testing.
- Real ELM327 firmware variants and vehicle ECU behaviour.

See [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md) for the manual test matrix.
