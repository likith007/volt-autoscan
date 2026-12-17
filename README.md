# VOLT AutoScan — OBD2 Diagnostics & Vehicle Health

**Scan · Monitor · Diagnose · Protect**

VOLT AutoScan is a native Kotlin Android app (Views + ViewBinding, custom Canvas views, no Compose/Flutter/React Native) for Bluetooth Classic ELM327 OBD-II adapters. It is built for the **K2501** Android 10 head unit (ARMv7, 1024×600, 160 dpi) as well as phones and tablets on Android 10–15 (minSdk 29, target/compileSdk 35). The app contains no native `.so` libraries and runs on ARMv7, ARM64 and other Android ABIs.

Everything runs on-device: there are no accounts, clouds, ads, analytics or paid APIs. Network access is used only for the manual **Check for app updates** action against GitHub Releases, and the user's browser opens any download link.

> **Verification status:** build, 168 JVM unit tests and Lint (0 issues) pass in this environment. The UI was installed and visually validated on a real K2501 head unit (Android 10, API 29, ARMv7, 1024×600): branded splash, dashboard, full-screen rail layout, QUICK drawer, About/vehicle-profile and encrypted-backup dialogs, and validation errors. **Physical ELM327 adapter, ECU and vehicle communication has not been validated.** The tested K2501 ROM also has a stripped/broken standard Android Bluetooth stack, so Bluetooth Classic pairing is blocked on that head unit — see [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).

## Features

### DRIVE dashboard
- **72dp top strip**: brand mark, vehicle name/profile, live connection pill, speed, parked/locked pill and critical/warning alert pill.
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
- Tabs: **Trips**, **Refuels**, **DTC**, **Health**, **Maintenance**, **Data**.
- Trips include the in-progress Current Session and completed trips with method, provenance, confidence, fuel-valid fraction, connection interruptions, idle/driving splits and cost estimate.
- **Reset Totals** is parked-only, confirmed, keeps every trip row in history/exports/backups and marks prior trips as excluded from totals.
- Data tab: CSV/PDF export, backup/restore (plain JSON or optional password-encrypted), alert centre and update check.

### Always-visible rail and QUICK drawer
- Six rail slots: **DRIVE, ENGINE, ADVANCED, HISTORY, QUICK, MODE**.
- Right rail by default (RHD-friendly for K2501); switchable to the left rail in MODE or Settings.
- **QUICK drawer**: Refuel, Notifications, Vehicle Health, Connection, Settings, Reset Current Session.
- **MODE**: NIGHT (`#0A0D12` / `#131820` / `#DCE4EE`), DAY (`#EEF2F6` / white / `#0F172A`), STEALTH (~35% emphasis blended toward night background with automatic wake to full NIGHT contrast on Warning/Critical alerts, ~15 s per wake, refreshed while an alert persists) and rail side. Display mode and rail side changes are always allowed, even while driving.

### Splash and branding
- Original OBD-II/radar identity: deep black/graphite, electric blue/cyan gradients, OBD-II connector + scan sweep + subtle diagnostic pulse, bold `VOLT` wordmark with `AUTOSCAN` descriptor.
- `SplashActivity` shows the mark/wordmark with a lightweight Canvas scan sweep and a first-draw-aware dwell; animations are static/shortened when system animations are disabled (reduced motion).
- Adaptive + monochrome launcher icon, legacy density launcher PNGs, in-app brand logo/mark, notification icon and splash previews. Details and previews: [docs/BRANDING.md](docs/BRANDING.md).

### Safe-drive lockout
Speed must be **fresh** (≤3 s old; normal telemetry freshness ≤5 s for MEDIUM PIDs) and **≤5 km/h**. If speed is missing, stale or above 5 km/h, editing is **LOCKED**:
- text entry, refuelling, settings/vehicle/fuel/alert-threshold edits, maintenance edits, DTC clearing, gauge configuration, Reset Current Session and Reset Totals are disabled (and re-checked at confirm time);
- live telemetry, passive alerts, alert acknowledgement, the QUICK drawer and simple display changes remain available.

### Fuel, trip and health engines (`:core-fuel`)
- Fuel hierarchy: **verified ECU PID 5E** → **MAF** → **MAP speed-density** → **UNAVAILABLE**. Provenance is always displayed. PID 5E is only used after a verified reply; it is never rescaled by the consumption calibration factor and no double fuel-trim correction is applied.
- Configurable **E0 / E10 / E20** blend (stoichiometric AFR and density), volumetric efficiency (40–120%), calibration factor (0.5–1.5) and optional lambda preference when reliable. Overrides are sanitised before use and assumptions are listed on the ENGINE screen.
- Default vehicle profile: **2011 Hyundai i20 PB 1.2 Kappa MPI — 1197 cc, 4 cylinders, petrol, E10, VE 82%, calibration 1.00**. The About and Vehicle profile dialogs separate supplied vehicle facts from editable assumptions. 24 fuel-scenario matrix tests cover the priority chain, blends, overrides and no-double-trim rules.
- IDLE displays **L/h** with km/L marked undefined; fuel-cut deceleration is explicitly labelled as inferred.
- Accumulators are not smoothed; only the live display value uses a light smoother. A temporary disconnection pauses integration but never splits or discards the Current Session.
- Current Session auto-resets on a new ignition cycle; Totals reset only deliberately. Refuelling entries are separate from fuel consumed by trips.
- Health scoring is transparent and weighted; missing information lowers confidence instead of inventing data; critical faults are always listed and cap the score.

### Storage, reports, backup and updates (`:core-data`)
- Local **Room** database (`volt_autoscan.db`): trips, active trip, refuels, DTC scans + records, health snapshots, maintenance items, alert events. Android cloud backup is disabled (`allowBackup=false` + data-extraction rules exclusions).
- **CSV** and **PDF** reports generated locally and shared via a non-exported `FileProvider` + Android share sheet.
- **Versioned JSON backup/restore** (schema version 1) with content-hash dedupe, additive merge preview (nothing deleted/overwritten), transactional restore and settings update callback.
- **Optional password-encrypted backups**: PBKDF2-HMAC-SHA256 (default 210,000 iterations) + AES-256-GCM, fresh random 16-byte salt and 12-byte IV per file, header authenticated as additional data, minimum 8-character password. Restore auto-detects encrypted envelopes, rejects wrong passwords/tampering without touching local data, and still accepts legacy plaintext JSON backups. Import size limit is 20 MB.
- **Manual update checker**: calls `https://api.github.com/repos/likith007/volt-autoscan/releases/latest`, parses via a pure Kotlin parser, compares semantic versions, and only opens trusted `https://github.com/likith007/volt-autoscan...` links in the browser. Never downloads or installs an APK itself.

### Background monitoring
- `ObdMonitorService`: foreground service of type `connectedDevice` (API 29–35 aware), channel `volt_monitor`, ongoing silent notification with **Disconnect** action, `START_STICKY` (stops itself if monitoring is no longer desired after process restart).
- Passive alert notifications on channel `volt_alerts` (POST_NOTIFICATIONS on API 33+; if denied, alerts remain in the in-app Alert centre).
- **Android/OEM battery policies may still stop background services. Background operation is never guaranteed.** The UI states this explicitly. Reconnecting restores monitoring without discarding the Current Session.

## Module layout

| Module | Purpose |
| --- | --- |
| `:core-obd` | Pure Kotlin OBD-II stack: ELM327 init/handshake and robust response parsing, transport abstraction + Bluetooth SPP transport, PID catalogue/decoder, sensor discovery, monitor engine, session manager with generation-token reconnect, DTC decoding/catalogue, diagnostic operations, fake transport for tests. |
| `:core-fuel` | Pure Kotlin fuel calculator, trip state machine, drive-lock, health calculator, display smoother. |
| `:core-data` | Room entities/DAOs/database, repository, CSV/PDF report builders, versioned backup codec/planner, encrypted backup envelope, release JSON parser. |
| `:app` | Android Views UI, ViewBinding, custom Canvas views, branding/splash, settings, theme palette, vehicle profile, telemetry coordinator, Bluetooth facade, foreground service, notifications, dialogs, fragments, file/update flows. |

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
- Debug APK (signed with the Android debug keystore): `app/build/outputs/apk/debug/app-debug.apk` — `com.volt.autoscan.debug`, version `1.0.1-debug`.
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk` unless release signing secrets are configured (see [docs/SIGNING.md](docs/SIGNING.md)) — `com.volt.autoscan`, version `1.0.1`.

`app/build.gradle.kts` no longer declares `abiFilters`; the APK has no native libraries, so it installs on any ABI the platform supports.

## Install

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application ID `com.volt.autoscan.debug` (so it can coexist with a release build); `FileProvider` authorities use `applicationId`/`BuildConfig.APPLICATION_ID` accordingly. Final 1.0.1 APKs for this project were also copied to `/storage/emulated/0/Apk/Volt/` on the build host.

## First connection (on device)

1. On a phone with a working Bluetooth Classic stack, pair the Bluetooth Classic (SPP) ELM327 adapter in Android system Bluetooth settings (PIN is usually `1234` or `0000`).
2. Open VOLT AutoScan. On Android 12+ grant **Nearby devices / Bluetooth Connect** when prompted; on Android 13+ optionally allow notifications for background alerts.
3. Open **QUICK → Connection** (or tap the connection pill on DRIVE), pick the paired adapter and connect.
4. Keep the ignition on; sensor discovery and live values start after ELM327 handshake and ECU verification. Values remain `--` until each PID returns a validated reply.
5. On first use while parked, open **QUICK → Settings** or **About → Vehicle profile** to confirm the vehicle profile (default 2011 Hyundai i20 1.2 Kappa MPI, 1197 cc, 4 cylinders, E10, VE 82%).

### K2501 head-unit Bluetooth note

On the tested K2501 head unit, Android's standard Bluetooth stack is stripped and gets stuck in a transitional `BLE_TURNING_ON`/`TurningBleOnState` state, while the vendor Bluetooth daemon (`gocsdk_8800`) owns `/dev/ttyS1` and exposes proprietary local sockets (`/dev/socket/goc_spp`, `goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`). No `/dev/rfcomm*` device exists. This is a ROM/firmware defect outside the app: Android's **Pair new device** cannot discover a Bluetooth 2.1 ELM327 on that unit, and VOLT AutoScan detects the transitional state and offers an Open Bluetooth settings shortcut rather than claiming there are no devices. Use another Android phone with a working Bluetooth Classic stack, or a head unit ROM/firmware whose standard Bluetooth stack works properly. VOLT AutoScan does not patch system partitions or reverse-engineer vendor sockets.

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

- No telemetry upload, no accounts, no ads, no analytics, no crash reporting SDK; cleartext HTTP traffic is disabled.
- Backups can be saved as **plain JSON (not encrypted)** or with **optional password encryption** (PBKDF2-HMAC-SHA256 + AES-256-GCM). Plain JSON contains trip, refuel, DTC, health, maintenance and settings data; treat it as sensitive. VOLT AutoScan never stores the backup password and cannot recover it.
- CSV/PDF reports are written to the app cache `exports/` directory and shared through a non-exported `FileProvider`.
- Uninstalling the app or clearing app storage permanently deletes local data. Android cloud backup/device transfer is disabled. See [docs/SECURITY.md](docs/SECURITY.md).

## Signing

No production keystore exists in this environment and no release key was generated or guessed. The debug APK is signed with the standard Android debug key. Release builds are produced unsigned unless real secrets are provided:

- `VOLT_KEYSTORE_BASE64` (decoded to `app/build/signing/volt-autoscan-release.jks`, never committed)
- or `VOLT_KEYSTORE_PATH`
- or default `~/keystores/volt-autoscan.jks`
- plus `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` (default `volt-autoscan`), optional `VOLT_KEY_PASSWORD` (defaults to store password).

See [docs/SIGNING.md](docs/SIGNING.md) and [docs/RELEASE.md](docs/RELEASE.md).

## CI

The CI workflow is maintained at `.github/workflows/android-ci.yml` and runs JDK 17, Android SDK setup, Gradle cache, `./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease`, optional release signing from GitHub Actions secrets (`VOLT_KEYSTORE_BASE64`, `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`), and uploads test/lint reports and APKs. In this environment the authenticated GitHub token lacks `workflow` scope, so the workflow file could not be pushed; see [docs/RELEASE.md](docs/RELEASE.md) for the exact remote status and how to enable it.

GitHub Release: [v1.0.1 pre-release](https://github.com/likith007/volt-autoscan/releases/tag/v1.0.1) — debug-signed debug APK, a testing-only release copy signed with the Android debug key (`VOLT-AutoScan-1.0.1-release-debug-signed.apk`), and SHA-256 checksums. No production-signed release exists because no release keystore/secrets are configured; the unsigned Gradle release APK is not uploaded as an installable asset. The debug-key-signed release copy uses the production app ID `com.volt.autoscan`, so switching to a future production-signed release will require uninstalling it first (back up data).

## Tests

168 JVM unit tests: `:core-obd` 47, `:core-fuel` 71, `:core-data` 25, `:app` 25. All pass with 0 failures/errors/skipped; Lint reports 0 issues. See [docs/TESTING.md](docs/TESTING.md) and [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md).

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — current stage, verification results and remaining work
- [docs/RELEASE.md](docs/RELEASE.md) — 1.0.1 release facts, APK sizes/SHA-256, signing and CI status
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, data flow, persistence, service, threading
- [docs/TESTING.md](docs/TESTING.md) — test inventory and how to run them
- [docs/SIGNING.md](docs/SIGNING.md) — release keystore instructions
- [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) — real K2501 UI results, Bluetooth blocker evidence and remaining physical checks
- [docs/SECURITY.md](docs/SECURITY.md) — data, backup encryption and secrets handling
- [docs/BRANDING.md](docs/BRANDING.md) — branding system, assets, previews and integration
- [CHANGELOG.md](CHANGELOG.md)
- [SECURITY.md](SECURITY.md)
- [CONTRIBUTING.md](CONTRIBUTING.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
