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
- Virtual `getPackageInfo` signing metadata is now sourced from the parsed virtual APK record (`BPackage.mSignatures`) only; it no longer asks the host PackageManager for a same-named package and no longer accepts the app-metadata `fake-signature` override.
- Guest `checkSignatures` and `hasSigningCertificate` calls are routed through virtual package records for installed guest packages. These checks compare real APK signer bytes / SHA-256 digests; they do not impersonate Google's production certificate.
- Current limitation: the virtual `SigningDetails` parcel model retains signer signatures but not the complete signing-certificate lineage / rotation proof. Apps depending on proof-of-rotation may therefore see incomplete signing metadata. This must be fixed and tested before claiming full Android signing API compatibility.
- These source changes have not yet been validated by a successful CI build or on-device test.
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

## Device-specific blocker: Huawei EMUI 12 / Android 10

The target device family uses Huawei's stock framework. The upstream Huawei `-hw` GmsCore flavor contains a Huawei signature-differentiation integration (the `com.huawei.signature.diff` service/provider/receiver contract), which is not equivalent to Android's generic `FAKE_PACKAGE_SIGNATURE` permission. A virtual permission grant cannot create or authorize a host Huawei signature service.

A public upstream issue opened on 2026-12-09 reports an EMUI 12 / Android 10 failure for the Huawei flavor because the required Huawei permission/service authorization is unavailable. Treat this as a reported compatibility risk, not as proof that every Huawei model/build behaves identically. The target nova 7 SE must be tested directly before selecting a supported flavor.

### Required implementation direction

- Do not silently install the Huawei `-hw` flavor and report success based only on package presence.
- Keep the ordinary upstream GmsCore build and Huawei `-hw` build as distinct selectable candidates; validate each APK's package name, SDK range, signing certificate and version before virtual installation.
- For a fully virtualized path, implement the Android generic spoofing contract in the guest PackageManager only. It must be allowlisted to the official microG package identity and explicitly declared guest packages, and must never alter host PackageManager results.
- Cover every signature observation path used by Android 10 clients: legacy `GET_SIGNATURES`, signing-certificate queries, package-to-package signature checks, permission checks and self-check diagnostics. A single permission hook is not sufficient.
- Do not grant signature spoofing to arbitrary guest apps. Verify the microG signer against a pinned, maintained upstream trust source and require explicit guest-side authorization for any additional package.
- Keep Huawei's host signature service unavailable to guest apps in strict isolation unless a reviewed, narrow bridge is deliberately designed and separately approved. Such a bridge would be a host dependency and must not be described as full isolation.
- Do not use root, bootloader unlock, system partition modification, Shizuku privilege escalation, or changes to EMUI as an implicit prerequisite.

### Completion gates for the four requested integration stages

1. **Acquire and validate:** import official upstream microG artifacts selected by the user; reject unknown package IDs, unsupported SDK levels, duplicate/conflicting packages and untrusted signers.
2. **Virtual installation:** install into the selected BlackBox virtual user; verify package metadata, components, providers, services and persistence after app/container restart.
3. **Guest signature compatibility:** implement and test the generic signature-spoofing contract inside the virtual PackageManager only; verify that host PackageManager results are byte-for-byte unchanged.
4. **Service integration:** verify account registration/token callbacks, GSF compatibility, FCM registration and delivery, location APIs and app-specific Google API behavior independently. Report each capability as supported, unsupported or untested; never infer success from installation.

The existing `GoogleServicesSetupActivity` currently installs a legacy four-package Google stack (`com.google.android.gsf.login`, `com.google.android.gsf`, `com.google.android.gms`, `com.android.vending`). That flow is not a microG installer and its "all packages present" state must not be presented as microG readiness. A separate microG-aware setup flow is required before this feature can be called implemented.

### Target-device acceptance

No microG integration may be marked complete for Huawei nova 7 SE until a device run confirms the selected official build's own Self-Check, guest signature behavior, host isolation, service binding and the individual account/push/API tests. CI compilation alone cannot establish these runtime properties.

