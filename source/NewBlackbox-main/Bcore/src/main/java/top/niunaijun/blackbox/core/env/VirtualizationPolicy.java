package top.niunaijun.blackbox.core.env;

import android.content.Context;
import android.content.SharedPreferences;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Central policy switch for host-to-guest compatibility fallbacks.
 * Strict isolation is opt-in until device-level regression tests pass.
 */
public final class VirtualizationPolicy {
    private static final String PREFS = "new_black_box_virtualization";
    private static final String KEY_STRICT = "strict_isolation_enabled";

    private VirtualizationPolicy() {
    }

    public static boolean isStrictIsolationEnabled() {
        Context context = BlackBoxCore.getContext();
        if (context == null) return false;
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_STRICT, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Stores the strict-isolation preference in the host app's private data. */
    public static boolean setStrictIsolationEnabled(boolean enabled) {
        Context context = BlackBoxCore.getContext();
        if (context == null) return false;
        try {
            SharedPreferences preferences =
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return preferences.edit().putBoolean(KEY_STRICT, enabled).commit();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
