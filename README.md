# VOLT AutoScan — OBD2 Diagnostics & Vehicle Health

**Scan · Monitor · Diagnose · Protect**

VOLT AutoScan is a native Kotlin Android app (Views + ViewBinding, custom Canvas views, no Compose/Flutter/React Native) for Bluetooth Classic ELM327 OBD-II adapters. It is built for the **K2501** Android 10 head unit (ARMv7, 1024×600, 160 dpi) as well as phones and tablets on Android 10–15 (minSdk 29, target/compileSdk 35).

Everything runs on-device: there are no accounts, clouds, ads, analytics or paid APIs. Network access is used only for the manual **Check for app updates** action against GitHub Releases, and the user's browser opens any download link.

> **Verification status:** build, unit tests and lint pass in this environment; **no physical K2501 head unit, ELM327 adapter, or vehicle test has been performed**. Real-device validation remains outstanding — see [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).

## Features

### DRIVE dashboard
- **72dp top strip**: vehicle name/profile, live connection pill, speed, parked/locked pill and critical/warning alert pill.
- **~436dp hero**: custom Canvas `FuelGaugeView` with a 270° arc, **88sp** central value, **22sp** `L/h` unit, trend arrow (▲/▼/●), provenance pill (`ECU MEASURED`, `CALCULATED`, `ESTIMATED`, `UNAVAILABLE`) and explanatory status lines. Missing/stale/unreliable values are always shown as `--`; no number is fabricated.
- **92dp bottom strip**: RPM, Coolant, Voltage and Health cards. Cards show `--` whenever the connection is down or the reading is stale/unreliable. Frosted/semantic colours mark warning/critical ranges.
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
- Tabs: **Trips**, **Refuels**, **DTC**, **Health**, **Maintenance**, **Data**.
- Trips include the in-progress Current Session and completed trips with method, provenance, confidence, fuel-valid fraction, connection interruptions, idle/driving splits and cost estimate.
- **Reset Totals** is parked-only, confirmed, keeps every trip row in history/exports/backups and marks prior trips as excluded from totals.
- Data tab: CSV/PDF export, local JSON backup, merge-preview restore, alert centre and update check.

### Always-visible rail and QUICK drawer
- Six rail slots: **DRIVE, ENGINE, ADVANCED, HISTORY, QUICK, MODE**.
- Right rail by default (RHD-friendly for K2501); switchable to the left rail in MODE or Settings.
- **QUICK drawer**: Refuel, Notifications, Vehicle Health, Connection, Settings, Reset Current Session.
- **MODE**: NIGHT (`#0A0D12` / `#131820` / `#DCE4EE`), DAY (`#EEF2F6` / white / `#0F172A`), STEALTH (~35% emphasis blended toward night background with automatic wake to full NIGHT contrast on Warning/Critical alerts, ~15 s per wake, refreshed while an alert persists) and rail side. Display mode and rail side changes are always allowed, even while driving.

### Safe-drive lockout
Speed must be **fresh** (≤3 s old; normal telemetry freshness ≤5 s for MEDIUM PIDs) and **≤5 km/h**. If speed is missing, stale or above 5 km/h, editing is **LOCKED**:
- text entry, refuelling, settings/vehicle/fuel/alert-threshold edits, maintenance edits, DTC clearing, gauge configuration, Reset Current Session and Reset Totals are disabled (and re-checked at confirm time);
- live telemetry, passive alerts, alert acknowledgement, the QUICK drawer and simple display changes remain available.

### Fuel, trip and health engines (`:core-fuel`)
- Fuel hierarchy: **verified ECU PID 5E** → **MAF** → **MAP speed-density** → **UNAVAILABLE**. Provenance is always displayed. PID 5E is only used after a verified reply; it is never rescaled by the consumption calibration factor and no double fuel-trim correction is applied.
- Configurable **E0 / E10 / E20** blend (stoichiometric AFR and density), volumetric efficiency (40–120%), calibration factor (0.5–1.5) and optional lambda preference when reliable. Assumptions are listed on the ENGINE screen.
- Default vehicle profile: **2011 Hyundai i20 PB 1.2 Kappa MPI — 1197 cc, 4 cylinders, petrol, E10 default, VE 82%** (E20 selectable).
- IDLE displays **L/h** with km/L marked undefined; fuel-cut deceleration is explicitly labelled as inferred.
- Accumulators are not smoothed; only the live display value uses a light smoother. A temporary disconnection pauses integration but never splits or discards the Current Session.
- Current Session auto-resets on a new ignition cycle; Totals reset only deliberately. Refuelling entries are separate from fuel consumed by trips.
- Health scoring is transparent and weighted; missing information lowers confidence instead of inventing data; critical faults are always listed and cap the score.

### Storage, reports, backup and updates (`:core-data`)
- Local **Room** database (`volt_autoscan.db`): trips, active trip, refuels, DTC scans + records, health snapshots, maintenance items, alert events. Android cloud backup is disabled (`allowBackup=false` + `dataExtractionRules` excludes).
- **CSV** and **PDF** reports generated locally and shared via `FileProvider` + Android share sheet.
- **Versioned JSON backup/restore** (schema version 1) with content-hash dedupe, additive merge preview (nothing deleted/overwritten), transactional restore and settings update callback.
- **Manual update checker**: calls `https://api.github.com/repos/likith007/volt-autoscan/releases/latest`, parses via a pure Kotlin parser, compares semantic versions, and only opens trusted `https://github.com/likith007/volt-autoscan...` links in the browser. Never downloads or installs an APK itself.

### Background monitoring
- `ObdMonitorService`: foreground service of type `connectedDevice` (API 29–35 aware), channel `volt_monitor`, ongoing silent notification with **Disconnect** action, `START_STICKY` (stops itself if monitoring is no longer desired after process restart).
- Passive alert notifications on channel `volt_alerts` (POST_NOTIFICATIONS on API 33+; if denied, alerts remain in the in-app Alert centre).
- **Android/OEM battery policies may still stop background services. Background operation is never guaranteed.** The UI states this explicitly. Reconnecting restores monitoring without discarding the Current Session.

## Module layout

| Module | Purpose |
| --- | --- |
| `:core-obd` | Pure Kotlin OBD-II stack: ELM327 init/handshake, transport abstraction + Bluetooth SPP transport, PID catalogue/decoder, sensor discovery, monitor engine, session manager with reconnect, DTC decoding/catalogue, diagnostic operations, fake transport for tests. |
| `:core-fuel` | Pure Kotlin fuel calculator, trip state machine, drive-lock, health calculator, display smoother. |
| `:core-data` | Room entities/DAOs/database, repository, CSV/PDF report builders, versioned backup codec/planner, release JSON parser. |
| `:app` | Android Views UI, ViewBinding, custom Canvas views, settings, theme palette, telemetry coordinator, Bluetooth facade, foreground service, notifications, dialogs, fragments, file/update flows. |

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for details.

## Build and test

Requirements: JDK 17+ (JVM target 17), Android SDK Platform 35, Build Tools, Gradle wrapper 8.9 (included). In this environment AAPT2 is provided by a local override; on a normal workstation Android Studio / `ANDROID_HOME` is sufficient.

```bash
# Stage/full verification
./gradlew assembleDebug testDebugUnitTest lintDebug

# Final verification
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease
```

Artifacts:
- Debug APK (signed with the Android debug keystore): `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk` unless a release keystore is configured (see [docs/SIGNING.md](docs/SIGNING.md)).

The app contains no native `.so` libraries, so it installs and runs on both `armeabi-v7a` (K2501 / ARMv7) and `arm64-v8a` devices (and other ABIs Android supports for pure Java/Kotlin apps). `abiFilters` is declared in Gradle for future native code; there are no ABI-specific native artifacts in the APK.

## Install

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application ID `com.volt.autoscan.debug` (so it can coexist with a release build); `FileProvider` authorities use `applicationId`/`BuildConfig.APPLICATION_ID` accordingly.

## First connection (on device)

1. Pair the Bluetooth Classic ELM327 adapter in Android Bluetooth settings (PIN is usually `1234` or `0000`).
2. Open VOLT AutoScan. On Android 12+ grant **Nearby devices / Bluetooth Connect** when prompted; on Android 13+ optionally allow notifications for background alerts.
3. Open **QUICK → Connection** (or tap the connection pill on DRIVE), pick the paired adapter and connect.
4. Keep the ignition on; sensor discovery and live values start after ELM327 handshake and ECU verification. Values remain `--` until each PID returns a validated reply.
5. On first use while parked, open **QUICK → Settings** and confirm the vehicle profile (default 2011 Hyundai i20 1.2 Kappa MPI, 1197 cc, 4 cylinders, E10, VE 82%).

## Permissions

| Permission | When | Use |
| --- | --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (maxSdk 30) | API 29–30 install-time | Bluetooth Classic SPP |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (maxSdk 30) | API 29–30 runtime (only if needed) | Legacy Bluetooth discovery on Android 10–11; pairing is done in system settings |
| `BLUETOOTH_CONNECT` (API 31+) | Runtime, when opening Connection / connecting | List bonded adapters and connect to the selected one |
| `BLUETOOTH_SCAN` (`neverForLocation`) | Declared for API 31+ | Not used for scanning in-app; declared for completeness of the Bluetooth Classic stack |
| `POST_NOTIFICATIONS` (API 33+) | Optional runtime prompt on connect or from Alert centre | Foreground monitoring notification and passive alert notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Install-time | Foreground monitoring service (`connectedDevice`) |
| `WAKE_LOCK` | Install-time | Reserved for service wake scenarios; held only transiently if used by platform components |
| `INTERNET` | Install-time | Only the user-initiated GitHub Releases update check |

Permission denial is handled with an explanation dialog and an app-settings shortcut; nothing is read or connected without the needed permission.

## Privacy and data safety

- No telemetry upload, no accounts, no ads, no analytics, no crash reporting SDK.
- Backup files are plain JSON and **not encrypted**; treat them as sensitive (they contain trip, refuel, DTC and maintenance history). They are saved wherever the user chooses via the system document picker.
- CSV/PDF reports are written to the app cache `exports/` directory and shared through a non-exported `FileProvider`.
- Uninstalling the app or clearing app storage permanently deletes local data.

## Signing

`~/keystores/volt-autoscan.jks` **does not exist** in this environment and no production key was generated or guessed. The debug APK is signed with the standard debug keystore. Release builds are produced unsigned. See [docs/SIGNING.md](docs/SIGNING.md) for exact keystore creation, `keytool`/`gradle` instructions and environment variables (`VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`).

## Tests

127 JVM unit tests: `:core-obd` 43, `:core-fuel` 47, `:core-data` 17, `:app` 20. See [docs/TESTING.md](docs/TESTING.md) and [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — current stage, verification results and remaining work
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, data flow, persistence, service, threading
- [docs/TESTING.md](docs/TESTING.md) — test inventory and how to run them
- [docs/SIGNING.md](docs/SIGNING.md) — release keystore instructions
- [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) — required physical K2501 / ELM327 / vehicle checks
- [CHANGELOG.md](CHANGELOG.md)
- [SECURITY.md](SECURITY.md)
- [CONTRIBUTING.md](CONTRIBUTING.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
