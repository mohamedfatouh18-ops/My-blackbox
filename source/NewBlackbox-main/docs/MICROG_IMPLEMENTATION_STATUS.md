# microG integration status and staged implementation

## Implemented

- Added a Kotlin APK metadata validator for the two supported package roles: `com.google.android.gms` and `com.android.vending`.
- Validation rejects package mismatch, unknown/unsupported minSdk, missing signer metadata, and signers outside the trusted SHA-256 allowlist.
- Added JVM tests for valid metadata, package mismatch, unsupported/unknown minSdk, missing signer and untrusted signer.
- Added a settings screen that lets the user select APK files and inspect package, version, minSdk and signer certificate SHA-256. It does not install APKs.
- Added a trust anchor for APKs signed with the official microG F-Droid repository key and wired it into the inspection screen.

## Trust anchor scope

The configured SHA-256 signer fingerprint is:

`9BD06727E62796C0130EB6DAB39B73157451582CBD138E86C468ACC395D14165`

Source: https://microg.org/fdroid/repo/

The microG repository page describes its contents as official binaries built by the microG Team and publishes this fingerprint for manual verification of the repository signing key. The official repository index lists the same signer fingerprint for `com.google.android.gms` and `com.android.vending`.

This trust anchor is deliberately scoped to APKs signed by that official F-Droid repository key. It does not automatically trust:
- GitHub release APKs unless their signer independently matches this exact trusted key.
- Huawei `-hw` APKs or AppGallery builds unless their signer independently matches this exact trusted key.
- Forks, repackaged APKs, development previews, or APKs from other repositories.

The app currently compares the APK signer certificate fingerprint to this pinned value. It does not yet fetch or cryptographically verify the repository index at runtime, so key rotation and repository metadata freshness still require a separately maintained update process. Do not silently change the pinned value based on an APK being inspected.

## Not implemented or claimed

- No APK is bundled, mirrored or downloaded by the app.
- No microG package is installed into the virtual environment yet.
- No guest-only signature spoofing contract is implemented.
- No Huawei-specific service bridge is implemented.
- No account registration, GSF, FCM delivery, location, Play Store, Play Integrity or licensing functionality is claimed.
- The embedded `GmsBridge` remains separate from upstream microG.

## Next stages

1. Complete and verify the Android build and unit tests for the current validation screen.
2. Implement a virtual installer that installs accepted artifacts only into the BlackBox guest package manager, then verify guest package metadata, component/provider resolution and persistence.
3. Design a narrowly allowlisted guest-only signature-spoofing contract after mapping all signature observation APIs and signing-lineage behavior. Never modify host PackageManager results.
4. Test microG self-check, account registration, token callbacks, GSF, FCM delivery and location independently on the target EMUI build.
