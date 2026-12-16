# Project status — VOLT AutoScan 1.0.0

Updated: 2026-12-17

## Current state

All seven delivery stages are implemented in source and verified locally where the environment allows:

| Area | Status |
| --- | --- |
| Multi-module Gradle project (`:app`, `:core-obd`, `:core-fuel`, `:core-data`), Gradle wrapper 8.9, minSdk 29, compile/target 35, JVM 17 | Done |
| OBD-II stack: ELM327 handshake, Bluetooth Classic SPP transport, PID catalogue (56 PIDs), bitmap discovery, monitor engine, reconnect/session manager, DTC decoding (Modes 03/07/0A/02/04) + 138-code offline catalogue, freeze frame, diagnostic operations | Done, unit-tested |
| Fuel/trip/health/lock engines: verified PID 5E → MAF → MAP speed-density → unavailable hierarchy, E0/E10/E20, VE/calibration, IDLE L/h, no accumulator smoothing, trip state machine with durable active trip and new-ignition detection, 3 s parked lock, health scoring with confidence and critical faults | Done, unit-tested |
| Local data: Room database (8 tables), DAOs, repository, CSV/PDF reports, versioned JSON backup/restore with merge preview, GitHub release JSON parser | Done, unit-tested |
| App UI: native Views + ViewBinding, custom Canvas `FuelGaugeView`/`NavIconView`, DRIVE dashboard (72dp / hero / 92dp), ENGINE live sensors, ADVANCED diagnostics + health + maintenance, HISTORY tabs (Trips/Refuels/DTC/Health/Maintenance/Data), right rail default + left switch, QUICK drawer (Refuel, Notifications, Vehicle Health, Connection, Settings, Reset Current Session), MODE dialog, NIGHT/DAY/STEALTH palettes with alert wake | Done |
| Safe-drive lockout enforced in UI, dialogs and coordinator (edits re-checked at confirm) | Done |
| Foreground monitoring service (`connectedDevice`), ongoing notification + Disconnect action, passive alert notifications, version-aware permissions | Done, not device-tested |
| Reports export/share, backup/restore document pickers, manual update check with trusted-URL browser open | Done, not device-tested |
| Unit tests | 127 passing (see below) |
| Debug and release builds, lint | Passing (see below) |
| Physical K2501 head unit, real ELM327 adapter and real vehicle validation | **Not performed — outstanding** |
| GitHub push | See “Repository and CI” below |
| Release signing | **Not configured — no keystore exists; release APK unsigned** |

## Local verification (this environment)

Environment: Termux on Android (aarch64 host), JDK 21 (toolchain targeting JVM 17), Android SDK platforms 34–37, local AAPT2 override configured outside the repository in `~/.gradle/gradle.properties`. No emulator or physical Android device was attached.

Commands run:

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
./gradlew clean assembleDebug testDebugUnitTest lintDebug assembleRelease
```

Results:
- **BUILD SUCCESSFUL** for both commands.
- Unit tests: **127 tests, 0 failures, 0 errors, 0 skipped**
  - `:core-obd` 43 (`testDebugUnitTest`)
  - `:core-fuel` 47 (`:core-fuel:test`, also wired into the root `testDebugUnitTest` alias so the checkpoint command runs it)
  - `:core-data` 17 (`testDebugUnitTest`)
  - `:app` 20 (`testDebugUnitTest`)
- Lint: `lintDebug` passes with `abortOnError = true` (0 errors; warnings only, listed below).
- Artifacts:
  - `app/build/outputs/apk/debug/app-debug.apk` — debug-signed, `com.volt.autoscan.debug`, versionName `1.0.0-debug`
  - `app/build/outputs/apk/release/app-release-unsigned.apk` — unsigned (no keystore available)
- APK contains no native `.so` libraries; pure Kotlin/Java so it runs on `armeabi-v7a` (K2501) and `arm64-v8a`/other Android ABIs.

### Lint warnings (non-blocking, not suppressed)

Remaining informational warnings are limited to: unused resources kept for palette/theme declarations, `DrawAllocation` in `NavIconView.onDraw` (Path/RectF reused; only a small `Math.toRadians` call allocates), `ChromeOsAbiSupport` (no x86_64 native code exists), and `DataExtractionRules` compatibility notes. No correctness/security lint errors remain. Intentional lint disables in `app/build.gradle.kts`: `OldTargetApi`, `GradleDependency`, `AndroidGradlePluginVersion`, `NewerVersionAvailable`, `SetTextI18n`, `Autofill`, `ClickableViewAccessibility`.

## Commit history (local `main`)

Publishing history note: the original local commits contained `.github/workflows/ci.yml`. Because the available `gh` token lacks the `workflow` scope, GitHub rejects any push containing that path, so `main` was rewritten (content-identical except the workflow file) before the first push. The complete pre-rewrite history (including CI) is preserved on the local-only branch `workflow-only` (`7f97472`). The final commit hash for this file is shown by `git log -1`.

- `c9780a7` — initial source foundation (scaffold)
- `19ebc19` — Gradle wrapper 8.9
- `5dfd9e6` — `:core-obd` + `:core-fuel` with unit tests
- `918cb4c` — `:core-data` Room storage, backup/restore, reports, update parser (also includes `:core-fuel` follow-ups)
- `2b33de3` — `:app` native UI, telemetry coordinator, service, dialogs, history, backup/reports/update flows, app unit tests
- `a4c1002` — docs, test-runner alias for `:core-fuel`, CI workflow update
- Final status commit — see `git log -1`

## Repository and CI

- Remote: `https://github.com/likith007/volt-autoscan` (public), pushed from local `main`.
- `gh` is authenticated as `likith007` with scopes `repo`, `delete_repo`, `gist`, `read:org` — **without `workflow` scope**. GitHub rejects pushes that add or modify `.github/workflows/*` without that scope.
- The finished workflow is present locally at `.github/workflows/ci.yml` (ignored via `.git/info/exclude`) and on local branch `workflow-only`; it runs `./gradlew assembleDebug testDebugUnitTest :core-fuel:test lintDebug assembleRelease` on JDK 17 with the Android SDK and uploads test reports/APKs.
- To enable CI on GitHub: run `gh auth refresh -s workflow`, then either cherry-pick/restore `.github/workflows/ci.yml` from `workflow-only` (`git checkout workflow-only -- .github/workflows/ci.yml && git commit -m "ci: add Android workflow" && git push`) or paste the file into the GitHub web UI. Until then, CI does not run on GitHub; local verification above is the authoritative result.

## Known limitations and remaining work

1. **No physical validation yet**: no K2501 head unit, no real ELM327 adapter, no vehicle ECU connection. All protocol behaviour is covered only by fake-transport JVM tests. Real adapter quirks (timing, non-standard headers, multi-ECU responses, voltage sag, RFCOMM permissions on API 29/30) must be validated on hardware.
2. **Fuel accuracy is uncalibrated** until compared against at least two full-tank refuels on the target vehicle. Default i20 profile values are sensible defaults, not measured constants.
3. **Background operation is best-effort**: foreground service can still be stopped by aggressive OEM battery managers; documented in the UI.
4. **Release signing**: no `~/keystores/volt-autoscan.jks`; release APK is unsigned. Follow `docs/SIGNING.md`.
5. **CI on GitHub**: requires `workflow` scope to add `.github/workflows/ci.yml` to the remote (see above).
6. **UI instrumentation tests** are not included; only JVM unit tests run in this environment. Manual UI checks on device remain.
7. **`WAKE_LOCK`** permission is declared but no wake lock is explicitly acquired by app code (the foreground service and notification wake behaviour rely on the platform).

## Next actions

- Refresh GitHub auth with `workflow` scope and push/verify CI workflow; otherwise add the workflow through the GitHub web UI.
- Create a release keystore per `docs/SIGNING.md` and build a signed release.
- Execute `docs/DEVICE_VALIDATION.md` on a K2501 and the 2011 Hyundai i20 (or bench ECU simulator), logging observed adapter/ECU behaviour and refining timing/commands if needed.
