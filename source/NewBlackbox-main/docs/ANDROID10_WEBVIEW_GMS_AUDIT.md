# Android 10 WebView and Google integration audit

Branch: `fix/android10-webview-gms`
Target device profile: Android 10 / EMUI 12 (Huawei)

## Confirmed source findings

### WebView

- `WebViewFactoryProxy` is not registered by `HookManager.init()`; its `getWho()` returns null and `inject()` is empty. It is therefore not an active WebView fix in the current startup path.
- The same is true of `IWebViewUpdateServiceProxy`: no registration was found in `HookManager.init()`, and its injection implementation is empty.
- `WebViewProxy` is also not registered. Its constructor hook is not a valid way to intercept Java object construction: constructors return no object, but the hook expects a returned `WebView`. Its fallback creates another `WebView`, which could recurse if the hook were ever activated.
- The WebView helper code enables universal file-URL access, mixed content, and disables Safe Browsing. Those are unsafe defaults and are not a legitimate way to restore provider compatibility.
- `WebViewFactoryProxy` fabricates `com.google.android.webview` as a fallback provider. That is incorrect on devices whose selected provider is Huawei or another OEM package.

### Google services

- `BActivityThread.createService()` and `createJobService()` special-case missing Google classes and return null. This does not repair the missing class, package classloader, or service lifecycle; it only changes the log message.
- The repository contains an embedded-GMS/microG compatibility layer and instrumentation tests. These tests use synthetic account data and do not prove successful real Google account sign-in, OAuth token issuance, Play Integrity, or Play Store licensing.
- The service-broker proxy rewrites the caller package to the host package for selected transactions. This is a compatibility workaround and must be tested against real service descriptors and callback transaction formats; it must not be described as full GMS compatibility.

### Build / CI layout

- The workflow file is located at `source/NewBlackbox-main/.github/workflows/build_and_telegram.yml`. GitHub Actions only discovers workflows under the repository-root `.github/workflows/` directory. Unless another root workflow exists, this nested workflow will not run automatically.
- The declared Android build uses JDK 21, Android platform 35 and NDK 29. A successful build alone will not establish compatibility with Android 10 / EMUI 12.

## Safe repair plan

1. Move or add the CI workflow at the repository root and remove any Telegram publication dependency from the validation workflow. Keep build artifacts as GitHub Actions artifacts.
2. Establish a clean baseline build and run the existing JVM tests before modifying runtime behavior.
3. Remove the fabricated WebView-provider fallbacks and rely on Android's selected provider. On Android 10, inspect `WebView.getCurrentWebViewPackage()` and verify the provider is installed/enabled before changing package routing.
4. Replace the invalid constructor interception with a supported initialization path, and do not weaken file-URL, mixed-content, or Safe Browsing protections.
5. Trace browser launch failures through guest package installation, `BPackageManager` resolution, `ActivityManagerCommonProxy.startActivity()`, and guest process startup. Test Chrome and a non-Chromium browser separately from embedded WebView.
6. Validate Google integration independently: package install, provider registration, account enumeration, OAuth sign-in, token request, and app-specific GMS APIs. Report Play Integrity and licensing as unsupported unless verified on-device.

## Validation status

This document records source-level findings only. No APK has been built, no Android 10 device test has been run, and no real Google sign-in has been verified.
