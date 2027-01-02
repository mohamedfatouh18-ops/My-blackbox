package top.niunaijun.blackbox.core.system.pm.installer;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.NativeUtils;
import top.niunaijun.blackbox.utils.Slog;

/**
 * Copies package code through sibling staging paths. Existing APKs and native
 * libraries are retained until every new artifact has been prepared.
 */
public class CopyExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        if (ps == null || ps.pkg == null || option == null) {
            return -1;
        }
        if (!option.isFlag(InstallOption.FLAG_STORAGE)) {
            // Preserve the legacy behavior for non-storage installs: native
            // libraries still need to be made available to the guest package.
            return option.isFlag(InstallOption.FLAG_SYSTEM)
                    ? 0 : copyNativeLibrariesOnly(ps);
        }

        File appDir = BEnvironment.getAppDir(ps.pkg.packageName);
        if (!appDir.isDirectory() || !appDir.canWrite()
                || ps.pkg.baseCodePath == null) {
            return -1;
        }

        File sourceBase = new File(ps.pkg.baseCodePath);
        if (!sourceBase.isFile() || !sourceBase.canRead()) {
            return -1;
        }

        String suffix = ".stage-" + android.os.Process.myPid()
                + "-" + System.nanoTime();
        File stagedBase = new File(appDir, "base.apk" + suffix);
        File targetBase = BEnvironment.getBaseApkDir(ps.pkg.packageName);
        File backupBase = new File(appDir, "base.apk.backup" + suffix);
        File stagedLib = new File(appDir, "lib" + suffix);
        File targetLib = BEnvironment.getAppLibDir(ps.pkg.packageName);
        File backupLib = new File(appDir, "lib.backup" + suffix);

        List<File> stagedSplits = new ArrayList<>();
        List<File> targetSplits = new ArrayList<>();
        List<File> backupSplits = new ArrayList<>();
        String[] newSplitPaths = new String[0];
        boolean baseBackedUp = false;
        boolean baseCommitted = false;
        boolean libBackedUp = false;
        boolean libCommitted = false;
        List<Integer> splitBackedUp = new ArrayList<>();
        List<Integer> splitCommitted = new ArrayList<>();

        try {
            copyAndVerify(sourceBase, stagedBase);
            stagedBase.setReadOnly();

            List<File> allApks = new ArrayList<>();
            allApks.add(sourceBase);
            if (ps.pkg.splitCodePaths != null) {
                for (int i = 0; i < ps.pkg.splitCodePaths.length; i++) {
                    String splitPath = ps.pkg.splitCodePaths[i];
                    if (splitPath == null || splitPath.isEmpty()) {
                        continue;
                    }
                    File sourceSplit = new File(splitPath);
                    if (!sourceSplit.isFile() || !sourceSplit.canRead()) {
                        throw new IOException("Missing split APK: " + splitPath);
                    }
                    String name = sourceSplit.getName();
                    if (!name.endsWith(".apk")) {
                        name = "split_" + i + ".apk";
                    }
                    File staged = new File(appDir, name + suffix);
                    File target = new File(appDir, name);
                    File backup = new File(appDir, name + ".backup" + suffix);
                    copyAndVerify(sourceSplit, staged);
                    staged.setReadOnly();
                    stagedSplits.add(staged);
                    targetSplits.add(target);
                    backupSplits.add(backup);
                    allApks.add(sourceSplit);
                }
            }

            // Back up obsolete split APKs as part of the same rollback set.
            // Without this, upgrading from a split package to a smaller split set
            // (or to a base-only APK) leaves old split files beside the new package.
            File[] existingFiles = appDir.listFiles();
            if (existingFiles == null) {
                throw new IOException("Cannot enumerate existing package files");
            }
            for (File existing : existingFiles) {
                String name = existing.getName();
                if (existing.isFile() && name.startsWith("split_")
                        && name.endsWith(".apk") && !targetSplits.contains(existing)) {
                    targetSplits.add(existing);
                    backupSplits.add(new File(appDir, name + ".backup" + suffix));
                }
            }

            if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
                if (!stagedLib.mkdirs() && !stagedLib.isDirectory()) {
                    throw new IOException("Cannot create staged native library directory");
                }
                NativeUtils.copyNativeLib(allApks, stagedLib);
                if (!stagedLib.isDirectory() || !stagedLib.canRead()) {
                    throw new IOException("Native library staging failed");
                }
            }

            // Back up every destination before publishing any staged artifact.
            if (targetBase.exists()) {
                requireRename(targetBase, backupBase);
                baseBackedUp = true;
            }
            for (int i = 0; i < targetSplits.size(); i++) {
                File target = targetSplits.get(i);
                if (target.exists()) {
                    requireRename(target, backupSplits.get(i));
                    splitBackedUp.add(i);
                }
            }
            if (!option.isFlag(InstallOption.FLAG_SYSTEM) && targetLib.exists()) {
                requireRename(targetLib, backupLib);
                libBackedUp = true;
            }

            requireRename(stagedBase, targetBase);
            baseCommitted = true;
            for (int i = 0; i < stagedSplits.size(); i++) {
                requireRename(stagedSplits.get(i), targetSplits.get(i));
                splitCommitted.add(i);
            }
            if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
                requireRename(stagedLib, targetLib);
                libCommitted = true;
            }

            targetBase.setReadOnly();
            // Only splits staged from the incoming package belong in the new
            // package metadata. targetSplits also contains obsolete destinations
            // retained solely so their previous files can be backed up/removed.
            newSplitPaths = new String[stagedSplits.size()];
            for (int i = 0; i < stagedSplits.size(); i++) {
                File committedSplit = targetSplits.get(i);
                committedSplit.setReadOnly();
                newSplitPaths[i] = committedSplit.getAbsolutePath();
            }

            // Update parsed package paths only after the filesystem commit.
            ps.pkg.baseCodePath = targetBase.getAbsolutePath();
            ps.pkg.splitCodePaths = newSplitPaths;

            if (backupBase.exists()) FileUtils.deleteDir(backupBase);
            for (File backup : backupSplits) {
                if (backup.exists()) FileUtils.deleteDir(backup);
            }
            if (backupLib.exists()) FileUtils.deleteDir(backupLib);
            return 0;
        } catch (Exception e) {
            e.printStackTrace();
            // Roll back in reverse publication order. A failed rollback leaves
            // the backup in place rather than deleting the last known-good copy.
            for (int i = splitCommitted.size() - 1; i >= 0; i--) {
                FileUtils.deleteDir(targetSplits.get(splitCommitted.get(i)));
            }
            if (libCommitted) FileUtils.deleteDir(targetLib);
            if (baseCommitted) FileUtils.deleteDir(targetBase);

            boolean rollbackComplete = true;
            for (int i = splitBackedUp.size() - 1; i >= 0; i--) {
                int index = splitBackedUp.get(i);
                rollbackComplete &= restoreBackup(targetSplits.get(index),
                        backupSplits.get(index), "split");
            }
            if (libBackedUp) {
                rollbackComplete &= restoreBackup(targetLib, backupLib, "native libraries");
            }
            if (baseBackedUp) {
                rollbackComplete &= restoreBackup(targetBase, backupBase, "base APK");
            }
            if (!rollbackComplete) {
                Slog.e("CopyExecutor", "Install rollback was incomplete; backup files were retained where possible.");
            }
            return -1;
        } finally {
            if (stagedBase.exists()) FileUtils.deleteDir(stagedBase);
            for (File staged : stagedSplits) {
                if (staged.exists()) FileUtils.deleteDir(staged);
            }
            if (stagedLib.exists()) FileUtils.deleteDir(stagedLib);
        }
    }

    private static int copyNativeLibrariesOnly(BPackageSettings ps) {
        File appDir = BEnvironment.getAppDir(ps.pkg.packageName);
        File staged = new File(appDir, "lib.stage-" + android.os.Process.myPid()
                + "-" + System.nanoTime());
        File target = BEnvironment.getAppLibDir(ps.pkg.packageName);
        File backup = new File(appDir, "lib.backup-" + android.os.Process.myPid()
                + "-" + System.nanoTime());
        boolean backedUp = false;
        boolean committed = false;
        try {
            if (!appDir.isDirectory() || !appDir.canWrite() || !staged.mkdirs()) {
                throw new IOException("Cannot create native library staging directory");
            }
            List<File> apks = new ArrayList<>();
            if (ps.pkg.baseCodePath != null) apks.add(new File(ps.pkg.baseCodePath));
            if (ps.pkg.splitCodePaths != null) {
                for (String split : ps.pkg.splitCodePaths) {
                    if (split != null && !split.isEmpty()) apks.add(new File(split));
                }
            }
            NativeUtils.copyNativeLib(apks, staged);
            if (target.exists()) {
                requireRename(target, backup);
                backedUp = true;
            }
            requireRename(staged, target);
            committed = true;
            if (backup.exists()) FileUtils.deleteDir(backup);
            return 0;
        } catch (Exception e) {
            e.printStackTrace();
            if (committed) FileUtils.deleteDir(target);
            if (backedUp && !restoreBackup(target, backup, "native libraries")) {
                Slog.e("CopyExecutor", "Native-library rollback was incomplete; backup was retained where possible.");
            }
            return -1;
        } finally {
            if (staged.exists()) FileUtils.deleteDir(staged);
        }
    }

    /**
     * Restores a sibling backup only after confirming that the failed published
     * destination has been removed. Never silently discard a backup when a
     * rollback rename fails.
     */
    private static boolean restoreBackup(File target, File backup, String label) {
        if (backup == null || !backup.exists()) {
            Slog.e("CopyExecutor", "Missing " + label + " backup during rollback: " + backup);
            return false;
        }
        if (target.exists()) {
            FileUtils.deleteDir(target);
            if (target.exists()) {
                Slog.e("CopyExecutor", "Cannot clear failed " + label + " destination: " + target);
                return false;
            }
        }
        if (!backup.renameTo(target) || !target.exists() || backup.exists()) {
            Slog.e("CopyExecutor", "Cannot restore " + label + " backup: " + backup);
            return false;
        }
        return true;
    }

    private static void copyAndVerify(File source, File target) throws IOException {
        if (source == null || target == null || !source.isFile()) {
            throw new IOException("Invalid APK source or staging target");
        }
        File parent = target.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) {
            throw new IOException("Cannot create APK staging directory");
        }
        FileUtils.copyFile(source, target);
        if (!target.isFile() || target.length() != source.length()
                || target.length() <= 0
                || !MessageDigest.isEqual(sha256(source), sha256(target))) {
            throw new IOException("Staged APK verification failed: " + source.getName());
        }
    }

    /**
     * Computes a streaming SHA-256 digest so large APKs are verified without
     * loading the complete file into memory.
     */
    private static byte[] sha256(File file) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossibleOnAndroid) {
            throw new IOException("SHA-256 is unavailable", impossibleOnAndroid);
        }
        FileInputStream input = new FileInputStream(file);
        try {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
            return digest.digest();
        } finally {
            input.close();
        }
    }

    private static void requireRename(File source, File target) throws IOException {
        if (!source.renameTo(target)) {
            throw new IOException("Could not rename " + source + " to " + target);
        }
    }
}
