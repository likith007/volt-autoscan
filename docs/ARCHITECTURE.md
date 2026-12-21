# Architecture

## Modules

```
:app (Android application, com.volt.autoscan)
 ├─ :core-obd   pure Kotlin/JVM — protocol, transports, session, diagnostics
 ├─ :core-fuel  pure Kotlin/JVM — fuel, trip, lock, health engines
 └─ :core-data  Android library — Room, repository, reports, backup, update parser
```

Dependencies point inward: `:app` depends on the three core modules; `:core-data` depends on
`:core-obd` where DTC models are needed; `:core-obd` and `:core-fuel` are pure JVM modules (JUnit
tests run on host). `:core-data` uses Room/KAPT + `org.json` for JVM tests. Version **4.0.0
“Royal Obsidian”** (`versionCode` 6, `versionName` 4.0.0) on
`feature/vehicle-catalog-smart-diagnostics`; **published** as tag `v4.0.0` / GitHub Release
`https://github.com/likith007/volt-autoscan/releases/tag/v4.0.0` (visual verification gate
blocked/not passed; published under explicit maintainer authorization;
`backup/pre-volt-4-refactor` keeps baseline `10f025b`).
`minSdk` 24, `compileSdk`/`targetSdk` 36, JVM 17, AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21.

## `:core-obd`

- **`ObdTransport` / `BluetoothSppTransport`** — byte transport abstraction (`isOpen`, `open`,
  `write`, `readUntilPrompt`, `drain`, `close`; `TransportRead(data, timedOut, eof)`).
  `BluetoothSppTransport` uses Bluetooth Classic RFCOMM: `createRfcommSocketToServiceRecord` with
  SPP UUID `00001101-0000-1000-8000-00805F9B34FB`, falling back to the Android insecure reflection
  channel `createInsecureRfcommSocket` when the secure socket fails. The failed secure socket is
  closed before the fallback is created; all failure/cancellation paths close sockets/streams.
- **`TcpObdTransport`** — Wi-Fi TCP transport for local ELM327 adapters. Validates host/port
  (private/loopback/link-local numeric IPs or `localhost` only), supports partial reads/writes,
  prompt framing through `PromptAccumulator`, EOF/timeout handling, cancellation and socket
  cleanup, and an optional `configureSocket` hook so Android can bind only that socket to Wi-Fi.
  TCP only; UDP is not implemented. `WifiEndpoint` validates host/port/timeout (500–30 000 ms).
- **`BleGattTransport` / `BleGattClient` / `AndroidBleGattClient` / `BleModels`** — BLE GATT
  transport. Profiles resolve from discovered services (`BleProfileRegistry`: `FFE0/FFE1`,
  `FFF0/FFF1/FFF2`, Nordic UART, or `auto` heuristic for writable + notify/indicate
  characteristics in a non-standard service). No universal OBD BLE UUID is assumed and device
  names/manufacturers never infer identity. `AndroidBleGattClient` serialises GATT operations,
  applies per-operation timeouts, enables notifications/indications via CCCD, negotiates MTU with
  fallback to 23, uses API 33+ overloads behind guards and ignores late callbacks from replaced
  GATT instances. `BleGattTransport` chunks writes to `MTU − 3` and reassembles notification
  fragments until the ELM prompt.
- **`UsbSerialTransport` / `UsbSerialDrivers.kt` / `UsbSerialModels.kt`** — pure Kotlin/Java
  USB/OTG serial transport over Android `UsbDeviceConnection`; drivers for CDC ACM, FTDI
  (FT232R/FT2232H/FT4232H/FT232H/FT231X), CP210x and CH340/CH341 selected by descriptor
  VID/PID/interfaces in `UsbSerialDriverRegistry`. Handles partial reads/writes, timeouts, detach
  marking, cleanup and unknown-device `UNSUPPORTED` results. No root, no native `.so`.
- **`PromptAccumulator`** — shared synchronized byte accumulator: buffers fragmented reads,
  extracts responses at the ELM `>` prompt, retains bytes after the prompt for the next response,
  supports queued responses, malformed/empty frames and cleanup. `Elm327Client` serialises commands
  with a `Mutex` (single-flight) so polling/diagnostics never interleave writes.
- **`AdapterDriver` / `AdapterRegistry` / `AdapterCapabilities`** — adapter command-protocol layer
  independent of transport. `Elm327AdapterDriver` runs `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH0`,
  `ATSP0`, `ATI`, optional `STI`/`STDI`, `0100` ECU bitmap verification and `ATDPN` (plus `ATAT1`
  where supported/verified). Honest compatibility labels (`TESTED`, `COMPATIBLE BY INTERFACE`,
  `PARTIALLY SUPPORTED`, `NOT VERIFIED`, `UNSUPPORTED`); adapter-reported identity is never
  treated as verified genuine hardware.
- **`VehicleProtocol`** — maps `ATDPN` codes 1–9 / A–C; keeps detection, app implementation, ECU
  verification and hardware-tested status separate. A/B/C are detected-only unsupported.
- **`SensorDiscovery` + `PidCatalog` + `PidDecoder`** — Mode 01 bitmap chain (`0100` … `01C0`)
  discovers advertised PIDs. Decoding tolerates echo/headerless lines, `N:`/colon multi-frame
  formats, 11-bit CAN headers with ISO-TP reassembly, per-ECU payload selection, multi-line DTC
  continuations and negative `7F` replies (`11`/`12` unsupported). Out-of-range/malformed values
  become `UNRELIABLE`, never numbers. PID support/format/range/freshness/units/prerequisite checks
  gate fuel/range/ambient math (e.g. `0110` MAF, `012F` fuel level/range, `010F` intake-only,
  `0146` ambient-only, `015E` fuel rate).
- **`MonitorEngine`** — tiered FAST/MEDIUM/SLOW polling cadence, `SensorRecord` status/last
  value/timestamps/success-failure counters/last error, `UNRELIABLE` after consecutive failures,
  publication of reliability/provenance-tagged `Measurement`s.
- **`ObdSessionManager`** — transport-independent lifecycle `Disconnected → Connecting →
  Initializing → Discovering → Monitoring` with explicit `ConnectionStage` values
  (`ADAPTER_DISCOVERED → TRANSPORT_CONNECTING → TRANSPORT_CONNECTED → ADAPTER_INITIALIZING →
  ADAPTER_INITIALIZED → VEHICLE_PROTOCOL_DETECTED → ECU_RESPONDING → LIVE_DATA`, plus
  `RECONNECTING`/`FAILED`). Routes `AdapterTarget` (Bluetooth Classic, BLE, Wi-Fi TCP, USB serial)
  to a transport factory; unsupported/missing/permission failures are fatal while I/O failures
  reconnect with exponential backoff using a fresh transport. Generation tokens and locked
  state/publication prevent superseded jobs from overwriting newer state.
- **`Diagnostics` / `Dtc`** — Mode 03/07/0A/02 reads and Mode 04 clear through the diagnostic lock,
  never clearing codes implicitly; pure DTC decode (2/3-byte formats, multi-ECU/multi-line
  continuations) and offline catalogue of common codes with description, category, severity,
  likely causes/checks; unknown codes stay raw.

## `:core-fuel`

- **`FuelCalculator`** — deterministic priority chain:
  1. `PID 5E` fresh valid verified fuel rate → `ECU_MEASURED` (never multiplied by calibration or
     trims);
  2. MAF `0110` + stoichiometric AFR for the petrol blend (E0 14.7, E10 14.1, E20 13.6), fuel
     density, lambda when reliable, optional calibration 0.80–1.20;
  3. MAP/IAT/RPM speed-density using displacement, VE, cylinders, stoichiometry and
     `(1 + (STFT + LTFT)/100)` trim correction from valid `0106`/`0107`, optional calibration;
  4. otherwise `UNAVAILABLE` with reason/notes. `IDLE` yields L/h and `null` km/L; fuel-cut
     deceleration is flagged as inferred. `DisplaySmoother` smooths only the displayed value
     (α = 0.25, reset after 2.5 s gaps); trip accumulators use raw values.
- **`TripTracker`** — engine on/off detection from RPM/speed with hysteresis/dwell (~0.7 s start,
  ~4 s stop), distance and fuel integrated from raw valid samples, driving/idle/unclassified
  classification, per-method/valid-fuel seconds, cost from configured price. Persisted trip
  restore resumes without splitting on disconnect; PID `0x1F` runtime jumps or ignition evidence
  start a new session.
- **`DriveLock`** — unlocked only with a fresh speed reading (≤3 s old) at ≤5 km/h.
- **`HealthCalculator`** — 0–100 overall from five weighted categories (Engine 25, Fuel system 20,
  Cooling 15, Charging 15, Sensor reliability 25; weights renormalise when a category has no
  data), confidence from coverage, critical faults always listed/capped; unsupported sensors do
  not penalise. A numeric score requires a completed DTC scan, ≥3 of 4 live evidence categories
  and confidence ≥45; otherwise `--` / `NOT VERIFIED` and no snapshot is persisted. Verified
  snapshots are deduplicated/rate-limited to one per 60 s.

## `:core-data`

- **Room** (`VoltDatabase`, **version 6**, `exportSchema=true`, schemas `1.json`–`6.json` under
  `core-data/schemas`): `vehicles`, `app_state`, `trips`, `active_trip`, `refuels`, `dtc_scans`,
  `dtc_records`, `health_snapshots`, `maintenance_items`, `alert_events`, `custom_pids`,
  `catalogue_cache`. Every vehicle-scoped table carries `vehicleId`.
  - `MIGRATION_1_2` → `V1_TO_V2`, `MIGRATION_2_3` adds catalogue identity/fuel kind + `custom_pids`,
  - `MIGRATION_3_4` adds `tripStatus` (`COMPLETED`; crash-recovered `INTERRUPTED` totals come only
    from persisted samples), `MIGRATION_4_5` adds `catalogue_cache`,
  - **`MIGRATION_5_6`** adds four additive nullable `vehicles` columns:
    `verifiedRedlineRpm`, `verifiedCoolantWarnC`, `verifiedCoolantCriticalC`, `localPhotoUri`.
  Migrations are tested in JVM against committed schemas with a real SQLite engine.
- **`VoltRepository`** — active-vehicle-scoped flows (`trips`, `refuels`, `dtcScans`,
  `healthSnapshots`, `maintenanceItems`, `alertEvents`, `latestHealth`, `vehicles`,
  `activeVehicle`, `customPids`) plus suspend queries/mutations for coordinator/service/reports/
  backup. Restore runs in one Room transaction with re-keyed IDs and active-vehicle update.
- **Reports** — `ReportBuilder` (trips, refuels, scans, health, maintenance, summary statistics),
  `CsvExporter` (CSV), `ReportPdf` (minimal valid PDF via embedded `PdfWriter`, no external PDF
  library); paginated export and history.
- **Backup** — `BackupCodec` encodes/decodes versioned JSON (schema `2`, v1/v2 readable, additive
  optional fields include room-v6 verified limits and local photo URI). `BackupPlanner` compares
  against existing data (content keys, non-destructive preview/merge plan, duplicates skipped);
  v2+ backups apply only global settings (`theme`, `accent_choice`), while v1 keeps legacy
  full-settings semantics. Files use `.volt` (`application/x-volt-backup`, SAF); legacy `.json`
  remains readable; `BackupTextReader` caps imports at 20 MB. `EncryptedBackup` optionally wraps
  JSON in an authenticated envelope (`volt-autoscan-backup-encrypted`, v1; PBKDF2WithHmacSHA256
  210,000 default iterations accepted 10k–2M; AES-256-GCM, random salt/IV, header AAD).
- **Update** — `UpdateChecker`/`ReleaseJsonParser` parse GitHub latest-release JSON, reject
  drafts/prereleases, and semver-compare against installed version.

## `:app`

- **`VoltApp` / `AppGraph`** — manual DI: Room DB, repository, settings store, theme controller,
  Bluetooth/BLE/Wi-Fi/USB facades, alert notifier, OBD session manager, telemetry coordinator.
- **Theme (`VoltPalette`)** — Royal Obsidian tokens:
  - NIGHT: background gradient `#02050B → #071124 → #02050B`, glass `#0D192E → #060D1A`,
    border `#2B4A78` (1.2 dp), text `#FFFFFF` / `#CBD5E1` / `#94A3B8`, gold highlight `#FFF3BD`,
    bright `#F8D568`, royal accent `#D4AF37`, bronze `#785314`; sapphire `#2997FF`/`#38BDF8`/
    `#1D6BFF`; gauge spectrum `#00E676 → #32E65C → #E6FF2E → #FFD54F → #F59E0B → #EF4444`;
    hero sheen `#3B82F6`, top sheen `#4DFFFFFF`. Radii: hero 20 dp, cards 14 dp, vehicle pill 22 dp.
  - Defaults: Night + Royal Champagne Gold accent, economy scale max 50 km/L, demo mode OFF.
    Day and Stealth variants and optional Electric Sapphire accent remain; Stealth stays muted
    deep sapphire with no bright white. Accent/theme are backed up.
- **`TelemetryCoordinator` / `DemoTelemetry` / `Alerts`** — single 250 ms loop; in **Demo Mode**
  deterministic animated curves supply exact reference values (avg 26.9 km/L, range 354 km,
  instant `-- km/L`, current trip 24.8 km, fuel consumed 0.8 L, RPM 812, coolant 87 °C, outside
  28 °C), no Room writes, no real history/fuel/health/alert contamination, DTC scans blocked, and
  disabling restores the real state. Alerts use nullable verified per-vehicle limits:
  `AlertEvaluator` never invents a redline/coolant alarm when limits are unknown; unverified
  elevated coolant (≥100 °C) is informational and links to Garage/Vehicle Settings.
- **Saved state/backup** — `AppSettings` adds `economyScaleMaxKmPerL`, verified limits and
  `localPhotoUri`; `SettingsStore` keeps per-vehicle values synced with Room and preserves the
  selected adapter target separately; `VehicleSettings` maps verified limits/photo.
- **Shell (`MainActivity` + `activity_main.xml`)** — single obsidian background, content container
  plus pinned `LuxuryGoldBottomDock`. No side rail, no collapsing hero, no duplicate menu.
  - **Wide (≥720 dp)**: six dock destinations around a raised gold-bezel “V” medallion —
    Drive/Health/Garage | V | Insights/History/Settings.
  - **Compact (<720 dp)**: Drive/Health · V · Garage/Settings; medallion opens the premium
    Command & Navigation Hub (Insights, History, Connect/Reconnect, Log Refuel, Reset Session,
    Toggle Demo Mode, Quick DTC Scan). V highlights when Insights/History is active.
  - Insets applied to the shell; dock medallion overlaps without clipping; fragments retained by
    destination and restored on configuration change. In-place configuration handling covers
    ALL fragments (no dead `AdvancedFragment`/`EngineFragment` references).
- **Custom Canvas views (original, no external raster artwork)** — preallocated paints/paths and
  cached shaders only; no blur/`RenderEffect`; animations pause when hidden/backgrounded; lint
  has 0 `DrawAllocation` warnings for these:
  - `AverageEconomyArcView` — 270° open arc (start 135°) with emerald→lime→gold→bronze sweep,
    gold pump glyph, tabular white value, `km/L`, `--.-` when unavailable.
  - `FuelEconomyScaleView` — gold ascending-bars icon, 0–max scale (default 0/20/40/50 major,
    10/30 minor), glass track `#0E1A2C`/`#263B59`, emerald→lime fill, white triangle marker at
    exactly the same value fraction.
  - `HeroCarShowcaseView` — original dark-studio front-facing vehicle Canvas artwork selected by
    brand/model/year → body style → silhouette, electric-blue headlight halo/streaks, dynamic
    light-blue model plate (e.g. “i20”), optional local Garage photo via persistable SAF URI.
  - `LuxuryGoldBottomDock` — obsidian gradient bar, curved metallic gold top line + restrained
    glow, active warm translucent gold glass item, raised medallion.
  - `CenterZeroTrimGaugeView` — centred-zero `-25%..+25%` STFT/LTFT gauge.
  - `RoyalIconView`, `NavIconView`, `VoltBrandLogoView`, `MiniTelemetryGaugeView`, `ScanRadarView`.
- **Screens** (all Royal Obsidian glass/gold, tokens via `Ui.glass`/`Ui.goldBackground`):
  - **DRIVE** (`DashboardFragment`, programmatic single root): wide 1024×600 layout has
    `TopStatusBar` 56 dp, weighted hero row (28% `AverageEconomyArcView`, 44% economy scale with
    split Driving Range / Instant Economy sub-card, 28% `HeroCarShowcaseView`), 80 dp 4-card
    telemetry strip (Current Trip, Fuel Consumed, Engine RPM, Coolant Temp) and 74 dp dock with
    no global ScrollView. Compact portrait uses a ScrollView with compact top bar, Arc 52% / Car
    48% hero row, scale, split range/instant card, 2×2 telemetry grid; dock stays pinned.
    Top bar: original gold roof-swoosh “VOLT AutoScan” logo, hairline, tappable connection
    indicator (green/amber/muted; status/adapter/transport/“Tap to connect”), vehicle pill
    (active vehicle, chevron, no debug/PARK text), outside temperature only from PID `0146`
    (`--°C` if unavailable), live local clock/short date. Range only from valid `012F` plus
    reliable consumption; never invented. RPM/coolant colour/alerts only from verified limits.
  - **HEALTH** (`HealthFragment` + `fragment_health.xml`): premium glass hero with separate
    Score / Confidence / Information Gaps, verified-only `-- / Not Verified`, dedicated Adapter
    & PID Health sheet with sanitized log, DTC diagnostics/clear with explicit confirmation and
    warning, no inline raw PID dump, deduplicated rate-limited snapshots, maintenance shortcut.
  - **GARAGE** (`GarageFragment`): dark-glass vehicle cards with gold active border, clean
    Brand/Model/Year/Fuel/Displacement/fuel facts, catalog picker preserved (search/recent/
    popular/provenance/manual fallback), calibration slider −20%..+20%, tank capacity, optional
    verified redline/coolant warn/critical limits, optional local photo, clear active selection;
    ordinary add/edit/delete/switch never speed-locked.
  - **INSIGHTS** (`InsightsFragment`): responsive dark-glass meter grid (3 cols wide, 2 portrait)
    using sapphire/gold icons and lightweight Canvas meters with `OPTIMAL`/`WARM`/`HIGH`/`IDLE`/
    `N/A` badges; no universal unsupported diagnostic thresholds.
  - **HISTORY** (`HistoryFragment`): glass tabs/rows, trip timeline, refuel timeline, diagnostic
    history, paginated PDF export, CSV export, local `.volt` backup/restore via SAF.
  - **SETTINGS / dialogs** (`SettingsFragment`, `Dialogs`, `Ui.DialogHost`): capped ~85% dialog
    with header → weighted ScrollView body → pinned footer (Cancel + gold Save); one alert-chime
    setting; no raw hex/rail-side/dashboard-style controls; verified limits are per-vehicle in
    Garage; Night/Day/Stealth and optional Sapphire accent.
- **Manual update flow** — HTTPS-only URL validation/trusted release check; opens browser links
  rather than downloading/installing APKs.

## Data flow summary

```
Bluetooth Classic RFCOMM ─ BluetoothSppTransport ─┐
BLE GATT ───────────────── BleGattTransport ──────┤
Wi-Fi TCP ──────────────── TcpObdTransport ───────┼─> ObdSessionManager ── StateFlows (measurements/session)
USB serial (4 chipsets) ── UsbSerialTransport ────┘          │
                                                     TelemetryCoordinator (250 ms loop, demo-isolated)
                                          ┌──────────────────┼───────────────┬────────────────┐
                                   FuelCalculator    TripTracker   HealthCalculator   AlertEvaluator
                                          │                  │               │                 │
                                    FuelUiState   active trip +   HealthSnapshots   alert events +
                                          │       completed trips (Room)            AlertNotifier
                                          └──────────────────┴───────────────┴────────────────┘
                                                              │ StateFlows
                                               MainActivity + Dock / Fragments / Dialogs
                                                              │
                                                    VoltRepository (Room v6) ── Reports / `.volt` Backup / CSV / PDF
```

## Visual verification gate (blocked)

The mandatory rendered visual gate (real 1024×600 @160 dpi Demo preview vs
`docs/design/target_dashboard.png`, plus compact portrait) is **BLOCKED** in this environment:
- **Path B (real device/adb)**: bundled `android-sdk/platform-tools/adb` is an x86-64 ELF
  requiring `/lib64/ld-linux-x86-64.so.2`; host is Android aarch64 Termux → `Exec format error`.
  No host `adb` and no connected device.
- **Path A (JVM native renderer)**: no Robolectric/Paparazzi artifacts in the offline Gradle
  cache (only `com.android.tools.layoutlib`), host is aarch64.

No screenshots were fabricated. Tag `v4.0.0` and GitHub Release were published under explicit
maintainer authorization with the visual gate still not passed. See `docs/RELEASE.md`.
