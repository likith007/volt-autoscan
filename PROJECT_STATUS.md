# Project status

## Implemented in initial source drop
- Native Kotlin Android Views application, minSdk 29, targetSdk 35.
- ABI filters: armeabi-v7a and arm64-v8a.
- Paired Bluetooth Classic device selection and RFCOMM secure/insecure fallback.
- Basic ELM initialization and `0100` ECU response verification.
- Mode 01 bitmap parsing and common PID decoding (RPM, speed, coolant, MAP, IAT, MAF, load, throttle, fuel rate).
- Dashboard with explicit disconnected/unavailable states.
- MAF fuel-flow calculation and basic raw Mode 03 scan.
- MAP speed-density fuel calculation component.

## Not implemented yet
- Multi-module separation, Room persistence/migrations, background foreground service, trip state machine, refuelling, complete sensor discovery bitmaps, robust streaming parser/timeouts, full DTC/freeze-frame decoding and descriptions, health score, alert centre, PDF/CSV, backup/restore, maintenance reminders, update checker, complete responsive dashboard and test suite.

## Validation
- Source project generated in ChatGPT container.
- APK has not been built: this environment currently has no Android SDK, Gradle installation, or Android build tools.
- No physical ELM327, K2501, or vehicle test has been performed.
