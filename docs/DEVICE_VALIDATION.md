# Physical device validation checklist

**Status: PARTIAL / 4.0.0 VISUAL GATE BLOCKED.** The only real-device UI validation was the
1.0.1 baseline; **2.0.0–4.0.0 (garage, per-vehicle settings, Room v5/v6 migrations, backup
schema v2 additive fields, Royal Obsidian 4.0.0 bottom dock and 1024×600/compact DRIVE layouts,
secondary screens/dialogs, Canvas artwork, catalogue picker, insights and verified safety limits)
are not yet validated on a device**. The mandatory 4.0.0 visual gate is blocked in this
environment: bundled SDK `adb` is an x86-64 binary failing with `Exec format error` on aarch64
Termux, no host `adb`/device is attached, and Robolectric/Paparazzi is unavailable offline. No
screenshots were fabricated. Tag `v4.0.0` and GitHub Release were published under explicit
maintainer authorization with the visual gate still not passed. To unblock, connect a device
with `adb connect <device-ip>:<port>` on a working host and capture the real Demo preview at
1024×600 @160 dpi plus compact portrait.

- **K2501 UI:** validated on a real K2501 head unit (Android 10/API 29, ARMv7, 1024×600, 160 dpi) with the 1.0.1 debug APK — splash, dashboard/rail, full-screen edge-to-edge behaviour, QUICK drawer, About/vehicle-profile dialog, encrypted-backup dialog and inline validation error were exercised; no crash occurred.
- **K2501 Bluetooth Classic + ELM327:** **BLOCKED by the head-unit ROM** (standard Android Bluetooth stack is stripped/stuck; see diagnosis below).
- **Physical ELM327 adapter, ECU communication and real vehicle data:** **NOT TESTED** on any device. On a phone/tablet with a working Android Bluetooth Classic stack, still execute sections C–J below.

## Real K2501 UI validation performed

Environment:

- Device: K2501 head unit, Android 10 (API 29), `armeabi-v7a`, 1024×600, 160 dpi.
- Connection: `adb -s 192.168.29.69:5555` (root shell; Android `uid=0`).
- APK: final `app-debug.apk` (`com.volt.autoscan.debug`, versionCode 2, versionName `1.0.1-debug`), pure Kotlin with no native `.so` libraries.
- Verification date: 2026-12-17.

Observed results:

- [x] Debug APK installs and launches on API 29 ARMv7.
- [x] Launcher activity `SplashActivity` renders the branded splash (gradient background, radar mark, wordmark, tagline) and transitions to `MainActivity` after the first-draw dwell; `mResumedActivity` became `MainActivity`.
- [x] Dashboard renders at 1024×600 with the six-slot rail on the right, custom Canvas fuel gauge and metric strip; no old blocking top panel.
- [x] Edge-to-edge full-screen layout with hidden system bars and content insets applied correctly on the K2501; no overlap of the 72 dp top strip.
- [x] QUICK drawer opens and its actions are reachable; About dialog shows the new primary logo/wordmark, version `1.0.1-debug`, vehicle profile and facts-vs-assumptions text; dialog windows remain edge-to-edge/immersive.
- [x] Encrypted-backup dialog opens and displays inline validation error (`Use a password of at least 8 characters.` as captured) without crashing or dismissing the screen.
- [x] `logcat` showed no `FATAL EXCEPTION`/crash from `com.volt.autoscan.debug` during these runs.
- [x] Debug APK signature verified with `apksigner` (APK Signature Scheme v2, `CN=Android Debug`); debug APK resources inspected: adaptive icon XML, density PNGs, brand drawables and splash resources packaged; no old launcher resource.
- [ ] Rotation/recreation, long 30+ minute run, SAF backup/restore end-to-end, share sheet, update check on device and full monitoring flow remain unexecuted on this head unit due to the Bluetooth blocker/time constraints.

## K2501 Bluetooth stack diagnosis (blocked — ROM defect, not an app defect)

The user reported that a Bluetooth 2.1 ELM327 scanner does not appear in Android **Pair new device** on this head unit. Read-only device diagnostics showed:

- `dumpsys bluetooth_manager`: adapter reports `enabled: true` but state is `BLE_TURNING_ON`; `AdapterState curState=TurningBleOnState`; bonded device list is empty. `svc bluetooth disable` did not recover the state.
- Logcat when enabling Bluetooth: `Unable to start service Intent { cmp=com.android.bluetooth/.gatt.GattService } U=0: not found`.
- The ROM's `/system/app/Bluetooth/Bluetooth.apk` is stripped: manifest/services include `AdapterService` and a Room service but omit `GattService`/standard profile services expected from AOSP Bluetooth. Android's standard Bluetooth Classic path therefore cannot complete initialization or expose pairing/discovery.
- The vendor Bluetooth stack runs separately:
  - `gocsdk_8800` (PID 2064, worker 12987), command line `/system/bin/gocsdk_8800 /dev/ttyS1 1500000`.
  - Worker holds `/dev/ttyS1` open (fd 13) and serves local UNIX sockets `/dev/socket/goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`, `goc_spp` (world-rw, SELinux Permissive on this ROM).
  - Vendor app `com.bt.bc03` (BC03BTService 2.5.6) and `com.nwd.bt.music` etc. use vendor AIDL/LocalSocket APIs (`com.bt.hd.link`, `requestConnectSpp`, `IND_SPP_HEAD`, etc.); `goc_spp` is a proprietary IPC channel, not raw RFCOMM/ELM327 bytes.
  - No `/dev/rfcomm*` device exists; only `/dev/pts/0`, `/dev/pts/1` PTYs and `/dev/ttyS*` UARTs.
  - `socat`/Python are not installed on the stereo (only toybox `nc`); Termux on the host is a different device from the stereo.
- Conclusion: **standard Android Bluetooth Classic is broken at the ROM/system-image level on this K2501**, so system **Pair new device** cannot discover the BT 2.1 ELM327. The app intentionally does not patch system partitions/APKs, connect to vendor-internal sockets, or reverse-engineer the proprietary GOC protocol. Its Bluetooth facade detects transitional states and shows an accurate warning instead of a misleading empty paired-device message.

### Options to get working OBD-II on this head unit

1. **Use another Android phone (e.g. Poco) with a working Bluetooth Classic stack** — pair the ELM327 there and run VOLT AutoScan; the app uses standard public Android Bluetooth APIs.
2. **Update/replace the K2501 firmware/ROM** with one whose Android Bluetooth stack is intact, or ask the head-unit vendor for a fix; this is outside the app.
3. A **Wi-Fi/TCP ELM327** or **USB-serial** adapter can use the transports added in Checkpoint A/2.0.0 (K2501 Wi-Fi/USB hardware support is unverified), or use another phone with a working Bluetooth stack.
4. The vendor Bluetooth app (`com.bt.bc03`) may pair/manage its own BT devices, but its data path is proprietary and not usable from standard Android Bluetooth APIs without custom vendor integration (scope change; not implemented).

## Test targets

- **Head unit:** K2501, Android 10 (API 29), ARMv7 (`armeabi-v7a`), 1024×600, 160 dpi, right-hand drive.
- **Phone/tablet sanity (recommended for remaining validation):** a phone with a working Bluetooth Classic stack (e.g. Poco), plus ideally one API 33+ device (runtime Bluetooth permissions, notifications, scoped storage/SAF).
- **Adapter:** ELM327 Bluetooth Classic (SPP) — ideally one genuine ELM327 v1.5 and one common clone; ELM327 v2.1 BT 2.1 adapter is what the user has. Pair PIN usually `1234` or `0000`.
- **Vehicle:** 2011 Hyundai i20 PB 1.2 Kappa MPI (1197 cc, 4 cyl, petrol), or a bench OBD-II ECU simulator.

## A. Install and launch

- [x] `adb install -r app/build/outputs/apk/debug/app-debug.apk` succeeds on API 29 ARMv7 K2501.
- [x] Debug APK verifies with `apksigner verify --verbose` (debug key, v2 scheme). Release unsigned APK only used after signing per `docs/SIGNING.md`.
- [x] App launches without crash; branded splash completes; no action-bar; right rail visible with six slots DRIVE/ENGINE/ADVANCED/HISTORY/QUICK/MODE fitting at 1024×600.
- [ ] Rotate to portrait/landscape (phone/tablet) and confirm layout remains usable (gauges/cards fit or scroll).
- [x] Status/navigation bars do not overlap content on the K2501 Android 10; verify on an edge-to-edge Android 15 phone/tablet.
- [ ] Verify cold-start splash with reduced motion enabled (system animator scale off).

## B. Permissions (version-aware)

- [ ] Android 10/11 (API 29/30): no runtime Bluetooth permission prompt for bonded-device connection; Bluetooth off shows guidance and opens Bluetooth settings.
- [ ] Android 12+ (API 31+): QUICK → Connection prompts for Nearby devices/`BLUETOOTH_CONNECT`; denial shows explanation dialog + App settings button; granting then connecting works.
- [ ] Android 13+: notification permission requested on connect and from Alert centre; denying still allows connection and in-app alerts; granting shows foreground notification and alert notifications.
- [ ] Offline update check fails gracefully; no other network access occurs (verify with network monitor or airplane mode).
- [ ] First connect with notifications denied shows no crash in `ObdMonitorService`/`AlertNotifier`.

## C. Bluetooth Classic + ELM327 (NOT TESTED — K2501 blocked; run on working-BT phone)

- [ ] Pair adapter in system settings on a phone with working Bluetooth Classic; list appears in Connection dialog with name/address.
- [ ] Secure RFCOMM succeeds; if it fails, insecure fallback connects (logcat check); failed secure socket is closed cleanly.
- [ ] ELM init (`ATZ`, `ATE0`, etc.), adapter identity, protocol negotiation and `0100` ECU verification complete; failure messages are clear (wrong PIN, adapter off, not an ELM, ignition off).
- [ ] Sensor discovery reports advertised PIDs; working count > 0 with ignition on.
- [ ] Record which PIDs the i20 ECU supports — especially **0x5E fuel rate**, 0x10 MAF, 0x0B MAP, 0x0F IAT, 0x24/0x44 lambda, 0x42 voltage, 0x1F runtime, 0x03 fuel system status. Confirm unsupported PIDs show `--`/excluded, never fabricated values.
- [ ] Disconnect adapter or power it off while driving: session enters Reconnecting with backoff; reconnecting resumes monitoring; Current Session is preserved (single trip, interruption count incremented).
- [ ] Bluetooth turned off mid-session: clear error/reconnect behaviour, no crash, FGS notification updates/stops appropriately.
- [ ] On K2501 specifically: confirm app shows the transitional-Bluetooth warning + Open Bluetooth settings shortcut when the stack is stuck in `BLE_TURNING_ON` (implemented; warning text not separately screenshot-verified).

## D. Safe-drive lockout

- [ ] Stationary with fresh speed 0: lock pill shows PARKED; Refuel, Settings vehicle/fuel fields, Maintenance add/complete/delete, DTC Clear, Reset Current Session, Reset Totals enabled.
- [ ] Speed missing at startup: no lock pill is invented; Garage/Settings/reports/backup/restore/session reset stay usable, while manual DTC clear stays gated with an explicit speed-unavailable reason.
- [ ] Speed reading becomes stale (>3 s): only the unsafe actions above remain gated; ordinary vehicle editing is not blocked.
- [ ] Drive above 5 km/h: unsafe actions gated and DTC clear fails coordinator re-check; Garage/Settings edits and dialogs still save.
- [ ] While locked/driving: live telemetry, passive alerts, alert acknowledge and MODE (NIGHT/DAY/STEALTH + optional Sapphire accent) still work. Routine Garage/Settings edits are never speed-locked; only fresh live ECU speed >5 km/h gates the documented unsafe actions.
- [ ] Speed returns to 0 with fresh reading: lock releases.

## E. Fuel, trip and health

- [ ] If 5E is supported: gauge shows `ECU MEASURED`; verify value behaves plausibly at idle and under load; confirm calibration factor has no effect on 5E (change calibration while parked and verify unchanged 5E value).
- [ ] If 5E unsupported: MAF method shows `CALCULATED` with MAF basis; if MAF also unsupported, MAP speed-density shows `ESTIMATED` (or `CALCULATED`) with assumptions listed; if inputs unavailable: `UNAVAILABLE`/`--`.
- [ ] IDLE shows L/h and status line says km/L undefined; moving shows km/L and L/100 km.
- [ ] Fuel-cut deceleration (coasting in gear) shows inferred fuel-cut status where applicable.
- [ ] Trip starts after ~0.7 s engine run, ends after ~4 s engine off; values update while driving; fuel provenance/confidence match observed sensors.
- [ ] Kill app process while trip active, reopen app (or let service continue) and confirm active trip is restored and not duplicated/split. Note: if process is killed, monitoring itself stops; restored trip resumes only when reconnected or ends on new ignition.
- [ ] New ignition cycle auto-resets Current Session: previous session finishes if valid or is replaced; confirm no stale fuel accumulation.
- [ ] Reset Current Session (parked): discards active session only, history/totals/refuels have no changes.
- [ ] Reset Totals (parked, confirmed): prior trips remain in HISTORY marked excluded, totals start from 0; refuels/refuels history unchanged.
- [ ] Refuel entry: litres/price/total/odometer/station/notes/full-tank saved; appears in HISTORY → Refuels; consumed fuel/trip totals unchanged; delete works only parked.
- [ ] Health score: categories and confidence respond to live data + DTC scan; missing sensors lower confidence; critical code always shown; disclaimer visible.

## F. Diagnostics

- [ ] Scan on connected vehicle with engine on: modes 03/07/0A/02 requested; stored/pending/permanent counts match a reference scanner where possible; freeze frame displayed when available; unknown codes (if any, e.g. manufacturer-specific) shown as raw code + unknown note.
- [ ] Scan with disconnected adapter shows not-connected dialog; no partial scan rows stored.
- [ ] Clear: locked while driving or speed unknown; parked + confirmation sends Mode 04; post-clear scan shows codes cleared (permanent codes may remain per ECU); clear event appears in HISTORY → DTC marked USER CONFIRMED.
- [ ] No automatic clearing occurs at any time (observe repeated scans/logcat).

## G. History, reports, backup, restore, updates

- [ ] HISTORY tabs render long lists smoothly (RecyclerView) on K2501; badges/actions readable in NIGHT, DAY, STEALTH.
- [ ] Data tab: export CSV and PDF; share sheet opens; exported files contain expected trips/refuels/scans/health/maintenance and open correctly in spreadsheet/PDF viewer.
- [x] Encrypted-backup dialog opens, inline password validation error displays, dialog doesn't crash on K2501. (Full save/restore cycle still to test on a working device.)
- [ ] Backup plain JSON: CreateDocument writes `.volt`; reopen/import on same and another device shows accurate merge preview; merge preserves existing rows and applies settings; duplicate re-import skips duplicates; invalid/large file shows error and changes nothing.
- [ ] Backup password-encrypted: create file, verify it is unreadable JSON envelope, restore with correct password, reject wrong password/tampered file without changing local data, restore plaintext legacy file still works.
- [ ] Update check with network: displays installed vs latest release; if no GitHub Release exists shows 404 message; draft/prerelease handled; buttons open only trusted `https://github.com/likith007/volt-autoscan...` URLs in browser; no APK auto-download.

## H. Background monitoring and alerts

- [ ] Connect with ignition on, press Home: foreground notification remains with Disconnect action; live trip continues updating.
- [ ] Trigger coolant/voltage/RPM threshold or a critical DTC (or use bench simulator): alert notification appears (if permitted), alert event recorded, Dashboard/Alert centre show it, STEALTH wakes to NIGHT for ~15 s.
- [ ] Notification Disconnect stops monitoring and clears desired connection; reopening app does not auto-reconnect.
- [ ] Auto-reconnect on launch: kill app with monitoring desired, reopen app: attempts once if auto-reconnect enabled, adapter remembered, permission + Bluetooth on. If permission revoked or Bluetooth off, does not crash.
- [ ] Doze/OEM battery manager behaviour on K2501 noted honestly; verify UI text does not promise guaranteed background operation.

## I. Settings and profile

- [ ] Default profile shows 2011 Hyundai i20 PB 1.2 Kappa MPI, 1197 cc, 4 cylinders, E10, VE 82%, calibration 1.00; About/Vehicle profile dialog presents facts separately from assumptions.
- [ ] While parked: change vehicle name, displacement, cylinders, fuel blend E0/E10/E20, VE, calibration, price, currency, gauge max, coolant warn/critical, voltage low/high, RPM warning; invalid values rejected with clear messages (e.g. critical ≤ warning); valid values persist across app restart and affect fuel/health/alerts accordingly.
- [ ] Change vehicle/fuel values with engine running above 5 km/h or stale speed: fields disabled and save rejected.
- [ ] Display mode and accent choice persist across restart; STEALTH wakes on alerts. Legacy rail-side/dashboard-style controls are absent from the 4.0 UI.

## J. Performance and stability

- [ ] 30+ minutes continuous monitoring on K2501/phone: no ANR, memory growth or adapter buffer corruption; logcat free of repeated exceptions.
- [ ] Rotation / Activity recreation during monitoring and with dialogs open: no crash, telemetry continues, dialogs dismiss cleanly, active trip not duplicated.
- [ ] Low battery / charging voltage variations display correctly and trigger/clear alerts appropriately.

## 4.0.0 visual verification gate (BLOCKED)

- [ ] Real rendered DRIVE dashboard captured at exactly 1024×600 @160 dpi in isolated Demo Mode showing the reference values and active Hyundai i20, compared against `docs/design/target_dashboard.png` (`build/visual-audit/compare_target_vs_actual.png`).
- [ ] Compact portrait DRIVE render captured and checked for no clipping/overlap/zero-height cells.
- [ ] Wide (≥720 dp) dock shows Drive/Health/Garage | V | Insights/History/Settings; compact dock shows Drive/Health · V · Garage/Settings with V opening the Command & Navigation Hub (7 actions); raised V medallion overlaps without clipping.
- [ ] HEALTH glass hero separates Score / Confidence / Information Gaps; offline shows `-- / Not Verified`; Adapter & PID Health opens as its own sheet with sanitized log and no inline raw PID dump.
- [ ] GARAGE cards show clean Brand/Model/Year/Fuel/Displacement facts, gold active border, calibration slider, tank capacity, optional verified limits and local photo, with no raw `USER_ENTERED` debug strings; catalogue picker still works.
- [ ] INSIGHTS uses 3 columns wide / 2 columns portrait, badges `OPTIMAL`/`WARM`/`HIGH`/`IDLE`/`N/A`, centre-zero STFT/LTFT gauge; HISTORY tabs/PDF/CSV/`.volt` backup-restore; SETTINGS/dialogs header → scroll → pinned Cancel + gold Save within ~85% height.
- [ ] Demo Mode OFF by default, visibly `DEMO · SIMULATED`, exact reference values, zero Room/history/health/alert writes, DTC scans blocked, disabling restores real state.
- **Current status: BLOCKED in this environment** — bundled `adb` is x86-64 (`Exec format error` on aarch64 Termux), no host `adb`/device, and no offline Robolectric/Paparazzi runtime. No screenshots were fabricated. Tag `v4.0.0` and GitHub Release were published under explicit maintainer authorization with the visual gate still not passed. Unblock using a working host with `adb connect <device-ip>:<port>`.
