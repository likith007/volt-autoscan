# Security policy

Please report security issues privately to the repository maintainer before public disclosure (for example via a GitHub security advisory or a private maintainer contact). Do not include Bluetooth addresses, VINs, precise location data, backup passwords or personal trip data in public bug reports, screenshots or logs.

See [docs/SECURITY.md](docs/SECURITY.md) for the full data-handling, cryptography and reporting notes.

## Data handling summary

- VOLT AutoScan stores all vehicle data locally in a Room database and SharedPreferences. It has no accounts, analytics, ads, telemetry or cloud sync.
- Network access is limited to the user-initiated GitHub Releases update check (`https://api.github.com/repos/likith007/volt-autoscan/releases/latest`). Cleartext traffic is disabled. Update links are restricted to trusted `https://github.com/likith007/volt-autoscan` URLs and open only in the system browser; the app never downloads or installs an APK.
- Android cloud backup/device transfer is disabled in the manifest and data-extraction rules.
- Exported CSV/PDF reports are shared through a non-exported `FileProvider` with a temporary read grant.
- Backups can be saved as **plain JSON (not encrypted)** or optionally **password-encrypted** using PBKDF2-HMAC-SHA256 (default 210,000 iterations) and AES-256-GCM with fresh random salt/IV. Plaintext backups contain trip, refuel, diagnostic, health, maintenance and settings data; store them securely. Backup passwords are never stored by the app and cannot be recovered.
- Backup import validates format/schema version, parses defensively, limits files to 20 MB of text, authenticates encrypted envelopes, and applies changes transactionally; malformed, tampered or wrong-password files are rejected without modifying local data.
- Release keystores and passwords must never be committed. `.gitignore` excludes `*.jks` and `*.keystore`; CI reads signing material only from GitHub Actions secrets or local environment variables.
