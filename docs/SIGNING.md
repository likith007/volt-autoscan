# Signing the release APK

Release 2.0.0, 3.0.0, 3.0.1 and the 4.0.0 Royal Obsidian rebuild release-candidate APKs were signed with the
user-confirmed existing external keystore
(`POCO-DEV/VOLT/keys/volt-release.jks`, alias `volt`, certificate `CN=VOLT Launcher`, cert SHA-256
`65e87c69ed3405d46cd5636b7c1c8acad7c632887481ff0f08f98aa103d1f893`). For 3.0.0/3.0.1/4.0.0
the existing local keystore is wired through the gitignored root `keystore.properties` (or
environment variables);
the keystore and passwords are not in this repository. No keystore was generated or guessed. The
debug APK (`app/build/outputs/apk/debug/app-debug.apk`) is signed with the standard Android debug
key. Without signing configuration the release build remains unsigned
(`app/build/outputs/apk/release/app-release-unsigned.apk`).

## 1. Create the keystore (once, keep it safe)

```bash
mkdir -p ~/keystores
keytool -genkeypair -v \
  -keystore ~/keystores/volt-autoscan.jks \
  -alias volt-autoscan \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$VOLT_KEYSTORE_PASSWORD" \
  -keypass "$VOLT_KEY_PASSWORD"
```

`keytool` comes with the JDK. Back up the `.jks` file and passwords offline. If this key is lost, you cannot publish updates that install over existing installs. Never commit the keystore or passwords (`.gitignore` excludes `*.jks` and `*.keystore`).

## 2. Configure the build

`app/build.gradle.kts` reads signing material only from real, user-supplied inputs. No keystore is auto-generated. Supported configuration, in precedence order:

1. **Environment variables** — `VOLT_KEYSTORE_BASE64` (base64-encoded `.jks`, MIME decoder; requires `VOLT_KEYSTORE_PASSWORD`, written to `app/build/signing/` only), or `VOLT_KEYSTORE_PATH` (existing `.jks`, requires `VOLT_KEYSTORE_PASSWORD`), or `VOLT_KEYSTORE_PASSWORD` alone with the default `~/keystores/volt-autoscan.jks` when present.
2. **Gitignored `keystore.properties`** at the repository root — standard keys `storeFile`, `storePassword`, `keyAlias`, `keyPassword`; a relative `storeFile` is resolved against the properties file directory. `.gitignore` excludes it. Never commit it.

Environment variables take precedence over `keystore.properties`. Without any complete configuration the release build remains unsigned.

Optional variables:
- `VOLT_KEY_ALIAS` — defaults to `volt-autoscan`.
- `VOLT_KEY_PASSWORD` — defaults to `VOLT_KEYSTORE_PASSWORD` when unset/blank.

```bash
export VOLT_KEYSTORE_PASSWORD='your-store-password'
export VOLT_KEY_ALIAS='volt-autoscan'
export VOLT_KEY_PASSWORD='your-key-password'   # optional if same as store password
# Optional instead of the default ~/keystores path:
# export VOLT_KEYSTORE_PATH="$HOME/keystores/volt-autoscan.jks"
# Or supply the keystore as a secret:
# export VOLT_KEYSTORE_BASE64="$(base64 -w0 "$HOME/keystores/volt-autoscan.jks")"

./gradlew clean assembleRelease --console=plain
```

Output:
- Signed (when a complete keystore/password configuration is present): `app/build/outputs/apk/release/app-release.apk` (verify with `apksigner`).
- Without a keystore/required passwords: `app/build/outputs/apk/release/app-release-unsigned.apk` (not installable until signed).

With MIME base64, line breaks in `VOLT_KEYSTORE_BASE64` are accepted. Prefer GitHub Actions secrets or a local environment variable; do not put signing values in Gradle properties committed to the repository.

## 3. Alternatives: manual signing with `apksigner`

```bash
ANDROID_BUILD_TOOLS="$ANDROID_HOME/build-tools/36.0.0"   # adjust to installed build-tools

"$ANDROID_BUILD_TOOLS/zipalign" -f -p 4 \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

"$ANDROID_BUILD_TOOLS/apksigner" sign \
  --ks ~/keystores/volt-autoscan.jks --ks-key-alias volt-autoscan \
  --ks-pass env:VOLT_KEYSTORE_PASSWORD --key-pass env:VOLT_KEY_PASSWORD \
  --out app/build/outputs/apk/release/app-release-signed.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

"$ANDROID_BUILD_TOOLS/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/release/app-release-signed.apk
```

### Verify the debug APK

```bash
"$ANDROID_BUILD_TOOLS/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/debug/app-debug.apk
```

The 2.0.0 debug APK verifies with the standard Android debug certificate (`CN=Android Debug`); it is intended for sideloading/testing only, not store distribution.

## 4. CI / GitHub Actions

The workflow at `.github/workflows/android-ci.yml` exposes these GitHub Actions secrets to Gradle as environment variables:

| Secret | Purpose |
| --- | --- |
| `VOLT_KEYSTORE_BASE64` | Base64-encoded release keystore |
| `VOLT_KEYSTORE_PASSWORD` | Keystore password |
| `VOLT_KEY_ALIAS` | Key alias (default `volt-autoscan`) |
| `VOLT_KEY_PASSWORD` | Key password (optional, defaults to store password) |

When all required secrets are configured, CI signs the release APK and uploads it in the `apks` artifact. Without them, CI still passes and uploads `app-release-unsigned.apk`. Never echo/PIN secrets in workflow logs; uploaded artifacts should be treated as private if a signed APK is produced.

**Current limitation:** the local `gh` token lacks the `workflow` scope, so `.github/workflows/android-ci.yml` could only be kept locally (excluded via `.git/info/exclude`). Run `gh auth refresh -s workflow` and push the workflow, or add the file through the GitHub web UI, before expecting GitHub Actions to run it.

## Versioning and release checks

Bump `versionCode` and `versionName` in `app/build.gradle.kts` (`defaultConfig`) before each release and update `CHANGELOG.md`.

The in-app update checker compares the GitHub latest release `tag_name` (e.g. `v2.0.0`) against `BuildConfig.VERSION_NAME` using semantic-version comparison. Publish GitHub Releases with signed APK assets attached when distributing publicly. GitHub Release **v2.0.0** contains the release-key-signed `VOLT-AutoScan-2.0.0.apk`, `VOLT-AutoScan-2.0.0-debug.apk` and `SHA256SUMS-2.0.0.txt`. The older GitHub `v1.0.1` release remains a **pre-release** with debug-key-signed testing APKs only. Because the v1.0.1 `com.volt.autoscan` testing copy used the debug key, a production/release-key-signed 2.0.0 install requires uninstalling it first (back up data).

For final APK sizes and SHA-256 values, see [RELEASE.md](RELEASE.md).
