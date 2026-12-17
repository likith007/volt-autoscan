# Changelog

## 1.0.1 — 2026-12-17

Production repair, engineering audit, original branding and release-readiness pass.

### UI and interaction repairs
- Full-screen edge-to-edge window: transparent system bars are hidden (transient by swipe), and insets are applied to the `DrawerLayout` children (`main_row` and `quick_drawer`) instead of being swallowed by the drawer itself. This fixes the blocking top panel on the K2501 1024×600 head unit.
- Dialog windows now also use edge-to-edge/immersive bar handling so opening a dialog never uncovers system bars behind it on Android 10.
- Branded splash screen (`SplashActivity` + `SplashTheme` + gradient drawable) with a first-draw-aware dwell and reduced-motion support; recreations skip the pause.
- Inline dialog validation errors with scroll-to-error, accessibility announcement and toast; validation no longer relies only on toasts.
- Dashboard metric-card click listeners are preserved across value rebinding; palette application is a no-op when the palette is unchanged.
- Connection dialog recognises stuck Bluetooth transitional states (`TURNING_ON`/`TURNING_OFF`/BLE transitional states) with an accurate warning and an Open Bluetooth settings shortcut instead of misleading “no paired devices” text.
- Accessibility/touch polish, unused resources removed and all Lint issues cleared.

### Branding (original artwork)
- New original VOLT AutoScan identity: deep black/graphite base, electric blue/cyan gradients, OBD-II connector framed by a radar sweep/scanning mark and a subtle diagnostic pulse cue; bold `VOLT` wordmark with `AUTOSCAN` descriptor.
- Adaptive launcher icon: `ic_launcher_background`, `ic_launcher_foreground`, `ic_launcher_monochrome` drawables, `mipmap-anydpi/{ic_launcher,ic_launcher_round}.xml`, plus legacy density PNGs for mdpi–xxxhdpi.
- In-app primary logo, wordmark and compact brand mark; updated notification icon; splash background; lightweight Canvas `ScanRadarView` animation (only active during splash/scanning, cached motion setting, static frame when system animations are disabled).
- Previews committed in `docs/branding/` (icon sizes 48/72/108 dp on dark/light, primary logo, 1024×600 landscape splash and portrait phone splash). Old `ic_launcher_volt.xml` removed.

### OBD-II and Bluetooth robustness (`:core-obd`)
- ELM327 response parsing made resilient to headerless lines, formatted multi-frame `N:` lines, 11-bit CAN headers with ISO-TP reassembly, per-ECU payload selection, multi-line DTC continuations, `SEARCHING`/`BUS INIT`/`NO DATA`/`UNABLE TO CONNECT`/`CAN ERROR` noise, and negative `7F` responses (`11`/`12` → unsupported command, others malformed).
- Bluetooth SPP transport closes the failed secure socket before attempting the insecure fallback, and cleans up sockets/streams on every failure or cancellation path.
- Session manager uses generation tokens and atomic locked state publication so superseded connection jobs cannot overwrite newer state; reconnect backoff, cancellation and manual disconnect are race-safe.
- Bluetooth facade exposes transitional-state detection without relying on API-31-only constants.

### Fuel, health and vehicle profile (`:core-fuel`, `:app`)
- Effective calibration/AFR overrides are sanitised (finite values within documented ranges) and the effective values propagate consistently into MAF and speed-density calculations; assumptions are shown only for valid overrides.
- Explicit 24-scenario fuel matrix tests cover PID 5E, MAF, MAP speed-density, unavailable, E0/E10/E20, lambda, VE/calibration, idle, fuel-cut and no-double-trim behaviour. PID 5E remains unaffected by calibration or trim corrections.
- Default 2011 Hyundai i20 PB 1.2 Kappa MPI profile separates supplied vehicle facts from editable calculation assumptions (fuel blend, VE 82%, calibration, gauge scale, alert thresholds). About and Vehicle profile dialogs expose this distinction.

### Data, backup and security (`:core-data`)
- Optional password-encrypted backup envelope (`volt-autoscan-backup-encrypted`, version 1): PBKDF2-HMAC-SHA256 (default 210,000 iterations, accepted 10,000–2,000,000), AES-256-GCM, random 16-byte salt, random 12-byte IV, 128-bit tag and authenticated envelope header as GCM AAD.
- Backup UI offers plain JSON or password-encrypted export; restore detects encrypted files, prompts for the password, validates password/confirmation on creation and reports wrong-password/tampered-file errors without touching local data. Plaintext JSON backups remain fully supported.
- Import size limit remains 20 MB; malformed/tampered files are rejected before any database mutation.
- Room schema/export/repository unchanged in compatibility; new tests cover the encryption envelope.

### Build, CI, tests and documentation
- Version bumped to **1.0.1** (`versionCode` 2).
- Release signing supports `VOLT_KEYSTORE_BASE64` (decoded under `app/build/signing/`, never committed), `VOLT_KEYSTORE_PATH`, fallback `~/keystores/volt-autoscan.jks`, `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` (default `volt-autoscan`) and `VOLT_KEY_PASSWORD`. Without secrets the release APK remains unsigned.
- Added `.github/workflows/android-ci.yml` (JDK 17, Android SDK, Gradle cache, tests, lint, debug/unsigned-release APKs, test/lint/APK artifacts, optional signing secrets). Local-only in this environment because the GitHub token lacks `workflow` scope.
- **168 JVM unit tests** pass: `:app` 25, `:core-data` 25, `:core-fuel` 71, `:core-obd` 47 — 0 failures, 0 errors, 0 skipped. Lint reports **0 issues**.
- Real K2501 Android 10 (API 29, ARMv7, 1024×600) UI validation: splash, dashboard/rail/full-screen layout, QUICK drawer, About/vehicle profile, encrypted-backup dialog + validation error and no crash. Physical ELM327/ECU/vehicle validation remains not tested.
- Added `docs/RELEASE.md`, `docs/SECURITY.md`, `docs/BRANDING.md`; updated README, project status, architecture, testing, device validation, signing and root security docs.
- Known environment blocker: the tested K2501 ROM's standard Android Bluetooth stack is stripped/broken (adaptor stuck in `BLE_TURNING_ON`/`TurningBleOnState`; missing `GattService`); vendor Bluetooth runs its own daemon over `/dev/ttyS1` and proprietary sockets. See `docs/DEVICE_VALIDATION.md`.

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
