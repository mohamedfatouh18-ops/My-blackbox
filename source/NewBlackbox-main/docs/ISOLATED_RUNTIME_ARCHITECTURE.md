# New Black Box — Isolated Runtime Architecture

Status: architecture baseline and implementation plan  
Target: Huawei nova 7 SE, Android 10 / EMUI 12, ARM64, locked bootloader  
Branch: fix/android10-webview-gms

## Goal

Guest applications should resolve packages, accounts, app data, component metadata, and supported Google-compatible APIs against the BlackBox virtual environment first. They must not silently inherit the host phone's installed applications, Google accounts, package metadata, WebView provider identity, or app-private data.

This is an application-level virtualization boundary, not a second Android kernel. The host Android OS remains responsible for process creation, memory, CPU scheduling, graphics, networking, storage primitives, and system APIs that cannot safely be virtualized. The project must describe these host dependencies honestly.

## Existing source findings

1. AppSystemEnv already distinguishes virtual Google package installs from host Google routing. However, its Google package routing currently falls back to host GMS whenever the matching virtual package is absent. That is useful for compatibility but conflicts with strict isolation unless it is an explicit, visible policy.
2. HookManager installs an IAccountManagerProxy, but the proxy's presence alone does not prove every account API is virtualized. Each method, caller identity, user mapping, and callback path needs tests.
3. GmsBridge and the gms/embedded package implement a custom embedded Google authentication backend and host-broker compatibility code. This is not the same thing as shipping or running upstream microG GmsCore. Synthetic/instrumentation coverage does not prove real Google OAuth, Play Store, licensing, push messaging, or Play Integrity.
4. EmbeddedGoogleStore stores its credentials in an encrypted AndroidKeyStore-backed file. The key store itself is provided by the host Android OS; it is therefore protected host-backed storage, not an independent virtual keystore.
5. WebViewFactoryProxy, IWebViewUpdateServiceProxy, and WebViewProxy are not registered as functional providers in HookManager. The existing WebViewProxy includes invalid constructor interception and weakens WebView security settings. It must not be activated as-is.
6. AppSystemEnv includes several OEM and WebView packages in its open/system package list. These entries can expose host package routing and must be reviewed individually rather than treated as an isolated guest provider.

## Isolation contract

### Must be virtualized inside BlackBox

- Package install state, package/component queries, enabled state, and virtual user identity.
- Guest app data directories, shared preferences, databases, cache, and virtual app storage.
- Account enumeration and account/token ownership, with per-virtual-user boundaries.
- Intent, activity, service, provider, receiver, and job resolution where the framework supports interception.
- Guest-facing system properties and device/build identity where a supported virtual API is already present.
- Google-compatible package routing: a guest request must resolve to a virtual provider or return a clear unsupported result. Host fallback must be disabled in strict-isolation mode.
- Diagnostics that identify whether a request was served virtually, delegated to the host, or rejected.

### Host services that cannot be eliminated on this device

- Android process lifecycle, Binder kernel transport, CPU, RAM, GPU, display, and input.
- Network sockets and underlying connectivity.
- Native graphics/media codecs and hardware-backed facilities.
- AndroidKeyStore hardware/software implementation, unless a separate software keystore is implemented (which would have different security properties).
- Host notification presentation and selected user-approved file import/export operations.

These dependencies must be brokered deliberately. The app must not claim that guest code sees a completely independent Android OS.

## Google-compatible services strategy

1. Keep the current embedded auth backend clearly labelled as a limited compatibility implementation; do not represent it as upstream microG.
2. Evaluate upstream microG GmsCore as an optional virtual package installed per BlackBox user. Confirm its licence and distribution terms before bundling or downloading any binary.
3. Implement the required signature-compatibility behavior only inside the virtual PackageManager and permission model, scoped to the virtual user and documented package identities. Do not patch or spoof the host Android framework or host-installed packages.
4. Route GMS, GSF, Play Store, auth, and related provider/service/broadcast/package queries consistently to the virtual package set. If a required virtual package is absent, strict mode must fail closed rather than route to host GMS.
5. Test capabilities independently: install, service binding, account enumeration, OAuth sign-in, token requests, push, Play Store downloads, licensing, and Play Integrity. Unsupported or unverified capabilities must be reported as such.

No proprietary Google APKs are to be embedded or redistributed by this project without an appropriate licence.

## WebView strategy

- Discover the actual provider selected by Android 10 on the device; do not fabricate com.google.android.webview.
- Keep the host provider as a controlled engine dependency only when there is no feasible in-container provider. Hide host package identity from guest package queries.
- Establish the WebView data-directory policy before the first WebView initialization in each guest process. Android 10 supports WebView.setDataDirectorySuffix, but it must be called before WebView use and must use a stable, collision-free per-process suffix.
- Do not hook constructors. Do not disable Safe Browsing, enable universal file-URL access, or force mixed content to make a browser appear to work.
- Record provider package/version and initialization failures in local diagnostics.

## Implementation phases

### Phase 0 — baseline and audit
- Preserve the current branch and draft PR; do not merge automatically.
- Inventory every host fallback and every guest-facing system-service hook.
- Add tests for strict-vs-compatible routing decisions.
- Establish baseline build and JVM test results.

### Phase 1 — explicit isolation policy
- Add a persisted mode: Compatibility (existing host fallbacks, clearly disclosed) and Strict (no host package/account/GMS fallback).
- Default to Compatibility until strict mode passes the required tests; never silently change existing user behavior.
- Centralize routing decisions and emit structured diagnostics with reason codes.

### Phase 2 — core virtual services
- Complete and test package, account, storage, component, and process identity boundaries.
- Audit permission checks and Binder caller mapping for cross-guest leakage.
- Add negative tests proving one virtual user cannot enumerate or access another user's data.

### Phase 3 — WebView and browser boundary
- Implement provider discovery and safe per-process data isolation.
- Fix browser intent resolution separately from embedded WebView initialization.
- Add Android 10 instrumentation coverage.

### Phase 4 — virtual Google services
- Integrate a legally distributable microG build only after virtual signature and package compatibility are verified.
- Remove implicit host GMS routing in Strict mode.
- Validate real Google account behavior on the target device; report each capability separately.

### Phase 5 — performance and release validation
- Measure cold/warm app launch time, resident memory, background processes, and battery impact.
- Run regression tests on Android 10 and supported Android versions.
- Publish a debug build first; a release build requires a separately managed signing key and explicit release validation.

## Acceptance criteria

Strict mode is not considered complete until:
- guest package and account queries return only virtual state (except explicitly documented framework-owned data);
- a guest app cannot read another guest app's private files or another virtual user's data;
- Google calls never silently route to host Google packages;
- browser/WebView provider selection is deterministic and diagnostics identify the provider;
- negative isolation tests pass;
- Android 10 device tests confirm that guest apps still launch and required features work;
- host dependencies and unsupported Google capabilities are documented in the UI.

A successful compile is not evidence that these runtime criteria pass.
