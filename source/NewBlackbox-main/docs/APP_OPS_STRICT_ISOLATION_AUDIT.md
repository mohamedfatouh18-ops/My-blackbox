# AppOps strict-isolation audit (Android 10)

## Scope

This audit records the current behavior of `Bcore/.../IAppOpsManagerProxy.java` before changing AppOps policy. It is intentionally not an implementation claim.

## Confirmed unsafe behavior

- `invoke` returns a generic permissive value for every method whose name starts with `check`, `note`, or `start`, before attribution repair and before calling the original AppOps service.
- `finish*` calls are skipped and return a generic default. This can break start/finish accounting and proxy-operation lifecycle semantics.
- The generic integer return is always `MODE_ALLOWED`; generic booleans are always true. This is not a valid contract for every AppOps method.
- A caught `SecurityException` in the fallback path is converted into a permissive default. A host security rejection can therefore appear to the guest as success.
- Explicit hooks also return `MODE_ALLOWED` for `checkPackage`, `checkOperation`, `checkOperationForDevice`, `noteOperation`, `checkOpNoThrow`, `startOp`, `startOpNoThrow`, and `noteProxyOperation`.
- `noteOp` and `noteOpNoThrow` special-case audio names but otherwise invoke the underlying method directly; this differs from the generic bypass behavior.
- `getOpPublicName` uses reflection for `AppOpsManager.opToPublicName`; that API is not a reliable Android 10 mapping source and may not exist on the target API.
- The proxy currently has no guest-process identity check, no strict-isolation policy check, and no mapping from an AppOps operation to the guest permission store.

## Safe implementation boundary

Do not replace the current permissive defaults with a blanket `MODE_IGNORED` return. AppOps methods have different contracts:

- check/note/start methods commonly return an AppOps mode, but overloads and newer API variants can return structured objects.
- `checkPackage` is a validation method with a void-style success/failure contract on Android releases where present; returning an integer is not valid.
- finish methods are lifecycle operations and must be paired with the corresponding start token/arguments rather than silently discarded.
- proxy and noted operations can carry attribution information that must not be rewritten without preserving the operation's semantics.

## Required next implementation steps

1. Identify the Android 10 signatures actually intercepted by this build, including argument positions and return types, from the framework reflection stubs and generated proxy registrations.
2. Add a narrow guest identity resolver that returns a guest identity only when `BActivityThread.isThreadInit()`, package installation, virtual user, and process configuration all agree. Never infer guest identity from an arbitrary package string supplied in AppOps arguments.
3. Preserve the existing host path for non-guest processes. In strict guest mode, evaluate only operations with a verified Android 10 op-to-permission mapping against the guest's declared permissions and virtual grants.
4. For unmapped or unsupported guest operations, fail closed using the exact method contract. Do not fabricate success, and do not translate host `SecurityException` into success.
5. Keep start/finish pairing and attribution intact. If the proxy cannot safely virtualize a method, delegate only where doing so cannot expose host identity or grant host privileges; otherwise return the contract-correct denial/error.
6. Add tests for host pass-through, guest allow/deny, invalid package/UID, attribution mismatch, check/note/start/finish pairing, and all Android 10 overloads.

## Verification status

Source inspection only. No AppOps behavior has been changed by this audit. No APK build, automated test run, or Huawei-device test is claimed.

## Android 10 AIDL contract cross-check

The Android 10 `IAppOpsService.aidl` contract was checked against AOSP's `android10-release` branch. The service methods relevant to this proxy include:

| Binder method | Return | Policy implication |
| --- | --- | --- |
| `checkOperation(int code, int uid, String packageName)` | int mode | Never return allowed without policy evaluation. |
| `noteOperation(int code, int uid, String packageName)` | int mode | A note is an actual access decision and must not be fabricated. |
| `startOperation(IBinder token, int code, int uid, String packageName, boolean startIfModeDefault)` | int mode | Preserve token and start/finish lifecycle. |
| `finishOperation(IBinder token, int code, int uid, String packageName)` | void | Must preserve matching token/op/uid/package arguments. |
| `noteProxyOperation(int code, int proxyUid, String proxyPackageName, int callingUid, String callingPackageName)` | int mode | Both proxy and proxied identities matter; do not flatten to one package. |
| `checkPackage(int uid, String packageName)` | int | This is not a void method; preserve the service's validation contract. |
| `permissionToOpCode(String permission)` | int | Useful for permission-to-op lookup, but does not provide a general reverse mapping from op to permission. |
| `checkAudioOperation(int code, int usage, int uid, String packageName)` | int mode | Audio operation also depends on usage. |
| `isOperationActive(int code, int uid, String packageName)` | boolean | Must not be answered as true by a generic permissive fallback. |
| `checkOperationRaw(int code, int uid, String packageName)` | int mode | Raw mode is distinct from foreground-aware effective checks. |

Important correction to the earlier generic review: Android 10's Binder interface declares `checkPackage` as returning an integer, not void. The proxy's current explicit hook returns `MODE_ALLOWED`, which still bypasses package/UID validation, but the return type itself is compatible.

Also, the AIDL method is named `startOperation`, while the explicit proxy annotation is `startOp`. The generic `invoke` prefix branch catches `startOperation` before normal dispatch, so the explicit `StartOp` hook should not be treated as proof that the Binder method is correctly hooked. Similar public AppOpsManager wrapper names and Binder service names must be audited separately.

Source used for this cross-check: AOSP `platform_frameworks_base/android10-release/core/java/com/android/internal/app/IAppOpsService.aidl`. This is a source-contract comparison, not a claim that every vendor ROM exposes identical hidden-service behavior.
