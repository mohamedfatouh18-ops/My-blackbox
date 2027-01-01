# Google services and privacy audit (Android 10 / BlackBox)

Date: 2027-01-01
Branch reviewed: `fix/android10-webview-gms`

## Google services: current state

The app currently has a user-supplied APK import screen in
`app/src/main/java/top/niunaijun/blackboxa/view/setting/GoogleServicesSetupActivity.kt`.
It installs four packages into virtual user 0 in this order:

1. `com.google.android.gsf.login`
2. `com.google.android.gsf`
3. `com.google.android.gms`
4. `com.android.vending`

This is only an APK import mechanism. It does not bundle Google binaries, provide system/privileged permissions, implement Google signature verification, or guarantee Play Store, account sign-in, push, billing, licensing, Play Integrity, or Play Games.

The existing `Bcore/.../gms/GmsBridge.java` is a partial compatibility bridge. It includes a custom sign-in flow and host-broker interception, but it is not a complete implementation of Google Play services APIs.

## microG feasibility

microG GmsCore is Apache-2.0 licensed and is a free reimplementation of parts of Google Play services. Its upstream documentation states that signature-spoofing support from the Android ROM/framework is a system requirement. Installing the APK alone does not provide that framework capability.

This BlackBox app runs guest packages through its own virtual package manager on an unmodified Android 10 / EMUI host. The app cannot grant itself Android framework signature-spoofing support or privileged/system permissions on the host. A correct in-container microG integration therefore requires implementing and testing the relevant virtual PackageManager/signature-spoofing behavior and the required system-service contracts; simply copying a microG APK into assets would produce a misleading, non-working bundle.

The official microG project publishes Huawei/EMUI-specific release variants as well as standard variants. Any future integration must use the appropriate upstream build and preserve its license/notices. Google Play Store and other proprietary Google APKs must not be bundled or redistributed without authorization.

## Tracker and data-collection audit

Reviewed files:
- `app/build.gradle`
- `Bcore/build.gradle`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/network_security_config.xml`
- `GmsBridge.java` and the account-manager proxy entry point

Findings in the reviewed Gradle dependency declarations:
- No Firebase Analytics / Crashlytics, AppsFlyer, Adjust, Facebook SDK, Sentry, Umeng, Bugly, or Google Analytics dependency was declared.
- No advertising-ID permission (`com.google.android.gms.permission.AD_ID`) appears in the app manifest.
- No analytics/advertising SDK was identified in the reviewed app and Bcore dependency declarations.

Privacy caveats:
- The app has network-capable dependencies and network features; network access itself is not proof of tracking.
- The app manifest allows cleartext traffic through `network_security_config.xml`; this is a transport-security weakness, not evidence of an analytics tracker. It was not changed because doing so without auditing all endpoints could break existing update/network features.
- This is a source/dependency audit, not a binary/SBOM scan of every transitive dependency, bundled JAR/AAR, or runtime network destination. Do not claim that all tracking has been ruled out until those are inspected.

## Required next engineering work

1. Add a virtual Google compatibility layer with explicit API coverage, rather than treating APK installation as a complete setup.
2. Implement a virtual signature-spoofing/PackageManager compatibility mechanism only after defining and testing the exact microG permission and signature-query contract. Never spoof unrelated packages or host Android package signatures.
3. Add a setup diagnostic that reports missing virtual packages, service bindings, permissions, and signature support separately.
4. Produce a dependency/SBOM report and inspect bundled JAR/AAR contents plus runtime network destinations before declaring the app tracker-free.
5. Keep user data, account credentials, and tokens out of diagnostic logs.
