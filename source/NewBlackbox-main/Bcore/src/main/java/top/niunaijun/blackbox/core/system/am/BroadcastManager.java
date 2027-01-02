package top.niunaijun.blackbox.core.system.am;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.system.pm.BPackage;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.core.system.pm.PackageMonitor;
import top.niunaijun.blackbox.entity.am.PendingResultData;
import top.niunaijun.blackbox.proxy.ProxyBroadcastReceiver;
import top.niunaijun.blackbox.utils.Slog;


public class BroadcastManager implements PackageMonitor {
    public static final String TAG = "BroadcastManager";

    public static final int TIMEOUT = 9000;

    public static final int MSG_TIME_OUT = 1;

    private static BroadcastManager sBroadcastManager;

    private final BActivityManagerService mAms;
    private final BPackageManagerService mPms;

    // A manifest receiver registration belongs to one virtual user. Keeping the
    // user dimension here prevents installing/uninstalling one user's copy from
    // silently replacing another user's host-side broadcast bridge.
    private final Map<String, Map<Integer, List<BroadcastReceiver>>> mReceivers = new HashMap<>();
    private final Map<String, PendingResultData> mReceiversData = new HashMap<>();

    private final Handler mHandler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            super.handleMessage(msg);
            switch (msg.what) {
                case MSG_TIME_OUT:
                    try {
                        PendingResultData data = (PendingResultData) msg.obj;
                        boolean shouldFinish;
                        synchronized (mReceiversData) {
                            shouldFinish = mReceiversData.get(data.mBToken) == data;
                            if (shouldFinish) {
                                mReceiversData.remove(data.mBToken);
                            }
                        }
                        if (shouldFinish) {
                            data.build().finish();
                            Slog.d(TAG, "Timeout Receiver: " + data);
                        }
                    } catch (Throwable ignore) {
                    }
                    break;
            }
        }
    };

    public static BroadcastManager startSystem(BActivityManagerService ams, BPackageManagerService pms) {
        if (sBroadcastManager == null) {
            synchronized (BroadcastManager.class) {
                if (sBroadcastManager == null) {
                    sBroadcastManager = new BroadcastManager(ams, pms);
                }
            }
        }
        return sBroadcastManager;
    }

    public BroadcastManager(BActivityManagerService ams, BPackageManagerService pms) {
        mAms = ams;
        mPms = pms;
    }

    public void startup() {
        mPms.addPackageMonitor(this);
        List<BPackageSettings> bPackageSettings = mPms.getBPackageSettings();
        for (BPackageSettings bPackageSetting : bPackageSettings) {
            BPackage bPackage = bPackageSetting.pkg;
            for (Integer userId : bPackageSetting.getUserIds()) {
                if (userId != null && bPackageSetting.getInstalled(userId)) {
                    registerPackage(bPackage, userId);
                }
            }
        }
    }

    private void registerPackage(BPackage bPackage, int userId) {
        synchronized (mReceivers) {
            Map<Integer, List<BroadcastReceiver>> users = mReceivers.get(bPackage.packageName);
            if (users == null) {
                users = new HashMap<>();
                mReceivers.put(bPackage.packageName, users);
            }
            if (users.containsKey(userId)) {
                return;
            }

            List<BroadcastReceiver> registered = new ArrayList<>();
            Slog.d(TAG, "register: " + bPackage.packageName + ", userId: " + userId
                    + ", size: " + bPackage.receivers.size());
            try {
                for (BPackage.Activity receiver : bPackage.receivers) {
                    List<BPackage.ActivityIntentInfo> intents = receiver.intents;
                    for (BPackage.ActivityIntentInfo intent : intents) {
                        ProxyBroadcastReceiver proxyBroadcastReceiver = new ProxyBroadcastReceiver(userId);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            BlackBoxCore.getContext().registerReceiver(proxyBroadcastReceiver,
                                    intent.intentFilter, Context.RECEIVER_EXPORTED);
                        } else {
                            BlackBoxCore.getContext().registerReceiver(proxyBroadcastReceiver,
                                    intent.intentFilter);
                        }
                        registered.add(proxyBroadcastReceiver);
                    }
                }
                users.put(userId, registered);
            } catch (Throwable error) {
                // Roll back partial registration so a retry cannot leave duplicates.
                for (BroadcastReceiver receiver : registered) {
                    try {
                        BlackBoxCore.getContext().unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
                if (users.isEmpty()) {
                    mReceivers.remove(bPackage.packageName);
                }
                Slog.e(TAG, "Unable to register manifest receivers for "
                        + bPackage.packageName + " userId=" + userId, error);
            }
        }
    }

    private void unregisterPackageUser(String packageName, int userId) {
        synchronized (mReceivers) {
            Map<Integer, List<BroadcastReceiver>> users = mReceivers.get(packageName);
            if (users == null) {
                return;
            }
            List<BroadcastReceiver> receivers = users.remove(userId);
            if (receivers != null) {
                Slog.d(TAG, "unregisterReceiver Package: " + packageName
                        + ", userId: " + userId + ", size: " + receivers.size());
                for (BroadcastReceiver receiver : receivers) {
                    try {
                        BlackBoxCore.getContext().unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (users.isEmpty()) {
                mReceivers.remove(packageName);
            }
        }
    }

    private void unregisterPackage(String packageName) {
        synchronized (mReceivers) {
            Map<Integer, List<BroadcastReceiver>> users = mReceivers.remove(packageName);
            if (users == null) {
                return;
            }
            for (List<BroadcastReceiver> receivers : users.values()) {
                for (BroadcastReceiver receiver : receivers) {
                    try {
                        BlackBoxCore.getContext().unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public void sendBroadcast(PendingResultData pendingResultData) {
        synchronized (mReceiversData) {
            mReceiversData.put(pendingResultData.mBToken, pendingResultData);
            Message obtain = Message.obtain(mHandler, MSG_TIME_OUT, pendingResultData);
            mHandler.sendMessageDelayed(obtain, TIMEOUT);
        }
    }

    public void finishBroadcast(PendingResultData data) {
        if (data == null || data.mBToken == null) {
            return;
        }
        synchronized (mReceiversData) {
            PendingResultData tracked = mReceiversData.remove(data.mBToken);
            if (tracked != null) {
                mHandler.removeMessages(MSG_TIME_OUT, tracked);
            }
        }
    }

    @Override
    public void onPackageUninstalled(String packageName, boolean removeApp, int userId) {
        // The package metadata is shared, but installed state is per-user. Always
        // remove only the registration belonging to the user being uninstalled.
        unregisterPackageUser(packageName, userId);
        if (removeApp) {
            unregisterPackage(packageName);
        }
    }

    @Override
    public void onPackageInstalled(String packageName, int userId) {
        unregisterPackageUser(packageName, userId);
        BPackageSettings bPackageSetting = mPms.getBPackageSetting(packageName);
        if (bPackageSetting != null && bPackageSetting.getInstalled(userId)) {
            registerPackage(bPackageSetting.pkg, userId);
        }
    }
}
