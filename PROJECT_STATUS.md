# Project status — VOLT AutoScan 1.0.1

Updated: 2026-12-17

## Current state

| Area | Status |
| --- | --- |
| Multi-module Gradle project (`:app`, `:core-obd`, `:core-fuel`, `:core-data`), Gradle wrapper 8.9, minSdk 29, compile/target 35, JVM 17 | Done |
| OBD-II stack: ELM327 init/robust parsing, Bluetooth Classic SPP transport with socket cleanup/fallback, PID catalogue (56 PIDs), bitmap discovery, monitor engine, generation-token reconnect/session manager, DTC decoding (Modes 03/07/0A/02/04) + 138-code offline catalogue, negative-code handling | Done, 47 unit tests |
| Fuel/trip/health engines: verified PID 5E → MAF → MAP speed-density → unavailable hierarchy, E0/E10/E20, sanitised VE/calibration/AFR overrides, 24-scenario matrix tests, IDLE L/h, no accumulator smoothing, trip state machine, 3 s parked lock, health scoring | Done, 71 unit tests |
| Local data: Room database (8 tables), DAOs, repository, CSV/PDF reports, versioned JSON backup/restore with merge preview, optional PBKDF2-SHA256/AES-256-GCM encrypted backup, GitHub release JSON parser | Done, 25 unit tests |
| App UI: native Views + ViewBinding, original branding + splash + scan animation, custom Canvas `FuelGaugeView`/`NavIconView`/`ScanRadarView`, DRIVE/ENGINE/ADVANCED/HISTORY tabs, right rail default + left switch, QUICK drawer, MODE, About, Vehicle profile, encrypted-backup dialog, inline validation errors, full-screen edge-to-edge insets | Done; UI validated on real K2501 |
| Safe-drive lockout enforced in UI, dialogs and coordinator (edits re-checked at confirm) | Unit-tested; not vehicle-tested |
| Foreground monitoring service (`connectedDevice`), ongoing notification + Disconnect action, passive alert notifications, version-aware permissions | Done; not device-tested with adapter |
| Reports export/share, backup/restore document pickers, manual update check with trusted-URL browser open | Implemented; K2501 dialog path partially validated, end-to-end adapter flows not tested |
| Unit tests | **168 passing, 0 failures/errors/skipped** |
| Debug and release builds, lint | **BUILD SUCCESSFUL; Lint 0 issues** |
| Physical ELM327 adapter, ECU and vehicle validation | **NOT TESTED** (K2501 Bluetooth blocked at ROM level) |
| K2501 Bluetooth Classic pairing | **BLOCKED by ROM firmware** (stripped/broken AOSP stack, vendor proprietary daemon) |
| GitHub push of 1.0.1 code/docs | See “Repository and CI” below |
| Release signing | **NOT CONFIGURED — no production keystore; release APK unsigned** |
| GitHub Release | **Pre-release v1.0.1 published** (debug-signed testing APK); production-signed release pending |

## Final local verification (this environment)

Environment: Termux on Android (aarch64 host), JDK 21 toolchain targeting JVM 17, Android SDK platforms 34–37, local AAPT2 override in `~/.gradle/gradle.properties`. Real device attached over ADB: K2501 head unit at `192.168.29.69:5555` (Android 10/API 29, ARMv7, 1024×600, 160 dpi, root shell).

Command:

```bash
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease --console=plain --rerun-tasks
```

Result: **BUILD SUCCESSFUL in 2m 09s** (286 tasks executed).

Unit tests: **168 tests, 0 failures, 0 errors, 0 skipped** (from final XML reports):
- `:core-obd` 47: Diagnostics 5, Elm327Client 9, MonitorEngine 6, ObdSessionManager 7, PidDecoder 15, SensorDiscovery 5
- `:core-data` 25: BackupCodec 9, ReportExporter 6, UpdateChecker 2, EncryptedBackup 8
- `:core-fuel` 71: FuelCalculator 20, FuelScenarioMatrix 24, HealthCalculator 13, TripTracker 14
- `:app` 25: AlertsAndSettings 6, BluetoothFacadeState 2, PersistenceAndTheme 5, TelemetryMapper 9, VehicleProfile 3

Lint: `lintDebug` reports **“No issues found.”** (0 errors, 0 warnings; `abortOnError = true`).

Artifacts (verified with `aapt2 dump badging`, `apksigner`, `unzip -l`):

| Artifact | Package / version | Size (bytes) | SHA-256 |
| --- | --- | ---: | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | `com.volt.autoscan.debug` / `1.0.1-debug` | 15,384,842 | `94c5c8219aa7653449b2d46eb9a830d69fa3e12cf08b8a0b584479485598d2fc` |
| `app/build/outputs/apk/release/app-release-unsigned.apk` | `com.volt.autoscan` / `1.0.1` | 12,696,374 | `6e300b5230161d56ab5f423ea9c1f18c15781708a225b1f6299bf0dcee672b2c` |

- Debug APK: signed with Android debug key, APK Signature Scheme v2 verified; `CN=Android Debug`; sizes/resources include adaptive `mipmap-anydpi-v21` XML, density PNGs, `ic_brand_*`, `bg_splash`, `ic_stat_volt`; no old `ic_launcher_volt`.
- Release APK: unsigned (`DOES NOT VERIFY: Missing META-INF/MANIFEST.MF`); see `docs/SIGNING.md`.
- No native `.so` libraries; pure Kotlin/Java so it runs on `armeabi-v7a` (K2501) and other Android ABIs.
- Copies placed at `/storage/emulated/0/Apk/Volt/VOLT-AutoScan-1.0.1-debug.apk` and `VOLT-AutoScan-1.0.1-release-unsigned.apk` on the build host.

## Real-device results and Bluetooth blocker

- Real K2501 UI validation passed for: debug install, branded splash → MainActivity, dashboard/six-slot rail at 1024×600, full-screen edge-to-edge with no blocking top panel, QUICK drawer, About/vehicle-profile dialog with new branding, encrypted-backup dialog with inline validation error, no crash in logcat.
- K2501 Bluetooth Classic does **not** work at the ROM level: `dumpsys bluetooth_manager` shows `enabled: true` with state `BLE_TURNING_ON` / `TurningBleOnState`, logcat reports missing `com.android.bluetooth/.gatt.GattService`, and the system Bluetooth APK is stripped. Vendor Bluetooth runs `gocsdk_8800 /dev/ttyS1 1500000` with proprietary sockets (`/dev/socket/goc_spp`, `goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`); no `/dev/rfcomm*` exists. Android **Pair new device** therefore cannot discover the Bluetooth 2.1 ELM327. Full evidence in `docs/DEVICE_VALIDATION.md`.
- Physical ELM327/ECU/vehicle validation remains **NOT TESTED**; recommend testing on a phone with working Bluetooth Classic (e.g. Poco) and the i20 or a bench ECU simulator.

## Commit history

Baseline before the 1.0.1 repair/branding pass (pushed to `origin/main`):

- `c9780a7` — initial source foundation (scaffold)
- `19ebc19` — Gradle wrapper 8.9
- `5dfd9e6` — `:core-obd` + `:core-fuel` with unit tests
- `918cb4c` — `:core-data` Room storage, backup/restore, reports, update parser
- `2b33de3` — `:app` native UI, telemetry coordinator, service, dialogs, history, backup/reports/update flows, app unit tests
- `a4c1002` — docs, test-runner alias for `:core-fuel`, CI workflow update
- `889c9d8` — docs: update project status with verified build, test and publishing details

1.0.1 repair, branding and release commits: see `git log --oneline` after `889c9d8` on `main`. The original pre-rewrite history containing the workflow file is preserved on local-only branch `workflow-only` (`7f97472`).

## Repository and CI

- Remote: `https://github.com/likith007/volt-autoscan` (public), branch `main`.
- Prior baseline `889c9d8` is on `origin/main`. The 1.0.1 commits `f658ae9` (core-obd), `7c64e83` (core-fuel), `d3d3614` (core-data), `f745fab` (app), `5ba16a3` (build) and `f3dc8ed` (docs) were pushed to `origin/main` on 2026-12-17 (followed by status docs commits).
- GitHub Releases: pre-release **v1.0.1** published at https://github.com/likith007/volt-autoscan/releases/tag/v1.0.1 with `VOLT-AutoScan-1.0.1-debug.apk`, `VOLT-AutoScan-1.0.1-release-debug-signed.apk` (testing-only debug-key-signed release copy) and `SHA256SUMS-1.0.1.txt`. A production-signed release remains pending (no production keystore/secrets; the unsigned release APK is not attached).
- No GitHub Actions runs exist (`gh run list` empty).
- `gh` is authenticated as `likith007` with scopes `repo`, `delete_repo`, `gist`, `read:org` — **without `workflow` scope**. GitHub rejects pushes that add or modify `.github/workflows/*`.
- The finished 1.0.1 workflow is kept locally at `.github/workflows/android-ci.yml` (JDK 17 Temurin, Android SDK setup, Gradle cache, clean build/tests/lint/release APKs, test/lint/APK artifacts, optional release-signing secrets). It is not pushed.
- To enable CI on GitHub: run `gh auth refresh -s workflow`, then add/push `.github/workflows/android-ci.yml` (or paste it via the GitHub web UI). Until then CI does not run on GitHub; local verification is authoritative.

## Known limitations and remaining work

1. **Physical adapter/vehicle validation** — no real ELM327/ECU communication tested; adapter timing/firmware quirks, multi-ECU responses, voltage behaviour and real fuel accuracy remain to be validated on a working-Bluetooth phone and the i20/bench simulator.
2. **K2501 Bluetooth** — blocked by the head-unit ROM's stripped standard Bluetooth stack; not fixable in the app without out-of-scope system patching or proprietary vendor integration. Use a working-BT phone or fixed firmware.
3. **Fuel calibration** — default i20 profile (E10, VE 82%, calibration 1.0) is an explicit assumption; calibrate against at least two full-tank refuels on the vehicle.
4. **Background operation is best-effort** — foreground service may be stopped by OEM battery managers; disclosed in UI.
5. **Release signing** — no `~/keystores/volt-autoscan.jks` and no production signing secrets; the Gradle release APK is unsigned. The GitHub pre-release includes only debug-key-signed testing copies (the `.debug` APK and a `com.volt.autoscan` release copy signed with the Android debug key), not a production-signed release. Follow `docs/SIGNING.md` for production signing.
6. **CI on GitHub** — workflow file not pushed due missing `workflow` scope (see above).
7. **Instrumentation tests / full SAF-restore cycle** — JVM tests and K2501 UI dialogs pass, but instrumented UI tests, end-to-end encrypted backup save/restore on device, share sheet and FGS lifecycle on device remain untested.
8. **`WAKE_LOCK`** permission is declared but no app code acquires a wake lock directly.

## Next actions

- Install/run 1.0.1 debug APK on a Poco/other phone with working Bluetooth Classic; pair the ELM327 BT 2.1 adapter and validate sections C–J of `docs/DEVICE_VALIDATION.md`.
- Refresh GitHub auth with `workflow` scope and push `.github/workflows/android-ci.yml`; verify GitHub Actions.
- Create a release keystore per `docs/SIGNING.md`, configure `VOLT_KEYSTORE_*` secrets, build and sign a production release, then replace/update the pre-release with production-signed assets.
- Calibrate fuel/VE on the i20 with real refuels; refine assumptions if needed.
- If K2501 in-app OBD use is essential, pursue a K2501 ROM/firmware with a working standard Bluetooth Classic stack (or a separately scoped Wi-Fi/USB transport feature).
