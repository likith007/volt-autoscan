# VOLT AutoScan

**Scan · Monitor · Diagnose · Protect**

Native Kotlin Android OBD-II application foundation for Bluetooth Classic ELM327 adapters. The initial implementation includes paired-device selection, RFCOMM SPP connection (secure then insecure fallback), ELM initialization, ECU response verification, Mode 01 PID bitmap discovery, live readings for common PIDs, a raw Mode 03 DTC scan, and MAF-based fuel-rate estimation with visible provenance.

## Build

Requirements: JDK 17, Android SDK Platform 35, Android Build Tools, Android Gradle Plugin-compatible Gradle 8.9, and internet access for dependency resolution.

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Install the debug APK from `app/build/outputs/apk/debug/app-debug.apk`.

## First connection

1. Install the APK on Android 10 or later.
2. Pair the Bluetooth Classic ELM327 adapter in Android Bluetooth settings.
3. Open VOLT AutoScan and grant the Bluetooth permission when requested.
4. Select the paired adapter.
5. Confirm that the status reports an ECU response.

The app uses only paired devices; it does not perform Bluetooth discovery and does not request scan permission. Unsupported PIDs are omitted rather than displayed as zero.

## Initial vehicle profile

The intended first validation vehicle is a 2011 Hyundai i20 PB 1.2 Kappa MPI (1197 cc, four-cylinder). Vehicle-specific fuel assumptions must be configured and validated against actual refuelling data. MAF fuel calculation currently uses an illustrative E10 AFR assumption in the live screen; it is not a certified fuel measurement. MAP speed-density calculation exists as a calculation component but is not yet wired into the live UI.

## Current implementation status

See [PROJECT_STATUS.md](PROJECT_STATUS.md). This is an early functional foundation, not the complete feature set in the master specification. Background monitoring, Room persistence, trip recording, PDF/CSV export, full DTC decoding, health scoring, and comprehensive UI remain outstanding. Real adapter and vehicle testing is required.

## Privacy

The app does not upload vehicle telemetry. Bluetooth access is used to communicate with the selected paired adapter.
