package top.niunaijun.blackbox.core.system.pm;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.PackageParser;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.RemoteException;
import android.text.TextUtils;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.bridge.BridgePolicy;
import top.niunaijun.blackbox.core.env.AppSystemEnv;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.core.system.user.BUserManagerService;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.entity.pm.InstalledPackage;
import top.niunaijun.blackbox.utils.AbiUtils;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.PackageParserCompat;


import static android.content.pm.PackageManager.MATCH_DIRECT_BOOT_UNAWARE;



public class BPackageManagerService extends IBPackageManagerService.Stub implements ISystemService {
    public static final String TAG = "BPackageManagerService";
    public static BPackageManagerService sService = new BPackageManagerService();
    private final Settings mSettings = new Settings();
    private final ComponentResolver mComponentResolver;
    private static final BUserManagerService sUserManager = BUserManagerService.get();
    private final List<PackageMonitor> mPackageMonitors = new ArrayList<>();

    final Map<String, BPackageSettings> mPackages = mSettings.mPackages;
    final Object mInstallLock = new Object();
    // Host package-change broadcasts may arrive while the virtual package
    // manager is being constructed. Serialize them with install/uninstall and
    // keep them from scanning until the initial systemReady scan has finished.
    private volatile boolean mSystemReady = false;

    public static BPackageManagerService get() {
        return sService;
    }

    public BPackageManagerService() {
        mComponentResolver = new ComponentResolver();
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.intent.action.PACKAGE_ADDED");
        filter.addAction("android.intent.action.PACKAGE_REMOVED");
        filter.addDataScheme("package");
        BlackBoxCore.getContext()
                .registerReceiver(mPackageChangedHandler, filter);
    }

    private final BroadcastReceiver mPackageChangedHandler = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (!TextUtils.isEmpty(action)) {
                if ("android.intent.action.PACKAGE_ADDED".equals(action) || "android.intent.action.PACKAGE_REMOVED".equals(action)) {
                    synchronized (mInstallLock) {
                        // The initial scan in systemReady() will observe changes
                        // received before readiness. Later scans must not overlap
                        // install, update, or uninstall filesystem transactions.
                        if (mSystemReady) {
                            rescanPackagesAndComponents();
                        }
                    }
                }
            }
        }
    };

    @Override
    public ApplicationInfo getApplicationInfo(String packageName, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        if (Objects.equals(packageName, BlackBoxCore.getHostPkg())) {
            try {
                return BlackBoxCore.getPackageManager().getApplicationInfo(packageName, flags);
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }
            return null;
        }
        flags = updateFlags(flags, userId);
        
        synchronized (mPackages) {
            
            BPackageSettings ps = mPackages.get(packageName);
            if (ps != null) {
                BPackage p = ps.pkg;
                return PackageManagerCompat.generateApplicationInfo(p, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ResolveInfo resolveService(Intent intent, int flags, String resolvedType, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> query = queryIntentServicesInternal(
                intent, resolvedType, flags, userId);
        if (query != null) {
            if (query.size() >= 1) {
                
                
                return query.get(0);
            }
        }
        return null;
    }

    private List<ResolveInfo> queryIntentServicesInternal(Intent intent, String resolvedType, int flags, int userId) {
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }
        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ServiceInfo si = getServiceInfo(comp, flags, userId);
            if (si != null) {
                
                
                
                
                final ResolveInfo ri = new ResolveInfo();
                ri.serviceInfo = si;
                list.add(ri);
            }
            return list;
        }

        
        synchronized (mPackages) {
            String pkgName = intent.getPackage();
            if (pkgName != null) {
                BPackageSettings bPackageSettings = mPackages.get(pkgName);
                if (bPackageSettings != null) {
                    final BPackage pkg = bPackageSettings.pkg;
                    return mComponentResolver.queryServices(intent, resolvedType, flags, pkg.services,
                            userId);
                }
            } else {
               return mComponentResolver.queryServices(intent, resolvedType, flags, userId);
            }
            return Collections.emptyList();
        }
    }

    @Override
    public ResolveInfo resolveActivity(Intent intent, int flags, String resolvedType, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
        return chooseBestActivity(intent, resolvedType, flags, resolves);
    }

    @Override
    public ProviderInfo resolveContentProvider(String authority, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        return mComponentResolver.queryProvider(authority, flags, userId);
    }

    @Override
    public ResolveInfo resolveIntent(Intent intent, String resolvedType, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
        return chooseBestActivity(intent, resolvedType, flags, resolves);
    }

    private ResolveInfo chooseBestActivity(Intent intent, String resolvedType,
                                           int flags, List<ResolveInfo> query) {
        if (query != null) {
            final int N = query.size();
            if (N == 1) {
                return query.get(0);
            } else if (N > 1) {
                
                
                ResolveInfo r0 = query.get(0);
                ResolveInfo r1 = query.get(1);
                
                
                if (r0.priority != r1.priority
                        || r0.preferredOrder != r1.preferredOrder
                        || r0.isDefault != r1.isDefault) {
                    return query.get(0);
                }
            }
        }
        return null;
    }

    private List<ResolveInfo> queryIntentActivities(Intent intent,
                                                    String resolvedType, int flags, int userId) {
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }

        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ActivityInfo ai = getActivity(comp, flags, userId);
            if (ai != null) {
                
                
                
                
                final ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
                return list;
            }
        }

        
        synchronized (mPackages) {
            return mComponentResolver.queryActivities(intent, resolvedType, flags, userId);
        }
    }

    @Override
    public List<ResolveInfo> queryIntentServices(
            Intent intent, int flags, int userId) {
        final String resolvedType = intent.resolveTypeIfNeeded(BlackBoxCore.getContext().getContentResolver());
        return this.queryIntentServicesInternal(intent, resolvedType, flags, userId);
    }

    private ActivityInfo getActivity(ComponentName component, int flags,
                                     int userId) {
        flags = updateFlags(flags, userId);
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getActivity(component);

            if (a != null) {
                BPackageSettings ps = mSettings.mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public PackageInfo getPackageInfo(String packageName, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        if (Objects.equals(packageName, BlackBoxCore.getHostPkg())) {
            try {
                return BlackBoxCore.getPackageManager().getPackageInfo(packageName, flags);
            } catch (PackageManager.NameNotFoundException e) {
                e.printStackTrace();
            }
            return null;
        }

        flags = updateFlags(flags, userId);
        BPackageSettings ps = null;
        
        synchronized (mPackages) {
            
            ps = mPackages.get(packageName);
        }
        if (ps != null) {
            return PackageManagerCompat.generatePackageInfo(ps, flags, ps.readUserState(userId), userId);
        }
        return null;
    }

    @Override
    public ServiceInfo getServiceInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Service s = mComponentResolver.getService(component);
            if (s != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateServiceInfo(
                        s, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ActivityInfo getReceiverInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getReceiver(component);
            if (a != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(
                        a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ActivityInfo getActivityInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Activity a = mComponentResolver.getActivity(component);

            if (a != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateActivityInfo(
                        a, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public ProviderInfo getProviderInfo(ComponentName component, int flags, int userId) {
        if (!sUserManager.exists(userId)) return null;
        synchronized (mPackages) {
            BPackage.Provider p = mComponentResolver.getProvider(component);
            if (p != null) {
                BPackageSettings ps = mPackages.get(component.getPackageName());
                if (ps == null) return null;
                return PackageManagerCompat.generateProviderInfo(
                        p, flags, ps.readUserState(userId), userId);
            }
        }
        return null;
    }

    @Override
    public List<ApplicationInfo> getInstalledApplications(int flags, int userId) {
        return getInstalledApplicationsListInternal(flags, userId, Binder.getCallingUid());
    }

    @Override
    public List<PackageInfo> getInstalledPackages(int flags, int userId) {
        final int callingUid = Binder.getCallingUid();



        if (!sUserManager.exists(userId)) return Collections.emptyList();

        
        synchronized (mPackages) {
            ArrayList<PackageInfo> list;
            list = new ArrayList<>(mPackages.size());
            for (BPackageSettings ps : mPackages.values()) {






                PackageInfo pi = getPackageInfo(ps.pkg.packageName, flags, userId);
                if (pi != null) {
                    list.add(pi);
                }
            }
            return new ArrayList<>(list);
        }
    }

    private List<ApplicationInfo> getInstalledApplicationsListInternal(int flags, int userId,
                                                                       int callingUid) {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        
        synchronized (mPackages) {
            ArrayList<ApplicationInfo> list;
            list = new ArrayList<>(mPackages.size());
            Collection<BPackageSettings> packageSettings = mPackages.values();
            for (BPackageSettings ps : packageSettings) {








                ApplicationInfo ai = PackageManagerCompat.generateApplicationInfo(ps.pkg, flags,
                        ps.readUserState(userId), userId);
                if (ai != null) {
                    list.add(ai);
                }
            }
            return list;
        }
    }

    @Override
    public List<ResolveInfo> queryIntentActivities(Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();
        final String pkgName = intent.getPackage();
        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }

        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ActivityInfo ai = getActivityInfo(comp, flags, userId);
            if (ai != null) {
                
                
                
                
                final ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
            }
            return list;
        }

        
        List<ResolveInfo> result;
        synchronized (mPackages) {
            if (pkgName != null) {
                BPackageSettings bPackageSettings = mPackages.get(pkgName);
                result = null;
                if (bPackageSettings != null) {
                    final BPackage pkg = bPackageSettings.pkg;

                    result = mComponentResolver.queryActivities(
                            intent, resolvedType, flags, pkg.activities, userId);
                }
                if (result == null) {
                    result = new ArrayList<>();
                }
                return result;
            }
            return mComponentResolver.queryActivities(intent, resolvedType, flags, userId);
        }
    }

    @Override
    public List<ResolveInfo> queryBroadcastReceivers(Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        ComponentName comp = intent.getComponent();
        if (comp == null) {
            if (intent.getSelector() != null) {
                intent = intent.getSelector();
                comp = intent.getComponent();
            }
        }
        if (comp != null) {
            final List<ResolveInfo> list = new ArrayList<>(1);
            final ActivityInfo ai = getReceiverInfo(comp, flags, userId);
            if (ai != null) {
                
                
                
                
                ResolveInfo ri = new ResolveInfo();
                ri.activityInfo = ai;
                list.add(ri);
            }
            return list;
        }

        
        synchronized (mPackages) {
            String pkgName = intent.getPackage();
            BPackageSettings bPackageSettings = mPackages.get(pkgName);
            if (bPackageSettings != null) {
                final BPackage pkg = bPackageSettings.pkg;
                return mComponentResolver.queryReceivers(
                        intent, resolvedType, flags, pkg.receivers, userId);
            } else {
                return mComponentResolver.queryReceivers(intent, resolvedType, flags, userId);
            }
        }
    }

    @Override
    public List<ProviderInfo> queryContentProviders(String processName, int uid, int flags, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return Collections.emptyList();

        List<ProviderInfo> providers = new ArrayList<>();
        providers.addAll(mComponentResolver.queryProviders(processName, null, flags, userId));
        return providers;
    }

    @Override
    public InstallResult installPackageAsUser(String file, InstallOption option, int userId) {
        synchronized (mInstallLock) {
            return installPackageAsUserLocked(file, option, userId);
        }
    }

    @Override
    public void uninstallPackageAsUser(String packageName, int userId) throws RemoteException {
        uninstallPackageAsUserInternal(packageName, userId);
    }

    private boolean uninstallPackageAsUserInternal(String packageName, int userId) {
        synchronized (mInstallLock) {
            synchronized (mPackages) {
                BPackageSettings ps = mPackages.get(packageName);
                // Permission cleanup must also run when the package record or installed
                // user state is already gone; otherwise a failed earlier uninstall can
                // leave stale grants that become active after a later reinstall.
                if (ps == null || !isInstalled(packageName, userId)) {
                    return BVirtualPermissionStore.forUser(userId).clearPackage(packageName);
                }
                // Shared APK files may be removed only when no other virtual user
                // still has this package installed. userState can retain records for
                // users whose installed flag is already false.
                boolean removeApp = !ps.hasOtherInstalledUsers(userId);
                BProcessManagerService.get().killPackageAsUser(packageName, userId);
                int result = BPackageInstallerService.get()
                        .uninstallPackageAsUser(ps, removeApp, userId);
                if (result < 0) {
                    Slog.e(TAG, "uninstallPackageAsUser failed for " + packageName
                            + " userId=" + userId + " result=" + result);
                    return false;
                }

                if (!BVirtualPermissionStore.forUser(userId).clearPackage(packageName)) {
                    Slog.e(TAG, "Unable to persist permission cleanup for " + packageName
                            + " userId=" + userId);
                    return false;
                }
                if (removeApp) {
                    mSettings.removePackage(packageName);
                    mComponentResolver.removeAllComponents(ps.pkg);
                } else {
                    // Keep the previous in-memory state if the AtomicFile commit fails.
                    // The data directory is already removed, but a retained package
                    // record lets cleanup be retried without losing package metadata.
                    BPackageUserState previousState = ps.userState.get(userId);
                    ps.removeUser(userId);
                    if (!ps.save()) {
                        if (previousState != null) {
                            ps.userState.put(userId, previousState);
                        }
                        Slog.e(TAG, "Unable to persist package state removal for "
                                + packageName + " userId=" + userId);
                        return false;
                    }
                }
                onPackageUninstalled(packageName, removeApp, userId);
                return true;
            }
        }
    }

    @Override
    public void uninstallPackage(String packageName) {
        synchronized (mInstallLock) {
            synchronized (mPackages) {
                BPackageSettings ps = mPackages.get(packageName);
                if (ps == null)
                    return;
                BProcessManagerService.get().killAllByPackageName(packageName);
                List<Integer> userIds = new ArrayList<>(ps.getUserIds());
                if (userIds.isEmpty() && ps.hasOtherInstalledUsers(-1)) {
                    // Do not delete shared files while an installed user is still
                    // recorded. An empty user-state map is otherwise a valid retry
                    // point after a previous attempt persisted all user removals.
                    Slog.e(TAG, "Refusing bulk uninstall while installed users remain: "
                            + packageName);
                    return;
                }

                // Persist each user-state removal before proceeding. If a later
                // user or shared-file cleanup fails, a retry can resume from the
                // remaining records instead of treating already-cleaned users as
                // still installed.
                int lastUserId = userIds.isEmpty() ? -1 : userIds.get(userIds.size() - 1);
                for (Integer userId : userIds) {
                    int result = BPackageInstallerService.get()
                            .uninstallPackageAsUser(ps, false, userId);
                    if (result < 0) {
                        Slog.e(TAG, "uninstallPackage failed for " + packageName
                                + " userId=" + userId + " result=" + result);
                        return;
                    }
                    if (!BVirtualPermissionStore.forUser(userId).clearPackage(packageName)) {
                        Slog.e(TAG, "Unable to persist permission cleanup for " + packageName
                                + " userId=" + userId);
                        return;
                    }

                    BPackageUserState previousState = ps.userState.get(userId);
                    BPackageUserState previousStateCopy = previousState == null
                            ? null : new BPackageUserState(previousState);
                    ps.removeUser(userId);
                    if (!ps.save()) {
                        if (previousStateCopy != null) {
                            ps.userState.put(userId, previousStateCopy);
                        }
                        Slog.e(TAG, "Unable to persist bulk package state removal for "
                                + packageName + " userId=" + userId);
                        return;
                    }
                    onPackageUninstalled(packageName, false, userId);
                }

                int removeResult = BPackageInstallerService.get()
                        .removeSharedApp(ps, lastUserId);
                if (removeResult < 0) {
                    Slog.e(TAG, "Unable to remove shared app files for " + packageName
                            + " result=" + removeResult);
                    return;
                }
                onPackageUninstalled(packageName, true, lastUserId);
                mSettings.removePackage(packageName);
                mComponentResolver.removeAllComponents(ps.pkg);
            }
        }
    }

    @Override
    public void clearPackage(String packageName, int userId) {
        if (!isInstalled(packageName, userId)) {
            return;
        }
        BProcessManagerService.get().killPackageAsUser(packageName, userId);
        BPackageSettings ps = mPackages.get(packageName);
        if (ps == null)
            return;
        int i = BPackageInstallerService.get().clearPackage(ps, userId);
        if (i < 0) {
            Slog.e(TAG, "clearPackage failed for " + packageName
                    + " userId=" + userId + " result=" + i);
            return;
        }
        // Clearing guest data also resets its virtual runtime permission consent.
        if (!BVirtualPermissionStore.forUser(userId).clearPackage(packageName)) {
            Slog.e(TAG, "Unable to persist permission reset after clearing "
                    + packageName + " for userId=" + userId);
        }
    }

    @Override
    public void stopPackage(String packageName, int userId) {
        BProcessManagerService.get().killPackageAsUser(packageName, userId);
    }

    @Override
    public void deleteUser(int userId) throws RemoteException {
        deleteUserSafely(userId);
    }

    /**
     * Removes every guest installation for a virtual user. The caller must not
     * remove the user record or data directories unless this method succeeds.
     */
    public boolean deleteUserSafely(int userId) {
        synchronized (mInstallLock) {
            List<String> packages;
            synchronized (mPackages) {
                packages = new ArrayList<>(mPackages.keySet());
            }
            for (String packageName : packages) {
                if (!uninstallPackageAsUserInternal(packageName, userId)) {
                    Slog.e(TAG, "Aborting virtual user deletion because package cleanup failed: "
                            + packageName + " userId=" + userId);
                    return false;
                }
            }
            // BUserManagerService owns the final whole-user permission-store wipe.
            // Keeping that operation in one place avoids duplicate deletion and
            // makes the user-removal sequence explicit and retryable.
            return true;
        }
    }

    /**
     * Checks a guest permission using guest manifest declarations and virtual
     * grants only. Android normal permissions are install-time grants and do
     * not require a consent record. Dangerous permissions require an explicit
     * virtual grant. Signature, privileged, special and unknown permissions
     * remain denied until their own virtual policy is implemented.
     */
    public int checkVirtualPermission(String packageName, String permissionName, int userId) {
        if (packageName == null || permissionName == null || !isInstalled(packageName, userId)) {
            return PackageManager.PERMISSION_DENIED;
        }
        PackageInfo info = getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
        if (info == null || info.requestedPermissions == null) {
            return PackageManager.PERMISSION_DENIED;
        }
        Set<String> declared = new HashSet<>(Arrays.asList(info.requestedPermissions));
        if (!declared.contains(permissionName)) {
            return PackageManager.PERMISSION_DENIED;
        }

        int protectionLevel = getKnownPermissionProtectionLevel(permissionName);
        if (protectionLevel == PermissionInfo.PROTECTION_NORMAL) {
            return PackageManager.PERMISSION_GRANTED;
        }
        if (protectionLevel != PermissionInfo.PROTECTION_DANGEROUS) {
            return PackageManager.PERMISSION_DENIED;
        }
        return BVirtualPermissionStore.forUser(userId).isGranted(packageName, permissionName, declared)
                ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
    }

    /**
     * Returns the base protection level from Android's permission registry.
     * Missing metadata is deliberately treated as unknown, never as normal.
     */
    private int getKnownPermissionProtectionLevel(String permissionName) {
        try {
            PermissionInfo permissionInfo = BlackBoxCore.getPackageManager()
                    .getPermissionInfo(permissionName, 0);
            return permissionInfo.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE;
        } catch (PackageManager.NameNotFoundException unknownPermission) {
            return -1;
        } catch (Throwable unavailablePermissionMetadata) {
            return -1;
        }
    }

    /**
     * Validates a complete runtime-permission request before it enters the guest consent broker.
     * Every requested permission must be declared by the guest package and classified as
     * dangerous by the host permission registry. Unknown and special permissions fail closed.
     */
    public boolean areDeclaredGrantableRuntimePermissions(String packageName,
                                                          String[] permissionNames,
                                                          int userId) {
        if (packageName == null || permissionNames == null || permissionNames.length == 0
                || permissionNames.length > 32 || !isInstalled(packageName, userId)) {
            return false;
        }
        PackageInfo info = getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
        if (info == null || info.requestedPermissions == null) return false;
        Set<String> declared = new HashSet<>(Arrays.asList(info.requestedPermissions));
        Set<String> seen = new HashSet<>();
        for (String permissionName : permissionNames) {
            if (permissionName == null || !seen.add(permissionName)
                    || !declared.contains(permissionName)
                    || !isGrantableRuntimePermission(permissionName)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Records an explicit guest consent only for Android dangerous runtime permissions.
     * Unknown, normal, signature, privileged and other special permissions are rejected
     * until a separate policy/consent path exists. Classification is fail-closed.
     */
    public boolean grantVirtualPermission(String packageName, String permissionName, int userId) {
        if (packageName == null || permissionName == null || !isInstalled(packageName, userId)) {
            return false;
        }
        PackageInfo info = getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
        if (info == null || info.requestedPermissions == null) return false;
        Set<String> declared = new HashSet<>(Arrays.asList(info.requestedPermissions));
        if (!declared.contains(permissionName) || !isGrantableRuntimePermission(permissionName)) {
            return false;
        }
        return BVirtualPermissionStore.forUser(userId).grant(packageName, permissionName, declared);
    }

    /**
     * Only permissions known to the Android host as dangerous runtime permissions
     * can enter this explicit-grant path. This is classification, not host consent:
     * no host permission is requested or granted here.
     */
    private boolean isGrantableRuntimePermission(String permissionName) {
        try {
            PermissionInfo permissionInfo = BlackBoxCore.getPackageManager()
                    .getPermissionInfo(permissionName, 0);
            return (permissionInfo.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                    == PermissionInfo.PROTECTION_DANGEROUS;
        } catch (PackageManager.NameNotFoundException unknownPermission) {
            return false;
        } catch (Throwable unavailablePermissionMetadata) {
            return false;
        }
    }

    public boolean revokeVirtualPermission(String packageName, String permissionName, int userId) {
        if (packageName == null || permissionName == null) return false;
        return BVirtualPermissionStore.forUser(userId).revoke(packageName, permissionName);
    }

    @Override
    public boolean isInstalled(String packageName, int userId) {
        if (!sUserManager.exists(userId)) return false;
        synchronized (mPackages) {
            BPackageSettings ps = mPackages.get(packageName);
            if (ps == null)
                return false;
            return ps.getInstalled(userId);
        }
    }

    @Override
    public List<InstalledPackage> getInstalledPackagesAsUser(int userId) {
        if (!sUserManager.exists(userId)) return Collections.emptyList();
        synchronized (mPackages) {
            List<InstalledPackage> installedPackages = new ArrayList<>();
            for (BPackageSettings ps : mPackages.values()) {
                if (ps.getInstalled(userId)) {
                    InstalledPackage installedPackage = new InstalledPackage();
                    installedPackage.userId = userId;
                    installedPackage.packageName = ps.pkg.packageName;
                    installedPackages.add(installedPackage);
                }
            }
            return installedPackages;
        }
    }

    @Override
    public String[] getPackagesForUid(int uid, int userId) throws RemoteException {
        if (!sUserManager.exists(userId)) return new String[]{};
        synchronized (mPackages) {
            List<String> packages = new ArrayList<>();
            for (BPackageSettings ps : mPackages.values()) {
                String packageName = ps.pkg.packageName;
                if (ps.getInstalled(userId) && getAppId(packageName) == uid) {
                    packages.add(packageName);
                }
            }
            if (packages.isEmpty()) {
                ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(getCallingPid());
                if (processByPid != null) {
                    packages.add(processByPid.getPackageName());
                }
            }
            return packages.toArray(new String[]{});
        }
    }

    private InstallResult installPackageAsUserLocked(String file, InstallOption option, int userId) {
        long l = System.currentTimeMillis();
        InstallResult result = new InstallResult();
        File apkFile = null;
        try {
            if (!sUserManager.exists(userId)) {
                sUserManager.createUser(userId);
            }
            if (option.isFlag(InstallOption.FLAG_URI_FILE)) {
                apkFile = new File(BEnvironment.getCacheDir(), UUID.randomUUID().toString() + ".apk");
                InputStream inputStream = BlackBoxCore.getContext().getContentResolver().openInputStream(Uri.parse(file));
                FileUtils.copyFile(inputStream, apkFile);
            } else {
                apkFile = new File(file);
            }



            PackageInfo packageArchiveInfo = BlackBoxCore.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (packageArchiveInfo == null) {
                return result.installError("getPackageArchiveInfo error.Please check whether APK is normal.");
            }

            
            String packageName = packageArchiveInfo.packageName;
            synchronized (mPackages) {
                BPackageSettings existing = mPackages.get(packageName);
                if (existing != null && !AppSystemEnv.isGooglePackage(packageName)) {
                    for (int owner : existing.getUserIds()) {
                        if (existing.getInstalled(owner) &&
                                BridgePolicy.isTestUser(owner) != BridgePolicy.isTestUser(userId)) {
                            return result.installError(packageName, "Package is installed in an incompatible virtual profile.");
                        }
                    }
                }
            }
            if (AppSystemEnv.isGooglePackage(packageName) && option.isFlag(InstallOption.FLAG_SYSTEM)) {
                return result.installError(packageName, "Cloning host system Google Play components is unsupported; install a virtual GMS / microG APK file instead.");
            }
            String hostPackageName = BlackBoxCore.getHostPkg();
            if (packageName.equals(hostPackageName)) {
                return result.installError("Cannot clone BlackBox app from within BlackBox. This would create infinite recursion and is not allowed for security reasons.");
            }
            
            
            if (packageName.contains("blackbox") || packageName.contains("niunaijun") || 
                packageName.contains("vspace") || packageName.contains("virtual")) {
                
                Slog.w(TAG, "Installing potentially BlackBox-related app: " + packageName + ". Proceed with caution.");
            }

            List<File> allApks = new ArrayList<>();
            allApks.add(apkFile);
            String[] collectedSplitPaths = null;
            String[] collectedSplitNames = null;
            PackageInfo hostPackageInfo = null;
            try {
                hostPackageInfo = BlackBoxCore.getPackageManager().getPackageInfo(packageName, 0);
            } catch (Throwable ignored) {
            }
            boolean matchesHostApk = option.isFlag(InstallOption.FLAG_SYSTEM)
                    || (hostPackageInfo != null && hostPackageInfo.applicationInfo != null
                    && apkFile.getAbsolutePath().equals(hostPackageInfo.applicationInfo.sourceDir));
            if (matchesHostApk && hostPackageInfo != null && hostPackageInfo.applicationInfo != null) {
                collectedSplitPaths = hostPackageInfo.applicationInfo.splitSourceDirs;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    collectedSplitNames = hostPackageInfo.applicationInfo.splitNames;
                }
            } else if ("base.apk".equals(apkFile.getName()) && apkFile.getParentFile() != null) {
                File[] siblings = apkFile.getParentFile().listFiles((dir, name) ->
                        name.startsWith("split_") && name.endsWith(".apk"));
                if (siblings != null && siblings.length > 0) {
                    Arrays.sort(siblings);
                    collectedSplitPaths = new String[siblings.length];
                    collectedSplitNames = new String[siblings.length];
                    for (int idx = 0; idx < siblings.length; idx++) {
                        collectedSplitPaths[idx] = siblings[idx].getAbsolutePath();
                        String splitName = siblings[idx].getName();
                        collectedSplitNames[idx] = splitName.substring("split_".length(), splitName.length() - ".apk".length());
                    }
                }
            }
            if (collectedSplitPaths != null) {
                for (String splitPath : collectedSplitPaths) {
                    if (!TextUtils.isEmpty(splitPath)) {
                        File splitFile = new File(splitPath);
                        if (splitFile.exists() && splitFile.isFile()) {
                            allApks.add(splitFile);
                        }
                    }
                }
            }

            boolean support = AbiUtils.isSupport(allApks);
            if (!support) {
                String msg = packageArchiveInfo.applicationInfo.loadLabel(BlackBoxCore.getPackageManager()) + "[" + packageArchiveInfo.packageName + "]";
                return result.installError(packageArchiveInfo.packageName,
                        msg + "\n" + (BlackBoxCore.is64Bit() ? "The box does not support 32-bit Application" : "The box does not support 64-bit Application"));
            }
            PackageParser.Package aPackage = parserApk(apkFile.getAbsolutePath());
            if (aPackage == null) {
                return result.installError("parser apk error.");
            }
            result.packageName = aPackage.packageName;

            if ((aPackage.splitCodePaths == null || aPackage.splitCodePaths.length == 0) && collectedSplitPaths != null) {
                aPackage.splitCodePaths = collectedSplitPaths;
                aPackage.splitNames = collectedSplitNames;
            }

            if (option.isFlag(InstallOption.FLAG_SYSTEM) && hostPackageInfo != null && hostPackageInfo.applicationInfo != null) {
                aPackage.applicationInfo = hostPackageInfo.applicationInfo;
                aPackage.splitCodePaths = hostPackageInfo.applicationInfo.splitSourceDirs;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    aPackage.splitNames = hostPackageInfo.applicationInfo.splitNames;
                }
            } else if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
                ApplicationInfo sysAi = BlackBoxCore.getPackageManager().getPackageInfo(aPackage.packageName, 0).applicationInfo;
                aPackage.applicationInfo = sysAi;
                if (sysAi != null) {
                    aPackage.splitCodePaths = sysAi.splitSourceDirs;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        aPackage.splitNames = sysAi.splitNames;
                    }
                }
            }
            BPackageSettings bPackageSettings = mSettings.getPackageLPw(aPackage.packageName, aPackage, option);

            
            BProcessManagerService.get().killPackageAsUser(aPackage.packageName, userId);

            int i = BPackageInstallerService.get().installPackageAsUser(bPackageSettings, userId);
            if (i < 0) {
                return result.installError("install apk error.");
            }
            synchronized (mPackages) {
                BPackageUserState previousUserState = bPackageSettings.userState.get(userId);
                BPackageUserState previousStateCopy = previousUserState == null
                        ? null : new BPackageUserState(previousUserState);
                bPackageSettings.setInstalled(true, userId);
                if (!bPackageSettings.save()) {
                    // AtomicFile keeps the last committed settings file. Restore the
                    // in-memory user state too, and do not publish resolver/monitor
                    // changes for an installation whose metadata was not committed.
                    if (previousStateCopy == null) {
                        bPackageSettings.userState.remove(userId);
                    } else {
                        bPackageSettings.userState.put(userId, previousStateCopy);
                    }
                    return result.installError(packageName,
                            "Unable to persist installed package settings.");
                }
            }
            mComponentResolver.removeAllComponents(bPackageSettings.pkg);
            mComponentResolver.addAllComponents(bPackageSettings.pkg);
            mSettings.scanPackage(aPackage.packageName);
            onPackageInstalled(bPackageSettings.pkg.packageName, userId);
            return result;
        } catch (Throwable t) {
            t.printStackTrace();
        } finally {
            if (apkFile != null && option.isFlag(InstallOption.FLAG_URI_FILE)) {
                FileUtils.deleteDir(apkFile);
            }
            Slog.d(TAG, "install finish: " + (System.currentTimeMillis() - l) + "ms");
        }
        return result;
    }

    private PackageParser.Package parserApk(String file) {
        try {
            PackageParser parser = PackageParserCompat.createParser(new File(file));
            PackageParser.Package aPackage = PackageParserCompat.parsePackage(parser, new File(file), 0);
            PackageParserCompat.collectCertificates(parser, aPackage, 0);
            return aPackage;
        } catch (Throwable t) {
            t.printStackTrace();
        }
        return null;
    }

    static String fixProcessName(String defProcessName, String processName) {
        if (processName == null) {
            return defProcessName;
        }
        return processName;
    }

    
    private int updateFlags(int flags, int userId) {
        if ((flags & (PackageManager.MATCH_DIRECT_BOOT_UNAWARE
                | PackageManager.MATCH_DIRECT_BOOT_AWARE)) != 0) {
            
            
            
        } else {
            
            flags |= PackageManager.MATCH_DIRECT_BOOT_AWARE | MATCH_DIRECT_BOOT_UNAWARE;
        }
        return flags;
    }

    public int getAppId(String packageName) {
        BPackageSettings bPackageSettings = mPackages.get(packageName);
        if (bPackageSettings != null)
            return bPackageSettings.appId;
        return -1;
    }

    Settings getSettings() {
        return mSettings;
    }

    public void addPackageMonitor(PackageMonitor monitor) {
        mPackageMonitors.add(monitor);
    }

    public void removePackageMonitor(PackageMonitor monitor) {
        mPackageMonitors.remove(monitor);
    }

    void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
        for (PackageMonitor packageMonitor : mPackageMonitors) {
            packageMonitor.onPackageUninstalled(packageName, isRemove, userId);
        }
        Slog.d(TAG, "onPackageUninstalled: " + packageName + ", userId: " + userId);
    }

    void onPackageInstalled(String packageName, int userId) {
        for (PackageMonitor packageMonitor : mPackageMonitors) {
            packageMonitor.onPackageInstalled(packageName, userId);
        }
        Slog.d(TAG, "onPackageInstalled: " + packageName + ", userId: " + userId);
    }

    public BPackageSettings getBPackageSetting(String packageName) {
        return mPackages.get(packageName);
    }

    public List<BPackageSettings> getBPackageSettings() {
        return new ArrayList<>(mPackages.values());
    }

    private void rescanPackagesAndComponents() {
        synchronized (mPackages) {
            // Remove old resolver entries before scanning: a package that was
            // removed from settings must not leave stale components registered.
            for (BPackageSettings value : mPackages.values()) {
                mComponentResolver.removeAllComponents(value.pkg);
            }
            mSettings.scanPackage();
            for (BPackageSettings value : mPackages.values()) {
                mComponentResolver.addAllComponents(value.pkg);
            }
        }
    }

    @Override
    public void systemReady() {
        synchronized (mInstallLock) {
            if (mSystemReady) {
                return;
            }
            rescanPackagesAndComponents();
            // Publish readiness only after package settings and components are
            // reconstructed. A receiver waiting on mInstallLock will then run
            // a serialized follow-up scan if its broadcast arrived meanwhile.
            mSystemReady = true;
        }
    }
}