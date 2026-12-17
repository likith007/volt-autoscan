# Architecture

## Modules

```
:app (Android application, com.volt.autoscan)
 ├─ :core-obd   pure Kotlin/JVM — protocol, transports, session, diagnostics
 ├─ :core-fuel  pure Kotlin/JVM — fuel, trip, lock, health engines
 └─ :core-data  Android library — Room, repository, reports, backup, update parser
```

Dependencies point inward: `:app` depends on the three core modules; `:core-data` depends on `:core-obd` where DTC models are needed; `:core-obd` and `:core-fuel` are pure JVM modules (JUnit tests run on host). `:core-data` uses Room/KAPT + `org.json` for JVM tests. Version 1.0.1, `versionCode` 2, minSdk 29, compile/targetSdk 35, JVM 17.

## `:core-obd`

- **`ObdTransport` / `BluetoothSppTransport`** — byte transport abstraction. `BluetoothSppTransport` uses Bluetooth Classic RFCOMM: `createRfcommSocketToServiceRecord` with SPP UUID `00001101-0000-1000-8000-00805F9B34FB`, falling back to the Android insecure reflection channel `createInsecureRfcommSocket` when the secure socket fails. The failed secure socket is closed before the fallback is created, and all failure/cancellation paths close sockets and streams. `FakeObdTransport` scripts responses for tests.
- **`Elm327Client`** — sends `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH1`/`ATH0` as needed, negotiates protocol (`ATSP0`), reads identity/voltage fields, verifies ECU presence with `0100` (not `NO DATA`/`UNABLE TO CONNECT`/`SEARCHING`), and handles adapter prompts/noise (`SEARCHING`, `BUS INIT`, `NO DATA`, `UNABLE TO CONNECT`, `CAN ERROR`) with bounded timeouts and cancellation. Malformed/negative responses become typed `ObdError`s or `MALFORMED`/`UNSUPPORTED_COMMAND` results rather than numbers.
- **`SensorDiscovery` + `PidCatalog` + `PidDecoder`** — Mode 01 bitmap queries (`0100`, `0120`, `0140`, `0160`, `0180`, `01A0`, `01C0`) discover advertised PIDs and continue across the supported-PID bitmap chain. 56 PIDs are catalogued with unit, priority (FAST ≤2.5 s, MEDIUM ≤6 s, SLOW ≤15 s freshness), decimals and valid range. Decoding tolerates echo/headerless lines, formatted multi-frame `N:`/colon lines, 11-bit CAN headers with ISO-TP length/frame reassembly, per-ECU payload selection, multi-line DTC continuations and negative `7F` replies (`11`/`12` unsupported, others malformed); out-of-range/malformed values are `UNRELIABLE`, never accepted as numbers.
- **`MonitorEngine`** — polls FAST/MEDIUM/SLOW PIDs at separate cadences, records `SensorRecord` (status, last value, timestamps, success/failure counters, last error/detail), marks sensors `UNRELIABLE` after consecutive bad answers, and publishes `Measurement` objects with reliability/provenance.
- **`ObdSessionManager`** — owns the connection state machine: `Disconnected → Connecting → Initializing → Discovering → Monitoring`; on I/O failure with desired connection it enters `Reconnecting(name, attempt, retryInMs, lastError)` with exponential backoff. Generation tokens and atomic locked state/publication ensure superseded connection/reconnect jobs cannot overwrite newer state; cancellation/manual disconnect are race-safe. Preserves upper-layer session state (trip continues across reconnects; only `Monitoring` samples are integrated). Exposes `state`, `measurements`, `sensors`, `isDesiredConnected`, `connectedAddress`; methods `connect`, `disconnect`, `reconnectNow`, `withDiagnostic`.
- **`Diagnostics`** — `DiagnosticOperations` sends Mode 03/07/0A/02 and Mode 04 using the session's diagnostic lock, capturing raw response text, multi-ECU responses, parse failures and whether the ECU answered each mode. Never clears codes implicitly.
- **`Dtc`** — pure DTC decode (2/3-byte formats, `P/C/B/U` prefixes, multi-line continuations) and an offline catalogue of 138 common codes with description, category, severity (`CRITICAL`/`WARNING`/`INFO`/`UNKNOWN`), likely causes and next checks. Unknown codes are preserved as raw codes.

## `:core-fuel`

- **`FuelCalculator`** — deterministic priority chain:
  1. `PID 5E` (engine fuel rate) if a fresh, valid, verified reply exists → `ECU_MEASURED`; never multiplied by calibration or fuel-trim corrections.
  2. `MAF` + stoichiometric AFR from fuel blend (E0 14.7, E10 14.1, E20 13.6) and fuel density, using lambda when available and reliable; optional calibration factor applies.
  3. `MAP` speed-density using RPM, MAP, IAT, displacement, VE, cylinder count and stoichiometry; optional calibration factor applies.
  4. Otherwise `UNAVAILABLE` with reason/notes.
  Effective calibration/AFR overrides are sanitised (finite values within ranges; AFR 5.0–25.0, density 0.5–1.2, etc.) and propagated consistently into MAF and speed-density; assumptions are listed only for valid overrides. Fuel trims are not applied twice. IDLE yields L/h and km/L `null`. Fuel-cut deceleration is flagged separately as inferred. `DisplaySmoother` smooths only the displayed value (α = 0.25, resets after 2.5 s gaps); trip accumulators use unsmoothed values.
- **`TripTracker`** — engine-on/off detection from RPM/speed with hysteresis and dwell (~0.7 s start, ~4 s stop), distances and fuel integrated from raw valid samples, driving/idle/unclassified classification (speed threshold, idle = engine running & stationary), per-method and valid-fuel seconds, cost from configured price. `restore()` rehydrates a persisted trip; PID 0x1F runtime jumps or ignition evidence trigger a new session. Disconnection pauses integration without splitting/finishing the trip (increments interruption count).
- **`DriveLock`** — `DriveLockState(locked, reason)`; unlocked only when a fresh speed reading (≤3 s old) exists and is ≤5 km/h.
- **`HealthCalculator`** — 0–100 overall from five weighted categories (Engine 25, Fuel system 20, Cooling 15, Charging 15, Sensor reliability 25; weights renormalise when a category has no data), confidence based on coverage, critical faults always listed and cap the score, optional unsupported sensors never penalise.

## `:core-data`

- **Room** (`VoltDatabase`, version 1, `exportSchema=true`, schema JSON under `core-data/schemas`): `trips`, `active_trip` (single row id=1), `refuels`, `dtc_scans`, `dtc_records`, `health_snapshots`, `maintenance_items`, `alert_events`.
- **`VoltRepository`** — flows for UI (`trips`, `refuels`, `dtcScans`, `healthSnapshots`, `maintenanceItems`, `alertEvents`, `latestHealth`) and suspend queries/mutations for coordinator/service/reports/backup. Restore executes in a single Room transaction with re-keyed IDs.
- **Reports** — `ReportBuilder` creates `ReportData` (trips, refuels, scans, health, maintenance, summary statistics), `CsvExporter` emits RFC-4180 style CSV, `ReportPdf` builds a minimal valid PDF with an embedded `PdfWriter` (no external PDF library).
- **Backup** — `BackupCodec` encodes/decodes versioned JSON with strict schema/type checks; `BackupPlanner` compares a decoded `BackupDocument` against `ExistingSnapshot` using content keys, producing a non-destructive `BackupPreview` (new rows per type, settings changes, duplicates skipped) and a `BackupMergePlan`. Only whitelisted settings keys are updated. `EncryptedBackup` optionally wraps the codec JSON in an authenticated envelope (`volt-autoscan-backup-encrypted`, version 1; PBKDF2WithHmacSHA256 210,000 default iterations accepted 10k–2M; AES-256-GCM with 16-byte random salt, 12-byte random IV and authenticated header AAD); plaintext JSON remains supported.
- **Update** — `UpdateChecker.kt` (`ReleaseJsonParser`) parses GitHub's latest-release JSON (pure Kotlin, tolerant of missing fields, rejects drafts/prereleases/no tag) and semver-compares with the installed version.

## `:app`

- **`VoltApp` / `AppGraph`** — manual DI at Application scope: Room DB, repository, settings store, theme controller, Bluetooth facade, alert notifier, OBD session manager (transport factory = Bluetooth facade), telemetry coordinator. `connectAdapter()` checks permission, remembers adapter, connects, starts `ObdMonitorService`. `disconnectAdapter()` disables auto-reconnect, disconnects, stops service. `resumeOnLaunch()` attempts auto-reconnect once per process when enabled + permission + Bluetooth on.
- **Branding & launch** — `SplashActivity` (launcher, `SplashTheme`, `bg_splash`) renders `ScanRadarView` + wordmark/tagline, starts its dwell after first pre-draw (1150 ms normal, 280 ms reduced motion, 0 ms recreation) and opens `MainActivity`. `ScanRadarView` is a preallocated Canvas mark with cached shaders/motion state, active only during splash/scanning (static on idle/reduced motion).
- **`TelemetryCoordinator`** — single 250 ms loop on `Dispatchers.Default`: filters measurements via `TelemetryMapper.usable` (reliability `WORKING`, finite value, age ≤ priority max), computes `FuelCalculator` result/smoothed display/trend/km/L/100 km, drive lock from fresh speed, drives `TripTracker`, persists `active_trip` (≤ every 2 s and on interruption), saves completed trips/auto-resets on new ignition, builds health assessments/snapshots, evaluates passive alerts (`AlertEvaluator`) with `AlertTracker`, writes `alert_events`, sends notifications and wakes STEALTH theme; exposes `fuelUi`, `activeTrip`, `health`, `scan`, `alerts`, `scanning`, `lastActionMessage`; handles `scanDtc`, `clearDtc` (parked re-check), `resetCurrentSession`, `resetTotals`, `reloadScanState`.
- **`TelemetryMapper`** — maps measurements to fuel inputs/DTCs; computes freshness/engine-running/drive lock; maps scan results to `DtcRecordEntity`; validates setting ranges.
- **`Alerts.kt` / `Settings.kt`** — `AlertEvaluator`, `AlertTracker`, `DisplayFormat` (never fabricates values), `AlertThresholds`, `SettingsValidator`; `AppSettings` defaults from `VehicleProfiles.default` (2011 i20, 1197 cc, 4 cyl, E10, VE 82%, calibration 1.0, gauge max 30 L/h, thresholds, currency ₹), SharedPreferences-backed StateFlow store, whitelisted `BackupSettings.toMap/applyMap`.
- **`VehicleProfile.kt`** — separates supplied vehicle facts (model/year, engine, displacement, cylinders, fuel system) from editable calculation assumptions (fuel blend, VE, calibration, gauge max, alert thresholds); consumed by About/Vehicle profile dialogs and settings defaults.
- **`ThemeController` / `VoltPalette`** — pure colour math (`VoltPalette.dim(Night, 0.35f)` for STEALTH; `VoltPalette.baseFor(mode)`); STEALTH wake timer (~15 s, re-triggerable by persistent alerts, throttled). `applyPalette` is a no-op when unchanged.
- **`BluetoothFacade` / `BluetoothPermissions`** — guarded Bluetooth adapter access (`isSupported`, `isEnabled`, `bondedDevices`, `transportFor` with typed `ObdException` messages, permission checks) and transitional-state detection (`isTransitioning`/`isTransitionalState` for numeric turning-on/off/BLE states without API-31-only constants); version-aware runtime permission arrays (API 31+ `BLUETOOTH_CONNECT`/scan, API 29–30 fine location discovery, API 33+ notifications).
- **`ObdMonitorService` / `AlertNotifier`** — foreground service (`connectedDevice`), channel `volt_monitor`, notification ID 4201, ongoing notification with Disconnect action, `START_STICKY` with self-stop if no longer desired, state updates; alert notifications on channel `volt_alerts` with PendingIntent to Alert centre (`EXTRA_OPEN=notifications`).
- **UI (`MainActivity` + fragments + custom views)**:
  - `SplashActivity`, `activity_main.xml` `DrawerLayout` with `main_row` (left rail 88dp [gone by default], fragment container, right rail 88dp) and end `quick_drawer`. `MainActivity` uses `WindowCompat.setDecorFitsSystemWindows(window, false)`, transparent system bars, cutout mode and hidden/transient bars in `Ui.applyWindow`/`applyImmersiveBars` on create/resume/focus; an inset listener applies combined system-bar/display-cutout/IME insets directly to `main_row` and `quick_drawer` padding (DrawerLayout ignores its own padding for children). This fixes the blocking top panel.
  - `DialogHost` (`Ui.kt`): palette-aware `AlertDialog` with rounded surface, bounded width/height, scrollable content, inline validation error view with scroll/announce, and immersive bars applied to dialog windows so dialogs keep the full-screen layout. Click listeners are applied after `setData` on `MetricCardView`.
  - `FuelGaugeView`, `MetricCardView`, `RailSlotView`, `NavIconView`, `ScanRadarView` — Canvas/custom views; icon Path/RectF preallocated where applicable.
  - `DashboardFragment`, `EngineFragment`, `AdvancedFragment`, `HistoryFragment` + `HistoryAdapter`/`HistoryRow` — observe palette, telemetry, settings, health, alerts, session; rail/tab/dialog/export/backup/update flows.
  - `Dialogs` — `showConnection` (bonded devices, transitional-state warning, settings shortcut), `showRefuel`, `showNotifications`, `showVehicleHealth`, `showSettings`, `showVehicleProfile`, `showAbout`, `showResetCurrentSession`, `showMaintenance`, `showEncryption` etc.; every mutation re-checks drive lock at confirm time; validation lines shown inline (`Dialogs.revealError`).
  - `MainActivity` — rail construction, fragment switching, QUICK drawer, MODE dialog, permission launchers, connection dialog, CSV/PDF export via `FileProvider`, backup create (plain/encrypted choice, password/confirm validation, 20 MB cap, encrypted detection/password prompt), restore preview/merge, manual update check with trusted URL restriction.
- **Threading** — coordinator loop and Room operations run on `Dispatchers.Default`; UI collects StateFlows with `repeatOnLifecycle(STARTED)` on `lifecycleScope`/`viewLifecycleOwner.lifecycleScope`. Report/backup file I/O uses `lifecycleScope.launch { withContext(IO) { ... } }`.

## Data flow summary

```
ELM327 ── RFCOMM (BluetoothSppTransport) ──> ObdSessionManager ── StateFlow<Measurement/SensorRecord/SessionState>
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
                                          VoltRepository (Room) ── Reports / Backup JSON / Encrypted envelope
```
