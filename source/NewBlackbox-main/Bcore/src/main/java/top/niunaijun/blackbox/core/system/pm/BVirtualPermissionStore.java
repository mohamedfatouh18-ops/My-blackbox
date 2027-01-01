package top.niunaijun.blackbox.core.system.pm;

import android.util.AtomicFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import top.niunaijun.blackbox.core.env.BEnvironment;

/**
 * Persistent runtime-permission grants owned by a BlackBox virtual user.
 *
 * <p>This store deliberately does not consult Android's host PackageManager.
 * Callers must validate that a permission is declared by the virtual package
 * before calling grant(). A missing or unreadable store is treated as no grants.</p>
 *
 * <p>Version 1 uses a separate AtomicFile per virtual user. It does not alter
 * the legacy positional BPackageSettings Parcel format.</p>
 */
public final class BVirtualPermissionStore {
    private static final int MAGIC = 0x42565053; // BVPS
    private static final int VERSION = 1;
    private static final int MAX_ENTRIES = 100000;
    private static final String FILE_PREFIX = "virtual-permissions-";
    private static final String FILE_SUFFIX = ".bin";

    private final int userId;
    private final AtomicFile file;
    private final Set<String> grants = new HashSet<>();
    private boolean loaded;
    private boolean valid = true;

    public BVirtualPermissionStore(int userId) {
        if (userId < 0) {
            throw new IllegalArgumentException("userId must be non-negative");
        }
        this.userId = userId;
        File directory = BEnvironment.getSystemDir();
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create virtual system directory");
        }
        this.file = new AtomicFile(new File(directory, FILE_PREFIX + userId + FILE_SUFFIX));
    }

    /** Returns true only for an explicitly persisted grant for this user/package/permission. */
    public synchronized boolean isGranted(String packageName, String permissionName,
                                          Set<String> declaredPermissions) {
        validateIdentity(packageName, permissionName);
        if (declaredPermissions == null || !declaredPermissions.contains(permissionName)) {
            return false;
        }
        ensureLoaded();
        return valid && grants.contains(key(packageName, permissionName));
    }

    /**
     * Persists an explicit virtual grant. The permission must be present in the
     * package's parsed manifest permission set supplied by the caller.
     */
    public synchronized boolean grant(String packageName, String permissionName,
                                      Set<String> declaredPermissions) {
        validateIdentity(packageName, permissionName);
        if (declaredPermissions == null || !declaredPermissions.contains(permissionName)) {
            return false;
        }
        ensureLoaded();
        grants.add(key(packageName, permissionName));
        return persist();
    }

    public synchronized boolean revoke(String packageName, String permissionName) {
        validateIdentity(packageName, permissionName);
        ensureLoaded();
        grants.remove(key(packageName, permissionName));
        return persist();
    }

    /** Removes all permission grants belonging to a virtual package. */
    public synchronized boolean clearPackage(String packageName) {
        validatePackage(packageName);
        ensureLoaded();
        String prefix = packageName + "\\n";
        grants.removeIf(value -> value.startsWith(prefix));
        return persist();
    }

    /** Removes the complete permission store for a deleted virtual user. */
    public synchronized void clearUser() {
        grants.clear();
        loaded = true;
        valid = true;
        file.delete();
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
            if (input.read() != -1) {
                throw new IOException("Trailing data in virtual permission store");
            }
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
                int separator = entry.indexOf('\\n');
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

    private static String key(String packageName, String permissionName) {
        return packageName + "\\n" + permissionName;
    }

    private static void validateIdentity(String packageName, String permissionName) {
        validatePackage(packageName);
        if (permissionName == null || permissionName.length() == 0
                || permissionName.length() > 512 || permissionName.indexOf('\\n') >= 0) {
            throw new IllegalArgumentException("Invalid permission name");
        }
    }

    private static void validatePackage(String packageName) {
        if (packageName == null || packageName.length() == 0
                || packageName.length() > 255 || packageName.indexOf('\\n') >= 0) {
            throw new IllegalArgumentException("Invalid package name");
        }
    }
}
