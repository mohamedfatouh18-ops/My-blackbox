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


## Guest identity resolver feasibility (source inspection)

The current branch exposes the following building blocks:

- `BActivityThread.isThreadInit()` only proves that the singleton object exists. It is **not sufficient** to prove that a guest AppConfig has been installed.
- `BActivityThread.getAppConfig()` returns the process AppConfig under `mConfigLock`; it is the stronger source for package, process, virtual user, Binder token, and virtual UID fields.
- `BActivityThread.getUid()` returns `-1` when no AppConfig is present. `getUserId()` returns `0` in that case, so the default user value must never be used as evidence of guest identity.
- `BActivityThread.getAppPackageName()` can fall back to the initial Application package when no AppConfig exists. That fallback can identify the host application and must not be accepted as a guest package.
- `BPackageManagerService.isInstalled(packageName, userId)` checks virtual-user existence and the package's per-user installed flag. `getPackageInfo(packageName, flags, userId)` supplies the virtual package record.
- `VirtualizationPolicy.isStrictIsolationEnabled()` is a host-private preference, defaults to false, and fails to false when host context/preferences cannot be read. It is a policy switch, not proof of caller identity.

### Minimum identity predicate before an AppOps policy decision

A future implementation should require all of the following before treating a call as a guest call:

1. The current process has a non-null AppConfig; `isThreadInit()` alone is insufficient.
2. AppConfig package name is non-empty and equals the virtual package selected for the operation after validating the caller-supplied package field (where the method has one).
3. AppConfig userId is used as the virtual user, and the package is installed for that user in `BPackageManagerService`.
4. The AppConfig process identity is consistent with the current process record/token where such a record is available. Do not infer identity from a package name or UID argument alone.
5. The virtual UID/appId mapping is checked against the package manager's virtual record, not compared to the host Linux UID as if they were the same namespace.

If any required identity fact is unavailable or inconsistent, the proxy must not silently classify the call as a verified guest. The host path must remain unchanged for genuinely non-guest processes. A null AppConfig inside a proxy process is an unresolved case requiring an explicit design decision, not permission to treat the process as either an ordinary host app or a guest.

### Implementation decision

No production AppOps code was changed in this step. The current public methods do not yet establish a complete, independently verified identity-to-AppOps operation mapping, and the available permission store only handles declared Android permissions and explicit dangerous-permission grants. A broad patch would risk either leaking host AppOps state or breaking legitimate guest operations. The next code change should first add and test a small identity resolver, then wire individual AppOps methods only after each method's identity and permission semantics are established.


## Initial identity resolver added

A narrow resolver was added at:

`Bcore/src/main/java/top/niunaijun/blackbox/core/env/GuestProcessIdentity.java`

It returns a guest identity only when:
- a non-null `AppConfig` with process token is available;
- package and process names are non-empty and the process name is package-scoped;
- the package is installed for the configured virtual user;
- the configured **virtual UID** (`AppConfig.buid`) matches the virtual UID reconstructed from the package's virtual appId and userId; `AppConfig.uid` is the real host process UID and must not be compared to the virtual UID;
- optional package/UID arguments supplied by the intercepted method match that configured identity.

It returns null on missing or inconsistent data and deliberately does not treat `isThreadInit()`, a package string, or the default user ID as sufficient proof.

### Important limits

This helper validates the current BlackBox guest-process configuration. It does not authenticate arbitrary remote Binder callers, prove that every intercepted AppOps call originated from the guest application rather than framework code in the same process, or establish an AppOps operation-to-permission mapping. Therefore it is not yet wired into the permissive AppOps hooks. Doing so safely still requires method-specific argument parsing, Android 10 return-contract handling, and lifecycle/attribution tests.

### Verification

The source file was committed and the commit was fetched back from GitHub. No workflow runs were returned. Compilation, unit tests, APK packaging, and Huawei-device execution remain unverified.


## UID namespace correction (verified against process creation)

A follow-up source trace found and corrected an important mismatch in the first resolver implementation:

- `BProcessManagerService` creates each guest `ProcessRecord` with `app.uid = Process.myUid()`, which is the real host Linux UID of the shared BlackBox process.
- The same record sets `app.buid` to `BUserHandle.getUid(userId, virtualAppId)`, the virtual guest UID.
- `ProcessRecord.getClientConfig()` copies these separately into `AppConfig.uid` and `AppConfig.buid`.

Therefore comparing `AppConfig.uid` to the virtual package-manager UID would reject valid guest processes. `GuestProcessIdentity` now validates `AppConfig.buid` against the reconstructed virtual UID and retains `AppConfig.uid` only as a required non-negative host-UID field. The optional `requestedUid` argument remains suitable only for callers whose API contract is known to supply the virtual UID; it must not be populated blindly from an AppOps argument.

### Verification boundary

The source trace and correction are committed. No compile, automated test, APK build, or device execution has yet been performed. This correction fixes the UID namespace comparison; it does not make the resolver an OS security boundary or justify wiring it into AppOps without method-specific contract tests.


## Fail-open exception handling removed

The generic `invoke` fallback no longer converts a caught `SecurityException` or other `Exception` into a fabricated permissive return value. It now logs and rethrows the original failure. This prevents an underlying AppOps failure from being silently reported as `MODE_ALLOWED` or `true`.

This is a narrow fail-open correction only. It does **not** remove the earlier prefix-based `check/note/start` bypass, does not repair the explicit permissive method hooks, and does not implement virtual permission evaluation. Those remain unresolved and must not be described as fixed. The explicit `FinishOp` hook and generic `finish*` behavior also still require method-specific lifecycle work.

Verification remains source/commit-level until the Android CI job completes successfully and runtime behavior is tested.


## Pass-through proxy and dispatcher verification (2027-01-01)

The current `IAppOpsManagerProxy` was re-fetched from branch
`fix/android10-webview-gms` at commit
`861cca73694d65d43b364a2983961ee2013eb73a`.

Confirmed from source:

- The class contains no `@ProxyMethod` / `@ProxyMethods` inner hook classes and no
  `onBindMethod()` overrides. Its previous explicit permissive hooks and
  prefix-based `invoke` override are no longer present.
- `ClassInvocationStub.injectHook()` creates the proxy, calls `inject()`, then
  binds annotation hooks. Its `invoke()` implementation delegates to
  `method.invoke(mBase, args)` when no enabled hook exists.
- Therefore, for methods without a hook, the current AppOps proxy is a
  pass-through to the platform service. It does not currently implement
  guest-specific AppOps decisions or rewrite attribution.
- `BinderInvocationStub.transact()` forwards raw Binder transactions to the
  base binder, while local-interface calls are routed through the dynamic
  Java proxy. The actual guest AppOps path depends on how the framework obtains
  and calls the service; both paths must be covered by device/instrumentation
  tests before claiming virtual enforcement.
- The injection code also attempts to replace the cached
  `AppOpsManager.mService` when present and replaces the ServiceManager cache.
  This preserves interception coverage, but it is not proof that every vendor
  framework call uses the proxy.

## CI verification for the pass-through change

GitHub Actions run `53132689998` (run number 207), associated with commit
`861cca73694d65d43b364a2983961ee2013eb73a`, completed with conclusion
`success`. Its job `Unit tests and Android artifacts` completed these steps
successfully:

1. Checkout
2. Set up JDK 21
3. Install Android SDK and NDK
4. Run unit tests
5. Build debug APK and libraries
6. Upload debug artifacts

The run uploaded artifact `new-black-box-arm64` (12,746,275 bytes). This is a
CI Debug artifact, not a release-signed APK and not a device-compatibility
result. No Huawei nova 7 SE installation or runtime test is established by
this workflow.

## Current implementation boundary

The pass-through state is intentionally conservative: it removes fabricated
AppOps success but does not provide virtual AppOps isolation. The next safe
implementation must first add tests around the dispatcher and actual Android 10
service invocation path, then introduce method-specific guest handling only
where package/UID/attribution semantics and return contracts are proven. Do
not claim that the virtual permission store is enforcing AppOps until that
integration and its tests exist.
