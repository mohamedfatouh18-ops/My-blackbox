package top.niunaijun.blackbox.core.env;

import android.text.TextUtils;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.entity.AppConfig;

/**
 * Resolves the identity configured for the current virtual application process.
 *
 * This is a consistency check over BlackBox's process configuration and virtual
 * package registry. It is not an operating-system security boundary and must not
 * be used to authenticate an arbitrary remote Binder caller.
 */
public final class GuestProcessIdentity {
    private GuestProcessIdentity() {
    }

    /**
     * Returns the current guest identity only when the process configuration,
     * package installation state and virtual UID mapping agree. Returns null
     * for host/uninitialized processes or any inconsistent configuration.
     *
     * requestedPackage may be null when the intercepted API has no package
     * argument. requestedUid may be null when the API has no UID argument.
     */
    public static Identity resolveCurrent(String requestedPackage, Integer requestedUid) {
        if (!BActivityThread.isThreadInit()) return null;

        final AppConfig config;
        try {
            config = BActivityThread.getAppConfig();
        } catch (Throwable unavailableConfig) {
            return null;
        }
        if (config == null || config.token == null
                || TextUtils.isEmpty(config.packageName)
                || TextUtils.isEmpty(config.processName)
                || config.userId < 0 || config.buid < 0 || config.uid < 0) {
            return null;
        }

        if (requestedPackage != null && !config.packageName.equals(requestedPackage)) {
            return null;
        }

        // A guest process name is either the package name or one of its
        // package-scoped process names (package:name).
        if (!config.processName.equals(config.packageName)
                && !config.processName.startsWith(config.packageName + ":")) {
            return null;
        }

        try {
            BPackageManagerService packageManager = BPackageManagerService.get();
            if (!packageManager.isInstalled(config.packageName, config.userId)) {
                return null;
            }

            int appId = packageManager.getAppId(config.packageName);
            if (appId < 0) return null;

            int expectedUid = BUserHandle.getUid(config.userId, appId);
            // ProcessRecord.uid is the real host Linux UID (Process.myUid()),
            // while AppConfig.buid is BlackBox's virtual UID for this guest.
            // Never compare config.uid with the virtual package-manager UID.
            if (config.buid != expectedUid) return null;
            if (requestedUid != null && requestedUid.intValue() != expectedUid) {
                return null;
            }

            return new Identity(config.packageName, config.processName,
                    config.userId, expectedUid, config.token);
        } catch (Throwable inconsistentRegistry) {
            return null;
        }
    }

    public static final class Identity {
        public final String packageName;
        public final String processName;
        public final int userId;
        public final int uid;
        public final android.os.IBinder processToken;

        private Identity(String packageName, String processName, int userId,
                         int uid, android.os.IBinder processToken) {
            this.packageName = packageName;
            this.processName = processName;
            this.userId = userId;
            this.uid = uid;
            this.processToken = processToken;
        }
    }
}
