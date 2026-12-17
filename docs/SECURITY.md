# Security and privacy

## Reporting a vulnerability

Report security or privacy issues privately to the repository maintainer before public disclosure. Include the affected app version, Android version/device type and reproduction steps, but do **not** attach raw backups, VINs, Bluetooth addresses, precise location data or backup passwords. Redact logs and screenshots.

## Data stored on device

VOLT AutoScan keeps all data local:

- Room database `volt_autoscan.db`: trips, active trip, refuels, DTC scans and records, health snapshots, maintenance items and alert events.
- SharedPreferences: settings, thresholds, theme/rail choice, last adapter address/name and auto-reconnect preference.
- App cache `exports/`: generated CSV/PDF reports awaiting sharing.

There are no user accounts, ads, analytics, crash-reporting SDKs, telemetry uploads, cloud sync or paid APIs. Android cloud backup and device-to-device transfer are disabled (`android:allowBackup="false"`, `android:dataExtractionRules`, `android:fullBackupContent="false"`). Uninstalling the app or clearing app storage permanently deletes local data.

The local database and preferences are not separately encrypted at rest; protection relies on Android app sandboxing and device lock/encryption. A rooted/compromised device or a user with debug/root access can read app-private data.

## Network use

- The only network request is the manual **Check for app updates** action to `https://api.github.com/repos/likith007/volt-autoscan/releases/latest`.
- `android:usesCleartextTraffic="false"` is set; there is no WebView, dynamic code loading or auto-download.
- Release tags/assets are parsed defensively. Download/action links are only opened in the system browser when they use trusted `https://github.com/likith007/volt-autoscan...` URLs. VOLT AutoScan never downloads or installs an APK itself.
- Update check failure (offline, rate-limited, 404) is handled with an error message and does not affect diagnostics.

## Exports and sharing

- CSV and PDF reports are written into the app cache `exports/` directory and shared through a non-exported `FileProvider` with a temporary URI read grant.
- Reports may contain trip history, refuel entries, DTCs, health snapshots and maintenance notes. Treat shared reports as sensitive.

## Backups: plaintext and password-encrypted

Backup files are chosen and stored by the user through the system document picker (SAF). The app does not upload backups.

### Plain JSON (legacy/default)

Plain backups remain supported for backward compatibility and merge/restore. They are **not encrypted** and contain vehicle profile/settings, trips, active trip, refuels, DTC scans/records, health, maintenance and alert events. Anyone with the file can read its contents.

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
- Backup file import is capped at 20 MB of text by the backup UI/flow; schema validation and transactional restore run only after successful decode/decryption.

### Cryptographic limitations

- Security of an encrypted backup depends on the strength of the user's password; PBKDF2-HMAC-SHA256 at 210,000 iterations slows guessing but cannot protect weak passwords.
- The implementation relies on the Android/JCA provider for PBKDF2, AES-GCM and `SecureRandom`. It has not been independently audited; JVM unit tests cover round-trip, wrong password, tamper detection, salt/IV randomness and plaintext compatibility.
- Backups do not have a per-file key or hardware-backed keystore protection; the password is the sole secret.

## Permissions

- Bluetooth Classic legacy permissions are capped at `maxSdkVersion="30"`; Android 12+ uses `BLUETOOTH_CONNECT` and declares `BLUETOOTH_SCAN` with `neverForLocation`.
- `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION` are capped at `maxSdkVersion="30"` for legacy discovery.
- `POST_NOTIFICATIONS` is optional on Android 13+; denying it keeps alerts in the in-app Alert centre.
- `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_CONNECTED_DEVICE` support the connected-device monitoring notification. `WAKE_LOCK` is declared/reserved; no app code acquires a wake lock directly.
- `INTERNET` is used only for the manual update check.

## Release signing and CI secrets

- Never commit a keystore, `*.jks`, `*.keystore`, base64 keystore blob or passwords. `.gitignore` excludes keystore files.
- `app/build.gradle.kts` accepts signing material only from environment variables: `VOLT_KEYSTORE_BASE64` (written under `app/build/signing/`, which is build output and not committed), `VOLT_KEYSTORE_PATH`, fallback `~/keystores/volt-autoscan.jks`, plus `VOLT_KEYSTORE_PASSWORD`, optional `VOLT_KEY_ALIAS` and `VOLT_KEY_PASSWORD`. If they are absent, the release APK is built unsigned.
- GitHub Actions secrets used by `.github/workflows/android-ci.yml`: `VOLT_KEYSTORE_BASE64`, `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS`, `VOLT_KEY_PASSWORD`. Workflow logs must not echo secret values.

## Known device-stack caveat (K2501)

On the tested K2501 head unit, the ROM's standard Bluetooth stack is stripped/broken and the vendor Bluetooth daemon uses `/dev/ttyS1` plus proprietary local sockets (`/dev/socket/goc_spp`, `goc_control`, `goc_data`, `ble_socket`, `ble_cmd_socket`). VOLT AutoScan only uses public Android Bluetooth APIs and intentionally does not connect to vendor-internal sockets or patch system partitions. On that head unit Bluetooth Classic pairing is blocked at the ROM level; use a phone with a working Android Bluetooth stack or fixed head-unit firmware. See `DEVICE_VALIDATION.md`.

## Dependency and supply-chain notes

The project uses pinned Gradle/AndroidX/Kotlin versions from `gradle/libs.versions.toml`/module build files and standard Android SDK components. Local verification uses the checked-in Gradle wrapper. Review dependency updates before release; Lint runs with `abortOnError = true` and reported 0 issues for 1.0.1.
