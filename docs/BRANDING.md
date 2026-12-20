# Branding — VOLT AutoScan

## 4.0.0 “Royal Obsidian” runtime palette and original vehicle artwork (release candidate)

The runtime palette is unchanged from 3.0.x: **Royal Obsidian** NIGHT uses canvas `#070B14`,
cards `#0F172A`, borders `#1E293B`, top highlight `#14FFFFFF`, and a **Royal Champagne Gold**
`#D4AF37` default accent with an **Electric Sapphire** `#38BDF8` alternative. DAY uses canvas
`#F1F5F9`, white cards, `#CBD5E1` borders and `#0F172A` text. STEALTH uses fixed `#030508` with
muted Deep Sapphire `#1E3A8A` and zero bright white (alert wake to night contrast). `AccentChoice`
is user-selectable in SETTINGS and included in backup/restore. Splash artwork and platform styles
remain compatible with the palette. The 3.0.x/4.0.0 UI has not yet been visually validated on
device.

4.0.0 adds **22 original bundled vehicle illustration VectorDrawables** under
`app/src/main/res/drawable/vehicle_*.xml`: 12 model-specific illustrations (Hyundai i20 PB, Creta;
Maruti Swift/Baleno/Alto; Tata Nexon/Punch; Mahindra Scorpio/Thar; Toyota Innova; Honda City; Kia
Seltos), 8 body-style illustrations (hatchback, sedan, SUV, MPV, pickup, van, coupe, EV), a generic
silhouette and the clean VOLT default. `VehicleArtworkResolver` selects model-specific → body style
→ silhouette → default using vehicle identity and catalogue body-style hints; the DRIVE Canvas
tints artwork with the active palette. All illustrations are original repository drawings — no
manufacturer logos, photos, third-party artwork or network image loading are used.

## 3.0.1 “Royal Obsidian” runtime palette (introduced in 3.0.0)

The splash/launcher identity and original vector artwork are unchanged. The 3.0.x in-app runtime
palette is **Royal Obsidian**: NIGHT uses canvas `#070B14`, cards `#0F172A`, borders `#1E293B`,
top highlight `#14FFFFFF`, and a **Royal Champagne Gold** `#D4AF37` default accent with an
**Electric Sapphire** `#38BDF8` alternative. DAY uses canvas `#F1F5F9`, white cards, `#CBD5E1`
borders and `#0F172A` text. STEALTH uses fixed `#030508` with muted Deep Sapphire `#1E3A8A` and
zero bright white (alert wake to night contrast). `AccentChoice` is user-selectable in the
MODE/settings dialog and included in backup/restore. Splash artwork and platform styles were left
compatible with the new palette. The 3.0.x UI has not yet been visually validated on device.

## Concept

The identity (introduced in 1.0.1 and unchanged in 2.0.0) is **original vector artwork**, not a recolor or reuse of the old `ic_launcher_volt.xml` asset (which was deleted). It is built around:

- **Palette:** deep black/graphite surfaces, electric blue → cyan gradients, restrained glow/reflections and crisp edges.
- **Mark:** an OBD-II connector/port silhouette framed by a radar ring/sweep with a subtle vehicle/engine diagnostic pulse cue.
- **Wordmark:** bold `VOLT` gradient lettering paired with a spaced `AUTOSCAN` descriptor and the `Scan · Monitor · Diagnose · Protect` line.
- **Variants:** full primary logo, compact standalone launcher icon (with monochrome layer), in-app brand mark and wordmark, notification glyph, splash screen.

The mark is intentionally legible at 48 dp, works as a standalone icon, and adapts to launcher masks via Android adaptive-icon foreground/background layers.

## Asset inventory

| Purpose | Source files |
| --- | --- |
| Adaptive launcher background | `app/src/main/res/drawable/ic_launcher_background.xml` |
| Adaptive launcher foreground | `app/src/main/res/drawable/ic_launcher_foreground.xml` |
| Monochrome themed icon layer (Android 13+) | `app/src/main/res/drawable/ic_launcher_monochrome.xml` |
| Adaptive icon descriptors (API 26+ packaged as `mipmap-anydpi-v21` by AGP) | `app/src/main/res/mipmap-anydpi/ic_launcher.xml`, `ic_launcher_round.xml` |
| Legacy launcher PNGs (mdpi 48, hdpi 72, xhdpi 96, xxhdpi 144, xxxhdpi 192) | `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` and `ic_launcher_round.png` |
| Primary logo (in-app/About + preview) | `app/src/main/res/drawable/ic_brand_logo.xml` |
| Wordmark | `app/src/main/res/drawable/ic_brand_wordmark.xml` |
| Compact brand mark | `app/src/main/res/drawable/ic_brand_mark.xml` |
| Notification small icon | `app/src/main/res/drawable/ic_stat_volt.xml` |
| Splash gradient background | `app/src/main/res/drawable/bg_splash.xml` |
| Splash screen | `app/src/main/java/com/volt/autoscan/SplashActivity.kt`, theme `SplashTheme` in `values/styles.xml`, manifest launcher activity |
| Animated scan mark | `app/src/main/java/com/volt/autoscan/ui/ScanRadarView.kt` (splash + ADVANCED scanning header; active only during scan/splash) |

Manifest references use `@mipmap/ic_launcher` and `@mipmap/ic_launcher_round`; the old `drawable/ic_launcher_volt.xml` resource is gone.

## Preview images

Committed under `docs/branding/` (and the README logo at `docs/assets/volt_autoscan_logo.svg` /
`docs/assets/volt_autoscan_logo.png`):

- `ic_launcher_512.png` — 512×512 primary standalone icon.
- `ic_launcher_round_512.png` — 512×512 circular preview.
- `icon_sizes_48_72_108dp_dark_light.png` — 48/72/108 dp sizes on dark and light backgrounds.
- `logo_primary_dark_light.png` — primary logo/wordmark on dark and light surfaces.
- `splash_landscape_1024x600_preview.png` — K2501 1024×600 landscape splash preview.
- `splash_portrait_phone_preview.png` — portrait phone splash preview.

Real-device 1.0.1 splash/dashboard/About dialog validation on the K2501 1024×600 head unit is recorded in [DEVICE_VALIDATION.md](DEVICE_VALIDATION.md). Branding is unchanged in 2.0.0; the 2.0.0 UI has not yet been visually validated on device.

## Splash and motion behaviour

- `SplashActivity` shows the `ScanRadarView` mark, wordmark, tagline and app descriptor over `bg_splash`; it is the launcher activity.
- `SplashTheme` uses `bg_splash` as the window background so the first frame is already branded before the Activity draws, with full-screen/transparent window settings.
- The splash dwell starts only after the first pre-draw (`OnPreDrawListener`): **1150 ms** with animations enabled, **280 ms** with system animations disabled (reduced motion), and **0 ms** on Activity recreation (so rotation/theme changes do not replay the pause).
- Navigation is single-shot and the Handler/OnPreDraw callback is cleaned up in `onDestroy`.
- `ScanRadarView` caches shaders only on `onSizeChanged`, caches the system-animation motion setting on attach/visibility/active changes (no per-frame Settings binder call), preallocates paths/paints/rects, and draws a static frame when inactive or when reduced motion is enabled.

## APK packaging verification (1.0.1; branding unchanged in 2.0.0)

After a forced clean build (`--rerun-tasks`), `app-debug.apk` was checked with `unzip -l` and `aapt2 dump badging`:

- Contains `res/mipmap-anydpi-v21/ic_launcher.xml` and `res/mipmap-anydpi-v21/ic_launcher_round.xml`.
- Contains legacy `res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}-v4/ic_launcher.png` and `ic_launcher_round.png`.
- Contains `res/drawable/ic_brand_logo.xml`, `ic_brand_mark.xml`, `ic_brand_wordmark.xml`, `ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `bg_splash.xml`, `ic_stat_volt.xml`, `ic_arrow_drop_down.xml`.
- No `ic_launcher_volt` entry remains.
- Launcher activity is `com.volt.autoscan.SplashActivity`; application label is `VOLT AutoScan`.

Note for local builds: after adding/removing `mipmap-anydpi` folders, run with `--rerun-tasks` or delete build directories so resource merging repackages the adaptive XML layers.
