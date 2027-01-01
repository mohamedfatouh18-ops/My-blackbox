# microG virtual component runtime audit

Date: 2027-01-01
Branch reviewed: `fix/android10-webview-gms`
Reviewed source: `BPackageManagerService`, `BActivityManagerService`, `ActiveServices`, `BroadcastManager`, `ProxyBroadcastReceiver`, `BActivityThread`, and `ActivityManagerCommonProxy.StartActivity`.

## Scope and conclusion

The virtual package manager has component metadata and intent-resolution paths for activities, services, receivers, and providers. The activity manager also has runtime launch paths for services and providers, and a proxy-broadcast path for manifest receivers.

This is meaningful infrastructure, but it is not proof that microG works end-to-end. In particular, no source-only review can establish that all microG components start correctly, that Android 10/EMUI Binder interactions behave as expected, or that registration, account, GSF, FCM, location, Play Store, or licensing flows succeed.

## Source findings

### Activities

- `BPackageManagerService` resolves explicit and implicit guest activities using the virtual component resolver.
- `ActivityManagerCommonProxy.StartActivity` routes matching guest activities through `BActivityManager.startActivityAms`.
- Embedded-Google activity routing is handled separately in the same hook. It must not be conflated with upstream microG runtime support.

### Services

- `BPackageManagerService` resolves explicit and implicit guest services from the virtual component registry.
- `BActivityManagerService.startService()` delegates to the per-user `ActiveServices` instance.
- `ActiveServices.startService()` resolves the service, starts or obtains its guest process through `BProcessManagerService.startProcessLocked()`, creates a proxy-service intent, and asks the host Context to start the proxy service on a background thread.
- `ActiveServices.bindService()` similarly resolves the guest service and starts its process before establishing the virtual connection bookkeeping.
- These paths establish an implementation route, not runtime correctness. Foreground-service restrictions, process death/rebind, binding callbacks, service permissions, and EMUI behavior still require focused tests.

### Content providers

- `BPackageManagerService` exposes provider lookup by component and authority, and queries provider metadata from the virtual resolver.
- `BActivityManagerService.acquireContentProviderClient()` starts the provider's guest process and delegates acquisition to that process's `BActivityThread`.
- `BActivityThread.acquireContentProviderClient()` asks the guest process ContentResolver to acquire a client by each declared authority, then returns the provider Binder.
- This path must be tested for authority collisions, multi-authority providers, provider process startup, caller/user isolation, Binder death, and provider permission enforcement. Metadata lookup alone does not prove a provider can be acquired safely.

### Broadcast receivers

- `BroadcastManager.startup()` registers host-side proxy receivers for the intent filters parsed from installed guest receiver declarations.
- `ProxyBroadcastReceiver.onReceive()` extracts a `ProxyBroadcastRecord` and forwards the embedded guest intent and virtual user to `scheduleBroadcastReceiver()`.
- `BActivityManagerService.scheduleBroadcastReceiver()` resolves guest receivers, creates receiver data, and schedules delivery in a guest process; it also registers pending-result tracking with `BroadcastManager`.
- `BActivityThread.scheduleReceiver()` instantiates the receiver in the guest class loader, attaches a PendingResult, calls `onReceive()`, and finishes the pending result.
- The host proxy registration map is keyed by package name, while proxy records carry a virtual user. This source structure warrants tests for multiple virtual users, duplicate filters, package reinstall/uninstall, exported/non-exported semantics, receiver permissions, ordered broadcasts, and pending-result timeout/cleanup.
- Dynamic receiver registration and unregister behavior were not established by this review and must be traced separately.

## Required tests before microG runtime claims

1. Install a test APK with one explicit and one implicit service; verify start, bind, unbind, stop, process death, and restart.
2. Install a provider test APK; verify authority resolution, client acquisition, CRUD calls, permission denial, multi-authority handling, and provider process restart.
3. Verify manifest receiver delivery for normal, explicit, package-scoped, and system-originated broadcasts; include two virtual users and verify no cross-user delivery.
4. Verify dynamic receiver registration/unregistration independently.
5. Test foreground-service startup and notification behavior on Android 10 / EMUI 12.
6. Test microG components individually only after the generic component tests pass. Record the exact APK signer, version, virtual user, logcat evidence, and outcome for each test.

## Status

- Source-level component resolution and execution routes exist for several component classes.
- Generic runtime correctness remains unverified.
- No physical-device test is claimed.
- No upstream microG service feature is claimed as working.
- No host Android service or permission is treated as a substitute for guest isolation.
