package top.niunaijun.blackbox.core.env;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppSystemEnvTest {

    @Test
    public void recognizesCoreGooglePackages() {
        assertTrue(AppSystemEnv.isGooglePackage("com.google.android.gms"));
        assertTrue(AppSystemEnv.isGooglePackage("com.android.vending"));
        assertTrue(AppSystemEnv.isGooglePackage("com.google.android.gsf"));
        assertFalse(AppSystemEnv.isGooglePackage("com.skgames.trafficrider"));
        assertFalse(AppSystemEnv.isGooglePackage("top.niunaijun.blackbox"));
        assertFalse(AppSystemEnv.isGooglePackage(null));
    }
    @Test
    public void recognizesGoogleProviderAuthoritiesOnly() {
        assertTrue(AppSystemEnv.isGoogleProviderAuthority("com.google.android.gms.chimera"));
        assertTrue(AppSystemEnv.isGoogleProviderAuthority("com.google.android.gsf.gservices"));
        assertTrue(AppSystemEnv.isGoogleProviderAuthority("com.android.vending"));
        assertFalse(AppSystemEnv.isGoogleProviderAuthority("com.example.provider"));
        assertFalse(AppSystemEnv.isGoogleProviderAuthority("com.google.android.gmsx.provider"));
        assertFalse(AppSystemEnv.isGoogleProviderAuthority(null));
    }

    @Test
    public void strictIsolationBlocksHostFallbackForGoogleEvenWhenVirtualCopyExists() {
        assertTrue(AppSystemEnv.shouldBlockHostGooglePackageFallback(true, "com.google.android.gms"));
        assertTrue(AppSystemEnv.shouldBlockHostGooglePackageFallback(true, "com.android.vending"));
        assertFalse(AppSystemEnv.shouldBlockHostGooglePackageFallback(false, "com.google.android.gms"));
        assertFalse(AppSystemEnv.shouldBlockHostGooglePackageFallback(true, "com.example.app"));
        assertFalse(AppSystemEnv.shouldBlockHostGooglePackageFallback(true, null));
    }

}
