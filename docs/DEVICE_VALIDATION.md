# Physical device validation checklist

**Status: NOT PERFORMED.** The build environment had no K2501 head unit, no ELM327 adapter, no Android device/emulator and no vehicle. Everything below must be executed before claiming production readiness on hardware.

## Test targets

- **Head unit:** K2501, Android 10 (API 29), ARMv7 (`armeabi-v7a`), 1024×600, 160 dpi, right-hand drive.
- **Phone/tablet sanity:** one API 33+ device (runtime Bluetooth permissions, notifications, scoped storage/SAF).
- **Adapter:** ELM327 Bluetooth Classic (SPP) — ideally at least one genuine ELM327 v1.5 and one common clone.
- **Vehicle:** 2011 Hyundai i20 PB 1.2 Kappa MPI (1197 cc, 4 cyl, petrol), or a bench OBD-II ECU simulator.

## A. Install and launch

- [ ] `adb install -r app/build/outputs/apk/debug/app-debug.apk` succeeds on API 29 ARMv7.
- [ ] Debug APK verifies with `apksigner verify` (debug key). Release unsigned APK only used after signing per `docs/SIGNING.md`.
- [ ] App launches without crash; no action-bar; right rail visible on the right; six slots DRIVE/ENGINE/ADVANCED/HISTORY/QUICK/MODE fit on 1024×600 without scrolling/clipping.
- [ ] Rotate to portrait/landscape (phone/tablet) and confirm layout remains usable (gauges/cards fit or scroll).
- [ ] Status/navigation bars do not overlap content on Android 10 and on an edge-to-edge Android 15 device.

## B. Permissions (version-aware)

- [ ] Android 10/11 (API 29/30): no runtime Bluetooth permission prompt appears for bonded-device connection; Bluetooth off shows guidance and opens Bluetooth settings.
- [ ] Android 12+ (API 31+): QUICK → Connection prompts for Nearby devices/`BLUETOOTH_CONNECT`; denial shows explanation dialog + App settings button; granting then connecting works.
- [ ] Android 13+: notification permission requested on connect and from Alert centre; denying still allows connection and in-app alerts; granting shows foreground notification and alert notifications.
- [ ] Offline update check fails gracefully; no other network access occurs (verify with network monitor or airplane mode).
- [ ] First connect with notifications denied shows no crash in `ObdMonitorService`/`AlertNotifier`.

## C. Bluetooth Classic + ELM327

- [ ] Pair adapter in system settings; list appears in Connection dialog with name/address.
- [ ] Secure RFCOMM succeeds; if it fails, insecure fallback connects (logcat check).
- [ ] ELM init (`ATZ`, `ATE0`, etc.), adapter identity, protocol negotiation and `0100` ECU verification complete; failure messages are clear (wrong PIN, adapter off, not an ELM, ignition off).
- [ ] Sensor discovery reports advertised PIDs; working count > 0 with ignition on.
- [ ] Record which PIDs the i20 ECU supports — especially **0x5E fuel rate**, 0x10 MAF, 0x0B MAP, 0x0F IAT, 0x24/0x44 lambda, 0x42 voltage, 0x1F runtime, 0x03 fuel system status. Confirm unsupported PIDs show `--`/excluded, never fabricated values.
- [ ] Disconnect adapter or power it off while driving: session enters Reconnecting with backoff; reconnecting resumes monitoring; Current Session is preserved (single trip, interruption count incremented).
- [ ] Bluetooth turned off mid-session: clear error/reconnect behaviour, no crash, FGS notification updates/stops appropriately.

## D. Safe-drive lockout

- [ ] Stationary with fresh speed 0: lock pill shows PARKED; Refuel, Settings vehicle/fuel fields, Maintenance add/complete/delete, DTC Clear, Reset Current Session, Reset Totals enabled.
- [ ] Speed missing at startup: lock pill shows LOCKED with reason; all above actions show locked dialog.
- [ ] Speed reading becomes stale (>3 s): lock engages and edit actions are rejected.
- [ ] Drive above 5 km/h: lock engages; settings/dialogs already open reject save at confirm; DTC clear fails coordinator re-check.
- [ ] While locked/driving: live telemetry, passive alerts, alert acknowledge, MODE (NIGHT/DAY/STEALTH/rail side) still work.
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
- [ ] Backup: CreateDocument writes `.json`; reopen/import on same and another device shows accurate merge preview; merge preserves existing rows and applies settings; duplicate re-import skips duplicates; invalid/large file shows error and changes nothing.
- [ ] Update check with network: displays installed vs latest release; if no GitHub Release exists shows 404 message; draft/prerelease handled; buttons open only trusted `https://github.com/likith007/volt-autoscan...` URLs in browser; no APK auto-download.

## H. Background monitoring and alerts

- [ ] Connect with ignition on, press Home: foreground notification remains with Disconnect action; live trip continues updating.
- [ ] Trigger coolant/voltage/RPM threshold or a critical DTC (or use bench simulator): alert notification appears (if permitted), alert event recorded, Dashboard/Alert centre show it, STEALTH wakes to NIGHT for ~15 s.
- [ ] Notification Disconnect stops monitoring and clears desired connection; reopening app does not auto-reconnect.
- [ ] Auto-reconnect on launch: kill app with monitoring desired, reopen app: attempts once if auto-reconnect enabled, adapter remembered, permission + Bluetooth on. If permission revoked or Bluetooth off, does not crash.
- [ ] Doze/OEM battery manager behaviour on K2501 noted honestly; verify UI text does not promise guaranteed background operation.

## I. Settings

- [ ] Default profile shows 2011 Hyundai i20 (or configured default name), 1197 cc, 4 cylinders, E10, VE 82%, gauge max 30 L/h.
- [ ] While parked: change vehicle name, displacement, cylinders, fuel blend E0/E10/E20, VE, calibration, price, currency, gauge max, coolant warn/critical, voltage low/high, RPM warning; invalid values rejected with clear messages (e.g. critical ≤ warning); valid values persist across app restart and affect fuel/health/alerts accordingly.
- [ ] Change vehicle/fuel values with engine running above 5 km/h or stale speed: fields disabled and save rejected.
- [ ] Display mode and rail side persist across restart; STEALTH wakes on alerts.

## J. Performance and stability

- [ ] 30+ minutes continuous monitoring on K2501: no ANR, memory growth or adapter buffer corruption; logcat free of repeated exceptions.
- [ ] Rotation / Activity recreation during monitoring and with dialogs open: no crash, telemetry continues, dialogs dismiss cleanly, active trip not duplicated.
- [ ] Low battery / charging voltage variations display correctly and trigger/clear alerts appropriately.
