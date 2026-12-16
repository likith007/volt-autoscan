# Security policy

Please report security issues privately to the repository maintainer before public disclosure. Do not include Bluetooth addresses, VINs, precise location data or personal trip data in public bug reports.

## Data handling

- VOLT AutoScan stores all vehicle data locally in a Room database and SharedPreferences. It has no accounts, analytics, ads or cloud sync.
- Network access is limited to the user-initiated GitHub Releases update check (`https://api.github.com/repos/likith007/volt-autoscan/releases/latest`). Update links are restricted to trusted `https://github.com/likith007/volt-autoscan` URLs and open only in the system browser; the app never downloads or installs an APK.
- Android cloud backup/device transfer is disabled in the manifest and data-extraction rules.
- Exported CSV/PDF reports are shared through a non-exported `FileProvider` with a temporary read grant.
- Backup `.json` files are **not encrypted** and contain trip, refuel, diagnostic and maintenance history plus settings. Store them securely.
- Backup import validates schema version, parses defensively, limits file size (20 MB of text) and applies changes transactionally; it rejects malformed files without modifying local data.
- Release keystores and passwords must never be committed. `.gitignore` excludes `*.jks` and `*.keystore`.
