package top.niunaijun.blackbox.proxy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.RemoteException;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.am.PendingResultData;
import top.niunaijun.blackbox.proxy.record.ProxyBroadcastRecord;


public class ProxyBroadcastReceiver extends BroadcastReceiver {
    public static final String TAG = "ProxyBroadcastReceiver";

    // A non-negative value binds this host registration to one virtual user.
    // The no-argument constructor preserves the legacy proxy-record behavior
    // for any caller that still creates this receiver without a user binding.
    private final int mVirtualUserId;

    public ProxyBroadcastReceiver() {
        this(-1);
    }

    public ProxyBroadcastReceiver(int virtualUserId) {
        mVirtualUserId = virtualUserId;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        intent.setExtrasClassLoader(context.getClassLoader());
        ProxyBroadcastRecord record = ProxyBroadcastRecord.create(intent);
        Intent guestIntent;
        int userId;
        if (mVirtualUserId >= 0) {
            // Explicit proxy broadcasts already carry their target user. Only
            // the matching per-user host registration may consume that record.
            if (record.mIntent != null && record.mUserId != mVirtualUserId) {
                return;
            }
            guestIntent = record.mIntent != null ? record.mIntent : intent;
            userId = mVirtualUserId;
        } else {
            guestIntent = record.mIntent;
            userId = record.mUserId;
        }
        if (guestIntent == null) {
            return;
        }

        PendingResult pendingResult = goAsync();
        try {
            BlackBoxCore.getBActivityManager().scheduleBroadcastReceiver(
                    guestIntent, new PendingResultData(pendingResult), userId);
        } catch (RemoteException e) {
            pendingResult.finish();
        }
    }
}
