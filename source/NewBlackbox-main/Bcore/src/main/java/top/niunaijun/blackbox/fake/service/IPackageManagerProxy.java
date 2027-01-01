package top.niunaijun.blackbox.fake.service;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import black.android.app.BRActivityThread;
import black.android.app.BRContextImpl;
import black.android.app.ContextImpl;
import black.android.content.pm.BRPackageManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.NativeCore;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.fake.FakeCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
import top.niunaijun.blackbox.fake.hook.MethodHook;
import top.niunaijun.blackbox.fake.hook.ProxyMethod;
import top.niunaijun.blackbox.fake.service.base.PkgMethodProxy;
import top.niunaijun.blackbox.fake.service.base.ValueMethodProxy;
import top.niunaijun.blackbox.utils.MethodParameterUtils;
import top.niunaijun.blackbox.utils.Reflector;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.BuildCompat;
import top.niunaijun.blackbox.utils.compat.ParceledListSliceCompat;


public class IPackageManagerProxy extends BinderInvocationStub {
    public static final String TAG = "PackageManagerStub";

    public IPackageManagerProxy() {
        super(BRActivityThread.get().sPackageManager().asBinder());
    }

    @Override
    protected Object getWho() {
        return BRActivityThread.get().sPackageManager();
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        BRActivityThread.get()._set_sPackageManager(proxyInvocation);
        replaceSystemService("package");
        Object systemContext = BRActivityThread.get(BlackBoxCore.mainThread()).getSystemContext();
        BRContextImpl.get(systemContext).getPackageManager();
        PackageManager packageManager = BRContextImpl.get(systemContext).mPackageManager();
        if (packageManager != null) {
            BRPackageManager.get().disableApplicationInfoCache();
            try {
                Reflector.on("android.app.ApplicationPackageManager")
                        .field("mPM")
                        .set(packageManager, proxyInvocation);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }

    @Override
    protected void onBindMethod() {
        super.onBindMethod();
        addMethodHook(new ValueMethodProxy("addOnPermissionsChangeListener", 0));
        addMethodHook(new ValueMethodProxy("removeOnPermissionsChangeListener", 0));
        addMethodHook(new SimpleAudioPermissionHook());
        addMethodHook(new CheckSelfPermission());
        addMethodHook(new ShouldShowRequestPermissionRationale());
        addMethodHook(new RequestPermissions());
        addMethodHook(new SetSplashScreenTheme());
        addMethodHook(new XiaomiSecurityBypass());
    }

    /**
     * PackageManager hooks execute in the process that owns the guest Binder proxy.
     * Use BlackBox's process initialization marker instead of guessing from stack
     * frames: guest applications may call through framework/reflection frames that
     * contain no application class, while host-side internal calls may contain
     * unrelated application frames.
     */
    private static boolean isGuestInitiatedCall() {
        return BActivityThread.isThreadInit();
    }

    private static boolean shouldBlockGuestHostPackageMetadata(String packageName) {
        return AppSystemEnv.shouldBlockHostPackageMetadata(
                top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled(),
                isGuestInitiatedCall(), packageName, BlackBoxCore.getHostPkg());
    }

    private static boolean isSuspiciousPackageProbe(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        String hostPkg = BlackBoxCore.getHostPkg();
        if (hostPkg != null && !hostPkg.isEmpty() && pkg.equals(hostPkg)) {
            return true;
        }
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return lower.contains("blackbox")
                || lower.contains("virtual")
                || lower.contains("xposed")
                || lower.contains("lsposed")
                || lower.contains("magisk")
                || lower.contains("frida")
                || lower.contains("substrate");
    }

    @ProxyMethod("resolveIntent")
    public static class ResolveIntent extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveIntent(intent, resolvedType, flags, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            if (AppSystemEnv.shouldBlockHostGoogleFallback(intent, BlackBoxCore.getUserId())) {
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("resolveService")
    public static class ResolveService extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = (Intent) args[0];
            String resolvedType = (String) args[1];
            int flags = MethodParameterUtils.toInt(args[2]);
            ResolveInfo resolveInfo = BlackBoxCore.getBPackageManager().resolveService(intent, flags, resolvedType, BlackBoxCore.getUserId());
            if (resolveInfo != null) {
                return resolveInfo;
            }
            if (AppSystemEnv.shouldBlockHostGoogleFallback(intent, BlackBoxCore.getUserId())) {
                return null;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("setComponentEnabledSetting")
    public static class SetComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            return 0;
        }
    }

    /**
     * Signature comparisons for installed virtual packages must use the virtual
     * PackageManager database, never the host PackageManager. This deliberately
     * reports the APK's real signer; it is not microG signature spoofing.
     */
    @ProxyMethod("checkSignatures")
    public static class CheckSignatures extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null || args.length < 2
                    || !(args[0] instanceof String) || !(args[1] instanceof String)) {
                return method.invoke(who, args);
            }
            String first = (String) args[0];
            String second = (String) args[1];
            int userId = BActivityThread.getUserId();
            boolean strict = top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled();
            boolean firstVirtual = BlackBoxCore.getBPackageManager().isInstalled(first, userId);
            boolean secondVirtual = BlackBoxCore.getBPackageManager().isInstalled(second, userId);
            if (firstVirtual && secondVirtual) {
                PackageInfo a = BlackBoxCore.getBPackageManager().getPackageInfo(
                        first, PackageManager.GET_SIGNATURES, userId);
                PackageInfo b = BlackBoxCore.getBPackageManager().getPackageInfo(
                        second, PackageManager.GET_SIGNATURES, userId);
                if (a == null || b == null || a.signatures == null || b.signatures == null
                        || a.signatures.length == 0 || b.signatures.length == 0) {
                    return PackageManager.SIGNATURE_NO_MATCH;
                }
                byte[][] firstSigners = new byte[a.signatures.length][];
                byte[][] secondSigners = new byte[b.signatures.length][];
                for (int i = 0; i < a.signatures.length; i++) {
                    firstSigners[i] = a.signatures[i] == null ? null : a.signatures[i].toByteArray();
                }
                for (int i = 0; i < b.signatures.length; i++) {
                    secondSigners[i] = b.signatures[i] == null ? null : b.signatures[i].toByteArray();
                }
                return AppSystemEnv.areSigningCertificateSetsEqual(firstSigners, secondSigners)
                        ? PackageManager.SIGNATURE_MATCH : PackageManager.SIGNATURE_NO_MATCH;
            }
            if (strict && (isGuestInitiatedCall() || firstVirtual || secondVirtual
                    || AppSystemEnv.isGooglePackage(first) || AppSystemEnv.isGooglePackage(second))) {
                return PackageManager.SIGNATURE_UNKNOWN_PACKAGE;
            }
            return method.invoke(who, args);
        }
    }

    /**
     * Checks only the real signing certificate of an installed virtual package.
     * In strict isolation no host package lookup is permitted as a fallback.
     */
    @ProxyMethod("hasSigningCertificate")
    public static class HasSigningCertificate extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args == null || args.length < 3 || !(args[0] instanceof String)
                    || !(args[1] instanceof byte[])) {
                return method.invoke(who, args);
            }
            String packageName = (String) args[0];
            byte[] certificate = (byte[]) args[1];
            int certificateType = MethodParameterUtils.toInt(args[2]);
            // Android defines RAW_X509 (0) and SHA256 (1) certificate inputs.
            // Unknown types must not fall through to host data in strict guest mode.
            if (certificateType != 0 && certificateType != 1) {
                if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                        && isGuestInitiatedCall()) return false;
                return method.invoke(who, args);
            }
            if (certificate == null) return false;
            int userId = BActivityThread.getUserId();
            boolean installedVirtual = BlackBoxCore.getBPackageManager().isInstalled(packageName, userId);
            if (installedVirtual) {
                PackageInfo info = BlackBoxCore.getBPackageManager().getPackageInfo(
                        packageName, PackageManager.GET_SIGNATURES, userId);
                if (info == null || info.signatures == null) return false;
                for (android.content.pm.Signature signature : info.signatures) {
                    if (signature == null) continue;
                    byte[] encoded = signature.toByteArray();
                    if (certificateType == 0 && MessageDigest.isEqual(encoded, certificate)) {
                        return true;
                    }
                    if (certificateType == 1) {
                        byte[] digest = MessageDigest.getInstance("SHA-256").digest(encoded);
                        if (MessageDigest.isEqual(digest, certificate)) return true;
                    }
                }
                return false;
            }
            if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                    && (isGuestInitiatedCall() || AppSystemEnv.isGooglePackage(packageName))) {
                return false;
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getPackageInfo")
    public static class GetPackageInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);

            if (AppSystemEnv.shouldBlockHostPackageMetadata(
                    top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled(),
                    isGuestInitiatedCall(), packageName, BlackBoxCore.getHostPkg())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", packageName, "BLOCKED",
                            "getPackageInfo_host_container_metadata,flags=" + flags);
                }
                return null;
            }

            PackageInfo packageInfo = BlackBoxCore.getBPackageManager().getPackageInfo(packageName, flags, BlackBoxCore.getUserId());
            if (packageInfo != null) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()
                        && (flags & (PackageManager.GET_SIGNATURES | 0x08000000)) != 0) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", packageName, "VIRTUAL",
                            "virtual_package_info_signature_query; no signature spoofing,flags=" + flags);
                }
                boolean bridgePermPolicy = top.niunaijun.blackbox.bridge.BridgePolicy.isTestUser(BActivityThread.getUserId())
                        && top.niunaijun.blackbox.bridge.GuestBridgePlugins.hasPermissionPolicy();
                if (packageInfo.requestedPermissions != null && packageInfo.requestedPermissionsFlags != null) {
                    for (int i = 0; i < packageInfo.requestedPermissions.length; i++) {
                        String perm = packageInfo.requestedPermissions[i];
                        if (bridgePermPolicy) {
                            Integer override = top.niunaijun.blackbox.bridge.GuestBridgePlugins.checkPermissionOverride(perm);
                            if (override != null) {
                                if (override == PackageManager.PERMISSION_GRANTED) {
                                    packageInfo.requestedPermissionsFlags[i] |= PackageInfo.REQUESTED_PERMISSION_GRANTED;
                                } else {
                                    packageInfo.requestedPermissionsFlags[i] &= ~PackageInfo.REQUESTED_PERMISSION_GRANTED;
                                }
                                continue;
                            }
                        }
                        // Legacy audio grants are compatibility-only. Strict isolation
                        // must report the guest permission store's result without forcing
                        // host-backed audio permissions to appear granted.
                        if (!top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                                && perm != null && (perm.equals(android.Manifest.permission.RECORD_AUDIO)
                                || perm.equals("android.permission.FOREGROUND_SERVICE_MICROPHONE")
                                || perm.equals(android.Manifest.permission.MODIFY_AUDIO_SETTINGS)
                                || perm.equals(android.Manifest.permission.CAPTURE_AUDIO_OUTPUT))) {
                            packageInfo.requestedPermissionsFlags[i] |= PackageInfo.REQUESTED_PERMISSION_GRANTED;
                        }
                    }
                }
                if (top.niunaijun.blackbox.core.IOCore.get().isRedirectEnabled()
                        && BActivityThread.isThreadInit()
                        && packageInfo.applicationInfo != null) {
                    top.niunaijun.blackbox.core.IOCore.spoofApplicationInfo(packageInfo.applicationInfo);
                }
                return packageInfo;
            }
            if (packageName != null && isSuspiciousPackageProbe(packageName)) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", packageName, "BLOCKED",
                            "getPackageInfo_host_or_vm_probe,flags=" + flags);
                }
                return null;
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getPackageUid")
    public static class GetPackageUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            if (args != null && args.length > 0 && args[0] instanceof String) {
                String pkg = (String) args[0];
                if (shouldBlockGuestHostPackageMetadata(pkg)) {
                    if (NativeCore.isSfiAuditEnabled()) {
                        NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", pkg, "BLOCKED",
                                "getPackageUid_host_container_metadata");
                    }
                    return -1;
                }
                if (BlackBoxCore.getBPackageManager().isInstalled(pkg, BActivityThread.getUserId())) {
                    return BlackBoxCore.getHostUid();
                }
                if (AppSystemEnv.shouldBlockHostGoogleFallback(
                        new Intent().setPackage(pkg), BActivityThread.getUserId())) {
                    return -1;
                }
                // In strict isolation, resolve only virtual packages or explicitly
                // allowlisted host system packages. Do not ask the host PM about
                // arbitrary guest-supplied package names.
                if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                        && !AppSystemEnv.isOpenPackage(pkg)) {
                    return -1;
                }
            }
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getProviderInfo")
    public static class GetProviderInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName requestedComponent = (ComponentName) args[0];
            if (shouldBlockGuestHostPackageMetadata(requestedComponent.getPackageName())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA",
                            requestedComponent.getPackageName(), "BLOCKED",
                            "getProviderInfo_host_container_metadata");
                }
                return null;
            }
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().getProviderInfo(componentName, flags, BlackBoxCore.getUserId());
            if (providerInfo != null)
                return providerInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getReceiverInfo")
    public static class GetReceiverInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName requestedComponent = (ComponentName) args[0];
            if (shouldBlockGuestHostPackageMetadata(requestedComponent.getPackageName())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA",
                            requestedComponent.getPackageName(), "BLOCKED",
                            "getReceiverInfo_host_container_metadata");
                }
                return null;
            }
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo receiverInfo = BlackBoxCore.getBPackageManager().getReceiverInfo(componentName, flags, BlackBoxCore.getUserId());
            if (receiverInfo != null)
                return receiverInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getActivityInfo")
    public static class GetActivityInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName requestedComponent = (ComponentName) args[0];
            if (shouldBlockGuestHostPackageMetadata(requestedComponent.getPackageName())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA",
                            requestedComponent.getPackageName(), "BLOCKED",
                            "getActivityInfo_host_container_metadata");
                }
                return null;
            }
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ActivityInfo activityInfo = BlackBoxCore.getBPackageManager().getActivityInfo(componentName, flags, BlackBoxCore.getUserId());
            if (activityInfo != null)
                return activityInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getServiceInfo")
    public static class GetServiceInfo extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName requestedComponent = (ComponentName) args[0];
            if (shouldBlockGuestHostPackageMetadata(requestedComponent.getPackageName())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA",
                            requestedComponent.getPackageName(), "BLOCKED",
                            "getServiceInfo_host_container_metadata");
                }
                return null;
            }
            ComponentName componentName = (ComponentName) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ServiceInfo serviceInfo = BlackBoxCore.getBPackageManager().getServiceInfo(componentName, flags, BlackBoxCore.getUserId());
            if (serviceInfo != null)
                return serviceInfo;
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("getInstalledApplications")
    public static class GetInstalledApplications extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<ApplicationInfo> installedApplications = BlackBoxCore.getBPackageManager().getInstalledApplications(flags, BlackBoxCore.getUserId());
            if (installedApplications != null
                    && top.niunaijun.blackbox.core.IOCore.get().isRedirectEnabled()
                    && BActivityThread.isThreadInit()) {
                for (ApplicationInfo ai : installedApplications) {
                    top.niunaijun.blackbox.core.IOCore.spoofApplicationInfo(ai);
                }
            }
            if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                NativeCore.recordJavaAuditEvent(
                        "PM_QUERY",
                        "JAVA",
                        "getInstalledApplications",
                        "SPOOFED",
                        "flags=" + flags + ",count=" + (installedApplications == null ? 0 : installedApplications.size()));
            }
            return ParceledListSliceCompat.create(installedApplications);
        }
    }

    @ProxyMethod("getInstalledPackages")
    public static class GetInstalledPackages extends MethodHook {

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[0]);
            List<PackageInfo> installedPackages = BlackBoxCore.getBPackageManager().getInstalledPackages(flags, BlackBoxCore.getUserId());
            if (installedPackages != null
                    && top.niunaijun.blackbox.core.IOCore.get().isRedirectEnabled()
                    && BActivityThread.isThreadInit()) {
                for (PackageInfo pi : installedPackages) {
                    if (pi != null && pi.applicationInfo != null) {
                        top.niunaijun.blackbox.core.IOCore.spoofApplicationInfo(pi.applicationInfo);
                    }
                }
            }
            if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                NativeCore.recordJavaAuditEvent(
                        "PM_QUERY",
                        "JAVA",
                        "getInstalledPackages",
                        "SPOOFED",
                        "flags=" + flags + ",count=" + (installedPackages == null ? 0 : installedPackages.size()));
            }
            return ParceledListSliceCompat.create(installedPackages);
        }
    }

    @ProxyMethod("getApplicationInfo")
    public static class GetApplicationInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String packageName = (String) args[0];

            int flags = MethodParameterUtils.toInt(args[1]);

            if (AppSystemEnv.shouldBlockHostPackageMetadata(
                    top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled(),
                    isGuestInitiatedCall(), packageName, BlackBoxCore.getHostPkg())) {
                if (NativeCore.isSfiAuditEnabled()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", packageName, "BLOCKED",
                            "getApplicationInfo_host_container_metadata,flags=" + flags);
                }
                return null;
            }

            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, flags, BlackBoxCore.getUserId());
            if (applicationInfo != null) {
                if (top.niunaijun.blackbox.core.IOCore.get().isRedirectEnabled()
                        && BActivityThread.isThreadInit()) {
                    top.niunaijun.blackbox.core.IOCore.spoofApplicationInfo(applicationInfo);
                }
                return applicationInfo;
            }
            if (isSuspiciousPackageProbe(packageName)) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                    NativeCore.recordJavaAuditEvent(
                            "PM_QUERY", "JAVA", packageName, "BLOCKED", "getApplicationInfo_probe,flags=" + flags);
                }
                return null;
            }
            if (AppSystemEnv.isOpenPackage(packageName)) {
                return method.invoke(who, args);
            }
            return null;
        }
    }

    @ProxyMethod("queryContentProviders")
    public static class QueryContentProviders extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int flags = MethodParameterUtils.toInt(args[2]);
            List<ProviderInfo> providers = BlackBoxCore.getBPackageManager().
                    queryContentProviders(BlackBoxCore.getAppProcessName(), BlackBoxCore.getBUid(), flags, BlackBoxCore.getUserId());
            return ParceledListSliceCompat.create(providers);
        }
    }

    @ProxyMethod("queryIntentActivities")
    public static class QueryIntentActivities extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            int flagsIndex = MethodParameterUtils.getIndex(args, Number.class);
            int flags = flagsIndex != -1 ? MethodParameterUtils.toInt(args[flagsIndex]) : 0;
            // This resolver is virtual-only; query the in-container package manager
            // even when the matching Google package is installed in the virtual user.
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager()
                    .queryIntentActivities(intent, flags, type, BActivityThread.getUserId());
            return ParceledListSliceCompat.create(resolves);
        }
    }

    @ProxyMethod("queryIntentServices")
    public static class QueryIntentServices extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            int flagsIndex = MethodParameterUtils.getIndex(args, Number.class);
            int flags = flagsIndex != -1 ? MethodParameterUtils.toInt(args[flagsIndex]) : 0;
            // This resolver is virtual-only; query the in-container package manager
            // even when the matching Google package is installed in the virtual user.
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager()
                    .queryIntentServices(intent, flags, BActivityThread.getUserId());
            return ParceledListSliceCompat.create(resolves);
        }
    }

    @ProxyMethod("queryIntentReceivers")
    public static class QueryBroadcastReceivers extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            Intent intent = MethodParameterUtils.getFirstParam(args, Intent.class);
            String type = MethodParameterUtils.getFirstParam(args, String.class);
            int flagsIndex = MethodParameterUtils.getIndex(args, Number.class);
            int flags = flagsIndex != -1 ? MethodParameterUtils.toInt(args[flagsIndex]) : 0;
            List<ResolveInfo> resolves = BlackBoxCore.getBPackageManager()
                    .queryBroadcastReceivers(intent, flags, type, BActivityThread.getUserId());
            if (resolves == null) {
                resolves = new ArrayList<>();
            }
            if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                    && AppSystemEnv.shouldBlockHostGoogleFallback(intent, BActivityThread.getUserId())) {
                // No virtual receiver matched; do not leak a receiver from the host phone.
            } else if (AppSystemEnv.targetsHostGooglePackage(intent)) {
                return method.invoke(who, args);
            }
            Slog.d(TAG, "queryIntentReceivers: " + resolves);

            
            if (BuildCompat.isN()) {
                return ParceledListSliceCompat.create(resolves);
            }

            
            return resolves;
        }
    }

    @ProxyMethod("resolveContentProvider")
    public static class ResolveContentProvider extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String authority = (String) args[0];
            int flags = MethodParameterUtils.toInt(args[1]);
            ProviderInfo providerInfo = BlackBoxCore.getBPackageManager().resolveContentProvider(authority, flags, BActivityThread.getUserId());
            if (providerInfo == null) {
                if (AppSystemEnv.shouldBlockHostGoogleProviderFallback(authority, BActivityThread.getUserId())) {
                    return null;
                }
                return method.invoke(who, args);
            }
            return providerInfo;
        }
    }

    @ProxyMethod("canRequestPackageInstalls")
    public static class CanRequestPackageInstalls extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            MethodParameterUtils.replaceFirstAppPkg(args);
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getInstallerPackageName")
    public static class GetInstallerPackageName extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String target = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : "";
            if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                    && (BlackBoxCore.getBPackageManager().isInstalled(target, BActivityThread.getUserId())
                    || !AppSystemEnv.isOpenPackage(target))) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", target, "BLOCKED",
                            "getInstallerPackageName_host_fallback");
                }
                // Virtual install-source metadata is not persisted yet.
                return null;
            }
            if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", target, "ALLOWED", "getInstallerPackageName");
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getInstallSourceInfo")
    public static class GetInstallSourceInfo extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String target = (args != null && args.length > 0 && args[0] instanceof String) ? (String) args[0] : "";
            if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()
                    && (BlackBoxCore.getBPackageManager().isInstalled(target, BActivityThread.getUserId())
                    || !AppSystemEnv.isOpenPackage(target))) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", target, "BLOCKED",
                            "getInstallSourceInfo_host_fallback");
                }
                // Virtual install-source metadata is not persisted yet.
                return null;
            }
            if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", target, "ALLOWED", "getInstallSourceInfo");
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getPackagesForUid")
    public static class GetPackagesForUid extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            int origUid = (Integer) args[0];
            if (origUid == BlackBoxCore.getHostUid()
                    && AppSystemEnv.isGooglePackage(BActivityThread.getAppPackageName())) {
                List<PackageInfo> installed = BlackBoxCore.getBPackageManager()
                        .getInstalledPackages(0, BActivityThread.getUserId());
                if (installed != null && !installed.isEmpty()) {
                    String[] names = new String[installed.size()];
                    for (int i = 0; i < installed.size(); i++) {
                        names[i] = installed.get(i).packageName;
                    }
                    return names;
                }
            }
            int queryUid = (origUid == BlackBoxCore.getHostUid()) ? BActivityThread.getBUid() : origUid;
            String[] packagesForUid = BlackBoxCore.getBPackageManager().getPackagesForUid(queryUid);
            Slog.d(TAG, queryUid + " , " + BActivityThread.getAppProcessName() + " GetPackagesForUid: " + Arrays.toString(packagesForUid));
            if (packagesForUid != null && packagesForUid.length > 0) {
                return packagesForUid;
            }
            if (origUid == BlackBoxCore.getHostUid()) {
                String appPkg = BActivityThread.getAppPackageName();
                return appPkg != null ? new String[]{appPkg} : null;
            }
            if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()) {
                if (NativeCore.isSfiAuditEnabled() && isGuestInitiatedCall()) {
                    NativeCore.recordJavaAuditEvent("PM_QUERY", "JAVA", String.valueOf(origUid), "BLOCKED",
                            "getPackagesForUid_host_fallback");
                }
                return new String[0];
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("getSharedLibraries")
    public static class GetSharedLibraries extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            return ParceledListSliceCompat.create(new ArrayList<>());
        }
    }

    @ProxyMethod("getComponentEnabledSetting")
    public static class getComponentEnabledSetting extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ComponentName componentName = (ComponentName) args[0];
            String packageName = componentName.getPackageName();
            ApplicationInfo applicationInfo = BlackBoxCore.getBPackageManager().getApplicationInfo(packageName,0, BActivityThread.getUserId());





            if(applicationInfo != null){
                return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
            }
            if (AppSystemEnv.isOpenPackage(componentName)) {
                return method.invoke(who, args);
            }
            throw new IllegalArgumentException();
        }
    }





    @ProxyMethod("checkPermission")
    public static class SimpleAudioPermissionHook extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            Integer bridgeOverride = top.niunaijun.blackbox.bridge.GuestBridgePlugins.checkPermissionOverride(permission);
            if (bridgeOverride != null) {
                return bridgeOverride;
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(permission)
                    && AppSystemEnv.shouldGrantFakePackageSignaturePermission(
                    top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled(),
                    packageName,
                    AppSystemEnv.isVirtualGooglePackageInstalled(packageName, BActivityThread.getUserId()))) {
                return PackageManager.PERMISSION_GRANTED;
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(permission)
                    && top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()) {
                return PackageManager.PERMISSION_DENIED;
            }

            if (packageName != null
                    && BlackBoxCore.getBPackageManager().isInstalled(packageName, BActivityThread.getUserId())) {
                if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()) {
                    return top.niunaijun.blackbox.core.system.pm.BPackageManagerService.get()
                            .checkVirtualPermission(packageName, permission, BActivityThread.getUserId());
                }
                // Compatibility mode preserves legacy host-backed behavior until strict
                // mode has a complete guest permission request and consent UI.
                if (isAudioPermission(permission) || isStorageOrMediaPermission(permission)
                        || isNotificationOrXiaomiPermission(permission)) {
                    return PackageManager.PERMISSION_GRANTED;
                }
                args[1] = BlackBoxCore.getHostPkg();
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkSelfPermission")
    public static class CheckSelfPermission extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            Integer bridgeOverride = top.niunaijun.blackbox.bridge.GuestBridgePlugins.checkPermissionOverride(permission);
            if (bridgeOverride != null) {
                return bridgeOverride;
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(permission)
                    && AppSystemEnv.shouldGrantFakePackageSignaturePermission(
                    top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled(),
                    packageName,
                    AppSystemEnv.isVirtualGooglePackageInstalled(packageName, BActivityThread.getUserId()))) {
                return PackageManager.PERMISSION_GRANTED;
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(permission)
                    && top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()) {
                return PackageManager.PERMISSION_DENIED;
            }

            if (packageName != null
                    && BlackBoxCore.getBPackageManager().isInstalled(packageName, BActivityThread.getUserId())) {
                if (top.niunaijun.blackbox.core.env.VirtualizationPolicy.isStrictIsolationEnabled()) {
                    return top.niunaijun.blackbox.core.system.pm.BPackageManagerService.get()
                            .checkVirtualPermission(packageName, permission, BActivityThread.getUserId());
                }
                // Preserve compatibility-mode behavior; strict mode is guest-scoped.
                if (isAudioPermission(permission) || isStorageOrMediaPermission(permission)
                        || isNotificationOrXiaomiPermission(permission)) {
                    return PackageManager.PERMISSION_GRANTED;
                }
                args[1] = BlackBoxCore.getHostPkg();
            }
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("shouldShowRequestPermissionRationale")
    public static class ShouldShowRequestPermissionRationale extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String permission = (String) args[0];
            String packageName = (String) args[1];
            if (top.niunaijun.blackbox.bridge.GuestBridgePlugins.checkPermissionOverride(permission) != null) {
                return false;
            }
            
            
            if (isAudioPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for audio permission: " + permission);
                return false;
            }

            
            if (isStorageOrMediaPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for storage/media permission: " + permission);
                return false;
            }
            
            
            if (isNotificationOrXiaomiPermission(permission)) {
                Slog.d(TAG, "ShouldShowRequestPermissionRationale: Not showing rationale for notification/Xiaomi permission: " + permission);
                return false;
            }
            
            
            return method.invoke(who, args);
        }
    }

    @ProxyMethod("requestPermissions")
    public static class RequestPermissions extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String[] permissions = (String[]) args[0];
            String packageName = (String) args[1];
            
            
            
            if (permissions != null) {
                Slog.d(TAG, "RequestPermissions: Allowing permission request flow for: " + java.util.Arrays.toString(permissions));
            }
            
            return method.invoke(who, args);
        }
    }

    
    private static boolean isStorageOrMediaPermission(String permission) {
        if (permission == null) return false;
        
        if (permission.equals(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                || permission.equals(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            return true;
        }
        
        if (permission.equals(android.Manifest.permission.READ_MEDIA_AUDIO)
                || permission.equals(android.Manifest.permission.READ_MEDIA_VIDEO)
                || permission.equals(android.Manifest.permission.READ_MEDIA_IMAGES)
                || permission.equals("android.permission.READ_MEDIA_VISUAL")
                || permission.equals("android.permission.READ_MEDIA_AURAL")
                || permission.equals(android.Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            return true;
        }
        
        if (permission.equals("android.permission.READ_MEDIA_AUDIO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VIDEO_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_IMAGES_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                || permission.equals("android.permission.READ_MEDIA_AURAL_USER_SELECTED")) {
            return true;
        }
        return false;
    }

    
    private static boolean isAudioPermission(String permission) {
        if (permission == null) return false;
        return permission.equals(android.Manifest.permission.RECORD_AUDIO)
                || permission.equals(android.Manifest.permission.CAPTURE_AUDIO_OUTPUT)
                || permission.equals(android.Manifest.permission.MODIFY_AUDIO_SETTINGS)
                || permission.equals("android.permission.FOREGROUND_SERVICE_MICROPHONE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CAMERA")
                || permission.equals("android.permission.FOREGROUND_SERVICE_LOCATION")
                || permission.equals("android.permission.FOREGROUND_SERVICE_HEALTH")
                || permission.equals("android.permission.FOREGROUND_SERVICE_DATA_SYNC")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
                || permission.equals("android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED")
                || permission.equals("android.permission.FOREGROUND_SERVICE_PHONE_CALL")
                || permission.equals("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE");
    }
    
    
    private static boolean isNotificationOrXiaomiPermission(String permission) {
        if (permission == null) return false;
        
        
        if (permission.equals("android.permission.POST_NOTIFICATIONS")) {
            return true;
        }
        
        
        if (permission.equals("miui.permission.USE_INTERNAL_GENERAL_API") ||
            permission.equals("miui.permission.OPTIMIZE_POWER") ||
            permission.equals("miui.permission.RUN_IN_BACKGROUND") ||
            permission.equals("miui.permission.POST_NOTIFICATIONS") ||
            permission.equals("miui.permission.AUTO_START") ||
            permission.equals("miui.permission.BACKGROUND_POPUP_WINDOW") ||
            permission.equals("miui.permission.SHOW_WHEN_LOCKED") ||
            permission.equals("miui.permission.TURN_SCREEN_ON")) {
            return true;
        }
        
        return false;
    }

    @ProxyMethod("setSplashScreenTheme")
    public static class SetSplashScreenTheme extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            
            
            
            String packageName = args.length > 0 ? (String) args[0] : "unknown";
            Slog.d(TAG, "SetSplashScreenTheme: Bypassing UID check for package: " + packageName);
            
            
            boolean isXiaomi = BuildCompat.isMIUI() || 
                              Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                              Build.BRAND.toLowerCase().contains("xiaomi") ||
                              Build.DISPLAY.toLowerCase().contains("hyperos");
                              
            if (isXiaomi) {
                Slog.d(TAG, "SetSplashScreenTheme: Detected Xiaomi/HyperOS, using enhanced bypass");
                
                return null;
            }
            
            
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "SetSplashScreenTheme: SecurityException caught, bypassing: " + e.getMessage());
                return null;
            } catch (Exception e) {
                
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "SetSplashScreenTheme: SecurityException (wrapped) caught, bypassing: " + e.getCause().getMessage());
                    return null;
                }
                throw e; 
            }
        }
    }

    
    public static class XiaomiSecurityBypass extends MethodHook {
        private static final String[] XIAOMI_SECURITY_METHODS = {
            "setApplicationEnabledSetting",
            "setComponentEnabledSetting", 
            "setInstallLocation",
            "setInstallerPackageName",
            "setPackageStoppedState",
            "setSystemAppState",
            "setApplicationCategoryHint",
            "setApplicationHiddenSettingAsUser",
            "setBlockUninstallForUser",
            "setDefaultBrowserPackageNameAsUser",
            "setDistractingPackageRestrictionsAsUser",
            "setPackagesSuspendedAsUser",
            "setUpdateAvailable",
            "setRequiredForSystemUser",
            "setSystemAppHiddenUntilInstalled",
            "setHarmfulAppWarningEnabled",
            "setKeepUninstalledPackages",
            "verifyIntentFilter",
            "verifyPendingInstall",
            "extendVerificationTimeout",
            "setDefaultHomeActivity",
            "resetApplicationPreferences",
            "clearApplicationProfileData",
            "clearApplicationUserData",
            "deleteApplicationCacheFiles",
            "deleteApplicationCacheFilesAsUser",
            "freeStorageAndNotify",
            "freeStorage",
            "movePackage",
            "movePackageToSd",
            "movePrimaryStorage"
        };

        @Override
        public boolean isEnable() {
            
            return BuildCompat.isMIUI() || 
                   Build.MANUFACTURER.toLowerCase().contains("xiaomi") ||
                   Build.BRAND.toLowerCase().contains("xiaomi") ||
                   Build.DISPLAY.toLowerCase().contains("hyperos");
        }

        @Override
        public String getMethodName() {
            return null; 
        }

        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();
            
            
            for (String securityMethod : XIAOMI_SECURITY_METHODS) {
                if (securityMethod.equals(methodName)) {
                    Slog.d(TAG, "XiaomiSecurityBypass: Intercepting " + methodName + " on Xiaomi/HyperOS");
                    
                    
                    if (method.getReturnType() == void.class) {
                        return null;
                    }
                    
                    else if (method.getReturnType() == boolean.class) {
                        return true;
                    }
                    
                    else if (method.getReturnType() == int.class) {
                        return 0;
                    }
                    
                    else {
                        return null;
                    }
                }
            }
            
            
            try {
                return method.invoke(who, args);
            } catch (SecurityException e) {
                Slog.w(TAG, "XiaomiSecurityBypass: SecurityException in " + methodName + ", bypassing: " + e.getMessage());
                
                if (method.getReturnType() == boolean.class) {
                    return false;
                } else if (method.getReturnType() == int.class) {
                    return -1;
                } else {
                    return null;
                }
            } catch (Exception e) {
                if (e.getCause() instanceof SecurityException) {
                    Slog.w(TAG, "XiaomiSecurityBypass: SecurityException (wrapped) in " + methodName + ", bypassing: " + e.getCause().getMessage());
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    } else if (method.getReturnType() == int.class) {
                        return -1;
                    } else {
                        return null;
                    }
                }
                throw e;
            }
        }
    }
}
