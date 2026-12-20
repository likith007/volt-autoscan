# VOLT AutoScan — OBD2 Diagnostics & Vehicle Health

<p align="center">
  <img src="docs/assets/volt_autoscan_logo.svg" alt="VOLT AutoScan logo" width="420">
</p>

**Scan · Monitor · Diagnose · Protect**

VOLT AutoScan is a native Kotlin Android app (Views + ViewBinding, custom Canvas views, no Compose/Flutter/React Native/WebView) for ELM327-compatible OBD-II adapters over **Bluetooth Classic (SPP)**, **Bluetooth Low Energy (GATT)**, **Wi-Fi TCP** and **USB/OTG serial** (CDC ACM, FTDI, CP210x, CH340/CH341). It targets Android **7.0 (API 24) and newer**, including the **K2501** Android 10 head unit (ARMv7, 1024×600, 160 dpi) and adaptive phone/tablet portrait and landscape layouts. `compileSdk`/`targetSdk` are 36 with Gradle 8.9, AGP 8.7.3 and Kotlin 2.0.21. The app contains no native `.so` libraries and runs on ARMv7, ARM64 and other Android ABIs.

Everything runs on-device: there are no accounts, clouds, ads, analytics or paid APIs. Network access is used for local Wi-Fi TCP adapter connections and the manual **Check for updates** action against GitHub Releases; the user's browser opens any download link.

> **Verification status — 3.0.1 “Royal Obsidian” (released 2026-12-20):**
> `./gradlew clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease
> --offline --rerun-tasks` passes in this environment. **292 JVM unit tests** pass with 0
> failures/errors/skipped; Lint reports **0 errors** and **9 non-blocking warnings** across modules
> (`:app` 3, `:core-obd` 3, `:core-data` 3: inlined API 29 FGS constant, ChromeOS x86_64 ABI note,
> nested weights, dependency/KAPT suggestions intentionally not upgraded). The 1.0.1 baseline UI was
> installed and visually validated on a real K2501 head unit (Android 10, API 29, ARMv7, 1024×600);
> the 3.0.x Royal Obsidian UI has been compiled, unit-tested and linted here — **final visual
> validation on device remains pending user testing**. **No physical adapter (Bluetooth Classic,
> BLE, Wi-Fi TCP or USB/OTG), ECU or vehicle communication has been validated** — all transport
> tests use fakes/fixtures or loopback sockets. The tested K2501 ROM also has a stripped/broken
> standard Bluetooth stack, so Bluetooth Classic/BLE pairing is blocked on that head unit — see
> [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) and the honest compatibility matrix in
> [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md).
>
> **Release state:** 3.0.1 (`versionCode` 5) is signed with the same release key as 2.0.0/3.0.0 and
> published as GitHub Release `v3.0.1` from `feature/vehicle-catalog-smart-diagnostics`; the local
> APKs are copied to `/storage/emulated/0/Apk/Volt/` and `~/storage/downloads/`.

## What changed in 3.0.1

- **Source/release integrity fix:** `.gitignore` now ignores only root `/backup/`, so
  `core-data/.../data/backup/BackupBase64.kt` is tracked and included in clean builds. The published
  `v3.0.0` tag was missing that file; `v3.0.1` is the clean, self-contained follow-up release.
- **Manual/custom vehicle identity preserved:** `VehicleSettings.applyToSettings` no longer
  rewrites a blank brand/model/year to the legacy i20 identity during Room → settings sync.
- **Dead code removed:** unreferenced `FuelGaugeView.kt`, `MetricCardView.kt` and
  `view_metric_card.xml` were deleted after a reference sweep; `DtcCatalog.normalize` no longer has
  a redundant no-op branch.
- **Lint/docs cleanup:** unused platform fallback colours removed, layout string/ignore warnings
  fixed, animated fuel-economy view preallocates RectF/shader state; docs reconciled with actual
  palette, AFR, test/lint counts and release artifacts.

## What changed in 3.0.0 “Royal Obsidian”

### v3.0.0 DRIVE / ADVANCED / dialogs / polish
- **DRIVE**: horizontal fuel-economy Canvas cluster (`HorizontalFuelEconomyView` — 0/20/40/50
  km/L ticks, emerald/sapphire/amber/crimson gradient, average triangle, `XX.X km/L` or
  `--.- km/L`, range from `012F` or trip fuel/cost fallback, `IDLE · X.X L/h` at ≤2 km/h,
  `STANDBY` offline) plus four micro-meter cards (RPM, Coolant, Voltage, Engine Load) drawn by
  `MiniTelemetryGaugeView` with `ArgbEvaluator`; 2×2 portrait / 4-across landscape; **Royal
  Micro-Meters** default or **Minimal Numbers** fallback; HEALTH tile removed from DRIVE.
- **ADVANCED**: responsive live sensor grid (2-col phone portrait, 3-col 1024×600/tablet/landscape)
  with vector icon, status badge (`OPTIMAL`,`WARM`,`MAX`,`HIGH`,`IDLE`,`STALE`,`N/A`),
  sensor-matched gauges (200° arc RPM/Load/Throttle/Voltage, thermal/linear bar Coolant/IAT/MAP/MAF,
  centre-zero −25%..+25% STFT/LTFT) and large tabular values; **Adapter & PID Health** card
  (firmware, protocol, benchmark average latency, green/grey supported-PID checklist, sanitized
  **Copy Diagnostic Log** with no personal data).
- **DEMO Mode** (off by default, visible `DEMO` badge): deterministic simulated telemetry that
  ignores the vehicle profile and never writes trips/health/alerts/scans to Room.
- **Pulsing critical alerts** (coolant ≥105 °C or battery <11.8 V, configurable) with dismissible
  banner and optional chime/mute; **Post-drive Trip Summary** overlay shown for ~8 s (tap to
  dismiss) only after Room persistence (Distance, Duration, Avg km/L, Fuel Used, Trip Cost).
- **Garage/settings forms**: four primary fields (Brand, Model+Year, Fuel Type, Displacement) with
  searchable offline catalogue or manual entry; fuel calibration slider −20%..+20% (0.80–1.20);
  editable tank capacity (default 45 L); dashboard style, demo, chime/mute controls; no hard-coded
  example vehicle defaults in the editor.
- **Dialogs**: Settings/Add-Edit Vehicle/Garage/Connection use a capped (~85%) panel with fixed
  header, weighted ScrollView and pinned footer outside the scroll.
- **Backup `.volt`**: one-tap local `.volt` files via SAF (encrypted or plain JSON inside; legacy
  `.json` backups remain restorable). **Adapter health log** sanitized before display/copy.
- **Repo polish**: logo at `docs/assets/volt_autoscan_logo.svg`/`.png`, [DOCUMENT.md](DOCUMENT.md),
  hardened `.gitignore`.

### UI and adaptive layout
- **Royal Obsidian native Views/Canvas design**: NIGHT uses canvas `#070B14`, cards `#0F172A`,
  borders `#1E293B`, top highlight `#14FFFFFF`, and a **Royal Champagne Gold** `#D4AF37` default
  accent or **Electric Sapphire** `#38BDF8`. DAY uses canvas `#F1F5F9`, white cards, `#CBD5E1`
  borders and `#0F172A` text. STEALTH uses fixed `#030508` with muted Deep Sapphire `#1E3A8A` and
  no bright white (automatic alert wake). Accent choice is saved in settings and included in
  backup/restore. Live numbers use tabular numerals (`tnum`).
- **Adaptive navigation**: phones in portrait use a bottom navigation bar; landscape phones,
  tablets and the 1024×600 K2501 use the left/right side rail. The forced-landscape lock on phones
  was removed. Rail slot labels shrink/single-line so status text no longer clips.
- **60-second sparklines** in ENGINE: lightweight Canvas sparklines driven by a pure-Kotlin
  buffer (time-ordered samples, deduplicated timestamps, 60 s window, 240-sample cap, non-finite/
  out-of-order rejection). Stale/unreliable/disconnected rows clear the trace and show `--` /
  `STALE`; no synthetic points are drawn.

### Diagnostics, health and fuel
- **Evidence-verified health only**: `HealthCalculator` only marks an assessment `VERIFIED` when a
  completed DTC scan plus evidence from at least 3 of 4 live categories and confidence ≥45 are
  present. Otherwise the UI shows `--` / `NOT VERIFIED`, lists what is missing, and **does not
  persist a health snapshot**. Verified snapshots are deduplicated and rate-limited to at most one
  per 60 s; older 2.x snapshots are labelled as predating the gate.
- **Fuel priority preserved with honest provenance**: ECU fuel-rate PID `015E` → MAF `0110` → MAP/
  IAT/RPM speed-density → `UNAVAILABLE`. E0 = 14.7, E10 = 14.1, E20 = 13.6. Non-petrol fuel
  kinds never inherit petrol AFR/density assumptions and currently report `UNAVAILABLE` with
  `Confidence.NONE`, `FuelMethod.NONE` and an explicit reason. Values are never fabricated.
- **DTC plain language and urgency**: the 138-entry offline DTC catalogue now includes a plain-
  language summary and urgency label (`IMMEDIATE` / `SOON` / `ROUTINE` / `UNKNOWN`), shown in
  ADVANCED, HISTORY and used-car inspection. Unknown codes remain raw and are never guessed.
- **Used-car inspection checklist**: evidence-labelled checklist derived only from a completed scan,
  verified health categories, live sensor status and fuel availability; everything physical stays
  `NOT VERIFIED` with an explicit disclaimer that it is not a mechanical or roadworthiness check.
- **~10-second adapter benchmark**: bounded live round-trip latency/throughput measurement through
  the single-flight ELM327 client (`010C` by default); reports real attempted/successful/failed/
  timeout counts and average/max latency, or an honest interrupted/incomplete result. Runs on the
  IO dispatcher and disables overlapping diagnostic actions.
- **Safe read-only raw terminal**: strict allowlist policy — OBD read modes `01/02/03/06/07/09/0A/
  21/22` and adapter queries `ATI`, `ATRV`, `ATDP`, `ATDPN`. Adapter reset/reconfiguration, ECU
  clear/actuator/write/security modes and multi-command injection are blocked. Terminal reads are
  manual only, run on IO, and never interrupt the live monitor.
- **Custom manufacturer PIDs (Mode 21 / 22 only)**: validated 1–4 hex-byte identifier, default
  header only, arithmetic formula using A–D and `+ - * / ( )`, positive reply must echo
  `mode + 0x40` and the identifier bytes. Saved per vehicle in Room `custom_pids` with
  `USER_ENTERED` provenance; reads are **manual only** and never background-polled.

### Vehicle catalogue, garage and data
- **Offline vehicle catalogue**: `app/src/main/assets/vehicle_catalog_v1.json` (79,791 bytes):
  26 brands (India first), 187 models, 471 variants and 6,519 year/fuel/cc entries with
  `THIRD_PARTY` provenance and sources; no VIN dump, scraping or invented specs. Setup keeps four
  primary fields (Brand, Model + Year, Fuel Type, Engine Displacement) with manual entry at every
  step; the catalogue is compact, not exhaustive and must be confirmed against the actual vehicle.
- **Vehicle-management speed lock removed**: switching, adding, editing and deleting vehicles,
  settings, maintenance and report/backup flows work regardless of whether speed is unknown,
  stale or moving. **Only the explicit manual Mode 04 DTC clear** retains the fresh-parked
  (0–5 km/h) safety gate, clearly explained in the UI.
- **Room schema v4 (additive, non-destructive)**: catalogue identity/fuel-kind columns on
  `vehicles`, the `custom_pids` table and `tripStatus` for crash-recovered (`INTERRUPTED`) trips,
  with `V1_TO_V2`, `V2_TO_V3` and `V3_TO_V4` migrations, committed schema exports
  `1.json`–`4.json`, and real-SQLite migration tests. Crash-safe active-trip recovery persists
  incremental samples so interrupted trips are labelled `INTERRUPTED` without fabricated totals.
- **Backup/restore**: `BackupCodec.SCHEMA_VERSION` stays `2`; v3 identity, fuel-kind, accent choice
  and custom-PID fields are additive optional data. v1/v2 backups remain readable. Restoring
  global-only settings (`theme`, `rail_side`, `accent_choice`) never overwrites vehicle profiles.
  Pure-Kotlin strict `BackupBase64` replaces `java.util.Base64` so `minSdk 24` works without core
  library desugaring.

### Platform compatibility (`minSdk 24`)
- **API 24–28**: legacy install-time `BLUETOOTH`/`BLUETOOTH_ADMIN` (maxSdk 30); BLE discovery does
  not require location on this range. Notification permission not required.
- **API 29–30**: legacy Bluetooth permissions plus `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION`
  (maxSdk 30) requested only for nearby BLE discovery; pairing is done in system settings.
- **API 31+**: `BLUETOOTH_CONNECT` runtime permission to list/connect; `BLUETOOTH_SCAN`
  (`neverForLocation`) for the user-initiated bounded BLE scan only.
- **API 33+**: optional `POST_NOTIFICATIONS` runtime permission for the monitoring notification and
  passive alerts; alerts still appear in the in-app Alert centre if denied. A foreground service
  still runs if notification permission is denied.
- **API 34+**: connected-device foreground service (`FOREGROUND_SERVICE_CONNECTED_DEVICE` +
  `foregroundServiceType="connectedDevice"`), started via `ServiceCompat.startForeground`; fails
  closed if Android/OEM refuses foreground execution.
- **API 37 (local network)**: `ACCESS_LOCAL_NETWORK` is declared and permission helpers exist for
  Wi-Fi TCP; runtime behaviour on API 37 has **not** been device-verified.
- API 24 guards were added for display-cutout mode, contrast-enforcement APIs and
  `ValueAnimator.areAnimatorsEnabled`. `compileSdk`/`targetSdk` are 36 (AGP 8.7.3 officially
  advertises 35, so `android.suppressUnsupportedCompileSdk=36` is set); Android 16/API 36 and
  Android 17/API 37 runtime behaviour is not verified on device.

## Core app features preserved

### Multi-vehicle garage
- Persistent Room garage with per-vehicle profile, fuel assumptions, gauge/alert thresholds and
  isolated history (trips, active session, refuels, DTC scans, health snapshots, maintenance,
  alert events, custom PIDs). Deleting a vehicle removes only that vehicle's scoped rows; the last
  vehicle cannot be deleted. v1 data migrates in place and legacy SharedPreferences vehicle
  settings import once.
- Global vs per-vehicle settings: display mode, rail side, accent and adapter target are global;
  vehicle/fuel/alert/gauge values are per vehicle.

### Universal adapter connectivity (all hardware paths NOT VERIFIED)
- **Bluetooth Classic SPP** (RFCOMM secure/insecure fallback, cleanup), **BLE GATT** (bounded 12 s
  scan, explicit device pick, service discovery, CCCD notifications/indications, MTU fallback,
  chunked writes/reassembly, timeouts, disconnect cleanup), **Wi-Fi TCP** (private/loopback/
  link-local numeric IPs or `localhost` only; TCP only; single-socket Wi-Fi network binding) and
  **USB/OTG serial** (pure-Java/Kotlin CDC ACM, FTDI, CP210x, CH340/CH341 drivers; per-device USB
  permission; unknown devices shown `UNSUPPORTED` and never opened).
- Shared architecture: `ObdTransport` → `AdapterDriver` → `VehicleProtocol` → common ELM327/
  parser/discovery/monitor/diagnostics engines and session manager, preserving single-flight
  command scheduling, reconnect/generation-token safety and lifecycle cleanup.
- Compatibility labels are honest: no hardware path is marked `TESTED`; labels are `COMPATIBLE BY
  INTERFACE`, `PARTIALLY SUPPORTED`, `NOT VERIFIED` or `UNSUPPORTED`. STN is ELM-compatible plus
  identification only; OBDLink/vLinker/Veepeak are not brand-verified; J2534/DoIP/CAN FD/extended
  UDS/proprietary diagnostics/ECU programming are unsupported.
- Connection stages: adapter discovered → transport connected → adapter initialised → vehicle
  protocol detected → ECU responding (`0100` bitmap) → live data. Pairing/socket success is never
  shown as ECU success.

### ENGINE / ADVANCED / HISTORY
- **ENGINE**: live PID list from discovery/advertised bitmap (56-entry catalogue) with fresh/
  stale/unreliable state, source/provenance, 60 s sparklines, and a fuel transparency card showing
  method, provenance, confidence, assumptions, notes, excluded stale keys and vehicle parameters.
- **ADVANCED**: manual **Mode 03** stored, **Mode 07** pending, **Mode 0A** permanent and **Mode 02**
  freeze-frame scan; unknown codes stored raw; manual Mode 04 clear with fresh-parked gate and
  confirmation; health assessment; used-car checklist; adapter benchmark; read-only terminal;
  per-vehicle custom-PID CRUD and manual read; maintenance log/reminders; report/backup/update
  shortcuts.
- **HISTORY**: Trips, Refuels, DTC, Health, Maintenance and Data tabs scoped to the active vehicle;
  DTC rows show urgency + plain language; health rows carry the verification caveat; Current
  Session/trip integration, refuels, CSV/PDF export, plain or password-encrypted backup/restore and
  manual update check.
- **Always-available controls**: side rail (or bottom navigation on portrait phones) with DRIVE,
  ENGINE, ADVANCED, HISTORY, QUICK, MODE; QUICK drawer for Refuel, Notifications, Vehicle Health,
  Garage, Connection, Settings, Reset Current Session; MODE dialog for NIGHT/DAY/STEALTH, accent
  and rail side, allowed even while driving.

### Fuel, trip and health engines (`:core-fuel`)
- Fuel hierarchy and transparency as above; configurable E0/E10/E20 stoich/density, VE 40–120%,
  calibration 0.80–1.20 (settings slider −20%..+20%), editable tank capacity (default 45 L), optional lambda preference, sanitised overrides; no smoothing of
  accumulators; temporary disconnects pause integration without splitting the Current Session;
  IDLE displays L/h with km/L undefined; fuel-cut deceleration explicitly labelled inferred.
- The universal garage editor has no hard-coded example vehicle: four primary fields (Brand, Model
  + Year, Fuel Type, Displacement) are entered manually or picked from the offline catalogue;
  advanced assumptions (VE, calibration, thresholds, price/currency) stay collapsed and per vehicle.
- Health scoring is transparent and weighted; missing data lowers confidence, critical faults are
  always listed and cap the score; only evidence-verified assessments are numeric.

### Storage, reports, backup and updates (`:core-data`)
- Local Room database (`volt_autoscan.db`, schema v4) with migrations v1→v2→v3→v4; Android cloud
  backup disabled (`allowBackup=false` + data-extraction rules).
- Local CSV and PDF reports shared via non-exported `FileProvider`; export cache keeps recent
  reports.
- Versioned JSON backup/restore (schemaVersion 2 envelope with additive v3 content), content-hash
  dedupe, additive merge preview, transactional restore; optional PBKDF2-HMAC-SHA256
  (210,000 default iterations) + AES-256-GCM encrypted backups with fresh salt/IV, authenticated
  header, minimum 8-character password and 20 MB import limit; plaintext legacy backups accepted.
- Manual update checker calls the GitHub Releases API, parses locally and opens only trusted
  release URLs in the browser; it never downloads or installs APKs.

## Module layout

| Module | Purpose |
| --- | --- |
| `:core-obd` | Pure Kotlin OBD-II stack: transports (BT Classic, BLE, Wi-Fi TCP, USB serial), adapter/vehicle protocol layers, ELM327 client/parser, PID catalogue/decoder, discovery, monitor engine, session manager with single-flight scheduling, DTC catalogue/urgency/plain language, diagnostics tools (benchmark, read-only terminal policy, custom PID engine/formula). |
| `:core-fuel` | Pure Kotlin fuel calculator/models (incl. `FuelKind`, non-petrol unavailable), trip tracker, display smoother, evidence-gated health calculator. |
| `:core-data` | Room v4 entities/DAOs/database/migrations, repository, CSV/PDF report builders, backup codec/planner (v1/v2 compatible, additive v3+ fields), encrypted backup envelope + pure-Kotlin Base64, update parser. |
| `:app` | Android Views UI, ViewBinding, Canvas views (`HorizontalFuelEconomyView`, `MiniTelemetryGaugeView`, `SparklineView`, `ScanRadarView`, icons), Royal Obsidian theme palette/controller, demo telemetry, adaptive rail/bottom navigation, callbacks, catalogue loader, used-car inspection, settings sync, garage, diagnostics/health dialogs, facades/service/notifications. |

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for module, data-flow and threading details;
this README and CHANGELOG are authoritative for 3.0.1.

## Build and test

Requirements: JDK 17, Android SDK Platform 36, Build Tools, Gradle wrapper 8.9 (included). In the
Termux build environment AAPT2 is provided by a local override in `~/.gradle/gradle.properties`.
Release signing reads the existing keystore via the gitignored `keystore.properties` (see
[docs/SIGNING.md](docs/SIGNING.md)).

```bash
./gradlew :app:assembleRelease --console=plain --offline
./gradlew testDebugUnitTest --console=plain --offline
./gradlew lintDebug --console=plain --offline
```

Actual 3.0.1 verification results (2026-12-20):
- `clean :app:assembleDebug testDebugUnitTest :app:lintDebug :app:assembleRelease --rerun-tasks`
  — **BUILD SUCCESSFUL**. Signed APK `app/build/outputs/apk/release/app-release.apk` (6,016,170
  bytes, SHA-256 `b3eb5ee51316a75142fa04f08dc47cc33d3814eff355b86749ab6cb8036802bb`,
  `com.volt.autoscan`, version `3.0.1`, `versionCode` 5, `minSdk` 24, `compileSdk`/`targetSdk` 36;
  no native `.so` libraries, ABI-independent for `armeabi-v7a` and `arm64-v8a`; APK Signature
  Scheme v2 verified, signer cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`). Debug APK
  `app/build/outputs/apk/debug/app-debug.apk` (7,610,702 bytes, SHA-256
  `d92e89401d26e6121c21cf2449c10bd8e4d5d4b2197fc6cb2ea571eb9b8c670a`, `com.volt.autoscan.debug`,
  `3.0.1-debug`, `versionCode` 5, standard Android debug cert).
- `testDebugUnitTest` — **BUILD SUCCESSFUL**, **292 tests, 0 failures, 0 errors, 0 skipped**
  (`:app` 53, `:core-obd` 119, `:core-fuel` 78, `:core-data` 42).
- Lint — **0 errors**, **9 warnings** across modules (`:app` 3, `:core-obd` 3, `:core-data` 3;
  dependency/KAPT suggestions, inlined API 29 constant, ChromeOS ABI note and nested weights).
  `:app:lintDebug` passed in the clean build; `:core-obd:lintDebug :core-data:lintDebug` passed
  separately with the same results.
- Signed release and debug APKs copied to `/storage/emulated/0/Apk/Volt/` and
  `~/storage/downloads/`, with SHA-256 checksums.

### Install for testing

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application ID `com.volt.autoscan.debug` so it can coexist with a release
build. Release `v3.0.1` is published on GitHub Releases with the signed APK; `v3.0.0` remains
published as a historical release.

## First connection (on device)

1. Open **QUICK → Garage** to add or edit a vehicle with the four primary fields (Brand, Model +
   Year, Fuel Type, Engine Displacement) from the searchable offline catalogue or manual entry;
   each vehicle's trips, scans and assumptions are isolated.
2. Open **QUICK → Connection** (or tap the connection pill on DRIVE) and choose the transport:
   - **BT Classic**: pair the SPP adapter in system Bluetooth settings first, grant Nearby
     devices/Bluetooth Connect (or legacy Bluetooth/location on API 24–30), then pick the paired
     adapter.
   - **BLE**: grant Bluetooth Scan/Connect (or location on API 29–30), tap **Scan for BLE
     adapters** (12 s bounded scan), choose the device and GATT profile (default auto-detect).
   - **Wi-Fi TCP**: connect to the adapter's Wi-Fi network and enter its private/loopback IP and
     port (default 35000); public addresses, hostnames and UDP are rejected.
   - **USB/OTG**: attach the adapter, allow the USB permission dialog, choose baud rate (default
     38400) and connect; unsupported chipsets are shown `UNSUPPORTED`.
3. On Android 13+ optionally allow notifications for background alerts.
4. Keep ignition on; the app verifies `0100` and discovers supported PIDs before showing live data.
   Values remain `--` until validated replies arrive; pairing/socket success alone is never ECU
   success.
5. **Caveat:** no physical adapter/ECU/vehicle has been tested. See
   [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md).

### K2501 head-unit Bluetooth note

On the tested K2501 head unit, Android's standard Bluetooth stack is stripped and gets stuck in a
transitional `BLE_TURNING_ON` state while the vendor daemon (`gocsdk_8800`) owns `/dev/ttyS1` and
proprietary local sockets. Android's **Pair new device** cannot discover a Bluetooth 2.1 ELM327 on
that unit; VOLT AutoScan detects the transitional state and offers an Open Bluetooth settings
shortcut rather than claiming there are no devices. Bluetooth Classic/BLE are unavailable on that
ROM; use a phone with a working Bluetooth stack or Wi-Fi TCP/USB alternatives (K2501 Wi-Fi/USB
adapter support is unverified). VOLT AutoScan never patches system partitions or reverse-engineers
vendor sockets.

## Permissions

| Permission / feature | When | Use |
| --- | --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (maxSdk 30) | Install-time, API 24–30 | Bluetooth Classic SPP / legacy BLE |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (maxSdk 30) | Runtime, API 29–30 only when needed | Legacy BLE nearby discovery on Android 10–11 |
| `BLUETOOTH_CONNECT` (API 31+) | Runtime, opening Connection/connecting | List bonded adapters and connect |
| `BLUETOOTH_SCAN` (`neverForLocation`, API 31+) | Runtime, BLE scan | User-initiated bounded BLE scan only |
| `POST_NOTIFICATIONS` (API 33+) | Optional runtime prompt | Monitoring notification and passive alerts |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Install-time | Monitoring foreground service (`connectedDevice`) |
| `CHANGE_NETWORK_STATE` | Install-time | Wi-Fi TCP connected-device FGS prerequisite on Android 14+ |
| `WAKE_LOCK` | Install-time | Reserved; no app code acquires a wake lock directly |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Install-time | Local Wi-Fi TCP sockets and manual update check |
| `ACCESS_LOCAL_NETWORK` (API 37 guard) | Declared for local network; runtime behaviour unverified | Android 17 local-network socket access |
| USB host feature (`android.hardware.usb.host`, optional) | Per-device runtime dialog | USB/OTG serial adapters; no manifest USB permission |
| Bluetooth/BLE/Wi-Fi/USB features `required="false"` | Install-time | Wi-Fi/USB-only devices can install |

Permission denial shows an explanation and app-settings shortcut; nothing is read or connected
without the required permission. Adapter targets are local-only and excluded from backups.

## Privacy and data safety

- No telemetry upload, accounts, ads, analytics or crash-reporting SDK; cleartext HTTP disabled.
  Local Wi-Fi TCP connects only to user-entered private/loopback/link-local numeric addresses; no
  subnet scan or UDP.
- Backups are local `.volt` files (UTF-8 JSON inside) saved through SAF; they may be plain
  (sensitive) or optionally password-encrypted (PBKDF2-HMAC-SHA256 + AES-256-GCM). The password is
  never stored and cannot be recovered. Older `.json` backups remain restorable.
- CSV/PDF reports live in app cache `exports/` and are shared via non-exported `FileProvider`.
- Uninstall or clearing app data permanently deletes local data. See
  [docs/SECURITY.md](docs/SECURITY.md).

## Release and signing state

- **3.0.1** is the current released version: tag `v3.0.1` on
  `feature/vehicle-catalog-smart-diagnostics`, GitHub Release
  `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.1`. It is signed with the same
  existing external release keystore as 2.0.0/3.0.0 (`POCO-DEV/VOLT/keys/volt-release.jks`, alias
  `volt`, `CN=VOLT Launcher`, cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) configured through the
  gitignored local `keystore.properties`; keystore and secrets are not in this repository.
- **3.0.0** remains published at `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.0`
  as a historical release; its tag source tree is incomplete (`BackupBase64.kt` was missed by the
  old `.gitignore` rule), so use `v3.0.1` for clean builds.
- **2.0.0** remains published at `https://github.com/likith007/volt-autoscan/releases/tag/v2.0.0`
  (`9da4b22` on `main`, tag `v2.0.0`). The `v1.0.1` pre-release remains unchanged.
- CI workflow `.github/workflows/android-ci.yml` exists locally; the authenticated GitHub token
  in this environment lacks `workflow` scope, so it remains un-pushed. See
  [docs/SIGNING.md](docs/SIGNING.md) for signing inputs (environment variables or gitignored
  `keystore.properties`).

## Tests and documentation

**292 JVM unit tests** (see above for counts) cover the ELM327 stack, all transport fakes/loopback
fixtures, fuel/health/trip engines, migration SQL against real SQLite, backup/encryption, catalogue
parsing, used-car inspection, sparkline buffer/rendering input rules, DTC urgency, benchmark,
terminal policy and custom PID/formula validation. These tests do **not** prove physical adapter
compatibility, ECU responses or full on-device UI/Room DAO behaviour.

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — current stage, verification results and remaining work
- [CHANGELOG.md](CHANGELOG.md) — detailed 3.0.1/3.0.0 and historical changes
- [docs/TESTING.md](docs/TESTING.md) — test inventory and how to run them
- [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md) — honest compatibility matrix
- [docs/RELEASE.md](docs/RELEASE.md), [docs/SIGNING.md](docs/SIGNING.md) — release/signing facts
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, data flow, threading
- [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) — K2501 UI results and Bluetooth blocker
- [docs/SECURITY.md](docs/SECURITY.md) — data, encryption, permissions and secrets handling
- [docs/BRANDING.md](docs/BRANDING.md) — branding assets and integration
- [SECURITY.md](SECURITY.md), [CONTRIBUTING.md](CONTRIBUTING.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
