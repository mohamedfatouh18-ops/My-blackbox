# Virtual microG Integration Constraints

## Scope

New Black Box must keep guest Google-compatible services inside its virtual package namespace. It must not patch EMUI, alter the host PackageManager signature policy, or silently treat host-installed Google packages as guest packages.

## Upstream microG requirements

The upstream microG GmsCore documentation states that the Android system must support signature spoofing for normal microG operation. This is normally a ROM-level capability or a supported framework/module integration, not something an ordinary APK can grant itself:

- https://github.com/microg/GmsCore/wiki/Prerequisites
- https://github.com/microg/GmsCore/wiki/Signature-Spoofing
- https://github.com/microg/GmsCore/wiki

Therefore, installing an upstream GmsCore APK into the current BlackBox virtual package installer is not, by itself, a complete microG integration. The virtual PackageManager would need to implement the required signature permission/check behavior for guest callers only, with strict separation from Android's host PackageManager. This behavior must be validated against the exact upstream microG release and Android API level before being enabled.

## Huawei distribution

The upstream release notes distinguish Huawei builds from ordinary custom-ROM builds. On Huawei stock firmware, upstream publishes dedicated `-hw.apk` GmsCore and Play Store companion artifacts. The app must direct users to the official microG release/F-Droid/AppGallery distribution and must not mirror APK binaries in this repository:

- https://github.com/microg/GmsCore/releases

## Current New Black Box state

- `GoogleServicesSetupActivity` imports user-selected APK files and attempts to install selected Google package names into virtual user 0.
- This flow does not download or bundle proprietary Google APKs.
- The existing `GmsBridge` is New Black Box's embedded Google-auth compatibility implementation. It is not upstream microG GmsCore.
- No complete guest-only signature-spoofing implementation or upstream microG integration is claimed at this point.
- The current `FAKE_PACKAGE_SIGNATURE` compatibility permission gate is not signature spoofing: in strict mode it is granted only when the matching Google component is installed for that virtual user. Virtual `getPackageInfo` still reports the APK's actual package signature; it does not synthesize Google's production signing certificate.
- In strict isolation, Google activity/service/receiver/provider resolution must stay virtual-first and must never fall through to matching host Google components when the virtual lookup misses.
- The host device's signature policy must remain untouched. Do not add root, bootloader-unlock, system-partition, or host-framework patch requirements to the normal app flow.

## Required implementation gates

1. Import the official upstream Huawei-compatible microG APK selected by the user; verify package name, SDK compatibility, APK signer certificate and version before installation.
2. Install only into the virtual PackageManager and confirm guest package visibility, component resolution, service binding, provider authorities and signature checks.
3. Implement signature spoofing only in virtual package/signature APIs and only for explicitly authorized guest package relationships. Do not spoof signatures in host APIs.
4. Keep microG's own permissions and self-check results visible. Never mark signature spoofing as supported merely because installation succeeded.
5. Keep the existing embedded auth bridge disabled or explicitly separated when virtual GmsCore is installed; avoid two competing implementations for the same guest API.
6. Test account flows, token retrieval, FCM registration/delivery, location APIs and app compatibility independently. Report unsupported capabilities rather than returning fabricated success.
7. Treat Aurora Store or microG Companion as a separate store/companion option; neither is Google Play Store and neither guarantees Play Integrity or paid-app licensing.

## Acceptance criteria

The feature is complete only when instrumentation tests prove that the guest sees the intended microG package and virtual signature behavior while host PackageManager queries remain unchanged, followed by device testing on supported Android 10 firmware. Merely displaying an "installed" status is not sufficient.
