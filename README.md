# VOLT AutoScan — Android OBD2 Scanner, ELM327 Diagnostics & Vehicle Health App

<p align="center">
  <img src="docs/assets/volt_autoscan_logo.svg" alt="VOLT AutoScan — open-source Android OBD2 scanner logo" width="420">
</p>

**Scan · Monitor · Diagnose · Protect**

**Website:** [likith007.github.io/volt-autoscan](https://likith007.github.io/volt-autoscan/) ·
**Download:** [latest signed APK release](https://github.com/likith007/volt-autoscan/releases/latest) ·
**Source:** open-source Android OBD2 scanner app (Apache-2.0)

VOLT AutoScan is a native Kotlin Android app (Views + ViewBinding/Canvas, no Compose/Flutter/
WebView) for ELM327-compatible OBD-II adapters over **Bluetooth Classic (SPP)**, **Bluetooth Low
Energy (GATT)**, **Wi-Fi TCP** and **USB/OTG serial** (CDC ACM, FTDI, CP210x, CH340/CH341). It
targets Android **7.0 (API 24) and newer**, including the K2501 head unit class (ARMv7, 1024×600,
160 dpi), and adaptive phone/tablet portrait and landscape layouts. `compileSdk`/`targetSdk` are
36 with Gradle 8.9, AGP 8.7.3 and Kotlin 2.0.21. The app contains no native `.so` libraries.

Everything runs on-device: no accounts, cloud backend, ads, analytics or paid APIs. Network access
is used for local Wi-Fi TCP adapter sockets and the manual **Check for updates** action against
GitHub Releases (opens the browser; never downloads or installs an APK).

> **Verification status — 4.0.0 “Royal Obsidian” rebuild (2026-12-21):**
> `./gradlew clean :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease --offline
> --console=plain` passes in this environment. **313 JVM unit tests** pass (0 failures/errors/
> skipped); Lint reports **0 errors** and 39 non-blocking warnings (`:app` 33: 31 unused legacy
> resources, inlined API 29 FGS constant, ChromeOS x86_64 ABI note; `:core-obd` 3 and `:core-data`
> 3 dependency/KAPT upgrade suggestions intentionally not applied).
>
> **Visual verification remains BLOCKED / NOT PASSED.** The mandatory rendered comparison
> against `docs/design/target_dashboard.png` (exactly 1024×600 / 160 dpi Demo preview) and
> compact-portrait render could not be captured: the bundled `android-sdk/platform-tools/adb` is
> an x86-64 binary on an aarch64 Termux host (`Exec format error`), no host `adb` or device is
> available, and no Robolectric/Paparazzi runtime exists in the offline Gradle cache. No
> screenshots were fabricated.
>
> **4.0.0** (`versionCode` 6) is built and signed with the same existing release key as
> 2.0.0/3.0.0/3.0.1 (`CN=VOLT Launcher`, cert SHA-256
> `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) and **published** as tag
> `v4.0.0` / GitHub Release
> `https://github.com/likith007/volt-autoscan/releases/tag/v4.0.0` with explicit maintainer
> authorization despite the blocked visual gate. Treat the rendered UI as unverified until the
> visual gate and physical-device checks are completed.
>
> **Physical adapter/ECU/vehicle validation remains NOT VERIFIED** — all transports are tested
> with fakes/fixtures or loopback sockets only. See [docs/DEVICE_VALIDATION.md](
> docs/DEVICE_VALIDATION.md) and [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md).

## What changed in 4.0.0 “Royal Obsidian” rebuild

### Pixel-exact Royal Obsidian design
- **Tokens:** background gradient `#02050B → #071124 → #02050B`; glass `#0D192E → #060D1A`
  border `#2B4A78` 1.2 dp; radii hero 20 dp / cards 14 dp / vehicle pill 22 dp; gold highlight
  `#FFF3BD`, bright `#F8D568`, royal `#D4AF37`, bronze `#785314`; sapphire `#2997FF`/`#38BDF8`/
  `#1D6BFF`; gauge spectrum `#00E676 → #32E65C → #E6FF2E → #FFD54F → #F59E0B → #EF4444`; text
  `#FFFFFF`/`#CBD5E1`/`#94A3B8`; top sheen `#4DFFFFFF`, hero sheen `#3B82F6`; restrained
  low-alpha Canvas glow only (no blur), tabular numerals. Defaults: Night + Royal Champagne Gold,
  economy scale max 50 km/L, Demo Mode OFF; Night/Day/Stealth and optional Sapphire accent kept
  (Stealth muted, no bright white).
- **New Canvas views (original artwork, no third-party/network images):** `AverageEconomyArcView`
  (270° arc), `FuelEconomyScaleView` (0–50 scale + triangle marker), `HeroCarShowcaseView`
  (original dark-studio car with electric-blue headlights, dynamic model plate, optional local
  Garage photo), `LuxuryGoldBottomDock`, `CenterZeroTrimGaugeView`, `RoyalIconView`,
  `VoltBrandLogoView`, updated `NavIconView`. Preallocated paints/paths and cached shaders; zero
  lint `DrawAllocation` warnings.
- **DRIVE dashboard** (`DashboardFragment`): `TopStatusBar` 56 dp (gold roof-swoosh “VOLT
  AutoScan” logo, hairline, tappable connection indicator, vehicle pill, outside temperature from
  PID `0146` only or `--°C`, live clock/date); hero row 28% average-economy arc / 44% economy
  scale with split Driving Range + Instant Economy / 28% hero car; 80 dp 4-card telemetry strip
  (Current Trip, Fuel Consumed, Engine RPM, Coolant Temp); no global ScrollView in landscape at
  1024×600. Compact portrait uses compact top bar, ScrollView, Arc 52% / Car 48% row, scale,
  split card, 2×2 telemetry grid and pinned dock.
- **Navigation:** old side rail/collapsing hero/right rail removed. `LuxuryGoldBottomDock` shows
  six destinations around a raised gold-bezel “V” medallion on wide (≥720 dp) layouts; compact
  (<720 dp) shows Drive/Health · V · Garage/Settings, and V opens the Command & Navigation Hub
  (Insights, History, Connect/Reconnect, Log Refuel, Reset Session, Toggle Demo Mode, Quick DTC
  Scan). Active destination uses warm translucent gold glass; V highlights when Insights/History
  is active.
- **Secondary screens:** HEALTH (glass hero with separate Score/Confidence/Information Gaps,
  verified-only `-- / Not Verified`, dedicated Adapter & PID Health sheet, maintained DTC
  confirmations, no inline raw PID dump); GARAGE (glass cards with gold active border, clean
  identity/fuel/calibration/tank/optional verified limits/local photo, existing catalogue picker,
  never speed-locked for routine edits); INSIGHTS (responsive 3/2-column Canvas meter grid with
  badges and centered-zero STFT/LTFT gauge); HISTORY (glass timelines, paginated PDF, CSV, `.volt`
  backup/restore); SETTINGS/dialogs (header → weighted ScrollView → pinned footer, ~85% height
  cap, gold Save, single chime setting, no raw hex/rail/style controls).
- **Vehicle-specific safety:** nullable `verifiedRedlineRpm`/`verifiedCoolantWarnC`/
  `verifiedCoolantCriticalC` stored per vehicle (Room v6); RPM/coolant warnings/critical states
  apply only when verified limits exist; unverified elevated coolant (≥100 °C) is informational
  with a link to Garage/Vehicle Settings; optional muteable chime.
- **Demo Mode isolation:** off by default; deterministic animated curves with exact reference
  values (avg 26.9 km/L, range 354 km, instant `-- km/L`, current trip 24.8 km, fuel consumed
  0.8 L, RPM 812, coolant 87 °C, outside 28 °C); visibly `DEMO · SIMULATED`; zero Room writes,
  no real history/fuel/health/alert contamination, DTC scans blocked; disabling restores real
  state.
- **Persistence:** Room schema **v6** adds the four additive nullable vehicle columns above with
  `MIGRATION_5_6` and committed `6.json`; v1→v6 migrations tested against real SQLite. Backup
  schema stays v2, v1/v2 readable, additive optional fields include verified limits/photo URI.
  Trip/fuel/OBD engines preserved (`015E` → MAF `0110` → MAP/IAT/RPM speed-density with trim
  correction, valid `012F` range, `0146` ambient-only, `010F` intake-only, single-flight tiered
  polling, ELM init, EOF/reconnect handling, crash-safe trips, ~8 s Trip Summary).
- **Platform hygiene:** `minSdk 24`, `compileSdk`/`targetSdk` 36, `abiFilters` `armeabi-v7a` +
  `arm64-v8a`, no native `.so`, no speculative API 37 permission/helper behavior
  (`ACCESS_LOCAL_NETWORK` removed), existing signing identity preserved and no new keystore.
- **Cleanup:** removed unused `EngineFragment`, `AdvancedFragment`, `SparklineView`,
  `RailSlotView`, `HorizontalFuelEconomyView` and legacy layouts/references.

## Historical highlights (3.0.1 / 3.0.0)

- **3.0.1** (published, `v3.0.1`): clean follow-up fixing the v3.0.0 tag's missing
  `BackupBase64.kt`; preserved manual/custom vehicle identity sync; removed dead UI files.
- **3.0.0** (published historical): native Views/Canvas Royal Obsidian redesign, DEMO mode,
  evidence-gated health, crash-safe `INTERRUPTED` trips, `.volt` backup/restore, adapter health
  with sanitized log, tiered polling + `ATAT1`, fuel trim-corrected MAP, offline catalogue and
  four-field garage editor.
- **2.0.x / 1.x**: multi-transport OBD architecture (Bluetooth Classic/BLE/Wi-Fi TCP/USB serial),
  multi-vehicle Room garage, encrypted backups, reports, maintenance and alert centre.
- **Hybrid catalogue:** bundled offline `vehicle_catalog_v1.json` (88,638 bytes, schema 2;
  26 brands, 187 models, 471 variants, 6,519 entries) with search/aliases/recent/popular/
  provenance/manual fallback; optional user-triggered HTTPS-only provider refresh cached in Room
  (`catalogue_cache`), capped at 2 MB and validated before use.

## Architecture and preserved engines

- **Modules:** `:app` (Android UI), `:core-obd` (pure JVM protocol/transports/session/diagnostics),
  `:core-fuel` (pure JVM fuel/trip/lock/health engines), `:core-data` (Room/repository/reports/
  backup/update parser). See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
- **Health:** numeric score only with completed DTC scan + ≥3/4 live evidence categories +
  confidence ≥45; otherwise `-- / NOT VERIFIED`, no persisted snapshot; verified snapshots
  deduplicated/rate-limited to one per 60 s.
- **Fuel:** `015E` fresh verified fuel rate → MAF `0110` + stoichiometric AFR/blend/lambda →
  MAP/IAT/RPM speed-density with `(1 + (STFT+LTFT)/100)` trim correction → `UNAVAILABLE` with
  reason; optional calibration 0.80–1.20 applied only where valid; no double trims/calibration;
  IDLE shows L/h and null km/L; non-petrol kinds do not inherit petrol assumptions.
- **Transports:** Bluetooth Classic SPP (secure/insecure fallback), BLE GATT (profile registry,
  bounded scan, MTU fallback, chunking/reassembly), Wi-Fi TCP (private/loopback/link-local/
  `localhost` only, single-socket network binding), USB/OTG serial (CDC ACM, FTDI, CP210x,
  CH340/CH341; no root/native code). Honest compatibility labels; no hardware path is marked
  `TESTED`.
- **Data safety:** backups are local `.volt` files via SAF (plain or optional PBKDF2-HMAC-SHA256
  210k + AES-256-GCM envelope; legacy `.json` readable); CSV/PDF exports live in app cache and are
  shared via non-exported `FileProvider`; clearing app data/uninstall removes local data. See
  [docs/SECURITY.md](docs/SECURITY.md).

## Build and test

```bash
# Full verification (offline-capable with cached dependencies)
./gradlew clean :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease --offline --console=plain
```

Outputs:
- `app/build/outputs/apk/debug/app-debug.apk` (`com.volt.autoscan.debug`, `4.0.0-debug`, 7,742,234
  bytes, SHA-256 `8b342d550b00f0cb4a563be4c4ecf6c1b5c24b46a46adbf770795dbaed9bc4a8`)
- `app/build/outputs/apk/release/app-release.apk` (`com.volt.autoscan`, `4.0.0`, 6,113,200 bytes,
  SHA-256 `9bd5948de435dc1a2739bcca75caae3e38384d2ced8867ef13872a1c16302c1f`)

Release signing reads an existing keystore via gitignored `keystore.properties` or environment
variables (`docs/SIGNING.md`); no keystore is generated or committed. See
[docs/TESTING.md](docs/TESTING.md) for the 313-test inventory and
[docs/RELEASE.md](docs/RELEASE.md) for artifact verification.

## Permissions

| Permission | When / purpose |
| --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (maxSdk 30) | Bluetooth Classic/legacy BLE on API 24–30 |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` (maxSdk 30) | Legacy BLE nearby discovery on API 29–30 only |
| `BLUETOOTH_CONNECT` (API 31+) | Runtime permission to list/connect bonded adapters |
| `BLUETOOTH_SCAN` (`neverForLocation`, API 31+) | User-initiated bounded BLE scan |
| `POST_NOTIFICATIONS` (API 33+) | Optional runtime permission for monitoring/alert notifications |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Monitoring foreground service (`connectedDevice`) |
| `CHANGE_NETWORK_STATE` | Wi-Fi TCP connected-device FGS prerequisite on Android 14+ |
| `WAKE_LOCK` | Declared; app does not acquire a wake lock directly |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Local Wi-Fi TCP sockets and manual update check |
| USB host feature (`required="false"`) | Per-device runtime USB permission; no manifest USB permission |

Bluetooth/BLE/Wi-Fi/USB features are `required="false"` so Wi-Fi/USB-only devices can install.
No speculative API 37 local-network permission is declared. Permission denial shows an
explanation and app-settings shortcut; nothing is read or connected without the required grant.

## Release and signing state

- **4.0.0** is built from `feature/vehicle-catalog-smart-diagnostics` (`versionCode` 6), signed
  with the existing external release keystore (`POCO-DEV/VOLT/keys/volt-release.jks`, alias
  `volt`, `CN=VOLT Launcher`, cert SHA-256
  `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`) through gitignored local
  configuration; secrets are not committed. **Published:** tag `v4.0.0`, GitHub Release
  `https://github.com/likith007/volt-autoscan/releases/tag/v4.0.0` (visual verification gate
  blocked/not passed; published under explicit maintainer authorization).
- **3.0.1** previous release: tag `v3.0.1`, GitHub Release
  `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.1`.
- **3.0.0** historical release: `https://github.com/likith007/volt-autoscan/releases/tag/v3.0.0`
  (tag source missing `BackupBase64.kt`; use `v3.0.1` for clean builds).
- **2.0.0**: `https://github.com/likith007/volt-autoscan/releases/tag/v2.0.0` (`9da4b22` on `main`).
- `docs/branding/` previews remain historical static assets; the 4.0.0 UI is Canvas-drawn. The
  user-provided blueprint `docs/design/target_dashboard.png` is kept as a design reference and is
  not packaged.

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — current stage, verified results and remaining blockers
- [CHANGELOG.md](CHANGELOG.md) — detailed version history
- [DOCUMENT.md](DOCUMENT.md) — product documentation
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, Room v6, UI architecture, data flow
- [docs/RELEASE.md](docs/RELEASE.md) — 4.0.0 build/signing/verification facts and visual blocker
- [docs/TESTING.md](docs/TESTING.md) — test inventory and how to run them
- [docs/BRANDING.md](docs/BRANDING.md) — Royal Obsidian tokens and original Canvas artwork
- [docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) — K2501 results and Bluetooth blocker
- [docs/ADAPTER_COMPATIBILITY.md](docs/ADAPTER_COMPATIBILITY.md) — honest compatibility matrix
- [docs/SECURITY.md](docs/SECURITY.md), [docs/SIGNING.md](docs/SIGNING.md)
- [SECURITY.md](SECURITY.md), [CONTRIBUTING.md](CONTRIBUTING.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
