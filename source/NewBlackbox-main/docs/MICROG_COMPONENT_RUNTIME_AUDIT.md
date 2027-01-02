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


## Static manifest receiver routing: multi-user follow-up review (2027-01-02)

This review is based on the current `fix/android10-webview-gms` source at
`2b131edaf55a6d0ffdba1a7ef0431bd6107319dc`. It is not a device-test result.

### Confirmed targeted guest-broadcast path

- `IActivityManagerProxy.BroadcastIntent` calls
  `BActivityManagerService.sendBroadcast(intent, resolvedType, userId)`.
- When a shadow intent is returned, the hook calls
  `ProxyBroadcastRecord.saveStub(proxyIntent, intent, BActivityThread.getUserId())`
  before forwarding it to the host ActivityManager.
- Therefore, guest-originated broadcasts carry their virtual user ID in the
  proxy record. The per-user `ProxyBroadcastReceiver` checks that record and
  only the receiver bound to the matching virtual user schedules guest delivery.
- The earlier concern that these targeted guest broadcasts fan out to every
  virtual user is not supported by this call path; the user ID is explicitly
  saved by the hook.

### Confirmed package registration lifecycle

- Startup iterates each package setting's user IDs and registers only users
  whose installed state is true.
- A per-user install removes/rebuilds only that user's host registrations.
- A per-user uninstall removes that user's registrations; when the package
  record is removed, the remaining package registrations are also cleared.
- The package setting stores user states separately. The package manager removes
  the user state only after the package installer reports successful removal.
- These source paths support per-user registration bookkeeping, but do not
  establish correct runtime delivery on an Android 10 device.

### Remaining duplicate-delivery risk

- `BroadcastManager.registerPackage` currently registers one host
  `ProxyBroadcastReceiver` for every manifest intent-filter entry.
- Each proxy calls `scheduleBroadcastReceiver`, which queries all guest
  receivers matching the incoming intent for that user, rather than restricting
  delivery to the manifest receiver/filter that caused the host callback.
- If multiple registered filters for the same package and user match one host
  broadcast, multiple proxy callbacks can each schedule the same set of guest
  receivers. This is a plausible duplicate-delivery path.
- A time-window cache keyed only by intent is not a safe fix: it could suppress
  two legitimate identical broadcasts sent close together.
- Merging filters without preserving their data-matching semantics can also
  broaden host-side matching. Any optimization must preserve guest package
  manager resolution and avoid losing legitimate deliveries.

### Required next implementation and tests

1. Choose a registration design that yields one guest dispatch per intended
   receiver per broadcast while preserving all manifest filter semantics.
2. Add deterministic tests for overlapping filters, multiple receivers in one
   package, and two virtual users with the same package installed.
3. Verify targeted guest broadcasts reach only their encoded user, while
   unwrapped system broadcasts reach only installed users with matching guest
   receivers.
4. Verify install/uninstall order and that uninstalling one user's copy leaves
   another user's registrations intact.
5. Run the tests and Android 10 instrumentation on-device before claiming the
   duplicate-delivery risk is resolved.

No code-level duplicate suppression is applied in this review because the
available source does not yet provide a safe event identity that distinguishes
duplicate proxy callbacks from two legitimate identical broadcasts.

## Uninstall failure-path follow-up (2027-01-02)

A further source review of `BPackageManagerService.uninstallPackageAsUserInternal`
found an important distinction between a successful uninstall and cleanup failures:

- The package installer can report success, after which virtual-permission cleanup
  is attempted. If that persistence step fails, the method returns before package
  user state is removed and before `onPackageUninstalled` is called.
- For a non-final user, package-state removal is then attempted and rolled back
  in memory if `ps.save()` fails. In that failure path, the method again returns
  before `onPackageUninstalled`.
- As a result, the host-side manifest receiver registrations can remain present
  after the guest app's data directory has already been removed. The package
  manager's retained installed state can also still make the package appear
  eligible for receiver resolution, even though process startup may no longer
  succeed.

This is not evidence of cross-user delivery, and it does not justify blindly
unregistering the receiver: the failed persistence path intentionally retains
package metadata so cleanup can be retried. It does mean uninstall cleanup is
not fully transactional across app-data removal, permission-state persistence,
package-state persistence, and host receiver registration.

Before changing this path, define a recoverable state transition. A retry must
be able to distinguish (a) an actually installed user whose data is intact from
(b) a user whose app data was removed but whose metadata was retained after a
persistence failure. Receiver registration should follow that durable state,
not just the in-memory `installed` bit. Add fault-injection tests for permission
store save failure and package-settings save failure, and verify that a retry
either completes cleanup or restores a usable installation without duplicate
or stale host registrations.

No code change is made here: the current installer contract and rollback behavior
must be inspected before deciding which state can safely be committed or retried.

## Installer executor ordering and partial filesystem removal (2027-01-02)

Inspection of the concrete installer executors narrows the failure analysis:

- `BPackageInstallerService.uninstallPackageAsUser` runs
  `RemoveAppExecutor` first when the package is being removed for its final
  user, then runs `RemoveUserExecutor`.
- `RemoveAppExecutor` recursively deletes the shared app-code directory and
  reports failure if the directory still exists.
- `RemoveUserExecutor` recursively deletes the user's credential-encrypted,
  device-encrypted, and external data directories, then reports failure if any
  of those paths still exists.
- The executor chain stops at the first non-zero result. It does not restore
  files already deleted by an earlier executor.

This confirms that uninstall can be partially destructive even when the
installer returns failure. For a final-user uninstall, app code may already
have been removed before a user-data deletion failure is returned. For a
non-final user uninstall, user data may have been removed successfully before
a later permission-store or package-settings persistence failure in the caller.

The current code therefore cannot safely treat a failed uninstall as a fully
rolled-back operation. Nor can it safely restore the installed flag merely
because the package settings file still contains it: the underlying data or
shared code may already be gone.

### Required recovery design

A robust fix needs a durable per-package/per-user uninstall state (or an
equivalent transaction journal) written before destructive filesystem work.
Startup and receiver registration must recognize an uninstall-in-progress
state and avoid launching or registering that user until recovery completes.
Recovery should be idempotent and distinguish final-user shared-code removal
from per-user data removal. Only after filesystem cleanup, permission cleanup,
and package-state persistence have reached a consistent terminal state should
the uninstall be reported complete and manifest registrations be removed.

This design also needs explicit policy for failed final-user removal: retain a
recoverable package record and reinstall/restore code from a trusted APK, or
finish removal. The current source does not provide enough transactional
machinery to choose silently between those outcomes.

No implementation change is made in this review. Introducing a journal touches
package persistence, installer ordering, startup recovery, and broadcast
registration; a partial one-file fix could make the inconsistent state worse.
Add fault-injection tests at each executor and each persistence boundary before
shipping such a change.


## Install directory and package-settings persistence failure paths (2027-01-02)

A follow-up inspection found a separate install-success reporting gap, independent
of the uninstall journal issue:

- `FileUtils.mkdirs(File)` returns `void` and ignores the boolean result of
  `File.mkdirs()`. It also treats an already-existing path as success without
  checking that it is a directory.
- `CreateUserExecutor.exec()` calls this helper for the user's data, cache,
  files, databases, and device-encrypted directories, then unconditionally
  returns zero. A failed directory creation can therefore be reported as a
  successful user-data setup.
- `CreatePackageExecutor.exec()` similarly deletes the package app directory,
  calls the unchecked helper for the app and native-library directories, and
  unconditionally returns zero.
- `BPackageInstallerService.installPackageAsUser()` stops only when an
  executor returns non-zero. Consequently, these directory failures do not
  stop the install sequence. Later copy operations may catch some failures,
  but that is not a complete validation of every required directory (and
  installs without stored APK copying may not exercise a write into the app
  directory).
- After the installer returns zero, `BPackageManagerService.installPackageAsUserLocked()`
  sets the installed bit and calls `bPackageSettings.save()` without checking
  its boolean result. It then updates component resolution, rescans package
  settings, registers package callbacks, and returns a successful result.
  `BPackageSettings.save()` itself uses `AtomicFile` and explicitly returns
  false when the write fails.

### Consequences

The current path can report install success without proving that all required
virtual data directories exist or that the installed-user state was durably
committed. A failed package-settings write is particularly important because
the subsequent `scanPackage()` reloads persisted settings from disk; it may
load stale state or treat missing/corrupt package settings as a bad package.
The returned install result is therefore not a reliable durability signal.

### Required correction and tests

- Replace or supplement the void mkdir helper with a checked directory
  creation operation: success only if the target exists and is a directory
  after creation. Treat a pre-existing regular file at a required directory
  path as failure.
- Make `CreateUserExecutor` and `CreatePackageExecutor` return failure when
  any required directory cannot be established. Do not silently proceed after
  failed cleanup of a directory whose contents must be recreated.
- Check the result of `bPackageSettings.save()`. On failure, do not report
  install success or call package-installed callbacks. Reconcile in-memory
  package state and filesystem state explicitly; do not assume that merely
  returning an error undoes earlier directory deletion or APK copying.
- Add fault-injection tests for each required mkdir, a path occupied by a
  regular file, app-directory cleanup failure, and AtomicFile write failure.
  Assert both the returned InstallResult and the persisted package/user state.

This is a source-level finding only. No fault-injection or Android device test
has been run, and no code fix is included in this review.


## Follow-up review: package settings load and startup recovery

The package-settings persistence path was traced through `Settings`,
`BPackageSettings`, `BPackageManagerService.systemReady()`, and the install
flow. The following source-level findings are confirmed:

- `Settings` loads the UID map in its constructor, but package settings are
  reconstructed later by `scanPackage()`. The scan walks directories under
  `BEnvironment.getAppRootDir()`; each package directory is treated as the
  package-code root and its `package.conf` is unmarshalled into
  `BPackageSettings`.
- `scanPackage()` does not check whether `listFiles()` returned null before
  iterating. An unreadable or unavailable app-root directory can therefore
  cause a startup/scan exception rather than a controlled, recoverable result.
- `Settings.updatePackageLP()` calls `bPackageSettings.save()` after reading
  and reconstructing the package, but ignores the boolean result and then
  inserts the settings object into `mPackages`. A failed atomic write is not
  distinguished from a successful normalization/persistence.
- The catch path for any exception while loading a package deletes the
  package's app directory, removes its in-memory package record, kills its
  processes, and notifies monitors. This treats malformed metadata, transient
  I/O errors, and genuinely invalid package state alike. In particular, a
  temporary read failure can trigger destructive deletion of package code.
- `BPackageManagerService.systemReady()` invokes `mSettings.scanPackage()`
  before rebuilding component resolver entries. There is currently no
  uninstall/install transaction recovery phase between settings load and
  component registration.
- The normal install path calls `bPackageSettings.save()` after setting the
  user's installed bit, but ignores its boolean result. It then rebuilds
  components, calls `scanPackage(packageName)`, notifies package monitors,
  and returns the current `InstallResult`. Thus the persistence result is
  not used as a commit condition.
- The install path's follow-up `scanPackage(packageName)` reloads settings
  from disk. If that reload fails, its catch path can delete the just-created
  app directory; the caller does not receive a distinct failure from
  `scanPackage()` because the method returns void.

### Recovery and implementation requirements

1. Make package scanning return an explicit structured outcome (loaded,
   absent, corrupt, or I/O failure); do not delete package code on an
   undifferentiated exception.
2. Treat an unreadable app-root or package configuration as a recoverable
   scan error. Preserve the on-disk data until integrity checks establish that
   it is safe to quarantine or remove.
3. Make package-settings persistence a required commit step. A false result
   from `BPackageSettings.save()` must prevent install success and must not
   publish component registrations or package-installed notifications.
4. Establish a durable transaction/recovery record before destructive
   install, update, or uninstall filesystem changes. Startup must reconcile
   those records before `BroadcastManager` or component registrations can
   expose affected packages.
5. Add fault-injection tests for app-root listing failure, missing/truncated
   `package.conf`, AtomicFile write failure, failure during post-install
   rescan, and restart while an install/uninstall transaction is pending.
6. Preserve the existing multi-user package record and shared code when
   recovering a failure that affects only one virtual user.

These findings are based on source inspection. They do not establish that a
particular failure has occurred on the user's device, and no transaction
journal or runtime recovery implementation is claimed by this review.


## Startup ordering follow-up: package-change receiver can scan before readiness

A further ordering issue was confirmed in `BPackageManagerService`:

- Its constructor registers `mPackageChangedHandler` immediately for host
  `PACKAGE_ADDED` and `PACKAGE_REMOVED` broadcasts.
- That receiver calls `mSettings.scanPackage()` directly.
- The explicit `systemReady()` path also calls `scanPackage()`, then rebuilds
  component resolver entries.
- The receiver-triggered scan is not guarded by `mInstallLock` and does not
  check a package-manager readiness/recovery state.

Consequently, a host package-change broadcast can trigger package scanning
before the explicit system-ready phase, or overlap another scan/install path.
The source inspection establishes the absence of a readiness gate and shared
install-lock protection on this receiver path; it does not prove that a race
has occurred on a device.

### Required ordering change

- Introduce an explicit package-manager lifecycle state (not-ready,
  recovering, ready, failed-safe).
- Queue or defer host package-change rescans until recovery and initial scan
  complete.
- Serialize package scans with install/update/uninstall operations using one
  documented lock order; avoid calling external package APIs while holding
  broad locks unless required.
- Make repeated scan requests coalesce rather than run concurrently.
- Do not publish package components or broadcast registrations for a package
  whose durable transaction record is pending.
- Add tests for a package-change broadcast before readiness, during scan,
  during install, and during uninstall, including duplicate notifications.

The recovery journal must be processed before the package manager transitions
to ready. This remains an implementation requirement; no lifecycle gate,
journal, or concurrency fix is included in this documentation-only commit.



## Confirmed service startup order and scan/install lock interaction (2027-01-02)

The service construction and readiness sequence was traced through
`BlackBoxSystem`, `BPackageManagerService`, and
`BActivityManagerService`:

- `BlackBoxSystem.startup()` calls `BEnvironment.load()` before creating
  the service list.
- It adds `BPackageManagerService.get()` before
  `BActivityManagerService.get()`. The package-manager singleton constructor
  registers the host package-change receiver immediately.
- The service readiness loop follows that list order. Therefore
  `BPackageManagerService.systemReady()` performs the initial package scan
  and component-resolver rebuild before `BActivityManagerService.systemReady()`
  calls `BroadcastManager.startup()` to register guest manifest receivers.
- This ordering is a useful existing safeguard: guest manifest receivers are
  not initially registered by `BroadcastManager.startup()` before the first
  package-manager scan completes.
- It does not close the earlier receiver window. The host package-change
  receiver is already registered during service construction, before the
  readiness loop reaches package-manager `systemReady()`. A host package
  broadcast in that interval can still call `scanPackage()`.
- Install and uninstall entry points use `mInstallLock`; the host
  package-change receiver does not. Although `scanPackage()` synchronizes
  on `mPackages`, install/uninstall filesystem executor work can occur while
  holding `mInstallLock` but before/after their narrower `mPackages`
  synchronized sections. The receiver's scan can therefore inspect package
  directories during an install/uninstall filesystem transaction.
- `BPackageInstallerService.systemReady()` is empty. It does not provide
  recovery or a readiness barrier of its own.

### Refined implementation order

1. Preserve the current ordering in which the initial package scan completes
   before `BroadcastManager.startup()`; do not move manifest receiver
   registration earlier.
2. Add a package-manager lifecycle/readiness barrier before exposing the
   host package-change receiver to scan work. Queue/coalesce notifications
   until initial scan and any durable transaction recovery have completed.
3. Define and enforce one lock order for package scan, install, update, and
   uninstall. In particular, a scan must not inspect app directories while an
   installer transaction is mutating them.
4. Add tests that assert the actual startup sequence and exercise host package
   notifications between receiver registration and `systemReady()`, as well
   as notifications during install/uninstall.
5. Only after this barrier is in place should transaction-journal recovery be
   integrated ahead of component and manifest receiver publication.

This narrows the earlier finding: the initial manifest receiver registration
does follow the first package scan, but the host package-change receiver is
registered earlier and remains an unguarded scan entry point. These are source
ordering facts, not evidence of a reproduced runtime race. No executable code
was changed or device test performed in this review.
