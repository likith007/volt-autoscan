<div align="center">

  <h1>VOLT AutoScan</h1>
  <p><strong>Android OBD2 Scanner, ELM327 Diagnostics & Vehicle Health App</strong></p>
</div>

<div align="center">

  <!-- Tech Stack Badges -->
  <a href="https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white">
    <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white">
  </a>
  <a href="https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=black">
    <img alt="Android" src="https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=black">
  </a>
  <a href="https://img.shields.io/badge/OBD2_%2F_ELM327-FF6D00?style=for-the-badge">
    <img alt="OBD2 / ELM327" src="https://img.shields.io/badge/OBD2_%2F_ELM327-FF6D00?style=for-the-badge">
  </a>
  <a href="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white">
    <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white">
  </a>
  <a href="https://img.shields.io/badge/Room_DB-00897B?style=flat-square">
    <img alt="Room DB" src="https://img.shields.io/badge/Room_DB-00897B?style=flat-square">
  </a>

</div>

<!-- Overview -->
## Overview

**VOLT AutoScan** is a comprehensive Android OBD2 scanner and vehicle diagnostics app supporting ELM327 adapters via Bluetooth, BLE, and USB. The app delivers live sensor telemetry, fuel economy tracking, DTC fault analysis, and vehicle health monitoring.

### Key Features

- **Live Sensor Telemetry**: Real-time display of engine RPM, coolant temperature, throttle position, MAF, and more
- **DTC Fault Analysis**: Read and clear Diagnostic Trouble Codes with code definitions
- **Fuel Economy Tracking**: Calculate and monitor MPG/L over time
- **Vehicle Health Monitoring**: Battery voltage, voltage system status, and sensor reliability
- **Multiple Adapter Support**: Bluetooth, BLE, and USB ELM327 adapter compatibility
- **Historical Data Logging**: Store and review past driving sessions

## Tech Stack & Architecture

- **Language**: Kotlin
- **UI**: Jetpack Compose + XML layouts (hybrid approach)
- **Database**: Room for persistent vehicle data storage
- **Network**: Bluetooth/BLE APIs for ELM327 communication
- **Build System**: Gradle with Android Gradle Plugin
- **Architecture**: MVVM pattern with ViewModel and Repository

## Build & Installation

```bash
# Clone the repository
git clone https://github.com/likith007/volt-autoscan.git

# Build the debug APK
cd volt-autoscan
./gradlew assembleDebug

# Install on device
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Portfolio & Author Footer

<div align="center">

  <a href="https://github.com/likith007">
    <img src="https://img.shields.io/badge/Portfolio-likith007-0D1117?style=for-the-badge&logo=github&logoColor=white" alt="Portfolio"/>
  </a>
  <a href="https://likith007.github.io/volt-autoscan">
    <img src="https://img.shields.io/Website-https://likith007.github.io/volt-autoscan-087F5B?style=for-the-badge&logo=google-chrome&logoColor=58A6FF" alt="Website"/>
  </a>

</div>

