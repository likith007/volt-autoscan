# Security and privacy

## Reporting a vulnerability

Report security or privacy issues privately to the repository maintainer before public disclosure. Include the affected app version, Android version/device type and reproduction steps, but do **not** attach raw backups, VINs, Bluetooth addresses, precise location data or backup passwords. Redact logs and screenshots.

## Data stored on device

VOLT AutoScan keeps all data local:

- Room database `volt_autoscan.db` (schema v6): vehicles (incl. optional catalogue identity, fuel kind, optional verified redline/coolant-warning/coolant-critical limits and an optional local Garage photo URI), active vehicle/app state, trips (incl. `tripStatus` for crash-recovered `INTERRUPTED` trips), per-vehicle active trips, refuels, DTC scans and records, health snapshots, maintenance items, alert events, per-vehicle custom PID definitions (`custom_pids`) and local `catalogue_cache` (validated catalogue JSON and recent stable entry IDs). Vehicle-scoped rows carry `vehicleId`; queries and flows are filtered to the active vehicle. A schema v1 database migrates in place through v1→v2→v3→v4→v5→v6 with all existing rows preserved and mapped to the seeded default vehicle. `catalogue_cache` is local cache only and is not required in backups.
- SharedPreferences: settings, per-vehicle assumptions/verified limits cache, theme/accent/economy-scale/Demo Mode state, alert-chime preference, last adapter address/name and auto-reconnect preference, plus the last selected adapter target (transport kind, BLE profile id, Wi-Fi host/port/timeout, USB device name/VID/PID/chipset/baud). Adapter target fields are **excluded from backup files** so restoring a backup never changes the device's connection target; backup restore preserves the current target. Demo Mode is device-local and never persisted to Room.
- App cache `exports/`: generated CSV/PDF reports awaiting sharing.

There are no user accounts, ads, analytics, crash-reporting SDKs, telemetry uploads, cloud sync or paid APIs. Android cloud backup and device-to-device transfer are disabled (`android:allowBackup="false"`, `android:dataExtractionRules`, `android:fullBackupContent="false"`). Uninstalling the app or clearing app storage permanently deletes local data.

The local database and preferences are not separately encrypted at rest; protection relies on Android app sandboxing and device lock/encryption. A rooted/compromised device or a user with debug/root access can read app-private data.

## Network use

- On-device vehicle communication over Wi-Fi uses a **TCP socket only** to a user-entered local/private adapter endpoint (numeric private/loopback/link-local IPv4/IPv6 literal or `localhost`; port 1–65535; timeout 500–30 000 ms). Public/broadcast/multicast addresses and hostnames are rejected, no subnet/port scanning is performed, and no UDP is implemented. The app sends ELM327 text commands only after the user explicitly connects.
- On Android, the socket is bound per-socket to an available Wi-Fi network when Wi-Fi is not the active default network, so an adapter network without internet works without changing process-wide routing. This uses `ACCESS_NETWORK_STATE` to read network capabilities and `INTERNET` for the socket; `CHANGE_NETWORK_STATE` is not requested.
- The only external/internet requests are the manual **Check for app updates** action to
  `https://api.github.com/repos/likith007/volt-autoscan/releases/latest` and an explicit,
  user-triggered **catalogue update** refresh when the user configures an `https://` provider URL.
  Catalogue refresh requires HTTPS (no local/cleartext endpoints), caps payloads at 2 MB, validates
  schema/provenance/unique IDs before caching locally in Room, and leaves the bundled offline
  catalogue untouched on any failure. No background catalogue fetch or account is involved.
- `android:usesCleartextTraffic="false"` is set; there is no WebView, dynamic code loading or auto-download. Local ELM327 TCP adapter traffic is a plain local socket protocol by nature and is not sent to the internet.
- Release tags/assets are parsed defensively. Download/action links are only opened in the system browser when they use trusted `https://github.com/likith007/volt-autoscan...` URLs. VOLT AutoScan never downloads or installs an APK itself.
- Update check failure (offline, rate-limited, 404) is handled with an error message and does not affect diagnostics.

## Exports and sharing

- CSV and PDF reports are written into the app cache `exports/` directory and shared through a non-exported `FileProvider` with a temporary URI read grant.
- Reports may contain trip history, refuel entries, DTCs, health snapshots and maintenance notes. Treat shared reports as sensitive.

## Backups: plaintext and password-encrypted

Backup files are chosen and stored by the user through the system document picker (SAF). The app does not upload backups.

### Plain JSON (legacy/default)

Plain backups remain supported for backward compatibility and merge/restore. They are **not encrypted** and contain all vehicles' profiles/settings plus per-vehicle trips, active trips, refuels, DTC scans/records, health, maintenance and alert events. Anyone with the file can read its contents. Adapter connection target fields (Bluetooth/BLE address, Wi-Fi host/port, USB device identifiers) are deliberately excluded from backup files and restore preserves the current target. Backup schema 2 stores `vehicles` and each row's `vehicleId`, with additive optional fields (catalogue identity, fuel kind, custom PIDs, accent choice, verified RPM/coolant limits, local photo URI and economy scale max); schema 1 files remain readable and merge into the active vehicle with legacy full-settings semantics, while schema 2 restores apply only global settings (theme, accent choice and related global preferences; legacy rail-side/dashboard-style keys may still be parsed for compatibility but have no 4.0 UI) and preserve existing vehicle profiles. An optional local Garage photo is referenced only by a local persistable URI; the photo file itself is not copied into backups.

### Optional password encryption

When the user chooses encrypted backup, the existing versioned `BackupCodec` JSON document is encrypted into an envelope:

| Property | Value |
| --- | --- |
| Format marker | `volt-autoscan-backup-encrypted` |
| Envelope version | `1` (newer versions are rejected with an update message) |
| KDF | `PBKDF2WithHmacSHA256` |
| Iterations | default `210,000`; accepted range `10,000..2,000,000` |
| Salt | 16 random bytes per file (`SecureRandom`) |
| Cipher | `AES-256-GCM` |
| Nonce/IV | 12 random bytes per file |
| Auth tag | 128 bits (16 bytes appended to ciphertext) |
| AAD | Canonical envelope header fields (version, KDF, iterations, salt, IV) |
| Password rules | Minimum 8 characters for new encrypted backups; no maximum enforced in validation beyond UI limits |
| Base64 | Standard `java.util.Base64` encoding for salt, IV and ciphertext+tag |

- Every encryption uses a fresh random salt and IV; reusing the same password produces a different ciphertext.
- The envelope header (KDF, iteration count, salt, IV, version) is authenticated as GCM additional data, so header tampering fails authentication just like ciphertext tampering.
- Decryption rejects malformed JSON, missing/unsupported format or version, invalid iteration ranges, malformed lengths and failed authentication. A wrong password or modified/corrupted file produces `"Incorrect password, or the encrypted backup file is corrupted or was modified."` and no local data is changed.
- The backup password is entered at export/import time, used only in memory for key derivation and never stored in preferences, the database or backup files. It cannot be recovered if forgotten.
- Plaintext backup restore ignores any password; encrypted backups cannot be restored without the password.
- Backup file import is capped at 20 MB of text (`BackupTextReader.MAX_BACKUP_CHARS = 20_000_000`) before decoding; schema validation and transactional restore run only after successful decode/decryption.

### Cryptographic limitations

- Security of an encrypted backup depends on the strength of the user's password; PBKDF2-HMAC-SHA256 at 210,000 iterations slows guessing but cannot protect weak passwords.
- The implementation relies on the Android/JCA provider for PBKDF2, AES-GCM and `SecureRandom`. It has not been independently audited; JVM unit tests cover round-trip, wrong password, tamper detection, salt/IV randomness and plaintext compatibility.
- Backups do not have a per-file key or hardware-backed keystore protection; the password is the sole secret.

## Permissions and adapter connection safety

- Bluetooth Classic legacy permissions are capped at `maxSdkVersion="30"`; Android 12+ uses `BLUETOOTH_CONNECT` and declares `BLUETOOTH_SCAN` with `neverForLocation`. `BLUETOOTH_SCAN` is used only for the user-initiated, bounded (12 s) BLE scan; BLE devices are never auto-connected and device names/manufacturer strings are never used to identify adapter type or genuine hardware.
- `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` are capped at `maxSdkVersion="30"` for legacy nearby discovery/scanning on Android 10–11.
- `ACCESS_NETWORK_STATE` is used to inspect Wi-Fi transport capabilities so a single TCP socket can be bound to Wi-Fi when needed; no process-wide routing is changed.
- USB host support uses no manifest permission beyond the optional feature; Android grants USB access per device via the system permission dialog. The request uses a package-scoped `PendingIntent`/receiver and a 60 s timeout; callbacks verify actual `UsbManager.hasPermission` state before opening. Only recognised CDC ACM/FTDI/CP210x/CH340/CH341 descriptors are opened; unknown USB devices are labelled `UNSUPPORTED` and never receive data. Required interfaces are claimed with force-detach from kernel drivers and released on close/detach. No root is required and no native `.so` libraries are bundled.
- Adapter initialisation treats all identity strings (`ATI`, `STI`, `STDI`, Bluetooth/USB names) as untrusted reported text, not proof of genuine hardware. A session only reports ECU/protocol success after a valid `41 00` bitmap reply; socket/GATT/USB/pairing success alone is never treated as ECU success. `ATDPN` protocol codes are validated, and detected-but-unimplemented protocols are reported as unsupported rather than claimed.
- `POST_NOTIFICATIONS` is optional on Android 13+; denying it keeps alerts in the in-app Alert centre.
- `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_CONNECTED_DEVICE` support the connected-device monitoring notification. `WAKE_LOCK` is declared/reserved; no app code acquires a wake lock directly.
- `INTERNET` is used for local Wi-Fi TCP adapter sockets and the manual update check.
- Bluetooth, BLE, Wi-Fi and USB host features are all declared `required="false"` so devices without one radio (for example a Wi-Fi/USB-only head unit) can still install the app.

## Release signing and CI secrets

- Never commit a keystore, `*.jks`, `*.keystore`, base64 keystore blob or passwords. `.gitignore` excludes keystore files.
- `app/build.gradle.kts` accepts signing material only from environment variables: `VOLT_KEYSTORE_BASE64` (written under `app/build/signing/`, which is build output and not committed), `VOLT_KEYSTORE_PATH`, fallback `~/keystores/volt-autoscan.jks`, plus `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` and `VOLT_KEY_PASSWORD`. If they are absent, the release APK is built unsigned. The 2.0.0 release APK was signed locally with a user-confirmed external keystore (path/credentials not stored in the repository).
- GitHub Actions secrets used by `.github/workflows/android-ci.yml`: `VOLT_KEYSTORE_BASE64`, `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`. Workflow logs must not echo secret values.

## Known device-stack caveat (K2501)

On the tested K2501 head unit, the ROM's standard Bluetooth stack is stripped/broken and the vendor Bluetooth daemon uses `/dev/ttyS1` plus proprietary local sockets (`/dev/socket/goc_spp`, `goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`). VOLT AutoScan only uses public Android Bluetooth APIs and intentionally does not connect to vendor-internal sockets or patch system partitions. On that head unit Bluetooth Classic pairing is blocked at the ROM level; use a phone with a working Android Bluetooth stack or fixed head-unit firmware. See `DEVICE_VALIDATION.md`.

## Dependency and supply-chain notes

The project uses pinned Gradle/AndroidX/Kotlin versions from `gradle/libs.versions.toml`/module build files and standard Android SDK components. Local verification uses the checked-in Gradle wrapper. The pure-Java USB serial chipset drivers are original Kotlin code derived from public chip documentation and protocol sequences in the MIT-licensed `usb-serial-for-android` project; attribution is recorded in `THIRD_PARTY_NOTICES.md`. No third-party USB library or native library is bundled. Review dependency updates before release; Lint runs with `abortOnError = true` and reported 0 errors for 3.0.1 (9 warnings: inlined API 29 FGS constant, ChromeOS x86_64 ABI note and nested weights in `:app`; dependency/KAPT suggestions in core modules).
