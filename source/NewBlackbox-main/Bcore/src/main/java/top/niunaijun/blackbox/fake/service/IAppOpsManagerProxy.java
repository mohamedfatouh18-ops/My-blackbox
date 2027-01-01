package top.niunaijun.blackbox.fake.service;

import android.content.Context;
import android.os.IBinder;

import black.android.os.BRServiceManager;
import black.com.android.internal.app.BRIAppOpsServiceStub;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;

/**
 * AppOps bridge.
 *
 * Until a complete guest-identity and virtual-permission mapping is available,
 * this proxy deliberately delegates AppOps calls unchanged to the platform.
 * It must not fabricate MODE_ALLOWED, true, or successful finish results.
 *
 * This is a conservative pass-through, not virtual AppOps isolation: Android
 * still sees the host process as the Binder caller and may reject guest package
 * attribution. Guest-specific AppOps policy requires a separately validated
 * Android 10 method/argument mapping.
 */
public class IAppOpsManagerProxy extends BinderInvocationStub {
    public IAppOpsManagerProxy() {
        super(BRServiceManager.get().getService(Context.APP_OPS_SERVICE));
    }

    @Override
    protected Object getWho() {
        IBinder service = BRServiceManager.get().getService(Context.APP_OPS_SERVICE);
        return BRIAppOpsServiceStub.get().asInterface(service);
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService(Context.APP_OPS_SERVICE);
    }

    @Override
    public boolean isBadEnv() {
        return false;
    }
}
