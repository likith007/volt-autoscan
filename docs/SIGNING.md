# Signing the release APK

`~/keystores/volt-autoscan.jks` **does not exist** in the build environment, and no production key was generated or guessed. Debug builds are signed with the standard Android debug keystore; release builds produced here are **unsigned** (`app/build/outputs/apk/release/app-release-unsigned.apk`).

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

`keytool` comes with the JDK. Back up the `.jks` file and passwords offline. If this key is lost, you cannot publish updates that install over existing installs. Never commit the keystore or passwords (the repository `.gitignore` excludes `*.jks` and `*.keystore`).

## 2. Configure the build

`app/build.gradle.kts` reads the keystore only when **all** of these hold:

- the file `${user.home}/keystores/volt-autoscan.jks` exists;
- environment variable `VOLT_KEYSTORE_PASSWORD` is set;
- optional `VOLT_KEY_ALIAS` (default `volt-autoscan`);
- optional `VOLT_KEY_PASSWORD` (defaults to `VOLT_KEYSTORE_PASSWORD`).

```bash
export VOLT_KEYSTORE_PASSWORD='your-store-password'
export VOLT_KEY_ALIAS='volt-autoscan'
export VOLT_KEY_PASSWORD='your-key-password'   # optional if same as store password
./gradlew clean assembleRelease
```

Signed output (when the keystore is present): `app/build/outputs/apk/release/app-release.apk`.
Without the keystore: `app/build/outputs/apk/release/app-release-unsigned.apk`.

## 3. Alternatives

### Manual signing with `apksigner`

```bash
$ANDROID_HOME/build-tools/<version>/zipalign -f -p 4 \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

$ANDROID_HOME/build-tools/<version>/apksigner sign \
  --ks ~/keystores/volt-autoscan.jks --ks-key-alias volt-autoscan \
  --ks-pass env:VOLT_KEYSTORE_PASSWORD --key-pass env:VOLT_KEY_PASSWORD \
  --out app/build/outputs/apk/release/app-release-signed.apk \
  app/build/outputs/apk/release/app-release-aligned.apk

apksigner verify --verbose app/build/outputs/apk/release/app-release-signed.apk
```

### Verify the debug APK

```bash
apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is signed with the generated Android debug key (`CN=Android Debug`) and is intended for sideloading/testing only, not store distribution.

## 4. CI / GitHub Actions

Keep signing secrets out of the repository: store the base64-encoded keystore and passwords as encrypted repository secrets and decode them into `~/keystores/volt-autoscan.jks` in a release job, exporting `VOLT_KEYSTORE_PASSWORD`, `VOLT_KEY_ALIAS` and `VOLT_KEY_PASSWORD`. The checked-in workflow only runs `assembleRelease`, which yields the unsigned APK in CI unless those secrets are configured in a separate release workflow.

## Versioning

Bump `versionCode` and `versionName` in `app/build.gradle.kts` (`defaultConfig`) before each release and update `CHANGELOG.md`. The in-app update checker compares the GitHub latest release `tag_name` (e.g. `v1.0.1`) against `BuildConfig.VERSION_NAME` using semantic-version comparison; publish GitHub Releases with APK assets attached when distributing.
