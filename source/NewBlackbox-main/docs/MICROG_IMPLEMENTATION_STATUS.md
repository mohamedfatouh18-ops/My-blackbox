# microG integration status and staged implementation

## Implemented

- Added a Kotlin APK metadata validator for the two supported package roles: `com.google.android.gms` and `com.android.vending`.
- Validation rejects package mismatch, unknown/unsupported minSdk, missing signer metadata, and signers outside the trusted SHA-256 allowlist.
- Added JVM tests for valid metadata, package mismatch, unsupported/unknown minSdk, missing signer and untrusted signer.
- Added a settings screen that lets the user select APK files, inspect package metadata and signer certificates, and install accepted artifacts through `BlackBoxCore.installPackageAsUser(Uri, 0)` into virtual user 0.
- The installer stages and validates every selected APK before starting installation, rejects duplicate package roles, requires GMS Core before a first-time Companion Store install, installs GMS Core before Companion Store, and verifies each package through the guest package manager.
- The settings preference now describes the virtual installation workflow.
- Added a trust anchor for APKs signed with the official microG F-Droid repository key and wired it into the inspection screen.

## Trust anchor scope

The configured SHA-256 signer fingerprint is:

`9BD06727E62796C0130EB6DAB39B73157451582CBD138E86C468ACC395D14165`

Source: https://microg.org/fdroid/repo/

The microG repository page describes its contents as official binaries built by the microG Team and publishes this fingerprint for manual verification of the repository signing key. The official repository index lists the same signer fingerprint for `com.google.android.gms` and `com.android.vending`.

This trust anchor is deliberately scoped to APKs signed by that official F-Droid repository key. It does not automatically trust:
- GitHub release APKs unless their signer independently matches this exact trusted key.
- Huawei `-hw` APKs or AppGallery builds unless their signer independently matches this exact trusted key.
- Forks, repackaged APKs, development previews, or APKs from other repositories.

The app currently compares the APK signer certificate fingerprint to this pinned value. It does not yet fetch or cryptographically verify the repository index at runtime, so key rotation and repository metadata freshness still require a separately maintained update process. Do not silently change the pinned value based on an APK being inspected.

## Not implemented or claimed

- No APK is bundled, mirrored or downloaded by the app.
- CI build success does not establish that installation or runtime service behavior works on a physical device. No target-device installation test has been performed.
- No guest-only signature spoofing contract is implemented.
- No Huawei-specific service bridge is implemented.
- No account registration, GSF, FCM delivery, location, Play Store, Play Integrity or licensing functionality is claimed.
- The embedded `GmsBridge` remains separate from upstream microG.

## Next stages

1. Re-run CI after the settings-label and installer commits, and inspect the generated APK artifact.
2. Test virtual installation on Android 10 / EMUI 12, including fresh install, update, duplicate selection, rejected signer, process restart and persistence.
3. Verify guest package metadata, component/provider resolution, permissions and service startup independently; package presence alone is not runtime success.
4. Design a narrowly allowlisted guest-only signature-spoofing contract after mapping all signature observation APIs and signing-lineage behavior. Never modify host PackageManager results.
5. Test microG self-check, account registration, token callbacks, GSF, FCM delivery and location independently on the target EMUI build.

## Package-manager compatibility audit (2027-01-01)

A source review of the virtual package manager found the following items that must be resolved before claiming microG compatibility:

- `PackageManagerCompat.generatePackageInfo()` currently sets every entry in `requestedPermissionsFlags` to `REQUESTED_PERMISSION_GRANTED` when `GET_PERMISSIONS` is requested. This is not a reliable representation of guest runtime permission state. The runtime permission check path is separately virtualized in `BPackageManagerService.checkVirtualPermission()`, so package metadata and runtime checks can disagree. This must be corrected using the guest user's permission state and Android's permission protection levels; do not grant host permissions as a workaround.
- On Android 10, the `GET_SIGNING_CERTIFICATES` branch constructs `PackageParser.SigningDetails` with a single hard-coded scheme value and only the current guest signer array. It does not demonstrate support for signing certificate history / rotation. The proxy also has a `hasSigningCertificate` hook, but it currently checks the current signer set; signing lineage must not be claimed until explicitly represented and tested.
- `IBPackageManagerService` does not expose a `checkSignatures` AIDL method, but the guest-facing `IPackageManagerProxy` does contain hooks for both `checkSignatures` and `hasSigningCertificate`. The hooks compare current virtual APK signer certificates for guest packages and use strict-isolation rules to prevent host fallback in covered cases. This is useful existing isolation work; it is not signature spoofing and does not establish signing-lineage support. Remaining work is to test API overloads, user scoping, mixed guest/host package comparisons, and all call paths on Android 10.
- The install path parses the selected APK into the virtual package database and rebuilds component resolver entries. This supports virtual package discovery, but it does not by itself establish that all microG services, providers, receivers, foreground-service behavior, permissions, or Binder interactions work at runtime.

### Required remediation before runtime claims

1. Trace guest permission queries and update `requestedPermissionsFlags` so they reflect virtual grants for the requested user, including normal versus dangerous permissions. Add tests for granted and denied cases.
2. Test the existing `checkSignatures` and `hasSigningCertificate` proxy hooks across guest/guest and guest/host comparisons, API overloads and user scoping; trace remaining `getPackageInfo`, `getSigningInfo` and package-visibility paths through Binder hooks.
3. Represent signing history only if the parser and persisted package model retain verified lineage data. Otherwise expose only the current signer and return conservative results for history-dependent queries.
4. Add tests for providers, services, receivers, process restart and update persistence before testing microG self-check on a physical Android 10 device.

No runtime behavior or physical-device test is claimed by this audit. The findings are source-level observations only.


### Signature-permission checker scope correction (2027-01-01)

- The `IPermissionCheckerProxy` previously returned a granted result unconditionally for `android.permission.FAKE_PACKAGE_SIGNATURE`. This bypassed the guest package and virtual-user checks used by the other permission hooks.
- The checker now grants this compatibility permission only when it is executing in an initialized guest process and that exact guest package is `com.google.android.gms` installed for the active virtual user. Other guest packages are denied; host-side calls fall through to the platform implementation.
- This is permission gating only. It does not spoof signer certificates or enable Android signature spoofing. Build and runtime validation remain required.

### Guest runtime-permission consent flow gap (2027-01-01)

- The per-user permission store and `grantVirtualPermission()` / `revokeVirtualPermission()` APIs exist, and strict-mode permission checks consult the virtual store.
- An initial source review found a `RequestPermissions` hook nested under `IPackageManagerProxy`, but Android 10's AOSP `IPackageManager.aidl` does not declare a `requestPermissions` transaction. The hook therefore must not be treated as a verified interception point; it may never bind to a real Binder method.
- The actual Android 10 framework path is `Activity.requestPermissions()` -> `PackageManager.buildRequestPermissionsIntent()` -> `Intent.ACTION_REQUEST_PERMISSIONS` with `EXTRA_REQUEST_PERMISSIONS_NAMES`, targeted at the permission-controller package -> `startActivityForResult()` -> `Activity.onRequestPermissionsResult()`. In this repository, `ActivityManagerCommonProxy.StartActivity` currently contains a special permission-request path only for the test bridge plugin; the general guest request path has not been implemented.
- Therefore the presence of a permission store and correct denied-by-default checks does not yet provide a complete guest runtime-permission experience. Dangerous permissions can remain denied, or an attempted request can reach the host permission-controller path, until the intent/result flow is explicitly virtualized.
- Required next step: intercept the Android 10 `ACTION_REQUEST_PERMISSIONS` intent in the guest activity-launch path, authenticate the active guest package and virtual user from `BActivityThread` (not caller-supplied extras), validate that each requested permission is declared by that guest APK and is dangerous, and route to a host-owned consent UI. Return `EXTRA_REQUEST_PERMISSIONS_NAMES` and `EXTRA_REQUEST_PERMISSIONS_RESULTS` through the original activity-for-result result path so Android's `Activity` dispatches `onRequestPermissionsResult()`. Never forward this request to the host PermissionController or grant the host app permission as a substitute. Reject undeclared, normal, signature, privileged, special and unknown permissions from this consent path.
- Do not claim runtime permission prompts or successful guest permission grants until request, deny, callback, process-restart persistence, revoke, and user-isolation tests pass.


### Permission metadata follow-up (2027-01-01)

- `PackageManagerCompat.generatePackageInfo()` no longer marks every requested permission as granted. It reports normal permissions as install-time granted, dangerous permissions from the per-virtual-user permission store, and unknown, signature, privileged or other unsupported protection levels as denied. This is a conservative metadata result; it does not grant any permission in the Android host.
- The guest-facing `IPackageManagerProxy.GetPackageInfo` hook previously forced selected audio-related permission flags to granted after the virtual package manager had generated package metadata. That override is now limited to compatibility mode. Under strict isolation, those flags are left to the virtual permission result and cannot be upgraded by this legacy compatibility branch. The explicit bridge test-user permission override remains evaluated first.
- The separate `checkPermission` / `checkSelfPermission` compatibility paths have not been changed by this follow-up. Their strict-isolation behavior remains based on the virtual permission service; their compatibility-mode legacy behavior still requires dedicated testing.
- CI success validates compilation and the configured automated tests only. No physical-device permission prompt, audio capture, microG account flow, or Google service runtime behavior is claimed.


### Virtual permission cleanup hardening (2027-01-01)

- Per-user package uninstall now attempts permission cleanup even when the package record or installed-user state is already absent. This covers retry paths after an earlier uninstall removed package data but permission-store persistence failed.
- Whole-package uninstall now treats a failed virtual permission-store cleanup as an uninstall failure and retains shared package metadata rather than silently reporting complete cleanup.
- Virtual-user deletion keeps ownership of the full permission-store wipe in `BUserManagerService.deleteUser()`, after package cleanup and before user data directories are removed. This also removes stale grants for package names no longer present in the package database; user deletion aborts if the store cannot be cleared.
- These changes are source-level lifecycle safeguards. Persistence-failure injection and reinstall-after-uninstall runtime tests remain outstanding; no device behavior is claimed.



### Permission override and persistence review (2027-01-01)

- `GuestBridgePlugins.checkPermissionOverride()` explicitly returns no override for `android.permission.FAKE_PACKAGE_SIGNATURE`, so the test-bridge permission policy cannot short-circuit the dedicated GMS Core gate in `IPermissionCheckerProxy`. This is a source-level check, not a runtime test.
- The virtual permission store uses a shared per-user instance and synchronizes its read/write operations. Corrupt or unreadable stores deny grants. `clearUser()` invalidates the in-memory store before deletion and verifies that both the base file and AtomicFile backup are absent before reporting success.
- Important remaining durability limitation: if `revoke()` or `clearPackage()` changes the in-memory set but `persist()` fails, the current process marks the store invalid and denies further reads. However, AtomicFile failure recovery may restore the previous on-disk snapshot; after a process restart, an older grant could therefore be loaded again. The current implementation must not be described as guaranteeing durable revocation under storage-write failure.
- Required follow-up: add deterministic storage-failure tests for grant, revoke, package cleanup and user deletion; then design a durable fail-closed recovery/tombstone strategy that does not report revocation success unless the deny state survives restart. Do not weaken AtomicFile recovery or silently delete backups without a tested recovery protocol.
- `IPermissionCheckerProxy` checks the bridge override before the dedicated compatibility permission, but the bridge method explicitly excludes that permission. The guest-only GMS Core check is therefore not bypassed by this known bridge path. Other permission hooks and Android 10 overloads still require runtime coverage.


### Android 10 runtime-permission request path correction (2027-01-01)

- Cross-checked the repository hooks against AOSP Android 10 `IPackageManager.aidl` and `Activity.java` / `PackageManager.java`.
- `IPackageManager.aidl` exposes `grantRuntimePermission`, `revokeRuntimePermission`, and `shouldShowRequestPermissionRationale`, but no `requestPermissions` method. `Activity.requestPermissions()` instead builds an `ACTION_REQUEST_PERMISSIONS` intent carrying `EXTRA_REQUEST_PERMISSIONS_NAMES` and starts it for result.
- `ActivityManagerCommonProxy.StartActivity` is therefore the concrete existing interception point to investigate. It currently routes permission requests only through the optional test bridge handler; no general production guest-consent broker is present.
- The test bridge helper is not a production consent implementation: it computes fallback results using the host package's permission state and calls `onRequestPermissionsResult()` directly on whichever guest activity `GuestBridgeUi` reports as resumed. That shortcut is limited to the active test-user policy and does not preserve a general activity-for-result result token or establish safe guest package/user authorization. Do not reuse it as the production flow.
- The result must be an activity result containing the permission-name and grant-result arrays expected by Android 10 `Activity.dispatchRequestPermissionsResult()`. The original guest activity's request code/result token must be preserved by the existing BlackBox activity routing.
- This is a source-level path correction, not an implementation or runtime test. Do not remove the old hook until compatibility impact is reviewed; it is currently misleading and should be separately checked for whether it ever binds.


### Permission broker design boundary review (2027-01-01)

- `ActivityManagerCommonProxy.StartActivity` is the currently verified interception point in this codebase: it receives the guest's `ACTION_REQUEST_PERMISSIONS` intent before ordinary guest activity resolution, and the normal activity path already extracts `resultTo`, `resultWho`, and `requestCode` through `StartActivityCompat` before forwarding to `BActivityManager.startActivityAms()`.
- `StartActivityCompat` exposes the original result token and request code, but this alone does not prove that a host-owned consent activity can safely return an activity result to a virtual guest activity. The host/virtual activity-token mapping and result dispatch path inside `BActivityManager` and proxy activities must be traced before implementation.
- The optional test bridge handler is invoked before the normal guest resolver. It directly calls `onRequestPermissionsResult()` on the currently resumed activity, which can be the wrong activity when multiple guest activities exist or when the requesting activity is paused. Its callback does not prove preservation of the framework's original result token. It must remain test-only and must not be promoted into the production broker.
- The Android 10 action and extras currently recognized by the bridge are literal strings: `android.content.pm.action.REQUEST_PERMISSIONS`, `android.content.pm.action.REQUEST_PERMISSIONS_FOR_OTHER`, and `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES`. The production broker must also verify the action and extras against the target Android 10 framework source and reject malformed, empty, or oversized requests.
- Before writing production code, trace `BActivityManager.startActivityAms()`, the proxy activity's `onActivityResult()` / `dispatchActivityResult()` implementation, and any result relay stored against `resultTo` + `resultWho` + `requestCode`. If there is no safe host-to-guest result relay, add one explicitly rather than calling a guest Activity callback from a global resumed-activity reference.
- No production consent activity, request queue, permission-result relay, or permission grant UI is implemented by this review. Do not claim that guest runtime permission requests work yet.


### Virtual activity result relay source trace (2027-01-01)

- `BActivityManager.startActivityAms()` forwards the original result token, resultWho, and requestCode to `BActivityManagerService`, which passes them to the per-user `ActivityStack.startActivityLocked()`.
- `ActivityStack` resolves `resultTo` to a virtual `ActivityRecord`, creates a new virtual activity record, and for source-task launches passes the result token and requestCode to the platform startActivity call through the guest process app thread. This is the existing guest-to-guest activity-result path.
- The host `ProxyActivity` is only a trampoline: it finishes itself and starts the target guest activity from its proxy record. It is not a suitable consent screen and does not itself expose a verified host-to-guest result relay.
- This trace confirms that guest activity results are mediated by the virtual ActivityStack, but does not yet show a supported way for a host-owned consent Activity to complete a result against a guest ActivityRecord. The next implementation must add a broker-to-ActivityStack result delivery operation (or another verified framework-compatible relay) keyed to a validated virtual ActivityRecord; it must not trust a raw guest token supplied by an intent or use `GuestBridgeUi.getResumedActivity()` as the recipient.
- No production code changed in this trace. The consent broker remains a documented gap pending implementation of an authenticated, lifecycle-safe result relay.


### Guest permission-result callback boundary trace (2027-01-01)

- The current `IBActivityThread.aidl` exposes `finishActivity(token)` and `handleNewIntent(token, intent)`, but has no method for dispatching a runtime-permission result to a specific guest activity.
- `BActivityThread.finishActivity(token)` resolves the exact token in the guest process's `ActivityThread.mActivities` map before finishing that activity. The same process-local activity map is available through `BActivityThread.getActivityByToken(token)`; this is a possible location for a narrowly scoped callback implementation, but no permission-result callback exists yet.
- The server-side `BActivityManagerService.onActivityCreated/Resumed/Destroyed/FinishActivity` callbacks identify the guest process from `Binder.getCallingPid()` via `BProcessManagerService.findProcessByPid()`, then operate on that process's virtual user stack. This is an existing authentication pattern to reuse for guest-originated broker registration; a package name or user ID supplied only in an Intent must not be trusted.
- `ActivityRecord` stores the guest token, package/component metadata, userId, processRecord, resultTo, and finished state. `ActivityStack.findActivityRecordByToken(userId, token)` can resolve a pending request to the exact virtual activity record. The record must be checked under the stack lock and rejected if finished, detached, or owned by a different process/package/user.
- The existing activity-result path is not a ready-made consent-result relay: `ActivityRecord.resultTo` is used when the activity is launched, and `ActivityStack` forwards it into the platform startActivity call. There is no public server operation to complete a host-owned consent screen against an existing guest record.
- Safe implementation boundary:
  1. Add a guest-originated registration IPC that authenticates the Binder caller PID against its `ProcessRecord`, derives package/process/user identity server-side, and validates that the supplied activity token belongs to that process's live `ActivityRecord`.
  2. Store a one-shot pending request server-side, including an opaque random request ID, exact activity token/record identity, process identity, requestCode, declared dangerous permission names, and lifecycle state. Never put a raw guest token in the host consent Intent.
  3. The host consent Activity may complete only an opaque request ID. The server must authenticate the host caller, atomically consume the pending request, revalidate the live ActivityRecord and permission declarations, and reject replay, stale, cross-user, cross-package, duplicate, or malformed requests.
  4. Add a narrowly scoped `IBActivityThread` callback carrying the exact activity token, requestCode, permission names, and grant results. In the guest process, resolve that token in `ActivityThread.mActivities` and dispatch through the Android 10-compatible Activity permission-result machinery on the main thread. Do not call the callback on a global resumed-activity reference.
  5. Verify the exact Android 10 callback dispatch method/signature and its bookkeeping semantics against AOSP before implementing the callback. If it cannot be invoked safely, use a framework-compatible relay rather than a direct guessed method call.
- Lifecycle cleanup must cancel pending requests when the target ActivityRecord is destroyed/finished, the owning guest process dies, or the virtual user is deleted. The pending store must be bounded and one-shot; cancellation and completion must be race-safe.
- Required tests: caller PID/process authentication; exact token-to-record ownership; permission declaration/protection-level validation; requestCode preservation; allow/deny callback arrays; activity pause/resume and multi-activity behavior; destruction/process death cancellation; user/package isolation; duplicate and replay rejection; malformed/oversized requests; and host caller authorization.
- This is a source-level design boundary trace only. No production broker IPC, host consent Activity, permission-result callback, or runtime permission UI was added by this documentation update. No device behavior is claimed.


### Android 10 Activity permission-result dispatch verification (2027-01-01)

- Verified against AOSP `android10-release` `frameworks/base/core/java/android/app/Activity.java`: `Activity.requestPermissions()` calls `startActivityForResult(REQUEST_PERMISSIONS_WHO_PREFIX, intent, requestCode, null)`; the prefix is exactly `@android:requestPermissions:`.
- The framework's package-private `Activity.dispatchActivityResult(String who, int requestCode, int resultCode, Intent data, String reason)` recognizes that prefix and routes an empty suffix to the Activity permission callback; a non-empty suffix is resolved as a Fragment identity and routed to that Fragment.
- The private `dispatchRequestPermissionsResult(int requestCode, Intent data)` clears `mHasCurrentPermissionsRequest`, reads `PackageManager.EXTRA_REQUEST_PERMISSIONS_NAMES` and `PackageManager.EXTRA_REQUEST_PERMISSIONS_RESULTS`, then calls `onRequestPermissionsResult(requestCode, permissions, grantResults)`. Calling the public callback directly would skip this framework bookkeeping.
- Consequently, the broker must preserve the original `resultWho` as well as the requestCode and exact activity token. For Activity requests, the who value uses the prefix with an empty suffix; Fragment-originated requests append the Fragment's who identifier. The result Intent must contain the exact permission-name and grant-result arrays under the Android 10 PackageManager extras.
- Candidate guest-side delivery is a main-thread invocation of the verified hidden `dispatchActivityResult` method on the exact Activity resolved from the original guest token, with the stored `resultWho`, requestCode, an appropriate resultCode, and a result Intent. This remains a candidate requiring compatibility and instrumentation tests; do not implement by calling `onRequestPermissionsResult` directly or by guessing method signatures.
- Source: AOSP Android 10 release, `Activity.java`: https://android.googlesource.com/platform/frameworks/base.git/+/refs/heads/android10-release/core/java/android/app/Activity.java
- This AOSP source verification does not establish that reflection is permitted/reliable on every EMUI 12 build, nor does it implement the broker or prove device behavior.


### Broker registration and lifecycle ownership review (2027-01-01)

- The production registration call must be made from the guest process through `IBActivityManagerService`, not through a host Activity extra. `BActivityManagerService` can authenticate the caller with `Binder.getCallingPid()` and `BProcessManagerService.findProcessByPid()`; the resulting `ProcessRecord` is the source of truth for package, process, and virtual user.
- The request's activity token must be resolved inside the authenticated process's `UserSpace.mStack` while holding the same `mTasks` lock used by ActivityStack lifecycle operations. Registration must verify `record.processRecord == authenticatedProcess`, `record.userId == process.userId`, `record.info.packageName == process.info.packageName`, `record.token == suppliedToken`, and `!record.finished`. A null token, unknown token, stale token, or cross-process token must fail closed.
- Existing ActivityStack token lookup is private and does not itself establish ownership. Add a purpose-built synchronized registration/lookup API rather than exposing the raw lookup or accepting a guest-supplied package/user identity.
- `ActivityRecord` does not currently retain the original `resultWho` or requestCode for permission requests. These must be captured from the original `ActivityManagerCommonProxy.StartActivity` arguments and held in the pending request; they must not be reconstructed later from the current resumed activity.
- Process lifecycle cleanup: `BProcessManagerService` removes process records in its process-death cleanup paths. A pending request registry must support cancellation by the exact `ProcessRecord` identity, and the cleanup path must invoke it before the record is removed. ActivityStack must cancel by exact token when `onActivityDestroyed` and `onFinishActivity` mark a record finished. User deletion must cancel all requests for that user before deleting its activity stack.
- Proposed IPC split:
  - Guest-only: `registerGuestPermissionRequest(activityToken, resultWho, requestCode, permissionNames)` returns an opaque request ID after caller, record, declaration, and protection-level validation.
  - Host-only: `completeGuestPermissionRequest(requestId, grantResults)` atomically consumes the request and dispatches results to the recorded guest process/activity. Host-only authorization must verify the actual Binder caller UID/PID against the host process, not trust an Intent extra or caller-supplied package name.
  - Guest callback: `dispatchPermissionRequestResult(activityToken, resultWho, requestCode, permissionNames, grantResults)` resolves the exact token in `ActivityThread.mActivities` and uses the verified Android 10 framework dispatch route on the guest main thread.
- The broker must reject empty or oversized arrays, duplicate permission names, permissions not declared by the requesting package, and anything other than dangerous runtime permissions. It must preserve permission order in the callback arrays. A decision is one-shot, and an activity/process/user lifecycle event invalidates it.
- The registry should be in-memory and bounded (e.g. 128 outstanding requests with a short expiry) because pending UI decisions are transient. Request IDs should be cryptographically random and unguessable. It should not persist unresolved prompts across process or host restarts.
- No IPC or runtime code was changed in this review. The next code change should implement the registry plus its unit tests first, then integrate the guest-authenticated registration and host-authenticated completion APIs as one atomic feature; do not intercept or suppress the platform request until the complete path and consent Activity are available.


### Guest permission broker core registry implementation (2027-01-01)

- Added `GuestPermissionRequestStore`, scoped to each `UserSpace`. It stores pending requests only in memory, uses 192-bit SecureRandom opaque IDs, caps the registry at 128 requests, caps each request at 32 permission names, and expires requests after 60 seconds.
- Pending request metadata preserves exact process object identity, activity Binder token, virtual user, guest package, original `resultWho`, requestCode, and an immutable copy of permission names.
- Store operations are synchronized. A request can be consumed only once when both the expected process identity and activity-token identity match. Cancellation helpers remove requests by exact activity+user, process identity, or user.
- Added unit tests for one-shot consumption, metadata preservation, wrong process/token rejection, activity/process/user cancellation scoping, invalid request rejection, and registry capacity.
- Added a `UserSpace`-owned registry and wired cancellation into activity destruction/finish, process death, package-process termination, and virtual-user deletion.
- Added `IBActivityManagerService.registerGuestPermissionRequest`. The service derives the guest process from `Binder.getCallingPid()`, derives package/user identity from the authenticated `ProcessRecord`, verifies the activity token belongs to that exact live process/package/user in `ActivityStack`, and checks every requested permission is declared by the guest package and classified as dangerous. Guest-supplied package/user identities are not accepted.
- The registration method is not yet called from the production permission Intent hook. No consent Activity, host-side completion API, grant/revoke UI, or guest callback delivery is implemented. Therefore this change does not yet alter runtime permission behavior and must not be described as a completed permission-consent feature.
- Build/test status: source changes are committed, but no CI workflow run was returned for the latest commit at the time of this update. Compilation and the new unit tests remain unverified until a workflow run or local build is available.


### Arabic guest permission consent path implementation (2027-01-01)

- Added a private, non-exported host application Activity `GuestPermissionConsentActivity`, registered in the app manifest and excluded from Recents. It displays the requesting guest package identifier and requested permissions in Arabic, with allow/deny actions; back navigation is treated as denial.
- `ActivityManagerCommonProxy.StartActivity` now recognizes Android 10 `android.content.pm.action.REQUEST_PERMISSIONS`, extracts `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES`, the original result token, resultWho, and requestCode, and asks the authenticated activity-manager service to register the request. On successful registration it launches the host-owned consent Activity with the opaque request ID and display-only guest metadata; it does not pass the raw activity token to the UI.
- Added client wrappers for guest request registration and host completion.
- Host completion validates result count and values, consumes the opaque request once, revalidates the live owning process and ActivityRecord, revalidates that permissions remain declared and dangerous, and persists the complete decision snapshot in the per-user `BVirtualPermissionStore` before dispatching the callback. If persistence fails, the callback is not dispatched.
- Added batch `BVirtualPermissionStore.applyDecisions()` to apply all grant/deny results as one persisted snapshot, and updated request-store tests for expected result-count validation and one-shot host consumption.
- Guest callback dispatch runs on the guest main thread, resolves the exact activity token in the ActivityThread activity map, builds the Android 10 permission result extras, and invokes the verified framework `dispatchActivityResult` path. This still requires runtime instrumentation on Android 10 and EMUI 12 to confirm hidden-method access and callback bookkeeping.
- The current UI supports an independent checkbox decision for every requested permission. Checked entries are granted and unchecked entries are denied; `رفض الكل` denies the complete request. The display metadata (package identifier) is informational; authorization is bound to the opaque server-side request record.
- The UI and production interception changes are source-level changes only. No CI run has yet been confirmed for the latest commit `5b2063dae9316e81f2a46a930b6e25286adeadc8`, and no on-device permission request flow has been tested.
- Remaining validation: build/test CI; confirm permission request interception on Android 10; verify consent Activity launch and back/deny; verify mixed grant/deny callback arrays, Activity and Fragment requestWho routing, persisted grant visibility in PackageInfo requestedPermissionsFlags, revoke behavior, app/user isolation, and failure behavior if the host Activity cannot launch or guest process dies.


### Per-permission consent UI correction (2027-01-01)

- Updated the host consent dialog from a single allow-all/deny-all choice to a multi-choice list. Each requested permission is independently selectable; selected entries are granted and unselected entries are denied in the same atomic decision snapshot.
- The explicit reject action still denies every requested permission. Back navigation also submits an all-denied decision.
- Latest source commit at this documentation update: `5b2063dae9316e81f2a46a930b6e25286adeadc8`.
- CI status for that exact commit: no workflow run was returned in the latest push/pull-request lookup. Earlier successful builds belong to earlier commits and do not validate this change.
- Source inspection confirmed that the app-side `BActivityManager.get()` wrapper exposes `completeGuestPermissionRequest(String, int[])`, and the framework-side wrapper exposes the registration method used by `ActivityManagerCommonProxy`.
- A cleanup issue was found in the consent Activity: an unused `TextView` instance duplicated the dialog message. It is removed in the follow-up cleanup; this is not a behavior change.
- Remaining high-risk items are unchanged: the startActivity hook's failure return value and pending-request expiry behavior need validation; the hidden Android 10 Activity result dispatch must be verified on EMUI 12; and mixed allow/deny decisions, process/activity death, persistence failure, and per-user isolation still need automated and device tests.


### CI compile failure and Android 10 result-extra correction (2027-01-01)

- The workflow triggered by consent UI cleanup commit `ed8cdd4e9fb2f40de9afb76e2a6bc42721a6e18c` completed with failure in the unit-test/build job. The failure occurred during `:Bcore:compileDebugJavaWithJavac`, before tests could run.
- Exact compiler errors: Android SDK `PackageManager` does not expose `EXTRA_REQUEST_PERMISSIONS_NAMES` or `EXTRA_REQUEST_PERMISSIONS_RESULTS`. These names were referenced by the guest callback implementation as if they were public SDK constants.
- Corrected the callback to use the Android 10 intent extra keys as literal strings: `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES` and `android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS`. This is a source correction only; it is not yet build-verified.
- Fix commit: `55182e13bd5c335bc2ad8df7d7dc8e204d27490e`. At the time of this documentation update, no push or pull-request workflow run had yet been returned for that exact commit.
- The CI log also reports duplicate permission declarations in the Bcore manifest. They are warnings, not the cause of this build failure; clean them separately after verifying whether both declarations are intentionally needed.
- Do not claim the broker compiles or that Android 10 callback delivery works until the corrected commit passes CI and is runtime-tested on the target device.


### Successful CI and Android 10 callback-path source verification (2027-01-01)

- CI run #368 for commit `32876ad2b8ea271539f0ac1bca8457b887189f62` completed successfully. The job passed setup, Android SDK/NDK installation, Gradle wrapper setup, unit tests, debug APK/native library build, and artifact upload.
- Uploaded artifact: `new-black-box-arm64` (12,786,328 bytes; artifact ID `18414870488`; expires 2027-01-15). This confirms a CI debug build artifact exists; it does not establish runtime compatibility on the Huawei device.
- Corrected a stale unit-test call to `consumeForHost(requestId, expectedPermissionCount)` so the host-consumption one-shot test exercises the current API signature.
- Cross-checked Android 10 AOSP `Activity.dispatchActivityResult(String, int, int, Intent, String)`: when `resultWho` begins with the framework runtime-permission prefix, this method routes to `dispatchRequestPermissionsResult`, which reads the two permission-name/result extras and calls `onRequestPermissionsResult`. The current broker callback uses this dispatch entry point and Android 10 extra-key strings. This validates the intended framework dispatch route at source level only; runtime reflection access, Activity/Fragment delivery, and EMUI 12 behavior remain unverified.
- Remaining device tests: request permissions from a guest Activity and Fragment; test mixed grant/deny; confirm persistence and `checkSelfPermission`; verify revocation and user isolation; test process/activity death and consent-UI launch failure. Do not mark the permission broker runtime-complete until these pass on Android 10/EMUI 12.


### Android 10 startActivity argument-boundary hardening (2027-01-01)

- Reviewed `StartActivityCompat` against the Android 10 `IActivityManager.startActivity` argument order: the Android 10 layout uses the intent at index 2, followed by resolved type, result token, resultWho and request code. The existing non-R layout maps these fields in that order.
- Found an off-by-one guard in each argument accessor: checking `args.length < index` allowed an access when `args.length == index`, which is out of bounds. Replaced the repeated checks with a shared predicate requiring a non-negative index strictly smaller than the argument-array length.
- This prevents malformed or unexpectedly short argument arrays from causing an index exception in the compatibility accessors. It does not prove that a vendor-modified EMUI Binder signature matches the AOSP Android 10 layout; runtime verification on the target device remains outstanding.


### Permission-request interception ordering (2027-01-01)

- Moved the production `ACTION_REQUEST_PERMISSIONS` broker branch ahead of embedded-Google activity routing and generic host-package/external activity routing in `ActivityManagerCommonProxy.StartActivity`.
- Kept the explicitly test-scoped `GuestBridgePlugins` interception ahead of the production broker, and still gated by `BridgePolicy.isTestUser`; normal guest users cannot enter that test path.
- This closes an ordering gap where a permission-controller request could be forwarded through an earlier activity-routing branch rather than reaching the guest consent broker.
- The broker still depends on a valid guest activity token, the Android 10 Binder argument layout, and successful host consent Activity launch. If consent Activity launch fails after registration, the request remains pending until its existing 60-second expiry; explicit cancellation on launch failure remains a follow-up hardening item.
- CI and EMUI runtime validation for these latest ordering changes are pending; no device-level permission behavior is claimed as verified.


### Explicit cancellation of abandoned guest permission requests (2027-01-01)

- Added a host-authorized `cancelGuestPermissionRequest(requestId)` Binder method and a matching client wrapper.
- Added one-shot opaque-ID cancellation to `GuestPermissionRequestStore`; cancellation is scoped by searching the per-user stores and removing only the exact pending ID.
- The production activity-routing hook now cancels the just-registered request if launching the host consent Activity throws, rather than leaving it pending until the 60-second expiry.
- The cancellation method rejects callers whose Binder UID is not the host UID. It does not expose package/user selection to the caller; the opaque ID is the only selector.
- This change addresses the launch-failure leak only. Activity dismissal, process death, activity destruction and TTL cleanup remain handled by existing lifecycle cleanup paths.
- AIDL generation, compile/unit tests, CI and EMUI runtime behavior must still be verified before this change is considered validated.


- Added a unit test covering cancellation by exact opaque request ID, unknown-ID rejection, one-shot cancellation, and preservation of a second unrelated pending request.


### Strict-isolation permission behavior and settings disclosure (2027-01-01)

- Audited `IPackageManagerProxy.GetPackageInfo`, `checkPermission`, and `checkSelfPermission`. In strict mode, guest permission checks are delegated to `BPackageManagerService.checkVirtualPermission`, which requires the permission to be declared and, for dangerous permissions, explicitly present in the per-user virtual permission store.
- Confirmed that strict isolation is intentionally opt-in: `VirtualizationPolicy.isStrictIsolationEnabled()` defaults to false when no saved preference exists. In compatibility mode, legacy audio/storage/media/notification permission paths may still report selected permissions as granted or use host-backed behavior. This is a compatibility fallback, not strong guest permission isolation.
- The settings screen already contains the `strict_isolation` switch. Updated English and Arabic summaries to disclose the default compatibility behavior, the guest-scoped permission checks in strict mode, and the possibility of app/Google-feature regressions.
- No default was silently changed: strict mode remains opt-in pending Android 10 / EMUI device regression tests. Users who enable it should close and reopen virtual apps; this setting does not grant Android host permissions.
- Remaining verification: inspect every permission-related Binder hook and storage/audio path under both modes, add focused tests where feasible, then run CI and test on the target device.


### Atomic preflight for virtual permission consent batches (2027-01-01)

- Found an edge case in `BVirtualPermissionStore.applyDecisions`: when a batch added enough new grants to exceed `MAX_ENTRIES`, the method could return from inside the mutation loop after earlier entries had already been added to the in-memory set. Those partial changes were not persisted, but could remain visible to permission checks in the current process.
- Changed the method to count all new grants and validate capacity before taking/mutating the snapshot. Only after the full batch passes validation are grant/revoke decisions applied and persisted.
- Existing rollback-on-persist-failure behavior remains in place. This fix addresses the preflight/partial-mutation edge case; it does not replace dedicated boundary tests or device validation.


### Final ordering check: embedded Google activity routing (2027-01-01)

- A follow-up review found one earlier `isEmbeddedGoogleActivityIntent` fast path still positioned above the guest runtime-permission broker, despite the prior move of the main Google sign-in and host-routing branches.
- Moved that fast path below the permission broker as well, so the permission-controller action is checked before all embedded-Google activity shortcuts in this hook.
- This is an ordering correction only. It does not change embedded Google activity behavior for non-permission intents, and still requires CI plus Android 10 runtime testing.
