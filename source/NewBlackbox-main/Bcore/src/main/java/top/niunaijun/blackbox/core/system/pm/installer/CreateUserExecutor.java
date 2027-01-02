package top.niunaijun.blackbox.core.system.pm.installer;

import java.io.File;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;

public class CreateUserExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        if (ps == null || ps.pkg == null || ps.pkg.packageName == null
                || ps.pkg.packageName.length() == 0 || userId < 0) {
            return -1;
        }

        String packageName = ps.pkg.packageName;
        // Do not delete the user's existing lib directory here. This executor
        // also runs during install flows where user data may already exist.
        File[] requiredDirectories = new File[] {
                BEnvironment.getDataDir(packageName, userId),
                BEnvironment.getDataCacheDir(packageName, userId),
                BEnvironment.getDataFilesDir(packageName, userId),
                BEnvironment.getDataDatabasesDir(packageName, userId),
                BEnvironment.getDeDataDir(packageName, userId)
        };

        for (File directory : requiredDirectories) {
            if (!ensureDirectory(directory)) {
                return -1;
            }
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
        return directory.isDirectory() && directory.canRead() && directory.canWrite();
    }
}
