package top.niunaijun.blackbox.core.env;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;


public class AppSystemEnv {
    private static final List<String> sSystemPackages = new ArrayList<>();
    private static final List<String> sSuPackages = new ArrayList<>();

    private static final List<String> sPreInstallPackages = new ArrayList<>();

    static {
        sSystemPackages.add("android");
        sSystemPackages.add("com.google.android.webview");
        sSystemPackages.add("com.google.android.webview.dev");
        sSystemPackages.add("com.google.android.webview.beta");
        sSystemPackages.add("com.google.android.webview.canary");
        sSystemPackages.add("com.android.webview");
        sSystemPackages.add("com.android.camera");
        sSystemPackages.add("com.android.talkback");
        sSystemPackages.add("com.miui.gallery");

        sSystemPackages.add("com.google.android.inputmethod.latin");

        sSystemPackages.add("com.huawei.webview");

        sSystemPackages.add("com.coloros.safecenter");
        sSystemPackages.add("com.android.providers.downloads");
        sSystemPackages.add("com.android.providers.contacts");
        sSystemPackages.add("com.android.providers.calendar");
        sSystemPackages.add("com.android.documentsui");
        sSystemPackages.add("com.google.android.documentsui");
        sSystemPackages.add("com.android.permissioncontroller");
        sSystemPackages.add("com.android.chrome");

        sSuPackages.add("com.noshufou.android.su");
        sSuPackages.add("com.noshufou.android.su.elite");
        sSuPackages.add("eu.chainfire.supersu");
        sSuPackages.add("com.koushikdutta.superuser");
        sSuPackages.add("com.thirdparty.superuser");
        sSuPackages.add("com.yellowes.su");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && Build.VERSION.SDK_INT < 29) {
            // Reserved for older Android overrides.
        }
    }

    /**
     * Compares encoded signer certificates as exact, order-independent sets.
     * A partial overlap is not a signature match.
     */
    public static boolean areSigningCertificateSetsEqual(byte[][] first, byte[][] second) {
        if (first == null || second == null || first.length == 0 || first.length != second.length) return false;
        boolean[] matched = new boolean[second.length];
        for (byte[] left : first) {
            if (left == null) return false;
            boolean found = false;
            for (int i = 0; i < second.length; i++) {
                if (!matched[i] && second[i] != null && java.security.MessageDigest.isEqual(left, second[i])) {
                    matched[i] = true;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }
    public static boolean isOpenPackage(String packageName) {
        // Core Google package IDs must never be exposed through the host PackageManager
        // while strict isolation is enabled, even if a package is also in an allowlist.
        if (VirtualizationPolicy.isStrictIsolationEnabled() && isGooglePackage(packageName)) {
            return false;
        }
        return sSystemPackages.contains(packageName) || isHostGooglePackage(packageName);
    }

    /**
     * In strict isolation, Google package lookups must never fall through to the host.
     * The virtual resolver is always queried first; this predicate only controls the
     * fallback after that virtual lookup has returned no result.
     */
    public static boolean shouldBlockHostGooglePackageFallback(boolean strictIsolation, String packageName) {
        return strictIsolation && isGooglePackage(packageName);
    }

    public static boolean shouldBlockHostGoogleFallback(Intent intent, int userId) {
        if (intent == null) {
            return false;
        }
        Intent target = intent.getComponent() == null && intent.getSelector() != null
                ? intent.getSelector() : intent;
        ComponentName component = target.getComponent();
        String packageName = component == null ? target.getPackage() : component.getPackageName();
        return shouldBlockHostGooglePackageFallback(
                VirtualizationPolicy.isStrictIsolationEnabled(), packageName);
    }

    /**
     * Blocks content-provider authority lookups that would otherwise fall back to
     * a Google package installed only on the host device.
     */
    public static boolean isGoogleProviderAuthority(String authority) {
        if (authority == null || authority.isEmpty()) {
            return false;
        }
        String[] prefixes = {
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.google.android.gsf.login",
                "com.android.vending"
        };
        for (String packageName : prefixes) {
            if (authority.equals(packageName) || authority.startsWith(packageName + ".")) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldBlockHostGoogleProviderFallback(String authority, int userId) {
        // Provider resolution is virtual-first. If it misses, never expose a host Google provider.
        return VirtualizationPolicy.isStrictIsolationEnabled()
                && isGoogleProviderAuthority(authority);
    }

    private static String providerPackageForAuthority(String authority) {
        if (authority == null) {
            return null;
        }
        if (authority.equals("com.android.vending") || authority.startsWith("com.android.vending.")) {
            return "com.android.vending";
        }
        if (authority.equals("com.google.android.gsf.login")
                || authority.startsWith("com.google.android.gsf.login.")) {
            return "com.google.android.gsf.login";
        }
        if (authority.equals("com.google.android.gsf") || authority.startsWith("com.google.android.gsf.")) {
            return "com.google.android.gsf";
        }
        return "com.google.android.gms";
    }

    public static boolean isOpenPackage(ComponentName componentName) {
        return componentName != null && isOpenPackage(componentName.getPackageName());
    }

    /**
     * Returns {@code true} if {@code packageName} is one of the core Google / microG
     * Play Services package IDs ({@code com.google.android.gms}, {@code com.android.vending},
     * {@code com.google.android.gsf}).
     */
    public static boolean isGooglePackage(String packageName) {
        return "com.android.vending".equals(packageName)
                || "com.google.android.gms".equals(packageName)
                || "com.google.android.gsf".equals(packageName)
                || "com.google.android.gsf.login".equals(packageName);
    }

    /**
     * Prevents guest-initiated package metadata queries from exposing the container
     * application's own host package while strict isolation is enabled. Internal
     * framework calls remain available because callers are distinguished at the hook.
     */
    public static boolean shouldBlockHostPackageMetadata(
            boolean strictIsolation, boolean guestInitiated,
            String packageName, String hostPackageName) {
        return strictIsolation && guestInitiated
                && packageName != null && !packageName.isEmpty()
                && hostPackageName != null && !hostPackageName.isEmpty()
                && packageName.equals(hostPackageName);
    }

    /**
     * The compatibility permission is granted only to a Google component that is
     * actually installed in the active virtual user when strict isolation is enabled.
     * This is permission gating only; it does not synthesize or spoof APK signatures.
     */
    public static boolean shouldGrantFakePackageSignaturePermission(
            boolean strictIsolation, String packageName, boolean installedInVirtualUser) {
        // The compatibility permission is reserved for the virtual GmsCore identity.
        // GSF, Play Store and arbitrary Google-namespaced packages must not receive it.
        // The caller must also prove that this exact package is installed in the
        // active virtual user; host-only presence is never sufficient.
        return "com.google.android.gms".equals(packageName) && installedInVirtualUser;
    }

    /**
     * Returns {@code true} when a virtual Google / microG package is installed inside
     * BlackBox for {@code userId}.
     */
    public static boolean isVirtualGooglePackageInstalled(String packageName, int userId) {
        if (!isGooglePackage(packageName) || userId < 0) {
            return false;
        }
        try {
            if (BlackBoxCore.get().isServerProcess()) {
                return top.niunaijun.blackbox.core.system.pm.BPackageManagerService.get()
                        .isInstalled(packageName, userId);
            }
            return BlackBoxCore.getBPackageManager().isInstalled(packageName, userId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Returns {@code true} when {@code packageName} should be routed to the host phone's
     * Google Play Services instead of a virtualized in-container GMS / microG package.
     *
     * <p>If a virtual GMS / microG APK with that package name is installed in the active
     * virtual user, this returns {@code false} so all activity/service/provider/package
     * traffic routes to the virtualized microG inside BlackBox.</p>
     */
    public static boolean isHostGooglePackage(String packageName) {
        int userId = resolveActiveUserId();
        return isHostGooglePackage(packageName, userId);
    }

    public static boolean isHostGooglePackage(String packageName, int userId) {
        if (!isGooglePackage(packageName)) {
            return false;
        }
        // Strict mode must never silently expose a matching Google package from the host.
        if (VirtualizationPolicy.isStrictIsolationEnabled()) {
            return false;
        }
        return !isVirtualGooglePackageInstalled(packageName, userId);
    }

    private static int resolveActiveUserId() {
        try {
            if (BlackBoxCore.get().isBlackProcess()) {
                int uid = BActivityThread.getUserId();
                if (uid >= 0) return uid;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    public static boolean targetsHostGooglePackage(Intent intent) {
        if (intent == null) {
            return false;
        }
        if (intent.getComponent() == null && intent.getSelector() != null) {
            intent = intent.getSelector();
        }
        ComponentName component = intent.getComponent();
        String targetPkg = component == null ? intent.getPackage() : component.getPackageName();
        return isHostGooglePackage(targetPkg);
    }

    public static boolean isBlackPackage(String packageName) {
        if (BlackBoxCore.get().isHideRoot() && sSuPackages.contains(packageName)) {
            return true;
        }
        return false;
    }

    public static List<String> getPreInstallPackages() {
        return sPreInstallPackages;
    }
}
