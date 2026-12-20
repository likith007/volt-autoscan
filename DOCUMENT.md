# VOLT AutoScan — Product Documentation (v4.0.0 release candidate “Royal Obsidian”)

<p align="center">
  <img src="docs/assets/volt_autoscan_logo.svg" alt="VOLT AutoScan" width="560">
</p>

**Scan · Monitor · Diagnose · Protect** — an on-device Android OBD-II diagnostics and vehicle-health app.
No accounts, cloud backend, ads, analytics or paid APIs.

## 1. What VOLT AutoScan does

- Reads standard OBD-II (SAE J1979 / ISO 15031-5) live data, trouble codes and freeze frames through an
  ELM327-compatible adapter over **Bluetooth Classic (SPP)**, **Bluetooth LE (GATT)**, **Wi-Fi TCP**
  (local/private addresses only) or **USB/OTG serial** (CDC ACM, FTDI, CP210x, CH340/CH341).
- Turns validated sensor data into fuel economy (km/L), remaining range, idle L/h, trip records,
  refuel records, DTC scans, evidence-gated health assessments, maintenance reminders and passive alerts.
- Everything is local: Room database, SAF backups (`.volt`), local PDF/CSV reports and manual GitHub
  Releases update check (opens the browser; never downloads or installs an APK).

## 2. Supported Android versions

| Android | API | Notes |
| --- | --- | --- |
| Android 7.0–7.1 | 24–25 | `minSdk 24`. Legacy install-time Bluetooth permissions. |
| Android 8–9 | 26–28 | Legacy Bluetooth; BLE discovery needs no location. |
| Android 10–11 | 29–30 | Legacy Bluetooth + runtime `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` only for nearby BLE discovery (maxSdk 30). |
| Android 12–12L | 31–32 | Runtime `BLUETOOTH_CONNECT` and `BLUETOOTH_SCAN` (`neverForLocation`). |
| Android 13 | 33 | Optional `POST_NOTIFICATIONS` for the monitoring notification and passive alerts. |
| Android 14–15 | 34–35 | Connected-device foreground service (`FOREGROUND_SERVICE_CONNECTED_DEVICE`, `foregroundServiceType="connectedDevice"`). |
| Android 16 | 36 | `compileSdk`/`targetSdk` 36, verified to compile/lint; runtime **not device-verified**. |
| Android 17 | 37 | `ACCESS_LOCAL_NETWORK` declared for Wi-Fi TCP local-network socket access; runtime **not device-verified** (toolchain compiles against API 36). |

- `minSdk 24`, `compileSdk 36`, `targetSdk 36`, Java/Kotlin target 17, ABIs packaged: `armeabi-v7a`,
  `arm64-v8a`. No native `.so` libraries are shipped; all transports and protocol logic are
  Kotlin/Java.
- `MainActivity` is `resizeableActivity="true"`, has no orientation lock and handles configuration
  changes in place (`onConfigurationChanged`) so rotation/resizing keeps the live session and reflows
  the navigation rail/bottom navigation, selected destination and dashboard/health layouts.
- Full-screen edge-to-edge layout with transient system bars and inset-aware content.

## 3. Interface

- **Design language “Royal Obsidian”**: NIGHT canvas `#070B14`, cards `#0F172A`, borders `#1E293B`,
  top highlight `#14FFFFFF`, default Royal Champagne Gold accent `#D4AF37` or Electric Sapphire
  `#38BDF8`. DAY: canvas `#F1F5F9`, white cards, `#CBD5E1` borders, `#0F172A` text. STEALTH: fixed
  `#030508` with muted Deep Sapphire `#1E3A8A` and no bright white; wakes briefly on alerts.
- **Navigation**: exactly six primary destinations — DRIVE, HEALTH, GARAGE, INSIGHTS, HISTORY
  and SETTINGS. Bottom navigation is used on compact portrait phones (<600 dp smallest width);
  landscape, tablets and head units use an 88 dp side rail. The old QUICK drawer/menu and
  duplicate pseudo-tabs were removed. Live numbers use tabular numerals (`tnum`).
- **Dialogs**: every Settings / Add-Edit Vehicle / Garage / Connection dialog uses a panel capped at
  ~85% of the screen with a fixed header, a weighted ScrollView body and a pinned footer outside the
  scroll, so action buttons never scroll out of view.
- **Speed safety**: offline/unknown/stale speed never blocks Garage, Settings, appearance,
  reports, backup/restore or Session reset. Only manual Mode 04 DTC clearing requires a fresh
  parked 0–5 km/h reading.

### DRIVE
- Horizontal fuel-economy cluster (`HorizontalFuelEconomyView`, hardware Canvas + ValueAnimator
  paused off-screen): 0–50 km/L scale with 0/20/40/50 km/L ticks, emerald → sapphire → amber →
  crimson gradient, average triangle marker, `XX.X km/L` / `--.- km/L`, reliable range (PID
  `012F` fuel level or trip fuel/cost fallback only when justified), `IDLE · X.X L/h` at speed
  ≤2 km/h, trip distance and accumulated fuel, plus an honest status pill (`LIVE · ECU`,
  `CALCULATED`, `ESTIMATED`, `MANUAL`, `STALE`, `STANDBY`, `DEMO · SIMULATED`, `UNAVAILABLE`).
- Original offline vehicle artwork selected by `VehicleArtworkResolver` (model-specific → body
  style → silhouette → VOLT default) from 22 bundled VectorDrawables; no network images or
  manufacturer logos. Artwork tints with the active palette.
- Four micro-meter cards (RPM, Coolant, Voltage, Engine Load) drawn by `MiniTelemetryGaugeView` with
  `ArgbEvaluator` severity colours. 2×2 grid in portrait, 4-across in landscape. Dashboard style
  **Royal Micro-Meters** (default) or **Minimal Numbers** numeric fallback.
- Passive alerts: coolant ≥105 °C or battery <11.8 V (configurable thresholds) pulse crimson, show a
  dismissible banner and an alert pill; optional chime with a mute option.
- **DEMO MODE** (off by default): visibly badged `DEMO`, deterministic simulated readings, ignores
  the stored vehicle profile, never writes trips/health/alerts/scans to Room and blocks real DTC
  scans/clear.
- **Post-drive Trip Summary**: shown for ~8 s (or tap to dismiss) only after the completed trip has
  been persisted to Room — Distance, Duration, Average km/L, Fuel Used, Trip Cost in the configured
  currency (default ₹).

### HEALTH
- Sub-tabs wrap **LIVE SENSORS** and **DIAGNOSTICS** without duplicating engine logic.
- Live sensors: validated live sensor list with status/provenance, 60-second Canvas sparklines and
  a fuel calculation transparency card (method `ECU` / `MAF` / `MAP-EST` / `MANUAL`, confidence,
  notes).

### HEALTH → DIAGNOSTICS
- **Live sensor grid**: 2 columns on phone portrait, 3 columns on landscape/1024×600/tablets. Cards
  have a vector icon, status badge (`OPTIMAL`, `WARM`, `MAX`, `HIGH`, `IDLE`, `STALE`, `N/A`),
  sensor-matched gauge and large tabular value:
  - 200° arc: RPM, Engine Load, Throttle, Voltage.
  - Thermal/linear bar: Coolant, IAT, MAP, MAF.
  - Centre-zero balance bar (−25% … 0 … +25%): STFT, LTFT.
- **Adapter & PID Health**: firmware/adapter identity, protocol, average latency (from the ~10 s
  benchmark), green/grey supported-PID checklist and **Copy Diagnostic Log** which copies a sanitized
  text report (no VIN, vehicle profile, location, account, URLs, e-mails, MAC/UUID or file paths).
- Diagnostics: manual scan of Mode 03 (stored), 07 (pending), 0A (permanent) and 02 freeze frame;
  unknown codes kept raw; explicit warning + confirmation before manual Mode 04 clear; verified
  0-DTC scans are shown distinct from scans with unanswered modes/notes.
- Used-car inspection checklist, adapter benchmark, read-only raw terminal allowlist, per-vehicle
  custom manufacturer PIDs (Mode 21/22 only, manual reads), maintenance log, reports, backup/restore
  and update check.

### GARAGE
- Inline add/edit/switch/delete vehicle management, always available regardless of vehicle speed.
  The full editor reuses the single existing validated dialog and stores per-vehicle assumptions.

### INSIGHTS
- Read-only aggregates over persisted rows for the active vehicle: counted trips, distance, fuel,
  cost, distance-weighted average economy, best/worst trip, refuels, scans, health snapshots,
  maintenance reminders and alert events. Reset Totals exclusions are respected and missing values
  show `--`; Demo Mode data is never persisted or aggregated.

### HISTORY
- Trips, Refuels, DTC, Health, Maintenance and Data tabs scoped to the active vehicle. Interrupted
  trips recovered after a crash/service kill are labelled `INTERRUPTED` and contain only persisted
  samples (totals are never fabricated). Health rows carry verification/confidence caveats.

### SETTINGS
- Connection status and adapter manager, notifications/alert centre, appearance (NIGHT/DAY/STEALTH,
  accent, dashboard style, rail side), vehicle/fuel/threshold editor, refuel log, CSV/PDF exports,
  local backup/restore, app update check, About and optional validated catalogue update.

## 4. Garage and vehicle setup

- Universal garage form with four primary fields: **Brand**, **Model + Year**, **Fuel Type** and
  **Engine Displacement**. Optional hybrid catalogue (`vehicle_catalog_v1.json` — 26 brands,
  187 models, 471 variants, 6,519 entries; aliases, India-popular ranking, body-style hints,
  provenance and sources) with search, recent entries and fully manual entry. No example vehicle
  is hard-coded or prefilled. Stable IDs support recent selections; every step allows manual
  fallback and custom displacement.
- **Hybrid catalogue update:** bundled offline asset is always the fallback. A validated cached
  provider payload in Room schema v5 `catalogue_cache` is preferred when present. Refresh is
  explicit/user-triggered, HTTPS-only, capped at 2 MB and validated for schema/provenance/unique
  IDs before caching; failures keep existing data untouched.
- Advanced assumptions are collapsed behind “Advanced assumptions”: vehicle name, cylinders, VE
  (40–120%), fuel calibration, fuel price per litre, currency symbol (default ₹), gauge max L/h,
  coolant/voltage/RPM thresholds.
- **Fuel calibration slider −20% … +20%** (factor 0.80–1.20) applies only to MAF/speed-density
  calculations, never to ECU PID `015E`. **Tank capacity** (default 45 L, editable 20–150 L) drives
  remaining range. Internal VE, AFR/blend (E0/E10/E20) and calibration are stored separately.
- Each vehicle's trips, refuels, scans, health snapshots, maintenance, alerts, custom PIDs and profile
  are isolated; deleting a vehicle removes only its rows; the last vehicle cannot be deleted.

## 5. Fuel mathematics

Priority chain:
1. **ECU `015E`** fuel rate when fresh/valid → `ECU_MEASURED`, no calibration or trim applied.
2. **MAF `0110`**: `fuel_L_per_h = MAF_g_per_s × 3.6 / (AFR_stoich × density_g_per_L) × (lambda or 1.0) × calibration` → `MAF`.
3. **MAP speed-density (`010B` + `010F` + `010C`)**: volumetric flow from `RPM/120 × displacement_L × VE × MAP/101.325 × (298/(IAT_K))` converted to fuel mass using AFR stoichiometry and density, corrected by fuel trims `(1 + (STFT + LTFT)/100)` when `0106`/`0107` are valid → `MAP-EST`.
4. Otherwise `UNAVAILABLE` with an honest reason; non-petrol kinds do not inherit petrol AFR/density.

- Blend stoichiometry: E0 14.7, E10 14.1, E20 13.6. Density, VE and calibration are clamped to their
  configured ranges (calibration 0.80–1.20).
- Instantaneous `km/L = speed / fuel_rate`, clamped 0–50, EMA-smoothed for display only. Idle
  (speed ≤2 km/h) shows `L/h`; km/L is undefined. Trip averages integrate distance and fuel with
  actual `dt` (unsmoothed), pausing integration across disconnects without splitting the trip.
- Remaining range estimate = `(fuel_level_percent / 100 × tank_capacity_L) × average km/L`, falling
  back to trip fuel/distance or trip cost ÷ price when live economy is unavailable; never fabricated.
- Provenance is always shown (`ECU`, `MAF`, `MAP-EST`, `MANUAL`) alongside confidence.

## 6. OBD protocol behaviour

- Initialisation sequence validated strictly: `ATZ, ATE0, ATL0, ATS0, ATH0, ATAT1, ATSP0, 0100`;
  failure of `ATZ` → `ADAPTER_INIT_FAILED`; other required command failures → `UNSUPPORTED_ADAPTER`.
  `ATI` identity probe and optional `STI`/`STDI` STN probe.
- Single-ECU fast-response suffix (`...1`) is enabled only on CAN protocols (codes 6/7/8/9) whose
  raw `0100` produced exactly one positive `41 00` reply, and only for catalog Mode 01 PIDs while
  monitoring.
- Tiered polling: FAST MAP/RPM/Speed/MAF/Fuel rate (~180 ms), MEDIUM (~900 ms), SLOW Coolant/IAT/
  Fuel level/Control-module voltage every ~5 s. Unsupported/unadvertised PIDs are never polled.
- Bluetooth Classic uses secure RFCOMM first with a controlled insecure fallback; auto-reconnect is
  silent with exponential backoff; Bluetooth EOF/partial reads are handled.
- Transport sockets are closed on failure/cancel; single-flight command serialisation prevents
  interleaving between monitoring and diagnostics.

## 7. Data, backup and privacy

- Room database schema v5 (additive `catalogue_cache`; migrations v1→v2→v3→v4→v5); Android cloud
  backup is disabled. Only evidence-verified health snapshots are persisted, deduplicated and
  rate-limited to one per 60 s; offline health shows `-- / Not Verified`, and Score, Confidence and
  Info Gaps are shown separately.
- **Local `.volt` backup/restore** through the Android Storage Access Framework: one-tap file
  containing every vehicle and vehicle-scoped rows plus whitelisted global settings (theme, accent,
  rail side, dashboard style, demo mode, alert sound, tank capacity). Vehicle profiles in Room stay
  authoritative. Legacy `.json` backups remain restorable. Optional password encryption
  (PBKDF2-HMAC-SHA256, 210,000 default iterations + AES-256-GCM with fresh salt/IV and authenticated
  header) or plain UTF-8 JSON inside `.volt`; password is never stored.
- Local paginated PDF and CSV reports (conservative health/confidence/gaps/provenance/disclaimer
  wording) shared through a non-exported `FileProvider`.
- Refuels stored in Room with currency default INR (₹, editable); trip cost uses configured price.
- **Privacy**: no telemetry, cloud sync, ads/analytics SDKs, accounts, `SYSTEM_ALERT_WINDOW`, root
  requirements or cleartext HTTP. Network permission is used only for local Wi-Fi TCP adapter sockets,
  the optional manual app update check and the explicit HTTPS-only catalog update action; diagnostic
  logs are sanitized before display/copy.

## 8. Building and testing with Termux

```bash
# Environment (Termux on Android)
export ANDROID_HOME="$HOME/android-sdk"
# Ensure ~/.gradle/gradle.properties contains the local AAPT2 override if Termux cannot run
# the bundled aapt2 binary, e.g.:
#   android.aapt2FromMavenOverride=/data/data/com.termux/files/home/android-tools/aapt2

cd volt-autoscan
./gradlew :app:assembleDebug --offline --console=plain
./gradlew testDebugUnitTest --offline --rerun-tasks --console=plain
./gradlew :app:lintDebug --offline --console=plain
```

- Toolchain: Gradle wrapper 8.9, AGP 8.7.3, Kotlin 2.0.21, JDK 17, Android SDK platform 36,
  build-tools 34.0.0/36.0.0. `gradle.properties` sets
  `android.suppressUnsupportedCompileSdk=36` because AGP 8.7.3 officially advertises compileSdk 35.
- Modules: `:app` (Views UI), `:core-obd` (protocol/transports/diagnostics), `:core-fuel` (fuel,
  trips, health), `:core-data` (Room, backup, reports).
- Debug build: `applicationId com.volt.autoscan.debug`, `versionName 4.0.0-debug`. Release signing
  uses the existing local keystore via the gitignored `keystore.properties` or environment
  variables; keystore and passwords are never committed. The signed 4.0.0 release candidate is
  local (`app/build/outputs/apk/release/app-release.apk`, `versionCode` 6) and not yet tagged or
  published. Published release `v3.0.1` remains on GitHub Releases; `v3.0.0` remains a historical
  release whose tag is missing `BackupBase64.kt`.
- Verification status and known limitations are recorded in `PROJECT_STATUS.md`, `CHANGELOG.md` and
  `docs/TESTING.md`. Hardware adapter/ECU/vehicle validation has not been performed; all real-hardware
  paths are **NOT VERIFIED**.
