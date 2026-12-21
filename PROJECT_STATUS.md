# Project status — VOLT AutoScan 4.0.0 “Royal Obsidian” rebuild

Updated: 2026-12-21

> **Branch/release state:** 4.0.0 (`versionCode` 6) is built, unit-tested, linted and
> **release-key signed** on `feature/vehicle-catalog-smart-diagnostics`, and **published** as tag
> `v4.0.0` / GitHub Release `https://github.com/likith007/volt-autoscan/releases/tag/v4.0.0`
> (2026-12-21, explicit maintainer authorization). The mandatory rendered visual verification gate
> remains **BLOCKED / NOT PASSED** in this environment; rendered UI is unverified here. The backup
> branch `backup/pre-volt-4-refactor` remains at `10f025b` (`v3.0.1`); prior releases remain
> `v3.0.1`, `v3.0.0` and `v2.0.0`. **Physical adapter/ECU/vehicle validation remains NOT
> VERIFIED.**

## Visual verification gate — BLOCKED

- Required: real rendered DRIVE dashboard at exactly 1024×600 / 160 dpi in isolated Demo preview
  (avg 26.9 km/L, range 354 km, instant `-- km/L`, current trip 24.8 km, fuel consumed 0.8 L,
  RPM 812, coolant 87 °C, outside 28 °C, Hyundai i20 active) compared with
  `docs/design/target_dashboard.png` (`build/visual-audit/compare_target_vs_actual.png`), plus a
  compact portrait render.
- **Path B (device/adb):** bundled `android-sdk/platform-tools/adb` is an x86-64 ELF requiring
  `/lib64/ld-linux-x86-64.so.2`; host is aarch64 Termux → `Exec format error`. No host `adb`,
  no connected device. Unblock with a working host: `adb connect <device-ip>:<port>`, then set
  `wm size 1024x600`, `wm density 160`, capture Demo preview and reset (`wm size reset`,
  `wm density reset`).
- **Path A (JVM native renderer):** no Robolectric/Paparazzi artifacts in the offline Gradle
  cache (only `com.android.tools.layoutlib`), host is aarch64.
- No screenshots were fabricated. Tag `v4.0.0` and GitHub Release were published under explicit
  maintainer authorization; the visual gate remains not passed and should be re-run on a capable
  host/device.

## Current version and toolchain

| Item | Value |
| --- | --- |
| `versionName` / `versionCode` | `4.0.0` / `6` (debug suffix `-debug`, ID `com.volt.autoscan.debug`) |
| Package | `com.volt.autoscan` |
| `minSdk` / `compileSdk` / `targetSdk` | 24 / 36 / 36 (AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21, JVM 17) |
| ABI packaging | `abiFilters` `armeabi-v7a` + `arm64-v8a`; pure Kotlin/Java, no native `.so` |
| Room database | Schema **v6**; committed `1.json`–`6.json`; in-place migrations v1→v6 |
| Backups | `BackupCodec.SCHEMA_VERSION` remains `2`; v1/v2 readable; v6 fields additive optional |
| Permissions | No speculative API 37 permission/helper (`ACCESS_LOCAL_NETWORK` removed) |
| Signing identity | Existing external release keystore only, `CN=VOLT Launcher`, cert SHA-256 `65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`; no new keystore |

## Implemented in 4.0.0 rebuild

### Royal Obsidian UI
- **Tokens:** bg `#02050B → #071124 → #02050B`; glass `#0D192E → #060D1A` border `#2B4A78`
  1.2 dp; radii hero 20 dp / cards 14 dp / pill 22 dp; gold `#FFF3BD`/`#F8D568`/`#D4AF37`/
  `#785314`; sapphire `#2997FF`/`#38BDF8`/`#1D6BFF`; gauge spectrum `#00E676 → #32E65C →
  #E6FF2E → #FFD54F → #F59E0B → #EF4444`; text `#FFFFFF`/`#CBD5E1`/`#94A3B8`; tabular numerals.
  Defaults: Night + Royal Champagne Gold, 50 km/L scale max, Demo off. Night/Day/Stealth and
  optional Sapphire accent remain (Stealth muted, no bright white).
- **New original Canvas views:** `AverageEconomyArcView`, `FuelEconomyScaleView`,
  `HeroCarShowcaseView` (dark-studio car, electric-blue headlights, dynamic model plate,
  optional local Garage photo), `LuxuryGoldBottomDock`, `CenterZeroTrimGaugeView`,
  `RoyalIconView`, `VoltBrandLogoView`, updated `NavIconView`. Preallocated/cached shaders;
  lint `DrawAllocation` 32 → 0.
- **DRIVE:** `TopStatusBar` 56 dp with gold roof-swoosh logo, connection indicator, vehicle pill,
  PID `0146`-only outside temperature (`--°C` fallback), clock/date; hero 28% arc / 44% scale
  with split range/instant card / 28% car; 80 dp telemetry strip; no global ScrollView in
  landscape at 1024×600. Compact portrait ScrollView with Arc 52% / Car 48%, scale, split card,
  2×2 telemetry grid, pinned dock.
- **Dock:** old side rail/collapsing hero removed. Wide (≥720 dp): Drive/Health/Garage |
  raised V medallion | Insights/History/Settings. Compact (<720 dp): Drive/Health · V ·
  Garage/Settings; V opens Command & Navigation Hub (Insights, History, Connect/Reconnect, Log
  Refuel, Reset Session, Toggle Demo Mode, Quick DTC Scan). V highlights for Insights/History.
- **Secondary screens:** HEALTH glass hero with separate Score/Confidence/Information Gaps,
  verified-only `-- / Not Verified`, dedicated Adapter & PID Health sheet, warning/confirm DTC
  actions, no raw inline PID dump; GARAGE glass cards/gold active border, calm facts, catalogue
  picker preserved, calibration −20%..+20%, tank capacity, optional verified limits/local photo,
  routine edits never speed-locked; INSIGHTS responsive 3/2-column Canvas meter grid + centered
  zero STFT/LTFT gauge; HISTORY glass timelines with paginated PDF/CSV and `.volt` backup/restore;
  SETTINGS/dialogs header → scroll → pinned footer (~85% height), Cancel + gold Save, one chime
  setting, no old rail/style/raw hex controls.
- **Safety/demo:** nullable per-vehicle `verifiedRedlineRpm`, `verifiedCoolantWarnC`,
  `verifiedCoolantCriticalC` (Room v6 `MIGRATION_5_6`, `6.json`); no invented redlines/critical
  alarms; unverified coolant ≥100 °C is informational with Garage/Vehicle Settings link. Demo
  Mode (off by default) exact values 26.9 km/L, 354 km, `-- km/L`, 24.8 km, 0.8 L, 812 rpm,
  87 °C, 28 °C; clearly simulated; zero Room writes; disabling restores real state.
- **Engines preserved:** ELM327 init/single-flight/tiered polling, all four transports, fuel
  chain `015E` → MAF `0110` → MAP/IAT/RPM with trim correction, valid `012F` range, `0146`
  ambient-only, `010F` intake-only, crash-safe trips/INTERRUPTED recovery, ~8 s Trip Summary,
  evidence-gated health, backups/encryption and catalogue cache.

## Verification (actual, 2026-12-21)

| Command | Result |
| --- | --- |
| `./gradlew clean :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease --offline --console=plain` | **BUILD SUCCESSFUL** |
| `testDebugUnitTest` | **313 tests, 0 failures, 0 errors, 0 skipped** (`:app` 72, `:core-obd` 119, `:core-fuel` 78, `:core-data` 44) |
| Lint | **0 errors**, 39 warnings (`:app` 33: 31 unused legacy resources + inlined API 29 FGS + ChromeOS ABI note; `:core-obd` 3, `:core-data` 3 dependency/KAPT suggestions) |
| Release APK | `app/build/outputs/apk/release/app-release.apk`, 6,113,200 bytes, SHA-256 `9bd5948de435dc1a2739bcca75caae3e38384d2ced8867ef13872a1c16302c1f`, v2 verified with existing release cert |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk`, 7,742,234 bytes, SHA-256 `8b342d550b00f0cb4a563be4c4ecf6c1b5c24b46a46adbf770795dbaed9bc4a8`, v2 verified with Android Debug cert |
| APK metadata | `com.volt.autoscan` / `4.0.0` (`versionCode` 6), minSdk 24, targetSdk 36, launchable `SplashActivity`, no native `.so`, no `ACCESS_LOCAL_NETWORK` |

## Remaining work

1. Execute mandatory visual capture/comparison on a host with working `adb` (or add
   Robolectric/Paparazzi in a networked environment); inspect target vs actual and compact
   portrait; iterate if needed.
2. Run physical adapter/ECU/vehicle validation across all transports.
3. Only after the visual gate passes: choose a non-conflicting tag (`v4.0.0` is currently unused),
   publish the signed APK and update release docs.
