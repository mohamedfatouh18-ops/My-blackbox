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
