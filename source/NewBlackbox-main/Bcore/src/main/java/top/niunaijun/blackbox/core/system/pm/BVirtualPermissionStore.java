package top.niunaijun.blackbox.core.system.pm;

import android.util.AtomicFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import top.niunaijun.blackbox.core.env.BEnvironment;

/**
 * Versioned, per-virtual-user runtime permission grant storage.
 *
 * Callers must verify that a permission is declared by the guest package before
 * invoking grant(). This class never consults the host PackageManager.
 * Missing or corrupt state fails closed (no grants).
 */
public final class BVirtualPermissionStore {
    private static final int MAGIC = 0x42565053; // BVPS
    private static final int VERSION = 1;
    private static final int MAX_ENTRIES = 100000;
    private static final char SEPARATOR = '#';
    // One in-process store instance per virtual user. Synchronization on an instance
    // is only meaningful when every caller shares that instance; constructing a new
    // store per operation allowed stale snapshots to overwrite concurrent grants.
    private static final ConcurrentMap<Integer, BVirtualPermissionStore> STORES =
            new ConcurrentHashMap<>();

    public static BVirtualPermissionStore forUser(int userId) {
        if (userId < 0) throw new IllegalArgumentException("userId must be non-negative");
        return STORES.computeIfAbsent(userId, BVirtualPermissionStore::new);
    }

    private final AtomicFile file;
    private final Set<String> grants = new HashSet<>();
    private boolean loaded;
    private boolean valid = true;

    public BVirtualPermissionStore(int userId) {
        if (userId < 0) throw new IllegalArgumentException("userId must be non-negative");
        File directory = BEnvironment.getSystemDir();
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create virtual system directory");
        }
        file = new AtomicFile(new File(directory, "virtual-permissions-" + userId + ".bin"));
    }

    public synchronized boolean isGranted(String packageName, String permissionName,
                                          Set<String> declaredPermissions) {
        validateIdentity(packageName, permissionName);
        if (declaredPermissions == null || !declaredPermissions.contains(permissionName)) {
            return false;
        }
        ensureLoaded();
        return valid && grants.contains(key(packageName, permissionName));
    }

    public synchronized boolean grant(String packageName, String permissionName,
                                      Set<String> declaredPermissions) {
        validateIdentity(packageName, permissionName);
        if (declaredPermissions == null || !declaredPermissions.contains(permissionName)) {
            return false;
        }
        ensureLoaded();
        // Do not turn a corrupt/unreadable store into a newly trusted grant
        // merely because a caller attempted to grant a permission.
        if (!valid) return false;
        String entry = key(packageName, permissionName);
        if (!grants.contains(entry) && grants.size() >= MAX_ENTRIES) return false;
        Set<String> before = new HashSet<>(grants);
        grants.add(entry);
        if (persist()) return true;
        // Keep the in-memory snapshot aligned with the last known state even
        // though the store is now invalid and permission checks fail closed.
        grants.clear();
        grants.addAll(before);
        valid = false;
        return false;
    }

    /**
     * Applies one complete consent decision to a package and persists it as one snapshot.
     * Every name must already be declared by the package and each result must be 0 or -1.
     */
    public synchronized boolean applyDecisions(String packageName, String[] permissionNames,
                                               int[] grantResults, Set<String> declaredPermissions) {
        validatePackage(packageName);
        if (permissionNames == null || grantResults == null
                || permissionNames.length == 0 || permissionNames.length != grantResults.length
                || declaredPermissions == null) return false;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < permissionNames.length; i++) {
            String permissionName = permissionNames[i];
            if (permissionName == null || !seen.add(permissionName)
                    || !declaredPermissions.contains(permissionName)
                    || (grantResults[i] != 0 && grantResults[i] != -1)) return false;
            validateIdentity(packageName, permissionName);
        }
        ensureLoaded();
        if (!valid) return false;
        // Preflight the complete decision before mutating the in-memory snapshot.
        // Returning from inside the mutation loop could otherwise leave an unpersisted
        // partial grant set visible to later checks in this process.
        int newGrantCount = 0;
        for (int i = 0; i < permissionNames.length; i++) {
            if (grantResults[i] == 0
                    && !grants.contains(key(packageName, permissionNames[i]))) {
                newGrantCount++;
            }
        }
        if (!hasCapacityForNewGrants(grants.size(), newGrantCount)) return false;

        Set<String> before = new HashSet<>(grants);
        for (int i = 0; i < permissionNames.length; i++) {
            String entry = key(packageName, permissionNames[i]);
            if (grantResults[i] == 0) {
                grants.add(entry);
            } else {
                grants.remove(entry);
            }
        }
        if (persist()) return true;
        grants.clear();
        grants.addAll(before);
        valid = false;
        return false;
    }

    public synchronized boolean revoke(String packageName, String permissionName) {
        validateIdentity(packageName, permissionName);
        ensureLoaded();
        if (!valid) return false;
        Set<String> before = new HashSet<>(grants);
        grants.remove(key(packageName, permissionName));
        if (persist()) return true;
        // A failed write must not expose an uncommitted revocation snapshot.
        // The invalid flag still makes all subsequent checks fail closed.
        grants.clear();
        grants.addAll(before);
        valid = false;
        return false;
    }

    public synchronized boolean clearPackage(String packageName) {
        validatePackage(packageName);
        ensureLoaded();
        if (!valid) return false;
        String prefix = packageName + SEPARATOR;
        Set<String> before = new HashSet<>(grants);
        Set<String> retained = new HashSet<>();
        for (String entry : grants) {
            if (!entry.startsWith(prefix)) retained.add(entry);
        }
        grants.clear();
        grants.addAll(retained);
        if (persist()) {
            return true;
        }
        // Match applyDecisions(): never leave an uncommitted in-memory mutation
        // visible after persistence fails. Mark the store invalid so permission
        // checks fail closed until a fresh process reloads the durable snapshot.
        grants.clear();
        grants.addAll(before);
        valid = false;
        return false;
    }

    /**
     * Deletes persisted grants before a virtual user is removed. A failed delete
     * leaves this store invalid so stale grants cannot be read or recreated in
     * the current process; callers must abort user removal and report failure.
     */
    public synchronized boolean clearUser() {
        grants.clear();
        loaded = true;
        valid = false;
        File base = file.getBaseFile();
        File backup = new File(base.getPath() + ".bak");
        try {
            file.delete();
            if (base.exists() || backup.exists()) {
                return false;
            }
            valid = true;
            return true;
        } catch (Throwable deleteFailure) {
            return false;
        }
    }

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        grants.clear();
        if (!file.getBaseFile().exists()) {
            valid = true;
            return;
        }
        try (DataInputStream input = new DataInputStream(
                new BufferedInputStream(file.openRead()))) {
            if (input.readInt() != MAGIC || input.readInt() != VERSION) {
                throw new IOException("Unsupported virtual permission store format");
            }
            int count = input.readInt();
            if (count < 0 || count > MAX_ENTRIES) {
                throw new IOException("Invalid virtual permission entry count");
            }
            for (int i = 0; i < count; i++) {
                String packageName = input.readUTF();
                String permissionName = input.readUTF();
                validateIdentity(packageName, permissionName);
                grants.add(key(packageName, permissionName));
            }
            if (input.read() != -1) throw new IOException("Trailing data");
            valid = true;
        } catch (Exception corruptOrUnreadable) {
            grants.clear();
            valid = false;
        }
    }

    private boolean persist() {
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            DataOutputStream output = new DataOutputStream(new BufferedOutputStream(stream));
            output.writeInt(MAGIC);
            output.writeInt(VERSION);
            output.writeInt(grants.size());
            for (String entry : grants) {
                int separator = entry.indexOf(SEPARATOR);
                if (separator <= 0 || separator == entry.length() - 1) {
                    throw new IOException("Invalid in-memory permission key");
                }
                output.writeUTF(entry.substring(0, separator));
                output.writeUTF(entry.substring(separator + 1));
            }
            output.flush();
            file.finishWrite(stream);
            valid = true;
            return true;
        } catch (Exception error) {
            if (stream != null) file.failWrite(stream);
            valid = false;
            return false;
        }
    }

    // Kept package-private so the capacity boundary can be tested without Android storage.
    static boolean hasCapacityForNewGrants(int currentCount, int newGrantCount) {
        return currentCount >= 0 && newGrantCount >= 0
                && (long) currentCount + newGrantCount <= MAX_ENTRIES;
    }

    private static String key(String packageName, String permissionName) {
        return packageName + SEPARATOR + permissionName;
    }

    private static void validateIdentity(String packageName, String permissionName) {
        validatePackage(packageName);
        if (permissionName == null || permissionName.length() == 0
                || permissionName.length() > 512 || permissionName.indexOf(SEPARATOR) >= 0) {
            throw new IllegalArgumentException("Invalid permission name");
        }
    }

    private static void validatePackage(String packageName) {
        if (packageName == null || packageName.length() == 0
                || packageName.length() > 255 || packageName.indexOf(SEPARATOR) >= 0) {
            throw new IllegalArgumentException("Invalid package name");
        }
    }
}
