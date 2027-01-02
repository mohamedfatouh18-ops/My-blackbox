package top.niunaijun.blackbox.core.system.pm;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

public class PackageSettingsStorageTest {
    @Test
    public void roundTripsPayloadAndTransactionId() throws Exception {
        byte[] payload = "parcel bytes".getBytes(StandardCharsets.UTF_8);
        PackageSettingsStorage.Decoded decoded =
                PackageSettingsStorage.decode(PackageSettingsStorage.encode(payload, "tx-123"));
        assertArrayEquals(payload, decoded.payload);
        assertEquals("tx-123", decoded.transactionId);
        org.junit.Assert.assertFalse(decoded.legacy);
    }

    @Test
    public void readsLegacyRawParcelBytes() throws Exception {
        byte[] legacy = new byte[] {0, 0, 0, 7, 1, 2, 3};
        PackageSettingsStorage.Decoded decoded = PackageSettingsStorage.decode(legacy);
        assertArrayEquals(legacy, decoded.payload);
        assertNull(decoded.transactionId);
        org.junit.Assert.assertTrue(decoded.legacy);
    }

    @Test
    public void rejectsCorruptedEnvelope() throws Exception {
        byte[] stored = PackageSettingsStorage.encode(
                "parcel bytes".getBytes(StandardCharsets.UTF_8), "tx-123");
        stored[stored.length - 1] ^= 1;
        try {
            PackageSettingsStorage.decode(stored);
            fail("Corrupt payload must be rejected");
        } catch (IOException expected) {
            // Expected: checksum validation prevents parsing damaged Parcel data.
        }
    }
}
