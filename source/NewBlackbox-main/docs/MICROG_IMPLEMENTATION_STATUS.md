# microG integration status and staged implementation

## Implemented

- Added a Kotlin APK metadata validator for the two supported package roles: `com.google.android.gms` and `com.android.vending`.
- Validation rejects package mismatch, unknown/unsupported minSdk, missing signer metadata, and signers outside the trusted SHA-256 allowlist.
- Added JVM tests for valid metadata, package mismatch, unsupported/unknown minSdk, missing signer and untrusted signer.
- Added a settings screen that lets the user select APK files, inspect package metadata and signer certificates, and install accepted artifacts through `BlackBoxCore.installPackageAsUser(Uri, 0)` into virtual user 0.
- The installer stages and validates every selected APK before starting installation, rejects duplicate package roles, requires GMS Core before a first-time Companion Store install, installs GMS Core before Companion Store, and verifies each package through the guest package manager.
- The settings preference now describes the virtual installation workflow.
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
- CI build success does not establish that installation or runtime service behavior works on a physical device. No target-device installation test has been performed.
- No guest-only signature spoofing contract is implemented.
- No Huawei-specific service bridge is implemented.
- No account registration, GSF, FCM delivery, location, Play Store, Play Integrity or licensing functionality is claimed.
- The embedded `GmsBridge` remains separate from upstream microG.

## Next stages

1. Re-run CI after the settings-label and installer commits, and inspect the generated APK artifact.
2. Test virtual installation on Android 10 / EMUI 12, including fresh install, update, duplicate selection, rejected signer, process restart and persistence.
3. Verify guest package metadata, component/provider resolution, permissions and service startup independently; package presence alone is not runtime success.
4. Design a narrowly allowlisted guest-only signature-spoofing contract after mapping all signature observation APIs and signing-lineage behavior. Never modify host PackageManager results.
5. Test microG self-check, account registration, token callbacks, GSF, FCM delivery and location independently on the target EMUI build.
