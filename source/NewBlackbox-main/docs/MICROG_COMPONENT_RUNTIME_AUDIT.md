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

### Dynamic broadcast receivers (follow-up review)

The Android 10 ActivityManager hook contains a `registerReceiver` path, and newer API paths include `registerReceiverWithFeature`.

- Both registration hooks wrap the supplied `IIntentReceiver` with `InnerReceiverDelegate` and replace the dispatcher callback with the wrapper when the dispatcher reference is available.
- `InnerReceiverDelegate.performReceive()` unwraps a `ProxyBroadcastRecord` when present and forwards the resulting intent to the original receiver Binder.
- The `unregisterReceiver` hook currently delegates directly to the host ActivityManager. There is no explicit virtual-user ownership table or virtual unregister bookkeeping in this hook.
- The registration hooks clear the receiver permission argument before calling the host method. This means the host-side permission argument is not preserved as supplied; whether equivalent permission enforcement occurs elsewhere must be verified before treating dynamic receiver permissions as isolated.
- `InnerReceiverDelegate` stores delegates in a static map keyed by the original receiver Binder. The map is not synchronized in the inspected implementation, and the death-recipient removal is also performed without synchronization. This deserves concurrency and lifecycle tests.
- The delegate's weak reference avoids strongly retaining the original receiver, but the static map entry is removed only on Binder death; unregister and garbage-collection behavior need explicit verification.
- On Android 10, the legacy `registerReceiver` hook uses fixed argument positions (receiver index 2, permission index 4). This must be checked against the exact Android 10 framework method signature used by the target device.
- The Android 12+ `registerReceiverWithFeature` hook uses API-dependent fixed indices and applies exported/not-exported flags only on Android U. Those newer branches do not establish correctness on Android 10.

#### Dynamic receiver test gaps

1. Register two receivers from two virtual users with identical filters; verify no cross-user delivery.
2. Verify permission-protected dynamic broadcasts are denied correctly, including sender and receiver permission combinations.
3. Unregister a receiver, then send matching broadcasts and verify no further callbacks.
4. Unregister twice and verify framework-compatible behavior and no leaked delegate.
5. Destroy the registering process and verify Binder-death cleanup, then register again.
6. Exercise concurrent register/unregister/delivery to expose races in the static delegate map.
7. Verify sticky broadcasts, ordered broadcasts, result data/code, and pending-result completion.
8. Verify null receiver registrations (sticky query only) and package/feature attribution arguments on Android 10.
9. Confirm that the permission argument being cleared does not weaken the guest app's intended security boundary.

These are source-review findings and test requirements, not proof that dynamic receiver isolation is broken or working on-device.

## Follow-up review: broadcast lifecycle

A follow-up inspection of `BroadcastManager`, `ProxyBroadcastReceiver`,
`BActivityManagerService.scheduleBroadcastReceiver()`, and
`BActivityThread.scheduleReceiver()` found one concrete lifecycle issue:

- `BroadcastManager.sendBroadcast()` stored each `PendingResultData` in
  `mReceiversData` under its opaque token.
- Before the follow-up fix, `finishBroadcast()` cancelled the timeout message
  but did not remove the token from `mReceiversData`. The timeout path also
  finished the pending result without removing its map entry.
- This allowed completed or timed-out broadcast records to accumulate for the
  lifetime of the host process.

The follow-up change removes the exact tracked entry on normal completion and
on timeout. The timeout path checks object identity before removal, so a stale
timeout message cannot remove a newer record that happens to use the same key.

The manifest-receiver proxy path is still distinct from Android dynamic
`Context.registerReceiver()` / `unregisterReceiver()` calls made by guest
applications. The inspected `ActivityManagerCommonProxy` has no corresponding
dynamic receiver hooks, and `BroadcastManager` registers host proxies from
parsed manifest receiver filters. Dynamic receiver support therefore remains
unverified and must not be assumed for microG.

The receiver proxy record carries a virtual user ID, and delivery re-resolves
receivers through the virtual package manager for that user. This is a useful
user-scoping step, but it does not replace multi-user runtime tests or checks
for receiver permission/exported semantics, ordered broadcasts, and cleanup.

## Follow-up change

- Commit: `9b2aeaf52fe0ddbe701437f07af865c52b299543`
- Change: remove completed broadcast pending-result records on normal finish
  and timeout.
- Validation still required: unit tests for timeout/finish races and
  multi-user receiver delivery, followed by device testing on Android 10 /
  EMUI 12.


## Static manifest receiver virtual-user routing (follow-up review)

This section records a source-review finding; it is not a device-test result.

### Confirmed source behavior

- `BPackageSettings` stores installed state per virtual user, and
  `BPackageManagerService.installPackageAsUserLocked` calls
  `onPackageInstalled(packageName, userId)` after installing for one user.
- `BroadcastManager.onPackageInstalled` removes the existing host registrations
  for the package and registers the manifest receivers again. Its registry is
  keyed only by package name, not by virtual user ID.
- The manifest receiver registration uses a host-context `ProxyBroadcastReceiver`
  and does not attach a virtual user ID to that host registration.
- `ProxyBroadcastReceiver.onReceive` unwraps a `ProxyBroadcastRecord`; when the
  incoming host intent has no BlackBox proxy extras, `ProxyBroadcastRecord.create`
  defaults `mUserId` to 0. It then schedules the guest receiver using that ID.
- Consequently, the current static manifest-receiver bridge has no demonstrated
  way to select the virtual user that owns a package installation. A host broadcast
  can be routed as virtual user 0 even when the package is installed in another
  virtual user. Installing the same package for another user also replaces the
  package-wide host receiver registrations rather than creating a per-user route.

### Scope and next implementation requirement

This is a concrete user-routing isolation gap in the static receiver bridge, not
proof that every broadcast leaks data across users. Before changing registration,
define the intended policy for broadcasts that target one user, all users, or
system-wide actions. Then make the host receiver registration independent of
per-user delivery: resolve eligible virtual users through the package manager and
dispatch only to installed users whose receiver filters match, while preserving
Android 10 behavior and avoiding duplicate delivery. Add tests for user 0 versus
user 1, install order, uninstall of one user while another remains installed,
and broadcasts with no matching virtual installation.

Dynamic receiver registration is a separate path. The earlier observation that
the dispatcher receiver is replaced with the delegate supports host
unregistration matching the wrapped binder, but this still needs a lifecycle
test. The permission argument is currently cleared before host registration;
do not pass it through unchanged because the host permission check would evaluate
the host process identity rather than the guest identity. A guest-aware sender
permission gate remains a separate security requirement.
