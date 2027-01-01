# Virtual Permission Isolation Audit

## Scope

This audit reviews the current Android 10 guest permission path in:

- `IPackageManagerProxy`
- `IPermissionManagerProxy`
- `IAppOpsManagerProxy`
- `BPackageSettings` and `BPackageUserState`

It is a source-level audit. It does not claim that runtime permissions or AppOps are isolated on a device.

## Findings

### 1. Per-virtual-user permission storage added; permission flags remain absent

`BPackageUserState` still persists only installed, stopped, and hidden flags. A separate versioned `BVirtualPermissionStore` now stores explicit grants in an `AtomicFile` per virtual user, without changing the legacy `BPackageSettings` Parcel layout. It validates package/permission names and treats missing or corrupt state as no grants. Permission flags and AppOps modes are not yet stored.

### 2. PackageManager permission checks can be redirected to the host

In `IPackageManagerProxy`, strict mode now routes installed guest `checkPermission` and `checkSelfPermission` calls to `BPackageManagerService.checkVirtualPermission`, which checks the guest manifest's requested-permission list and the per-user store. Compatibility mode retains the previous host-backed behavior. The strict path currently fails closed and does not yet provide a complete guest permission-request/consent UI.

### 3. ActivityManager permission checks had a separate permissive path

The ActivityManager `checkPermission` hook now detects calls from an initialized guest process in strict mode and routes them through `BPackageManagerService.checkVirtualPermission` before the legacy special-case grants and host UID rewrite. This closes that specific alternate check path at source level. It does not virtualize all permission-related ActivityManager methods or prove that every caller is correctly identified.

### 4. PermissionManager checks also use host identity

`IPermissionManagerProxy.CheckPermissionHook` now routes installed guest package checks to the same virtual store when strict mode is enabled; compatibility mode retains the prior host-backed path. The `checkUidPermission` path now checks the current guest package when the requested UID exactly matches the virtual UID exposed by the guest process; other UIDs continue through the underlying service. This is a narrow source-level mapping and still needs runtime verification against Android 10 Binder call identities. The existing `FAKE_PACKAGE_SIGNATURE` special case is separately scoped, but it is not a general virtual permission implementation.

### 5. Broad special-case grants bypass normal permission state

Compatibility mode still returns GRANTED for broad audio, storage/media, and notification/Xiaomi permission categories without consulting a per-guest grant record. These legacy special cases are no longer used for installed guest packages in strict mode, where the virtual store is authoritative.

### 6. AppOps is not isolated

`IAppOpsManagerProxy.invoke` returns permissive default values for method names beginning with check, note, or start. Several explicit hooks also return MODE_ALLOWED for operations such as checkOperation, noteOperation, startOp, and checkPackage. These paths do not maintain per-guest AppOps state and can make operations appear allowed independently of Android's host AppOps decision.

### 7. Runtime permission requests are not virtualized

The `RequestPermissions` hook still logs and forwards the request. Local service methods for explicit virtual grant/revoke now exist, but they are not yet connected to a guest-facing permission request UI or a controlled host-consent bridge. A host permission dialog or host package state must not be mistaken for a guest permission decision.

## Safe implementation sequence

1. [Partial] Persist explicit grants in a versioned store keyed by virtual user ID and guest package. Permission flags are not implemented.
2. [Partial] Check methods validate the guest manifest. The local grant method now accepts only permissions classified by the host Android PackageManager as `PROTECTION_DANGEROUS`; unknown, normal, signature, privileged, and other special permissions fail closed. This classification does not request or grant any host permission, and it is not a guest consent UI.
3. [Partial] Strict-mode checks, local grant, revoke and lifecycle cleanup methods exist. Binder-facing grant/revoke, flags, and request UX remain to be implemented.
4. Define an explicit, narrow bridge for permissions that genuinely require host consent. A host grant must be represented as a bridge capability, not as a general guest grant.
5. Virtualize AppOps per guest package/virtual UID, or explicitly deny unsupported operations in strict mode. Never use a blanket MODE_ALLOWED fallback as an isolation policy.
6. Preserve Android 10 runtime permission request UX through a controlled host consent flow, then record the resulting capability in the virtual permission store.
7. Add tests for cross-user isolation, undeclared permissions, denied permissions, revocation, host-only grants, and AppOps mode mapping before enabling strict mode by default.

## Current status

- A per-user grant store and strict-mode check routing are implemented at source level; no successful build or runtime validation is claimed.
- Guest permission request UI and result callback routing, Binder grant/revoke/flags, and AppOps isolation remain incomplete. Android 10's exact permission request intent/result contract is now identified, and `BaseInstrumentationDelegate.execStartActivity` is the candidate interception point; no interception has yet been implemented.
- The local grant method is restricted to Android dangerous runtime permissions, but it is not yet reachable through a guest-facing consent flow. Classification currently reads platform permission metadata from the host PackageManager; it does not bridge host grants into guest grants.
- Strict isolation must remain opt-in until these paths are implemented and device-tested.
- This document does not claim full Android OS isolation; the host OS remains responsible for kernel and hardware services.

## Persistence and migration risk

The current package settings file is a positional Android `Parcel` stream. `BPackageSettings` writes its package, app ID, install options, then a count and map of per-user `BPackageUserState` values. Each user state currently writes exactly three bytes (installed, stopped, hidden). Appending fields directly without a versioned migration strategy can make existing package settings unreadable or misaligned.

For this reason, the first implementation should not silently change the existing parcel layout. A separate versioned permission-state file (keyed by package and virtual user) or a backward-compatible, explicitly versioned settings format should be evaluated. The implementation must handle corrupt or absent permission state as denied in strict mode, never as granted.

## Additional AppOps risks confirmed in source

The current AppOps proxy has broad permissive behavior beyond a simple package-name rewrite:

- The generic `invoke` path returns default values for every method whose name starts with `check`, `note`, or `start`.
- Its integer default is `AppOpsManager.MODE_ALLOWED`.
- Explicit hooks for `checkPackage`, `checkOperation`, `checkOperationForDevice`, `noteProxyOperation`, `noteOperation`, `checkOpNoThrow`, `startOp`, and `startOpNoThrow` also return allowed.
- The generic exception handler can convert a `SecurityException` into an allowed default.

These behaviors can bypass host AppOps enforcement and do not represent a virtual per-guest AppOps ledger. They must be reviewed as a separate security-sensitive change; changing all methods to denied without method-specific return semantics could also break guest apps or framework calls.


### 8. The current instrumentation layer does not provide a guest permission callback

Android 10 AOSP source confirms that `Activity.requestPermissions(String[], int)` does not call `IActivityManager.requestPermissions`. It builds an intent using `PackageManager.buildRequestPermissionsIntent`, with action `android.content.pm.action.REQUEST_PERMISSIONS`, places the names in `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES`, targets the Permission Controller package, and starts it through `startActivityForResult` using the internal `@android:requestPermissions:` result channel. When the result returns, `Activity` reads `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES` and `android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS` and calls `onRequestPermissionsResult`.

In this repository, `BaseInstrumentationDelegate` already overrides the `execStartActivity` overloads that receive the calling `Activity` and intent, and `AppInstrumentation` installs that delegate. Those overloads currently only run the guest-script intent gate and then forward to the base instrumentation. This gives a much better candidate interception point than the existing `IPackageManagerProxy.RequestPermissions` hook: detect the exact Android 10 permission-controller action before forwarding, while preserving the original Activity's start-for-result request code and framework result channel. The current `RequestPermissions` PackageManager hook remains unrelated and simply forwards its service call.

The Bcore manifest has no dedicated guest permission request activity today. The existing `ProxyActivity` is a guest activity trampoline, not a permission consent screen. A safe implementation still needs to prove how an internal consent UI can be launched through the virtual activity manager and how its result Intent reaches the original guest Activity. It must preserve Android's expected result extra names and cancellation semantics, and must not accidentally launch the host Permission Controller.

Do not add a dialog directly inside the PackageManager hook. The next implementation should be built around the confirmed `execStartActivity` interception point and the Android 10 intent/result contract, after validating the repository's proxy-activity result routing.


### 9. Activity result routing audit: internal consent UI cannot use the ordinary proxy trampoline

A follow-up source trace inspected `BActivityManagerService.startActivityAms`, `ActivityStack.startActivityLocked`, `ActivityStack.startActivityInSourceTask`, `ActivityStack.realStartActivityLocked`, `ActivityRecord`, and `ProxyActivity`.

The current routing behavior is important:

- `BActivityManagerService.startActivityAms` forwards `resultTo`, `resultWho`, and `requestCode` into `ActivityStack.startActivityLocked`.
- `ActivityStack.startActivityLocked` resolves `resultTo` to a source `ActivityRecord`. If no matching record exists for that virtual user, it deliberately clears `resultTo`.
- When the launch stays in the source task, `startActivityInSourceTask` calls `realStartActivityLocked` and forwards `resultTo`, `resultWho`, and `requestCode` to the Android activity manager. This is the existing path that can preserve an activity result.
- When the launch goes through `startActivityInNewTaskLocked`, it creates a shadow intent and calls the host context's `startActivity`. That path does not forward `resultWho` or `requestCode` and cannot be used as an assumed result-preserving consent launch.
- `ActivityRecord` stores `resultTo`, but the inspected class alone does not implement a result callback.
- `ProxyActivity` immediately finishes and starts its target with ordinary `startActivity`; it is a launch trampoline, not a result relay, and must not be repurposed as the permission consent activity without additional result handling.

Consequently, the consent implementation must be launched through a verified same-task virtual activity path with the original guest activity token as `resultTo`, and it must be confirmed that the Android framework's internal `@android:requestPermissions:` result channel is preserved end-to-end. A new-task launch or a plain `ProxyActivity` trampoline is not acceptable. Before coding the UI, the implementation must also establish a safe internal component-resolution route for a Bcore-owned consent activity that does not expose that component as an ordinary guest-installed package or fall back to the host Permission Controller.

This source trace narrows the integration design; it does not yet implement or prove the result callback. No runtime test has been performed.


### 10. AppOps strict-mode enforcement remains a separate blocker

The current `IAppOpsManagerProxy` implementation was re-read against the strict-isolation policy and the guest process identity APIs.

Confirmed behavior in the current source:

- `invoke` short-circuits every method whose name starts with `check`, `note`, or `start` before attribution repair or the underlying AppOps service is called.
- The generic integer return helper returns `AppOpsManager.MODE_ALLOWED`; boolean methods return `true`. This affects methods beyond the explicit hook list.
- The generic `SecurityException` handler also returns the same permissive default, converting a failed host check into an apparent success.
- Explicit hooks independently return `MODE_ALLOWED` for `noteProxyOperation`, `checkPackage`, `checkOperation`, `checkOperationForDevice`, `noteOperation`, `checkOpNoThrow`, `startOp`, and `startOpNoThrow`.
- `noteOp` and `noteOpNoThrow` add another special-case audio allow path.
- None of these branches consults `VirtualizationPolicy.isStrictIsolationEnabled()`, `BActivityThread` guest identity, or `BPackageManagerService.checkVirtualPermission`.

A safe correction cannot simply change every integer result to `MODE_IGNORED`: AppOps methods have different contracts, including void validation methods, boolean queries, structured return values on newer Android releases, and operation-finish calls. A blanket change can also break normal host-side calls because this proxy is installed into the host process's cached AppOps service.

Required implementation constraints:

1. Scope any guest policy to a positively identified initialized guest process and strict mode; preserve host-side behavior outside that scope.
2. For each AppOps method, identify its exact Android 10 signature and return contract before changing it. In particular, `checkPackage` is a validation operation, not a mode query, and cannot safely be represented by a generic integer default.
3. Map operation codes to their associated permission only where Android 10 provides a reliable mapping, then check the guest package and virtual user against the virtual permission store. Operations with no safe mapping must fail closed in strict mode.
4. Do not convert host `SecurityException` into success for guest operations.
5. Add tests covering guest vs host callers, allowed vs denied virtual grants, invalid package/UID pairs, check/note/start/finish semantics, and API-level return types before enabling strict isolation by default.

No AppOps behavior was changed in this commit because the current generic interception does not provide enough method-specific caller and return-contract guarantees to safely patch it as a one-line default change.
