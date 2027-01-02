package top.niunaijun.blackbox.core.system.pm;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Versioned on-disk envelope for package.conf. BPackageSettings Parcelable
 * remains unchanged because it is also transported through Binder.
 */
final class PackageSettingsStorage {
    private static final int MAGIC = 0x42505354; // BPST
    private static final int VERSION = 1;
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024 * 1024;
    private static final int MAX_TRANSACTION_ID_BYTES = 256;

    static final class Decoded {
        final byte[] payload;
        final String transactionId;
        final boolean legacy;

        Decoded(byte[] payload, String transactionId, boolean legacy) {
            this.payload = payload;
            this.transactionId = transactionId;
            this.legacy = legacy;
        }
    }

    private PackageSettingsStorage() {}

    static byte[] encode(byte[] payload, String transactionId) throws IOException {
        if (payload == null || payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
            throw new IOException("Invalid package settings payload length");
        }
        byte[] tx = transactionId == null ? new byte[0]
                : transactionId.getBytes(StandardCharsets.UTF_8);
        if (tx.length > MAX_TRANSACTION_ID_BYTES) {
            throw new IOException("Package transaction id is too long");
        }
        CRC32 crc = new CRC32();
        crc.update(payload);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(20 + tx.length + payload.length);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeInt(tx.length);
        out.write(tx);
        out.writeInt(payload.length);
        out.writeLong(crc.getValue());
        out.write(payload);
        out.flush();
        return bytes.toByteArray();
    }

    static Decoded decode(byte[] stored) throws IOException {
        if (stored == null || stored.length == 0) {
            throw new IOException("Empty package settings");
        }
        if (stored.length < 4 || readMagic(stored) != MAGIC) {
            return new Decoded(stored, null, true);
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(stored));
        if (in.readInt() != MAGIC) throw new IOException("Invalid package settings magic");
        int version = in.readInt();
        if (version != VERSION) throw new IOException("Unsupported package settings version: " + version);
        int txLength = in.readInt();
        if (txLength < 0 || txLength > MAX_TRANSACTION_ID_BYTES || txLength > in.available()) {
            throw new IOException("Invalid package transaction id length");
        }
        byte[] tx = new byte[txLength];
        in.readFully(tx);
        int payloadLength = in.readInt();
        long expectedCrc = in.readLong();
        if (payloadLength <= 0 || payloadLength > MAX_PAYLOAD_BYTES || payloadLength != in.available()) {
            throw new IOException("Invalid package settings payload length");
        }
        byte[] payload = new byte[payloadLength];
        in.readFully(payload);
        CRC32 crc = new CRC32();
        crc.update(payload);
        if (crc.getValue() != expectedCrc) throw new IOException("Package settings checksum mismatch");
        String transactionId = txLength == 0 ? null : new String(tx, StandardCharsets.UTF_8);
        return new Decoded(payload, transactionId, false);
    }

    private static int readMagic(byte[] bytes) {
        return ((bytes[0] & 0xff) << 24) | ((bytes[1] & 0xff) << 16)
                | ((bytes[2] & 0xff) << 8) | (bytes[3] & 0xff);
    }
}
