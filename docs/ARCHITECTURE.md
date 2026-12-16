# Architecture

## Modules

```
:app (Android application, com.volt.autoscan)
 ├─ :core-obd   pure Kotlin/JVM — protocol, transports, session, diagnostics
 ├─ :core-fuel  pure Kotlin/JVM — fuel, trip, lock, health engines
 └─ :core-data  Android library — Room, repository, reports, backup, update parser
```

Dependencies point inward: `:app` depends on all three; `:core-data` depends on `:core-obd` (entities use DTC models where needed); `:core-obd` and `:core-fuel` have no Android dependencies and are plain JVM modules.

## `:core-obd`

- **`ObdTransport` / `BluetoothSppTransport`** — byte transport abstraction. `BluetoothSppTransport` uses Bluetooth Classic RFCOMM (`createRfcommSocketToServiceRecord` with secure UUID `00001101-0000-1000-8000-00805F9B34FB`, falling back to the Android insecure reflection channel `createInsecureRfcommSocket` when the secure socket fails). `FakeObdTransport` scripts responses for tests.
- **`Elm327Client`** — sends `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH1`/`ATH0` as needed, negotiates protocol (`ATSP0`), reads `ATI`/`ATRV`-like identity fields, verifies ECU presence with `0100` (non-`NO DATA`/`UNABLE TO CONNECT`/`SEARCHING`), and strips echo/SEARCHING/`>` prompts. All commands have bounded timeouts and malformed responses become typed `ObdError`s.
- **`SensorDiscovery` + `PidCatalog` + `PidDecoder`** — Mode 01 bitmap queries (`0100`, `0120`, `0140`, `0160`, `0180`, `01A0`, `01C0`) discover advertised PIDs and continue across the supported-PID bitmap chain. 56 PIDs are catalogued with unit, priority (FAST ≤2.5 s, MEDIUM ≤6 s, SLOW ≤15 s freshness), decimals and valid range. Decoding handles multi-frame/ISO-TP style multi-line responses where relevant and validates lengths/ranges; out-of-range or malformed values are `UNRELIABLE`, never accepted as numbers.
- **`MonitorEngine`** — polls FAST/MEDIUM/SLOW PIDs in separate cadences, records `SensorRecord` (status, last value, timestamps, success/failure counters, last error/detail), marks sensors `UNRELIABLE` after consecutive bad answers, and publishes `Measurement` objects with reliability/provenance.
- **`ObdSessionManager`** — owns the connection state machine: `Disconnected → Connecting → Initializing → Discovering → Monitoring`; on I/O failure with desired connection it enters `Reconnecting(name, attempt, retryInMs, lastError)` with exponential backoff, and preserves upper-layer state (trip continues across reconnects; only `Monitoring` samples are integrated). Exposes `state`, `measurements`, `sensors`, `isDesiredConnected`, `connectedAddress`; methods `connect`, `disconnect`, `reconnectNow`, `withDiagnostic`.
- **`Diagnostics`** — `DiagnosticOperations` sends Mode 03/07/0A/02 and Mode 04 using the session's diagnostic lock, capturing raw response text, parse failures and whether the ECU answered each mode. Never clears codes implicitly.
- **`Dtc`** — pure DTC decode (2-byte and 3-byte formats, `P/C/B/U` prefixes) and an offline catalogue of 138 common codes with description, category, severity (`CRITICAL`/`WARNING`/`INFO`/`UNKNOWN`), likely causes and next checks. Unknown codes are preserved as raw codes.

## `:core-fuel`

- **`FuelCalculator`** — deterministic priority chain:
  1. `PID 5E` (engine fuel rate) if a fresh, valid, verified reply exists → `ECU_MEASURED`; never multiplied by calibration or fuel-trim corrections.
  2. `MAF` + stoichiometric AFR from fuel blend (E0 14.7, E10 14.1, E20 13.6) and fuel density, using lambda when available and reliable; optional calibration factor applies.
  3. `MAP` speed-density using RPM, MAP, IAT, displacement, VE, cylinder count and stoichiometry; calibration factor applies.
  4. Otherwise `UNAVAILABLE` with reason/notes.
  Fuel trims are not applied twice. IDLE yields L/h and km/L `null`. Fuel-cut deceleration is flagged separately as inferred. `DisplaySmoother` smooths only the displayed value (α = 0.25, resets after 2.5 s gaps); trip accumulators use unsmoothed values.
- **`TripTracker`** — engine-on/off detection from RPM/speed with hysteresis and dwell (~0.7 s start, ~4 s stop), distances and fuel integrated from raw valid samples, driving/idle/unclassified classification (speed vs. threshold, idle = engine running & stationary), per-method and valid-fuel seconds, cost from the configured price. `restore()` rehydrates a persisted trip; PID 0x1F runtime jumps or ignition evidence trigger a new session. Disconnection pauses integration without splitting/finishing the trip (increments interruption count).
- **`DriveLock`** — `DriveLockState(locked, reason)`; unlocked only when the fresh speed reading (≤3 s old) exists and is ≤5 km/h.
- **`HealthCalculator`** — 0–100 overall from five weighted categories (Engine 25, Fuel system 20, Cooling 15, Charging 15, Sensor reliability 25; weights renormalise when a category has no data), confidence based on coverage, critical faults always listed and cap the score, optional unsupported sensors never penalise.

## `:core-data`

- **Room** (`VoltDatabase`, version 1, `exportSchema=true`): `trips`, `active_trip` (single row id=1), `refuels`, `dtc_scans`, `dtc_records`, `health_snapshots`, `maintenance_items`, `alert_events`.
- **`VoltRepository`** — flows for UI (`trips`, `refuels`, `dtcScans`, `healthSnapshots`, `maintenanceItems`, `alertEvents`, `latestHealth`) and suspend queries/mutations for coordinator/service/reports/backup. Restore executes in a single Room transaction with re-keyed IDs.
- **Reports** — `ReportBuilder` creates `ReportData` (trips, refuels, scans, health, maintenance, summary statistics), `CsvExporter` emits RFC-4180 style CSV, `ReportPdf` builds a minimal valid PDF with the embedded `PdfWriter` (no external PDF library).
- **Backup** — `BackupCodec` encodes/decodes versioned JSON with a schema check and strict parsing; `BackupPlanner` compares a decoded `BackupDocument` against `ExistingSnapshot` using content keys, producing a `BackupPreview` (new rows per type, settings changes, duplicates skipped) and a `BackupMergePlan`. Only listed settings keys are updated.
- **Update** — `UpdateChecker.kt` (`ReleaseJsonParser`) parses GitHub's latest-release JSON (pure Kotlin, tolerant of missing fields, rejects drafts/prereleases/no tag) and semver-compares with the installed version.

## `:app`

- **`VoltApp` / `AppGraph`** — manual DI at Application scope: Room DB, repository, settings store, theme controller, Bluetooth facade, alert notifier, OBD session manager (transport factory = Bluetooth facade), telemetry coordinator. `connectAdapter()` checks permission, remembers adapter, connects, starts `ObdMonitorService`. `disconnectAdapter()` disables auto-reconnect, disconnects, stops service. `resumeOnLaunch()` attempts auto-reconnect once per process when enabled + permission + Bluetooth on.
- **`TelemetryCoordinator`** — single 250 ms loop on `Dispatchers.Default`:
  - filters measurements through `TelemetryMapper.usable` (reliability `WORKING`, finite value, age ≤ priority max: FAST 2.5 s, MEDIUM 6 s, SLOW/EVENT 15 s), collecting stale keys;
  - computes `FuelCalculator` result, smoothed display value, trend (rising/falling/steady with epsilon deadband), km/L and L/100 km (null on idle);
  - computes `DriveLockState` from fresh speed (≤3 s, ≤5 km/h);
  - drives `TripTracker`, persists `active_trip` at most every 2 s and on interruption, saves completed trips and auto-resets on new ignition;
  - builds health assessment when live data or a stored scan exists; saves a health snapshot on signature change or at most every 60 s when confidence ≠ NONE;
  - evaluates passive alerts (`AlertEvaluator` with coolant, voltage, RPM and critical stored DTC rules); `AlertTracker` emits edge-triggered episodes, writes `alert_events`, invokes alert notifications and `ThemeController.wake()`;
  - exposes `fuelUi`, `activeTrip`, `health`, `scan`, `alerts`, `scanning`, `lastActionMessage`;
  - actions `scanDtc()`, `clearDtc()` (re-checks parked lock), `resetCurrentSession()` (parked-only), `resetTotals()` (parked-only, marks prior trips excluded), `reloadScanState()`.
- **`TelemetryMapper`** — maps measurements to fuel inputs and health DTCs; computes freshness, engine-running state, drive lock; maps scan results to `DtcRecordEntity`; validates settings ranges.
- **`Alerts.kt`** — `AlertEvaluator`, `AlertTracker`, `DisplayFormat` (fuel value/provenance strings, durations, km/L formatting), `AlertThresholds`, `SettingsValidator`.
- **`Settings.kt` / `SettingsStore`** — `AppSettings` (defaults for the 2011 i20 1.2 Kappa MPI, 1197 cc, 4 cyl, E10, VE 0.82, calibration 1.0, gauge max 30 L/h, thresholds, currency ₹), SharedPreferences-backed StateFlow store, `BackupSettings.toMap/applyMap` for portable, validated settings backup.
- **`ThemeController` / `VoltPalette`** — pure colour math (`VoltPalette.dim(Night, 0.35f)` for STEALTH; `VoltPalette.baseFor(mode)`); STEALTH wake timer (15 s, re-triggerable by persistent alerts, throttled).
- **`BluetoothFacade`** — guarded Bluetooth adapter access: `isSupported`, `isEnabled`, `bondedDevices`, `transportFor` (throws typed `ObdException` with clear messages for off/missing/permission).
- **`BluetoothPermissions`** — version-aware runtime permission arrays: API 31+ `BLUETOOTH_CONNECT` (and scan where needed), API 29–30 fine location for discovery, API 33+ notifications; `missing()` helper.
- **`ObdMonitorService`** — foreground service (`connectedDevice`), channel `volt_monitor`, notification ID 4201, ongoing notification with Disconnect action, `START_STICKY` with self-stop if not desired, updates notification on session state; `AlertNotifier` posts alert notifications on channel `volt_alerts` with PendingIntent opening MainActivity to the Alert centre (`EXTRA_OPEN=notifications`).
- **UI (`MainActivity` + fragments + custom views)**:
  - `activity_main.xml`: `DrawerLayout` with horizontal `main_row` (left rail 88dp [gone by default], fragment container, right rail 88dp) and end `quick_drawer`. Window insets applied as padding to the root; quick drawer width capped to 86% of screen width. Rail slot views are reparented between rails when the setting changes.
  - `FuelGaugeView`: Canvas gauge (see README).
  - `MetricCardView`: bottom-strip cards via `view_metric_card.xml`.
  - `RailSlotView` + `NavIconView`: rail slots with Canvas-drawn icons and optional badge.
  - `DashboardFragment`: observes palette, `fuelUi`, settings, health, alerts, session state and measurements; shows only fresh validated readings (`TelemetryMapper.usable`).
  - `EngineFragment`: fuel transparency card + live sensor rows for advertised/tested PIDs; palette changes rebuild the programmatic content.
  - `AdvancedFragment`: diagnostics scan/clear dialogs, code cards, freeze frame, health card, report/backup/restore/update buttons.
  - `HistoryFragment` + `HistoryAdapter` + `HistoryRow`: tabs, list rows with badges and inline actions (delete refuel, maintenance complete/reopen/delete), Reset Totals flow, Data tab panel.
  - `Dialogs`: `showRefuel`, `showNotifications`, `showVehicleHealth`, `showSettings`, `showResetCurrentSession`, `showMaintenance`; every mutation re-checks the drive lock at confirm time; forms validate ranges with inline error lines.
  - `Ui.kt`: `DialogHost` (AlertDialog with rounded palette-aware surface, width min(92%/88% screen, 760dp), height ≤88% screen), `DialogAction`, typography/button/field/card helpers.
  - `MainActivity`: rail construction, fragment switching, QUICK drawer, MODE dialog, permission launchers, Connection dialog (bonded devices, live state, disconnect, reconnect, Bluetooth settings shortcut), report export (FileProvider share), backup create document / restore open document with size limit, restore preview/merge, manual update check with trusted URL check.
- **Threading** — coordinator loop and Room operations run on `Dispatchers.Default`; UI collects StateFlows with `repeatOnLifecycle(STARTED)` on `lifecycleScope`/`viewLifecycleOwner.lifecycleScope`. `MainActivity` uses `lifecycleScope.launch { withContext(IO) { ... } }` for report/backup file I/O.

## Data flow summary

```
ELM327 ── RFCOMM ──> ObdSessionManager ── StateFlow<Measurement/SensorRecord/SessionState>
                                   │
                          TelemetryCoordinator (250 ms loop)
                     ┌─────────────┼───────────────┬────────────────┐
              FuelCalculator  TripTracker   HealthCalculator   AlertEvaluator
                     │             │               │                 │
               FuelUiState   active trip +   HealthSnapshots   alert events +
                     │       completed trips (Room)            AlertNotifier
                     └─────────────┴───────────────┴────────────────┘
                                   │ StateFlows
                         MainActivity / Fragments / Dialogs
                                   │
                       VoltRepository (Room) ── Reports / Backup JSON
```
