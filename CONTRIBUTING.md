# Contributing

## Ground rules

- Keep OBD parsing, fuel calculations, trip accounting, backup/report formats and settings validation deterministic and covered by JVM unit tests.
- Never label estimated data as ECU-measured. Unavailable or stale data must display `--`; never zero-fill or fabricate values.
- DTC clearing is manual-only, parked-only, confirmed by the user, with the permanent-code warning intact. Never add automatic clearing.
- Preserve the safe-drive lockout: any new mutating control must be disabled when speed is unknown/stale or above 5 km/h and must re-check the lock at confirm time.
- Do not add cloud services, analytics, ads, paid APIs, or third-party SDKs without discussion.
- Do not commit keystores, passwords, local SDK paths (`local.properties`, `~/.gradle/gradle.properties`) or vehicle-identifying logs.

## Before submitting

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Add tests for new protocol decoding, malformed/missing/unsupported responses, fuel/trip/health logic and data formats. Update `CHANGELOG.md`, `PROJECT_STATUS.md`, and `docs/DEVICE_VALIDATION.md` when behaviour changes. Hardware-dependent changes must state clearly that they were not physically tested.
