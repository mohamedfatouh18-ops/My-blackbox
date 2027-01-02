package top.niunaijun.blackbox.core.system.pm.installer;

import java.io.File;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;


public class CreatePackageExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        if (ps == null || ps.pkg == null || ps.pkg.packageName == null
                || ps.pkg.packageName.length() == 0) {
            return -1;
        }

        File appDir = BEnvironment.getAppDir(ps.pkg.packageName);
        File libDir = BEnvironment.getAppLibDir(ps.pkg.packageName);

        // Never erase an existing package directory before the replacement APK,
        // native libraries, and package settings have been committed. A failed
        // update must not destroy the currently installed application.
        if (!ensureDirectory(appDir) || !ensureDirectory(libDir)) {
            return -1;
        }
        return 0;
    }

    private boolean ensureDirectory(File directory) {
        if (directory == null) {
            return false;
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return directory.isDirectory();
        }
        return directory.isDirectory() && directory.canWrite();
    }
}
