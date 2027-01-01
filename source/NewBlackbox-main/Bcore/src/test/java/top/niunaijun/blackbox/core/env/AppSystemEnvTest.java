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
        assertFalse(AppSystemEnv.isGoogleProviderAuthority("com.google.android.gms.evil.other"));
        assertFalse(AppSystemEnv.isGoogleProviderAuthority(null));
    }

}
