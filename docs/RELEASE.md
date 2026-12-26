# Maintainer release procedure

## One-time signing setup

Stable APKs must use the same persistent signing key for every public release. Do not use the ephemeral GitHub Actions debug keystore for public releases.

Create a dedicated Android upload/release keystore locally and keep a secure offline backup. Never commit the keystore or its passwords.

Add these repository Actions secrets:

- `NSSC_RELEASE_KEYSTORE_BASE64`: base64-encoded keystore file.
- `NSSC_RELEASE_STORE_PASSWORD`: keystore password.
- `NSSC_RELEASE_KEY_ALIAS`: key alias.
- `NSSC_RELEASE_KEY_PASSWORD`: key password.

Example encoding command (run locally; do not paste the resulting value into an issue or chat):

```sh
base64 -w 0 nssc-release.jks
```

On macOS, use `base64 < nssc-release.jks | tr -d '\n'`.

The release workflow validates the keystore, alias and password configuration before invoking Gradle. **If the keystore is PKCS12 (the Java default on modern JDKs), `NSSC_RELEASE_KEY_PASSWORD` must be exactly the same as `NSSC_RELEASE_STORE_PASSWORD`.** PKCS12 does not support separate store and private-key passwords; using different values causes Android signing to fail with a decryption / “final block not properly padded” error. If you intentionally need different passwords, create a JKS-format keystore instead and verify it locally first.

The release workflow refuses to publish a tagged release if any signing secret is missing. Development branch builds continue to use the debug signing key.

## Publishing the next stable release

1. Confirm the full history has been rewritten and scanned for personal information and secrets.
2. Confirm the intended source commit is the default branch and CI tests pass.
3. After the release commit has been approved and merged to the default branch, create and push an annotated semantic-version tag (for example, `v1.0.1`). Do not tag an unreviewed polish or test branch.
4. The tag workflow runs unit tests, builds a release-signed APK, verifies its APK signature and required native libraries, calculates SHA-256, and creates a GitHub Release.
5. Check the release asset, confirm the signing certificate is the expected persistent certificate, and verify the published SHA-256 before announcing it.

## Pre-release validation

Before tagging a stable release, complete these checks on the exact commit being released:

- Confirm the Android unit-test job and debug/release assembly jobs pass on that commit.
- Install over the previous stable build and verify that library permission, saved settings, queue and playback position survive the upgrade.
- Test a clean install, USB permission flow, adapter discovery, pairing, reconnect and disconnect with the supported HCI adapter.
- Test SSC HiFi and UHQ playback with the target earbuds, including screen-off playback and repeated track changes. Test Standard separately before describing it as release-ready.
- Verify library browsing, folder restoration after rescan, queue reorder/removal, shuffle, FLAC playback, volume, sleep timer, notification and lock-screen controls.
- AVRCP earbud touch controls are a known limitation and must not be advertised as working unless verified with the actual earbuds.
- Check diagnostics for crashes, decoder errors, USB transport loss and unexpected wake-lock retention.

A green CI run is necessary but not sufficient: it cannot verify real USB hardware, earbuds, background restrictions or audio quality.

The first stable-key release will not install over development APKs signed with a different ephemeral debug key. Users may need to uninstall the development build first; this removes app-private settings and queue state. Once installed from the stable release, subsequent updates can install in place with the same signing key and a higher version code.
