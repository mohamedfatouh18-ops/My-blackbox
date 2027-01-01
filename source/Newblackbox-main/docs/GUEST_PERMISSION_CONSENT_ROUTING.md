# Guest permission consent routing constraints (Android 10)

## Current source-level findings

- Android 10's runtime permission request is an Activity result flow. The framework creates an intent with action `android.content.pm.action.REQUEST_PERMISSIONS`, includes `android.content.pm.extra.REQUEST_PERMISSIONS_NAMES`, targets the Permission Controller, and starts it with the internal `@android:requestPermissions:` result channel.
- `BaseInstrumentationDelegate` overrides the `execStartActivity` overloads that receive the calling Activity and Intent. They currently pass the intent through the guest-script gate and then forward it to the base instrumentation.
- Guest activities are hosted by proxy Activity components assigned to dedicated host processes (for example `:p30`, `:p31`, and onward). Each guest process has its own `BActivityThread` AppConfig, including guest package and virtual user.
- A normal Bcore Activity declared without a matching process assignment would run in the host application's default process. It cannot safely infer the requesting guest identity from its own process-local `BActivityThread` state.
- Hard-coding one proxy process for the consent Activity is unsafe: the requesting guest may be running in a different proxy process, and proxy processes can be reused.
- Existing `ProxyActivity` finishes and starts its target using a plain Activity launch. It does not relay the original result.
- `ActivityStack.startActivityInNewTaskLocked` starts a shadow intent through the host context and does not forward `resultWho` or `requestCode`. The source-task path forwards these fields through `realStartActivityLocked`, but no proven Bcore-internal consent component route is currently wired into the virtual resolver.

## Why the consent UI was not added yet

An early UI-only implementation could show consent for the wrong guest, lose the original callback, or fall through to the host Permission Controller. The current code therefore keeps dangerous permissions denied in strict mode unless a trusted internal grant path has recorded consent.

## Required implementation

1. Create an internal consent request record bound to the originating guest package, virtual user, process token, and original Activity token. Reject stale or mismatched requests.
2. Launch the consent UI through a same-task route that preserves the original result token and Android 10 request code, without exposing the Bcore component as a guest-installed package.
3. Make the consent UI validate the request record independently of its own process-local `BActivityThread` state.
4. Return the exact Android 10 permission result extras and test allow, deny, cancel, mixed normal/dangerous permissions, process recreation, and cross-process result delivery.
5. Keep dangerous permissions denied in strict mode until those tests pass.

## Verification status

This is a source-level design constraint only. No consent Activity has been implemented, no APK has been built, and no device test has been performed.


## Follow-up source trace: result delivery is not preserved by proxy trampoline

The following paths were re-fetched from `fix/android10-webview-gms`:

- `BaseInstrumentationDelegate.execStartActivity(... Activity, Intent, int, Bundle)`
  forwards the request to the base instrumentation after the guest-script gate.
  It does not intercept the Android 10 request-permissions action.
- `BActivityManagerService.startActivityAms(... resultTo, resultWho, requestCode, ...)`
  forwards result metadata into `ActivityStack.startActivityLocked`.
- `ActivityStack.startActivityInSourceTask(...)` forwards
  `resultTo`, `resultWho`, and `requestCode` to
  `realStartActivityLocked(...)`. This is the only currently observed path
  that preserves these fields through the ActivityTaskManager call.
- `ActivityStack.startActivityInNewTaskLocked(...)` starts the proxy shadow
  Activity through `BlackBoxCore.getContext().startActivity(shadow)`. It does
  not pass a result token, `resultWho`, or `requestCode`.
- `ProxyActivity.onCreate(...)` calls `startActivity(record.mTarget)`
  and does not use `startActivityForResult`, `setResult`, or
  `onActivityResult` to relay a result to the original guest Activity.
- `ProxyActivityRecord` is launch metadata for the target intent and does not
  currently provide a result relay protocol.

This confirms that adding a consent Activity by simply targeting the existing
proxy trampoline would lose the original runtime-permission callback. The
source-task path is not automatically a solution either: the consent UI must
be resolvable through the virtual activity resolver while remaining an
internal Bcore component, and its result must be validated against a durable,
single-use request record.

## Current grant API exposure

`BPackageManagerService.grantVirtualPermission(...)` and
`revokeVirtualPermission(...)` currently operate on the per-user virtual
permission store. Source inspection found no guest-facing Binder/API route
that ties these methods to a user-confirmed consent request. They are storage
operations, not a permission dialog or a secure consent protocol. Do not call
them from a guest-controlled intent or accept package/user values from an
untrusted caller without binding them to a validated guest process and request.

## Next implementation gate

Before adding UI, implement and test a request/result protocol with these
properties:

- A random request identifier, originating guest package and virtual user,
  process token, original Activity token, requested permission set, and
  creation/expiry state are bound together.
- The request can be consumed once only; cancellation and process death clear
  or invalidate it.
- The result path returns Android 10's exact result array and preserves
  requestCode/resultWho to the original Activity.
- The consent component cannot be launched as a general guest-visible activity
  and cannot grant permissions for another guest or virtual user.
- Tests cover same-process and cross-process activity starts, new-task flags,
  stale request IDs, replay, mixed permission groups, cancellation, and
  process recreation.

Until that gate is implemented and tested, dangerous permissions remain denied
by default in the virtual permission checker. No consent UI or end-to-end
permission request flow is claimed.
