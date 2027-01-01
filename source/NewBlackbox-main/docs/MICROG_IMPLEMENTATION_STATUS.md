# microG integration status and staged implementation

## Implemented in this change

- Added a pure Kotlin APK metadata validation primitive for upstream GmsCore (com.google.android.gms) and a companion store (com.android.vending).
- Validation rejects package-name mismatch, an APK whose minSdk exceeds the runtime, missing signer metadata, and any signer not present in a caller-supplied trusted SHA-256 fingerprint set.
- Added JVM unit tests for acceptance and rejection paths.

## Trust boundary

The validator intentionally does not embed certificate fingerprints. A fingerprint must come from a separately verified and maintained official upstream release manifest. Passing a fingerprint copied from an untrusted APK or arbitrary page defeats the trust check. Until a trustworthy manifest is wired into the UI, the installer must fail closed and must not claim an artifact is verified.

The UI must extract current signer certificate bytes using PackageInfo.signingInfo.apkContentsSigners on API 28+, and the legacy signatures field only where applicable, then pass them to this validator. The existing Google Services setup activity is not changed by this commit.

## Not implemented or claimed

- No APK is bundled, mirrored, downloaded, or installed by this change.
- No microG package is installed by this change.
- No guest signature spoofing is implemented.
- No Huawei special service bridge is implemented.
- No account, GSF, FCM, location, Play Store, Play Integrity, or licensing functionality is claimed.
- The embedded GmsBridge remains separate.

## Next stages

1. Add a microG import screen that validates archive signing metadata against a maintained upstream trust source and distinguishes generic and Huawei artifacts.
2. Install accepted artifacts only through the virtual package manager and verify guest metadata, component/provider resolution and persistence.
3. Implement a narrowly allowlisted Android 10 guest signature-spoofing contract only after mapping all signature observation APIs and signing-lineage behavior. Never change host PackageManager results.
4. Test microG self-check, account registration, token callbacks, GSF, FCM delivery and location independently on the target EMUI build.
