package top.niunaijun.blackbox.core.system.pm.installer;

import java.io.File;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.utils.FileUtils;

public class RemoveUserExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        String packageName = ps.pkg.packageName;
        File dataDir = BEnvironment.getDataDir(packageName, userId);
        File deDataDir = BEnvironment.getDeDataDir(packageName, userId);
        File externalDataDir = BEnvironment.getExternalDataDir(packageName, userId);

        FileUtils.deleteDir(dataDir);
        FileUtils.deleteDir(deDataDir);
        FileUtils.deleteDir(externalDataDir);

        // The recursive helper may leave files behind (for example, when a
        // child is not deletable). Do not report success until every path is gone.
        return dataDir.exists() || deDataDir.exists() || externalDataDir.exists() ? -1 : 0;
    }
}
