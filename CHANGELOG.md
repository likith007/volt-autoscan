# Changelog

## 1.0.0 — 2026-12-17

First complete production implementation of VOLT AutoScan.

### Core OBD-II (`:core-obd`)
- Bluetooth Classic SPP transport with secure RFCOMM and insecure fallback, typed errors and timeouts.
- ELM327 initialisation, identity, protocol negotiation and `0100` ECU verification.
- 56-PID catalogue, multi-bitmap supported-PID discovery, Mode 01 decoding with validation, priority-based monitor engine with reliability tracking.
- Session manager with reconnect backoff, monitoring state machine and diagnostic lock.
- Diagnostics: Modes 03 / 07 / 0A / 02 and manual Mode 04, freeze-frame capture, 138-code offline DTC catalogue with unknown-code handling.

### Fuel, trips, health (`:core-fuel`)
- Fuel hierarchy: verified PID 5E → MAF → MAP speed-density → UNAVAILABLE, provenance and confidence, E0/E10/E20, VE/calibration, optional reliable lambda, IDLE L/h, inferred fuel-cut, display-only smoothing.
- Trip state machine with durable active trip, disconnect tolerance, new-ignition detection, dominant method/provenance, cost and data-quality notes.
- Drive lock (fresh ≤5 km/h speed) and transparent 0–100 health scoring with confidence and critical faults.

### Local data (`:core-data`)
- Room storage for trips, active trip, refuels, DTC scans/records, health snapshots, maintenance and alert events.
- Local CSV and PDF report generation.
- Versioned JSON backup/restore with merge preview and transactional restore.
- GitHub release JSON parser and semantic version comparison.

### App (`:app`)
- Native Views + ViewBinding UI with custom Canvas fuel gauge and rail icons.
- DRIVE dashboard (72dp top strip, Canvas hero, 92dp metric strip), ENGINE live sensors + fuel transparency, ADVANCED diagnostics/health/maintenance, HISTORY tabs (Trips/Refuels/DTC/Health/Maintenance/Data).
- Six-slot rail (right default, switchable left), QUICK drawer, MODE dialog.
- NIGHT / DAY / STEALTH palettes with automatic alert wake.
- Full dialogs: Connection, Refuel, Alert centre, Vehicle Health, Settings, Reset Current Session, Maintenance, restore preview, mode & rail.
- Foreground monitoring service (`connectedDevice`) and passive alert notifications with version-aware permissions.
- Backup/restore via system document pickers, report sharing via FileProvider, manual update check opening trusted GitHub links only.
- Safe-drive lockout enforced across UI, dialogs and coordinator actions.

### Tests
- 127 JVM unit tests across `:core-obd` (43), `:core-fuel` (47), `:core-data` (17), `:app` (20).

## 0.1.0 — Initial source foundation
- Native Android Views scaffold, basic ELM327 connection/PID decoding and fuel calculation components.
