# Project status — VOLT AutoScan 1.0.1 + Checkpoint A

Updated: 2026-12-17

## Current state

| Area | Status |
| --- | --- |
| Multi-module Gradle project (`:app`, `:core-obd`, `:core-fuel`, `:core-data`), Gradle wrapper 8.9, minSdk 29, compile/target 35, JVM 17 | Done (no dependency/AGP/Kotlin upgrades in Checkpoint A) |
| OBD-II stack: ELM327 init/robust parsing, adapter driver/registry, vehicle protocol model, Bluetooth Classic SPP, BLE GATT, Wi-Fi TCP, USB/OTG serial, PID catalogue (56 PIDs), bitmap discovery, monitor engine, generation-token reconnect/session manager, DTC decoding (Modes 03/07/0A/02/04) + 138-code offline catalogue, negative-code handling | Done; **109 unit tests** (Checkpoint A adds 62 over the 47 baseline) |
| Fuel/trip/health engines: verified PID 5E → MAF → MAP speed-density → unavailable hierarchy, E0/E10/E20, sanitised VE/calibration/AFR overrides, 24-scenario matrix tests, IDLE L/h, no accumulator smoothing, trip state machine, 3 s parked lock, health scoring | Done, 71 unit tests (unchanged) |
| Local data: Room database (8 tables), DAOs, repository, CSV/PDF reports, versioned JSON backup/restore with merge preview, optional PBKDF2-SHA256/AES-256-GCM encrypted backup, GitHub release JSON parser | Done, 25 unit tests (unchanged; adapter target fields excluded from backups) |
| App UI: native Views + ViewBinding, original branding + splash + scan animation, custom Canvas views, DRIVE/ENGINE/ADVANCED/HISTORY tabs, right/left rail, QUICK drawer, MODE, About, Vehicle profile, encrypted-backup dialog, inline validation errors, full-screen edge-to-edge insets | 1.0.1 baseline UI validated on real K2501; new multi-transport connection/BLE-scan/USB-permission UI implemented and compiled, **not yet visually validated on device** |
| Universal adapter connectivity (Checkpoint A): cleanly separated `ObdTransport`, `AdapterDriver`, `VehicleProtocol`, `AdapterRegistry`; BT Classic preserved; BLE scanning/GATT lifecycle; Wi-Fi TCP + per-socket Wi-Fi binding; pure-Java USB CDC ACM/FTDI/CP210x/CH340/CH341; honest compatibility labels and required connection stages | Implemented; **fake-fixture JVM tests only** |
| Safe-drive lockout enforced in UI, dialogs and coordinator (edits re-checked at confirm) | Unit-tested; not vehicle-tested |
| Foreground monitoring service (`connectedDevice`), ongoing notification + Disconnect action, passive alert notifications, version-aware permissions | Done; not device-tested with adapter |
| Reports export/share, backup/restore document pickers, manual update check with trusted-URL browser open | Implemented; end-to-end adapter flows not tested |
| Unit tests | **238 passing, 0 failures/errors/skipped** (`:core-obd` 109, `:core-fuel` 71, `:core-data` 25, `:app` 33) |
| Debug and release builds, lint | Verified in final Checkpoint A clean forced run — see below |
| Physical adapter / ECU / vehicle validation | **NOT VERIFIED for all transports** (Bluetooth Classic, BLE, Wi-Fi TCP, USB) — no physical hardware available in this environment |
| K2501 Bluetooth Classic pairing | **BLOCKED by ROM firmware** (stripped/broken AOSP stack, vendor proprietary daemon); unchanged by Checkpoint A |
| Release signing | **NOT CONFIGURED — no production keystore; release APK unsigned** |
| GitHub Release | **Pre-release v1.0.1 unchanged** (debug-signed testing APK); no Checkpoint A release published |
| Checkpoints B/C/D | **NOT STARTED — awaiting user approval after Checkpoint A** |

## Checkpoint A — universal adapter connectivity

### Implemented

- **Physical transport layer (`ObdTransport`)**
  - Bluetooth Classic SPP preserved (`BluetoothSppTransport`, RFCOMM secure/insecure fallback, cleanup).
  - BLE GATT: `BleGattTransport`, `AndroidBleGattClient`, `BleModels`, `BleProfileRegistry` (FFE0/FFE1, FFF0/FFF1/FFF2, Nordic UART, heuristic auto). No universal UUID assumption; discovery, notification/indication CCCD setup, MTU negotiation with fallback, chunked writes (MTU−3), partial fragment reassembly, timeouts, GATT status guidance, disconnect cleanup and stale-callback suppression. App-side bounded 12 s scan only lists devices for explicit selection.
  - Wi-Fi TCP: `TcpObdTransport`, `WifiEndpoint`, `WifiFacade`. User-configurable local private/loopback/link-local numeric IP (or localhost), port and connect timeout; TCP only (UDP is not implemented and not advertised); no subnet scan or arbitrary network probing; partial reads/writes, prompt framing, timeout/EOF cleanup; per-socket `Network.bindSocket` to Wi-Fi when Wi-Fi is not the default route without changing process-wide routing.
  - USB/OTG serial: pure Kotlin/Java drivers for CDC ACM, FTDI, CP210x, CH340/CH341 in `UsbSerialDrivers.kt`; `UsbSerialTransport`, `UsbSerialModels` and Android `UsbSerialFacade` with per-device permission request, interface claim, detach receiver, serial I/O, cleanup, unknown-device rejection and no root/native libraries (works on `armeabi-v7a`).
- **Adapter command layer (`AdapterDriver`, `AdapterRegistry`, `AdapterCapabilities`)**
  - `Elm327AdapterDriver` covers ELM327-compatible init commands, `ATI`, optional read-only `STI`/`STDI` STN probe, `0100` ECU bitmap verification and `ATDPN` protocol reporting.
  - STN/STN-based adapters are `PARTIALLY SUPPORTED` (ELM-compatible path + identification only); OBDLink/vLinker/Veepeak are `NOT VERIFIED` with no brand-specific protocols; unknown/proprietary/J2534/DoIP/CAN FD/extended UDS/ECU programming are `UNSUPPORTED`. Identity is never inferred from names/manufacturer strings.
- **Vehicle protocol layer (`VehicleProtocol`)**
  - Maps `ATDPN` codes; models detection vs implementation vs ECU response vs hardware-tested (always false in this build). ISO 15765-4 CAN, ISO 9141-2, ISO 14230-4 KWP2000, SAE J1850 PWM/VPW are implemented generic OBD-II request paths; codes A/B/C are detected-only unsupported; missing/invalid codes are unknown.
- **Session lifecycle (`ObdSessionManager`)**
  - Single universal engine for every transport, with all required stages: adapter discovered → transport connecting/connected → adapter initializing/initialized → vehicle protocol detected (only with valid code) → ECU responding (valid `41 00` reply) → live diagnostic data available; typed errors and recovery hints per stage, fatal permission/unsupported handling, reconnect backoff with fresh transport, generation-token safety, `onHostResume`/`onWake`, foreground-service compatibility.
- **App integration**
  - Connection dialog tabs for BT Classic, BLE, Wi-Fi TCP and USB/OTG; BLE scan/profile selection; USB permission flow; stage/protocol/error/recovery display; target persistence in SharedPreferences and exclusion from backups; optional hardware features so Wi-Fi/USB-only devices can install; no new Gradle dependencies.
- **Documentation**
  - Added `docs/ADAPTER_COMPATIBILITY.md` with honest hardware/interface matrix; updated README, CHANGELOG, ARCHITECTURE, TESTING, SECURITY, THIRD_PARTY_NOTICES (MIT attribution for the USB serial reference).
- **Stable source tag**
  - Annotated tag `v1.0.1-checkpoint-a` marks the verified Checkpoint A source at `7e7fa03` and was pushed to `origin`; no production-signed APK is claimed. Obsolete local backup branches were removed after tagging, and existing v1.0.1 GitHub pre-release assets remain unchanged.

### Checkpoint A verification

Environment: Termux on Android (aarch64 host), JDK 21 toolchain targeting JVM 17, no root, AAPT2 local override and memory-conscious Gradle settings preserved; no emulator/desktop.

Command:

```bash
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Result: **BUILD SUCCESSFUL in 1m 07s** (286 tasks executed).

Unit tests: **238 tests, 0 failures, 0 errors, 0 skipped** (from final XML reports):

- `:core-obd` **109**: AdapterDriver 8, BleGattTransport 11, Diagnostics 5, Elm327Client 12, MonitorEngine 6, ObdSessionManager 17, PidDecoder 15, SensorDiscovery 5, TcpAndFraming 9, UsbSerialDrivers 7, UsbSerialTransport 9, VehicleProtocol 5
- `:core-fuel` **71**: FuelCalculator 20, FuelScenarioMatrix 24, HealthCalculator 13, TripTracker 14 (unchanged)
- `:core-data` **25**: BackupCodec 9, ReportExporter 6, UpdateChecker 2, EncryptedBackup 8 (unchanged)
- `:app` **33**: AdapterTargetSettings 8, AlertsAndSettings 6, BluetoothFacadeState 2, PersistenceAndTheme 5, TelemetryMapper 9, VehicleProfile 3

Lint (`lintDebug`, `abortOnError = true`): **0 errors**. `:app` reports **“No issues found.”**; `:core-obd` reports 0 errors/3 warnings (`GradleDependency`: newer kotlinx-coroutines versions available); `:core-data` reports 0 errors/6 warnings (`GradleDependency` newer AndroidX/coroutines versions, plus `KaptUsageInsteadOfKsp`). No dependency/AGP/Kotlin upgrades were made per Checkpoint A constraints.

Artifacts verified with `aapt2 dump badging`, `apksigner`, `unzip -l`:

| Artifact | Package / version | Size (bytes) | SHA-256 | Signing |
| --- | --- | ---: | --- | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `1.0.1-debug` | 15,702,190 | `10634e493d20bedc11418843d1fcd53647dab14aadafeebade175e32f268d6a8` | Android Debug key, APK Signature Scheme v2 verified (`CN=Android Debug`) |
| `app/build/outputs/apk/release/app-release-unsigned.apk` | `com.volt.autoscan` / `1.0.1` | 12,959,890 | `77876cf907ef6e7dd1802ab17c50788b78efb23f5645725dea4ea5a7db16002d` | Unsigned (`DOES NOT VERIFY: Missing META-INF/MANIFEST.MF`) |

- No native `.so` libraries in either APK; pure Kotlin/Java, installable on `armeabi-v7a`, `arm64-v8a` and other ABIs.
- Manifest/permissions verified: minSdk 29, targetSdk 35; optional `uses-feature` for Bluetooth, BLE, Wi-Fi and USB host; permissions as documented in README (no `CHANGE_NETWORK_STATE`; `ACCESS_NETWORK_STATE` present; `BLUETOOTH_SCAN` with `neverForLocation`).
- These Checkpoint A APK artifacts are local build outputs only; the v1.0.1 GitHub pre-release assets remain untouched and no new release was published.

### Honest limitations after Checkpoint A

- **No physical adapter, ECU or vehicle has been tested** with any transport. Unit tests use
  deterministic fake transports/GATT clients/USB I/O and loopback TCP servers only; passing them
  proves logic/framing/recovery, not hardware compatibility. No compatibility entry is labelled
  `TESTED`.
- BLE GATT profiles vary by adapter; FFE0/FFE1, FFF0/FFF1/FFF2 and NUS are interface profiles,
  not brand guarantees, and heuristic discovery is `PARTIALLY SUPPORTED`. Android GATT framework
  paths (`AndroidBleGattClient`, `BleFacade`) are compiled and linted but not instrumented-tested.
- Wi-Fi is TCP-only over user-entered local IPs; no UDP, no mDNS/subnet discovery. Per-socket
  Wi-Fi binding is implemented with `Network.bindSocket` but not tested on real OEM networks.
- USB pure-Java drivers are unit-tested against fake I/O only; real OTG hubs/power, clone CH34x
  revisions and multi-interface CP210x variants remain unverified. Driver protocol sequences are
  based on public documentation/MIT `usb-serial-for-android` reference (see
  `THIRD_PARTY_NOTICES.md`).
- Android-side `UsbSerialFacade`, `WifiFacade` and `BleFacade` have no instrumented/Robolectric
  tests; permission dialogs, framework callbacks and OEM quirks need real-device validation.
- The new multi-transport connection UI was compiled/linted, but the K2501 visual validation was
  performed on the 1.0.1 baseline UI before Checkpoint A; new UI screens are not yet visually
  validated on device.
- K2501 Bluetooth Classic remains blocked by the ROM's stripped standard Bluetooth stack;
  Checkpoint A does not patch the ROM or use vendor sockets. BLE similarly cannot work on that
  broken Bluetooth stack.
- STN adapters only get the ELM327-compatible OBD path plus identification probe; no STN
  proprietary commands, faster protocols or power features.
- Fuel/health/safe-drive/diagnostics remain untested against a running vehicle.

## Prior 1.0.1 baseline verification (unchanged, for historical reference)

The 1.0.1 baseline was verified earlier in this environment with 168 tests (`:core-obd` 47,
`:core-fuel` 71, `:core-data` 25, `:app` 25), Lint 0 issues, debug APK signed with the Android
debug key and unsigned release APK. Details, sizes/SHA-256 and the K2501 UI validation are in
`docs/RELEASE.md`, `docs/DEVICE_VALIDATION.md` and git history at `1e358dd`. The v1.0.1 GitHub
pre-release assets remain untouched by Checkpoint A.

## Commit history

- Baseline and 1.0.1 history are preserved on `main` through `1e358dd`; see `git log --oneline`
  and `docs/RELEASE.md`.
- Verified Checkpoint A stable source is tagged `v1.0.1-checkpoint-a` at `7e7fa03` (pushed to
  `origin`). Obsolete local backup branches were removed after tagging.
- Checkpoint A code/tests/docs commit(s) are on `main` — see `git log --oneline` (and the
  repository section below for push status).

## Repository and CI

- Remote: `https://github.com/likith007/volt-autoscan` (public), branch `main`.
- Prior baseline/1.0.1 through `1e358dd` is on `origin/main`.
- `gh` authenticated as `likith007` without `workflow` scope; `.github/workflows/android-ci.yml`
  is excluded locally via `.git/info/exclude` and cannot be pushed until auth is refreshed with
  `workflow` scope. No GitHub Actions runs exist.
- GitHub Release **v1.0.1 pre-release** remains as published; Checkpoint A does not overwrite or
  publish release assets, and production signing material is unavailable.

## Known limitations and remaining work

1. **Physical hardware validation (highest priority)** — test Bluetooth Classic, BLE, Wi-Fi TCP
   and USB/OTG adapters on real phones/head units and ECU/vehicle or bench simulator before
   labelling anything `COMPATIBLE BY INTERFACE` as proven or `TESTED`. In particular verify BLE
   GATT profiles/MTU/notifications, Wi-Fi no-internet binding and USB OTG chipset paths.
2. **K2501 Bluetooth** — blocked by the head-unit ROM's stripped standard Bluetooth stack; use a
   working-BT phone/head unit or use Wi-Fi TCP/USB (USB host support on K2501 itself is
   unverified). Do not patch system partitions or integrate proprietary vendor sockets.
3. **Android framework test coverage** — add instrumented/Robolectric tests for `BleFacade`,
   `WifiFacade`, `UsbSerialFacade`, scan/permission callbacks and new connection dialog flows.
4. **Fuel calibration** — default i20 profile is an explicit assumption; calibrate against real
   refuels.
5. **Background operation is best-effort** — foreground service may be stopped by OEM battery
   managers; disclosed in UI.
6. **Release signing** — no production keystore/secrets; release APK unsigned. Follow
   `docs/SIGNING.md`; never fabricate signing material.
7. **CI on GitHub** — workflow file cannot be pushed without `workflow` token scope.
8. **Instrumentation tests / end-to-end device flows** — encrypted backup save/restore,
   FileProvider share sheet, FGS lifecycle and notification delivery remain untested on device.
9. **`WAKE_LOCK`** permission is declared but no app code acquires a wake lock directly.

## Next actions

- Obtain user approval before starting Checkpoint B (multi-vehicle garage/fuel engine), then C
  (premium UI) and D (final QA/release) sequentially.
- Perform real hardware tests per `docs/ADAPTER_COMPATIBILITY.md` and record evidence before
  promoting any compatibility label.
- Refresh `gh` auth with `workflow` scope to push CI; create release keystore per
  `docs/SIGNING.md` for a production-signed release.
- Calibrate fuel/VE on the vehicle with real refuels.
