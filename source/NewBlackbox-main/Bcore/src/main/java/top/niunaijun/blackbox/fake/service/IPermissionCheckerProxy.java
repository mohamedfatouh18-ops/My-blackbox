package top.niunaijun.blackbox.fake.service;

import android.content.pm.PackageManager;

import java.lang.reflect.Method;

import top.niunaijun.blackbox.bridge.GuestBridgePlugins;

public class IPermissionCheckerProxy extends SimpleSystemServiceProxy {
    public IPermissionCheckerProxy() {
        super("permission_checker", "android.permission.IPermissionChecker$Stub");
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if ("checkPermission".equals(method.getName()) && args != null && args.length > 0 && args[0] instanceof String) {
            String perm = (String) args[0];
            Integer override = GuestBridgePlugins.checkPermissionOverride(perm);
            if (override != null) {
                return override == PackageManager.PERMISSION_GRANTED ? 0 : 2;
            }
            if ("android.permission.FAKE_PACKAGE_SIGNATURE".equals(perm)) {
                // This compatibility permission is guest-scoped. Never grant it
                // to arbitrary callers or merely because a Google package exists
                // on the host device.
                if (top.niunaijun.blackbox.app.BActivityThread.isThreadInit()) {
                    String guestPackage = top.niunaijun.blackbox.app.BActivityThread.getAppPackageName();
                    int guestUserId = top.niunaijun.blackbox.app.BActivityThread.getUserId();
                    boolean installedInGuest = guestPackage != null
                            && top.niunaijun.blackbox.core.env.AppSystemEnv
                                    .isVirtualGooglePackageInstalled(guestPackage, guestUserId);
                    if (top.niunaijun.blackbox.core.env.AppSystemEnv
                            .shouldGrantFakePackageSignaturePermission(
                                    top.niunaijun.blackbox.core.env.VirtualizationPolicy
                                            .isStrictIsolationEnabled(),
                                    guestPackage, installedInGuest)) {
                        return 0;
                    }
                    return 2;
                }
                // Host-side callers retain the platform's original decision.
            }
        }
        return super.invoke(proxy, method, args);
    }
}
