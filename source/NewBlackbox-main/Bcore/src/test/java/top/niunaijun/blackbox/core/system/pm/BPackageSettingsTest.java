package top.niunaijun.blackbox.core.system.pm;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BPackageSettingsTest {

    @Test
    public void noOtherUserMeansSharedAppCanBeRemoved() {
        BPackageSettings settings = new BPackageSettings();
        settings.setInstalled(true, 0);

        assertFalse(settings.hasOtherInstalledUsers(0));
    }

    @Test
    public void anotherInstalledUserKeepsSharedApp() {
        BPackageSettings settings = new BPackageSettings();
        settings.setInstalled(true, 0);
        settings.setInstalled(true, 10);

        assertTrue(settings.hasOtherInstalledUsers(0));
    }

    @Test
    public void staleUninstalledUserStateDoesNotKeepSharedApp() {
        BPackageSettings settings = new BPackageSettings();
        settings.setInstalled(true, 0);
        settings.setInstalled(false, 10);

        assertFalse(settings.hasOtherInstalledUsers(0));
    }

    @Test
    public void removingUserIsNotCountedAsAnotherInstallation() {
        BPackageSettings settings = new BPackageSettings();
        settings.setInstalled(true, 0);
        settings.setInstalled(true, 10);

        assertFalse(settings.hasOtherInstalledUsers(10));
    }
}
