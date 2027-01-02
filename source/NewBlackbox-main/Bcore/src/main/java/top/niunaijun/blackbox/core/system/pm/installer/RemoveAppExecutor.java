package top.niunaijun.blackbox.core.system.pm.installer;

import java.io.File;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.utils.FileUtils;

public class RemoveAppExecutor implements Executor {
    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        File appDir = BEnvironment.getAppDir(ps.pkg.packageName);
        FileUtils.deleteDir(appDir);
        // FileUtils.deleteDir returns a count, not a success flag. Verify the
        // postcondition so a partial filesystem failure cannot look successful.
        return appDir.exists() ? -1 : 0;
    }
}
