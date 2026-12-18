# VOLT AutoScan — OBD2 Diagnostics & Vehicle Health

<p align="center">
  <img src="docs/branding/logo_primary_dark_light.png" alt="VOLT AutoScan logo" width="420">
</p>

**Scan · Monitor · Diagnose · Protect**

VOLT AutoScan is a native Kotlin Android app (Views + ViewBinding, custom Canvas views, no Compose/Flutter/React Native) for ELM327-compatible OBD-II adapters over **Bluetooth Classic (SPP)**, **Bluetooth Low Energy (GATT)**, **Wi-Fi TCP** and **USB/OTG serial** (CDC ACM, FTDI, CP210x, CH340/CH341). It is built for the **K2501** Android 10 head unit (ARMv7, 1024×600, 160 dpi) as well as phones and tablets on Android 10–15 (minSdk 29, target/compileSdk 35). The app contains no native `.so` libraries and runs on ARMv7, ARM64 and other Android ABIs.

Everything runs on-device: there are no accounts, clouds, ads, analytics or paid APIs. Network access is used for local Wi-Fi TCP adapter connections and the manual **Check for updates** action against GitHub Releases; the user's browser opens any download link.

> **Verification status:** 2.0.0 clean build, **261 JVM unit tests** and Lint (0 errors; core-module lint has dependency/KAPT update warnings only) pass in this environment. The 1.0.1 baseline UI was installed and visually validated on a real K2501 head unit (Android 10, API 29, ARMv7, 1024×600); the new 2.0.0 garage/connection UI has not been visually validated on device. **No physical adapter (Bluetooth Classic, BLE, Wi-Fi TCP or USB/OTG), ECU or vehicle communication has been validated yet** — all transport tests use fakes/fixtures or loopback sockets. The tested K2501 ROM also has a stripped/broken standard Bluetooth stack, so Bluetooth Classic/BLE pairing is blocked on that head unit — see [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) and the honest compatibility matrix in [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md).

## Previews

| Splash — head-unit layout | Splash — phone layout |
| --- | --- |
| <img src="docs/branding/splash_landscape_1024x600_preview.png" alt="Splash preview 1024x600" width="420"> | <img src="docs/branding/splash_portrait_phone_preview.png" alt="Splash preview phone" width="220"> |
| Synthetic 1024×600 splash preview (not a device screenshot) | Synthetic phone splash preview (not a device screenshot) |

<p align="center">
  <img src="docs/branding/icon_sizes_48_72_108dp_dark_light.png" alt="Launcher icon sizes" width="560"><br>
  <sub>Launcher icon at 48/72/108 dp on dark and light backgrounds — synthetic preview, not a device screenshot.</sub>
</p>

## Features

### Multi-vehicle garage (2.0.0)
- **Persistent garage** in Room: add, edit, delete and select vehicles; the active vehicle and every vehicle profile survive app/process restarts.
- **Per-vehicle everything**: fuel assumptions (blend, displacement, cylinders, VE, calibration, price, currency), gauge scale, alert thresholds, and all history — trips, active session, refuels, DTC scans, health snapshots, maintenance items and alert events — are isolated by vehicle. Switching vehicles never mixes or rewrites another vehicle's rows.
- **Drive-lock safeguards**: switching, adding, editing or deleting a vehicle requires the vehicle safely parked with a fresh 0–5 km/h speed reading; the garage remains inspectable while locked. The last remaining vehicle cannot be deleted.
- **Safe deletion**: confirmation dialog; deleting a vehicle removes only that vehicle's scoped history and active session, then falls back to the earliest remaining vehicle as active.
- **v1 data preserved**: Room schema v1 → v2 migration seeds the default 2011 Hyundai i20 profile and maps every existing row to it; legacy SharedPreferences vehicle settings are imported once. No existing trip/refuel/DTC/health/maintenance/alert data is lost.
- **Global vs per-vehicle settings**: display mode (NIGHT/DAY/STEALTH), rail side and adapter target stay global; vehicle/fuel/alert/gauge settings are per vehicle.

### Universal adapter connectivity (Checkpoint A)
- **Bluetooth Classic SPP** preserved (RFCOMM with secure/insecure fallback and socket cleanup).
- **Bluetooth Low Energy (GATT)**: user-initiated bounded 12 s scan, explicit device selection, GATT service discovery, CCCD notifications/indications, MTU negotiation with fallback, chunked writes, partial notification reassembly, per-operation timeouts, disconnect cleanup and recovery hints. There is **no universal OBD BLE UUID**; known interface profiles (`FFE0/FFE1`, `FFF0/FFF1/FFF2`, Nordic UART) and heuristic auto-discovery are documented in [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md). Device names/manufacturer strings are never used to infer adapter identity.
- **Wi-Fi TCP**: configurable local adapter IP, port (default 35000) and connect timeout (500–30 000 ms). Only private/loopback/link-local numeric IPs or `localhost` are accepted; public addresses, hostnames and subnet scans are rejected; **TCP only, UDP is not implemented**. When Wi-Fi is not the default route, only the new socket is bound to the Wi-Fi network (`Network.bindSocket`) so an internet-less adapter network works without changing process-wide routing.
- **USB/OTG serial**: pure-Java/Kotlin drivers for **CDC ACM, FTDI, CP210x and CH340/CH341** (no root, no native libraries, works on ARMv7/ARM64). Per-device Android USB permission, interface claim, detach handling, partial I/O, timeouts and cleanup. Unknown VID/PID/interfaces are listed `UNSUPPORTED` and never opened.
- **Separated architecture**: `ObdTransport` (physical) → `AdapterDriver` (`Elm327AdapterDriver` + optional `STI`/`STDI` STN probe) → `VehicleProtocol` (protocol detection/implementation/ECU response) → shared ELM327/parser/discovery/monitor/diagnostic engines. All transports feed the same session manager and engines; no duplicated diagnostic engines.
- **Honest compatibility labels**: `TESTED` (reserved for real hardware validation — used by no hardware in this build), `COMPATIBLE BY INTERFACE`, `PARTIALLY SUPPORTED`, `NOT VERIFIED`, `UNSUPPORTED`. STN is partially supported (ELM-compatible path + identification only); OBDLink/vLinker/Veepeak are `NOT VERIFIED` (no brand-specific protocols); J2534/DoIP/CAN FD/extended UDS/proprietary diagnostics/ECU programming are unsupported.
- **Required connection stages**: adapter discovered → physical transport connected → adapter initialised → vehicle protocol detected (only if `ATDPN` returns a valid code) → ECU responding (valid `41 00` bitmap reply to `0100`) → live diagnostic data available. Socket/pairing success is never treated as ECU success; errors carry stage-specific recovery guidance.
- **Vehicle protocols**: generic OBD-II request path covers adapter-reported ISO 15765-4 CAN (codes 6–9), ISO 9141-2 (3), ISO 14230-4 KWP2000 (4/5) and SAE J1850 PWM/VPW (1/2); detection vs implementation vs ECU verification vs hardware validation are reported separately. All are **NOT VERIFIED on hardware**.
- **Reliability**: serialized ELM commands (`Mutex`), partial reads/multiple responses/echo/prompt framing, malformed/negative frame handling, timeouts, unexpected disconnect cleanup, automatic reconnect with fresh transports, fatal permission/unsupported handling and process/Activity-restart safety. See [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md).

### DRIVE dashboard
- **72dp top strip**: brand mark, active vehicle name/profile, live connection pill, speed, parked/locked pill and critical/warning alert pill.
- **~436dp hero**: custom Canvas `FuelGaugeView` with a 270° arc, **88sp** central value, **22sp** `L/h` unit, trend arrow (▲/▼/●), provenance pill (`ECU MEASURED`, `CALCULATED`, `ESTIMATED`, `UNAVAILABLE`) and explanatory status lines. Missing/stale/unreliable values are always shown as `--`; no number is fabricated.
- **92dp bottom strip**: RPM, Coolant, Voltage and Health cards. Cards show `--` whenever the connection is down or the reading is stale/unreliable. Semantic colours mark warning/critical ranges.
- **Passive alert banner** for active warnings/criticals; tap to open the Alert centre.

### ENGINE
- Live sensor list for every PID advertised by the ECU or tested during discovery (56-entry PID catalogue in `:core-obd`): working/fresh values, last-reading freshness, reliability state (`UNRELIABLE` with reason, `STALE`, `Working — waiting`), source and provenance.
- Fuel calculation transparency card: active method, provenance, confidence, assumptions used, notes, excluded stale keys, and the configured engine/VE/calibration parameters.

### ADVANCED
- **Diagnostics**: manual scan using **Mode 03** (stored), **Mode 07** (pending), **Mode 0A** (permanent) and **Mode 02** (freeze frame). Unknown codes are stored and shown as raw codes with an explicit “unknown description” note; the offline catalogue (138 codes) is only used for known codes. Codes are **never cleared automatically**.
- **Manual Mode 04 clear**: only enabled while safely parked with a fresh 0–5 km/h speed reading; shows a confirmation warning about erasing freeze-frame/readiness data and the possibility that permanent codes remain; re-checks the parked lock at the moment of the clear.
- **Vehicle health**: 0–100 score with Engine, Fuel system, Cooling system, Charging system and Sensor reliability categories, confidence percentage, missing-information list, and a critical-faults block that is never hidden. Informational only — not a certified mechanical inspection.
- **Maintenance log & reminders**, plus shortcuts to reports, backup/restore and update check.

### HISTORY
- Tabs: **Trips**, **Refuels**, **DTC**, **Health**, **Maintenance**, **Data** — always scoped to the active vehicle.
- Trips include the in-progress Current Session and completed trips with method, provenance, confidence, fuel-valid fraction, connection interruptions, idle/driving splits and cost estimate.
- **Reset Totals** is parked-only, confirmed, keeps every trip row in history/exports/backups and marks prior trips as excluded from totals.
- Data tab: CSV/PDF export, backup/restore (plain JSON or optional password-encrypted), garage, alert centre and update check.

### Always-visible rail and QUICK drawer
- Six rail slots: **DRIVE, ENGINE, ADVANCED, HISTORY, QUICK, MODE**.
- Right rail by default (RHD-friendly for K2501); switchable to the left rail in MODE or Settings.
- **QUICK drawer**: Refuel, Notifications, Vehicle Health, Garage, Connection, Settings, Reset Current Session.
- **MODE**: NIGHT (`#0A0D12` / `#131820` / `#DCE4EE`), DAY (`#EEF2F6` / white / `#0F172A`), STEALTH (~35% emphasis blended toward night background with automatic wake to full NIGHT contrast on Warning/Critical alerts, ~15 s per wake, refreshed while an alert persists) and rail side. Display mode and rail side changes are always allowed, even while driving.

### Splash and branding
- Original OBD-II/radar identity: deep black/graphite, electric blue/cyan gradients, OBD-II connector + scan sweep + subtle diagnostic pulse, bold `VOLT` wordmark with `AUTOSCAN` descriptor.
- `SplashActivity` shows the mark/wordmark with a lightweight Canvas scan sweep and a first-draw-aware dwell; animations are static/shortened when system animations are disabled (reduced motion).
- Adaptive + monochrome launcher icon, legacy density launcher PNGs, in-app brand logo/mark, notification icon and splash previews. Details and previews: [docs/BRANDING.md](docs/BRANDING.md).

### Safe-drive lockout
Speed must be **fresh** (≤3 s old; normal telemetry freshness ≤5 s for MEDIUM PIDs) and **≤5 km/h**. If speed is missing, stale or above 5 km/h, editing is **LOCKED**:
- text entry, refuelling, vehicle/garage edits, settings/fuel/alert-threshold edits, maintenance edits, DTC clearing, gauge configuration, Reset Current Session and Reset Totals are disabled (and re-checked at confirm time);
- live telemetry, passive alerts, alert acknowledgement, the QUICK drawer, garage inspection and simple display changes remain available.

### Fuel, trip and health engines (`:core-fuel`)
- Fuel hierarchy: **verified ECU PID 5E** → **MAF** → **MAP speed-density** → **UNAVAILABLE**. Provenance is always displayed. PID 5E is only used after a verified reply; it is never rescaled by the consumption calibration factor and no double fuel-trim correction is applied.
- Configurable **E0 / E10 / E20** blend (stoichiometric AFR and density), volumetric efficiency (40–120%), calibration factor (0.5–1.5) and optional lambda preference when reliable. Overrides are sanitised before use and assumptions are listed on the ENGINE screen. Every vehicle carries its own values.
- Default vehicle profile: **2011 Hyundai i20 PB 1.2 Kappa MPI — 1197 cc, 4 cylinders, petrol, E10, VE 82%, calibration 1.00**. The About and Vehicle profile dialogs separate supplied vehicle facts from editable assumptions. 24 fuel-scenario matrix tests cover the priority chain, blends, overrides and no-double-trim rules.
- IDLE displays **L/h** with km/L marked undefined; fuel-cut deceleration is explicitly labelled as inferred.
- Accumulators are not smoothed; only the live display value uses a light smoother. A temporary disconnection pauses integration but never splits or discards the Current Session.
- Current Session auto-resets on a new ignition cycle; Totals reset only deliberately. Refuelling entries are separate from fuel consumed by trips.
- Health scoring is transparent and weighted; missing information lowers confidence instead of inventing data; critical faults are always listed and cap the score.

### Storage, reports, backup and updates (`:core-data`)
- Local **Room** database (`volt_autoscan.db`, schema v2): vehicles, app state (active vehicle), trips, active trip per vehicle, refuels, DTC scans + records, health snapshots, maintenance items, alert events. Schema v1 databases migrate in place to v2 with all data preserved. Android cloud backup is disabled (`allowBackup=false` + data-extraction rules exclusions).
- **CSV** and **PDF** reports generated locally and shared via a non-exported `FileProvider` + Android share sheet; reports include the active vehicle label.
- **Versioned JSON backup/restore (schema v2)**: all vehicles and vehicle-scoped rows are exported with their `vehicleId`; content-hash dedupe, additive merge preview (nothing deleted/overwritten), transactional restore. **v1 backups remain readable** and merge into the active vehicle; v2 restores apply only global settings (theme, rail side) and preserve existing vehicle profiles.
- **Optional password-encrypted backups**: PBKDF2-HMAC-SHA256 (default 210,000 iterations) + AES-256-GCM, fresh random 16-byte salt and 12-byte IV per file, header authenticated as additional data, minimum 8-character password. Restore auto-detects encrypted envelopes, rejects wrong passwords/tampering without touching local data, and still accepts legacy plaintext JSON backups. Import size limit is 20 MB.
- **Manual update checker**: calls `https://api.github.com/repos/likith007/volt-autoscan/releases/latest`, parses via a pure Kotlin parser, compares semantic versions, and only opens trusted `https://github.com/likith007/volt-autoscan...` links in the browser. Never downloads or installs an APK itself.

### Background monitoring
- `ObdMonitorService`: foreground service of type `connectedDevice` (API 29–35 aware), channel `volt_monitor`, ongoing silent notification with **Disconnect** action, `START_STICKY` (stops itself if monitoring is no longer desired after process restart).
- Passive alert notifications on channel `volt_alerts` (POST_NOTIFICATIONS on API 33+; if denied, alerts remain in the in-app Alert centre).
- **Android/OEM battery policies may still stop background services. Background operation is never guaranteed.** The UI states this explicitly. Reconnecting restores monitoring without discarding the Current Session.

## Module layout

| Module | Purpose |
| --- | --- |
| `:core-obd` | Pure Kotlin OBD-II stack: transport abstraction + Bluetooth Classic SPP, BLE GATT, Wi-Fi TCP and USB/OTG serial transports; adapter driver/registry and vehicle protocol model; ELM327 init/handshake and robust response parsing; PID catalogue/decoder, sensor discovery, monitor engine, session manager with stages and generation-token reconnect, DTC decoding/catalogue, diagnostic operations, fake transports for tests. |
| `:core-fuel` | Pure Kotlin fuel calculator, trip state machine, drive-lock, health calculator, display smoother. |
| `:core-data` | Room v2 entities/DAOs/database/migration, repository, CSV/PDF report builders, versioned backup codec/planner (schema v2, v1 compatible), encrypted backup envelope, release JSON parser. |
| `:app` | Android Views UI, ViewBinding, custom Canvas views, branding/splash, settings, per-vehicle settings sync, garage, theme palette, telemetry coordinator with vehicle switching, Bluetooth/BLE/Wi-Fi/USB facades, target persistence, foreground service, notifications, dialogs, fragments, file/update flows. |

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for details.

## Build and test

Requirements: JDK 17+ (JVM target 17), Android SDK Platform 35, Build Tools, Gradle wrapper 8.9 (included). On a normal workstation Android Studio / `ANDROID_HOME` is sufficient. In the Termux build environment AAPT2 is provided by a local override in `~/.gradle/gradle.properties`.

```bash
# Stage/full verification
./gradlew assembleDebug testDebugUnitTest lintDebug

# Final verification (force resource merge with --rerun-tasks or a clean build directory)
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Artifacts:
- Debug APK (signed with the Android debug keystore): `app/build/outputs/apk/debug/app-debug.apk` — `com.volt.autoscan.debug`, version `2.0.0-debug`.
- Release APK (signed with the user-confirmed release keystore): `app/build/outputs/apk/release/app-release.apk` — `com.volt.autoscan`, version `2.0.0`. Copies of the signed release APK, debug APK and `SHA256SUMS-2.0.0.txt` are in `/storage/emulated/0/Apk/Volt/`; the same APKs are attached to the GitHub `v2.0.0` release.

`app/build.gradle.kts` declares no `abiFilters`; the APK has no native libraries, so it installs on any ABI the platform supports.

## Install

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application ID `com.volt.autoscan.debug` (so it can coexist with a release build); `FileProvider` authorities use `applicationId`/`BuildConfig.APPLICATION_ID` accordingly. The verified Checkpoint A source is tagged `v1.0.1-checkpoint-a`; the existing `v1.0.1` GitHub pre-release assets remain available and are not overwritten.

## First connection (on device)

1. Open **QUICK → Garage** on first use while parked to confirm or edit the active vehicle profile (default 2011 Hyundai i20 1.2 Kappa MPI, 1197 cc, 4 cylinders, E10, VE 82%) or add another vehicle.
2. Open **QUICK → Connection** (or tap the connection pill on DRIVE) and choose the transport tab:
   - **BT Classic**: pair the SPP ELM327 adapter in Android system Bluetooth settings first (PIN is usually `1234` or `0000`), grant Nearby devices / Bluetooth Connect permission, then pick the paired adapter.
   - **BLE**: grant Bluetooth Scan/Connect (or location on Android 10–11), tap **Scan for BLE adapters** (12 s bounded scan), choose your device, and select a GATT profile (default auto-detect). BLE profiles are vendor-specific/interface-level and not hardware-verified.
   - **Wi-Fi TCP**: connect the phone/head unit to the adapter's Wi-Fi network (internet is not required), enter the adapter's local IP (for example `192.168.0.10`), port (default `35000`) and timeout, then connect. Only private/loopback/localhost numeric IPs are accepted; no UDP.
   - **USB/OTG**: attach the USB ELM327 adapter via OTG, allow the Android USB permission dialog, choose a baud rate (default `38400`) and connect. Recognised chipsets: CDC ACM, FTDI, CP210x, CH340/CH341; unknown devices are shown UNSUPPORTED and cannot be opened.
3. On Android 13+ optionally allow notifications for background alerts.
4. Keep the ignition on; the app connects the physical transport, initialises the adapter, verifies `0100` and detects the vehicle protocol, then runs sensor discovery and live monitoring. Values remain `--` until each PID returns a validated reply; socket/pairing success alone is never shown as ECU success.
5. **Verification caveat:** no physical adapter/ECU/vehicle has been tested yet. See [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md) for the honest per-interface matrix and limitations.

### K2501 head-unit Bluetooth note

On the tested K2501 head unit, Android's standard Bluetooth stack is stripped and gets stuck in a transitional `BLE_TURNING_ON`/`TurningBleOnState` state, while the vendor Bluetooth daemon (`gocsdk_8800`) owns `/dev/ttyS1` and exposes proprietary local sockets (`/dev/socket/goc_spp`, `goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`). No `/dev/rfcomm*` device exists. This is a ROM/firmware defect outside the app: Android's **Pair new device** cannot discover a Bluetooth 2.1 ELM327 on that unit, and VOLT AutoScan detects the transitional state and offers an Open Bluetooth settings shortcut rather than claiming there are no devices. Bluetooth Classic and BLE are therefore unavailable on that ROM. Use another Android phone with a working Bluetooth stack, or a working head-unit ROM/firmware; Wi-Fi TCP and USB/OTG are also available as alternatives (K2501 Wi-Fi/USB hardware support is unverified). VOLT AutoScan does not patch system partitions or reverse-engineer vendor sockets.

## Permissions

| Permission / feature | When | Use |
| --- | --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (maxSdk 30) | API 29–30 install-time | Bluetooth Classic SPP / BLE |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (maxSdk 30) | API 29–30 runtime (only if needed) | Legacy Bluetooth/BLE discovery on Android 10–11 |
| `BLUETOOTH_CONNECT` (API 31+) | Runtime, when opening Connection / connecting | List bonded adapters, connect to selected BT Classic/BLE device |
| `BLUETOOTH_SCAN` (`neverForLocation`, API 31+) | Runtime, when scanning for BLE adapters | User-initiated bounded BLE scan only; never used to infer location or identity |
| `POST_NOTIFICATIONS` (API 33+) | Optional runtime prompt on connect or from Alert centre | Foreground monitoring notification and passive alert notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Install-time | Foreground monitoring service (`connectedDevice`) |
| `WAKE_LOCK` | Install-time | Reserved for service wake scenarios; no app code acquires a wake lock directly |
| `INTERNET` | Install-time | Local Wi-Fi TCP adapter sockets and manual GitHub Releases update check |
| `ACCESS_NETWORK_STATE` | Install-time | Inspect Wi-Fi transport capabilities to bind a single TCP socket to Wi-Fi when needed |
| USB host (`android.hardware.usb.host` feature, optional) | Per-device runtime permission dialog | USB/OTG serial adapters; no manifest USB permission |
| Bluetooth/BLE/Wi-Fi/USB features | Declared `required="false"` | Wi-Fi/USB-only devices can install |

Permission denial is handled with an explanation dialog and an app-settings shortcut; nothing is read or connected without the needed permission. Adapter target selections are stored locally and excluded from backup/restore files.

## Privacy and data safety

- No telemetry upload, no accounts, no ads, no analytics, no crash reporting SDK; cleartext HTTP traffic is disabled. Local Wi-Fi TCP adapter sockets connect only to user-entered private/loopback/local addresses; no subnet scan or UDP probe is performed.
- Backups can be saved as **plain JSON (not encrypted)** or with **optional password encryption** (PBKDF2-HMAC-SHA256 + AES-256-GCM). Plain JSON contains all vehicles' trip, refuel, DTC, health, maintenance and settings data; treat it as sensitive. VOLT AutoScan never stores the backup password and cannot recover it.
- CSV/PDF reports are written to the app cache `exports/` directory and shared through a non-exported `FileProvider`; only the most recent reports are retained.
- Uninstalling the app or clearing app storage permanently deletes local data. Android cloud backup/device transfer is disabled. See [docs/SECURITY.md](docs/SECURITY.md).

## Signing

The 2.0.0 release APK was signed locally with the user-confirmed release keystore (`POCO-DEV/VOLT/keys/volt-release.jks`, alias `volt`, certificate `CN=VOLT Launcher`, SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`). The keystore and passwords are **not** stored in this repository or committed. The debug APK is signed with the standard Android debug key. Signing inputs are environment-only:

- `VOLT_KEYSTORE_BASE64` (decoded to `app/build/signing/volt-autoscan-release.jks`, never committed)
- or `VOLT_KEYSTORE_PATH`
- or default `~/keystores/volt-autoscan.jks`
- plus `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` (default `volt-autoscan`), optional `VOLT_KEY_PASSWORD` (defaults to store password).

Without those inputs the release build remains unsigned. Because the earlier v1.0.1 pre-release's `com.volt.autoscan` APK was signed with the Android debug key, uninstall it (after backing up) before installing the 2.0.0 release APK signed with the release key.

See [docs/SIGNING.md](docs/SIGNING.md) and [docs/RELEASE.md](docs/RELEASE.md).

## CI

The CI workflow is maintained at `.github/workflows/android-ci.yml` and runs JDK 17, Android SDK setup, Gradle cache, `./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease`, optional release signing from GitHub Actions secrets (`VOLT_KEYSTORE_BASE64`, `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`), and uploads test/lint reports and APKs. In this environment the authenticated GitHub token lacks `workflow` scope, so the workflow file could not be pushed; see [docs/RELEASE.md](docs/RELEASE.md) for the exact remote status and how to enable it.

GitHub Releases: [v2.0.0](https://github.com/likith007/volt-autoscan/releases/tag/v2.0.0) — signed release APK (`VOLT-AutoScan-2.0.0.apk`, release key), debug APK and SHA-256 checksums. The previous [v1.0.1 pre-release](https://github.com/likith007/volt-autoscan/releases/tag/v1.0.1) remains unchanged (debug-key-signed testing builds only); uninstall any debug-key-signed `com.volt.autoscan` build before installing the 2.0.0 release.

## Tests

**261 JVM unit tests**: `:core-obd` 109, `:core-fuel` 71, `:core-data` 36, `:app` 45. All pass with 0 failures/errors/skipped; Lint reports 0 errors (`:app` “No issues found.”; core-module dependency/KAPT update warnings only). Checkpoint A transport tests use deterministic fake transports/GATT clients/USB I/O and loopback TCP fixtures only; Checkpoint B garage/backup/migration tests use in-memory fakes and a real SQLite engine for the Room migration — **neither proves hardware compatibility or on-device Room DAO behaviour**. See [docs/TESTING.md](docs/TESTING.md), [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md) and [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — current stage, verification results and remaining work
- [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md) — honest adapter/transport/protocol compatibility matrix and hardware verification status
- [docs/RELEASE.md](docs/RELEASE.md) — release facts, APK sizes/SHA-256, signing and CI status
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, data flow, transports, persistence, service, threading
- [docs/TESTING.md](docs/TESTING.md) — test inventory and how to run them
- [docs/SIGNING.md](docs/SIGNING.md) — release keystore instructions
- [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) — real K2501 UI results, Bluetooth blocker evidence and remaining physical checks
- [docs/SECURITY.md](docs/SECURITY.md) — data, backup encryption, permissions, adapter/NETWORK safety and secrets handling
- [docs/BRANDING.md](docs/BRANDING.md) — branding system, assets, previews and integration
- [CHANGELOG.md](CHANGELOG.md)
- [SECURITY.md](SECURITY.md)
- [CONTRIBUTING.md](CONTRIBUTING.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) — includes MIT attribution for the USB serial reference
