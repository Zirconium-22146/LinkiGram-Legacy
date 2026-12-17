package org.linkigram.lite.transport;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import org.linkigram.lite.crypto.CtrStream;

/** One local MTProxy stream and one binary WebSocket stream. No Telegram account keys. */
final class Relay {
    private static final int PADDED = 0xdddddddd, INTERMEDIATE = 0xeeeeeeee, SHORT = 0xefefefef;
    static final int MAX_PACKET = 4 * 1024 * 1024;
    private final CtrStream fromLocal, toLocal, toServer, fromServer;
    private final int tag;
    final byte[] init = new byte[64];
    final String[] hosts;

    Relay(byte[] header, byte[] secret, SecureRandom random) throws GeneralSecurityException, IOException {
        if (header.length != 64 || secret.length != 16) throw new IOException("Invalid header");
        fromLocal = stream(header, false, secret);
        toLocal = stream(header, true, secret);
        byte[] plain = header.clone();
        fromLocal.apply(plain, 0, plain.length);
        ByteBuffer decoded = little(plain);
        tag = decoded.getInt(56);
        if (tag != PADDED && tag != INTERMEDIATE && tag != SHORT) throw new IOException("Invalid tag");
        short route = decoded.getShort(60);
        int dc = Math.abs((int) route);
        if (dc == 203) dc = 2;
        if (dc < 1 || dc > 5) throw new IOException("Unsupported DC");
        String prefix = "kws" + dc;
        String primary = prefix + ".web.telegram.org";
        hosts = route < 0 ? new String[]{prefix + "-1.web.telegram.org", primary} : new String[]{primary};

        do { random.nextBytes(init); } while (reserved(little(init)));
        little(init).putInt(56, tag).putShort(60, route);
        toServer = stream(init, false, null);
        fromServer = stream(init, true, null);
        byte[] encoded = init.clone();
        toServer.apply(encoded, 0, encoded.length);
        System.arraycopy(encoded, 56, init, 56, 8);
    }

    private static boolean reserved(ByteBuffer b) {
        if ((b.get(0) & 255) == 0xef || b.getInt(4) == 0) return true;
        switch (b.getInt(0)) {
            case 0x44414548: case 0x54534f50: case 0x20544547: case 0x4954504f:
            case 0x02010316: case PADDED: case INTERMEDIATE: return true;
            default: return false;
        }
    }

    private static ByteBuffer little(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static CtrStream stream(byte[] header, boolean reverse, byte[] secret) throws GeneralSecurityException {
        byte[] material = new byte[48];
        for (int i = 0; i < 48; i++) material[i] = header[reverse ? 55 - i : 8 + i];
        byte[] key = Arrays.copyOf(material, 32);
        if (secret != null) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(key);
            key = hash.digest(secret);
        }
        return new CtrStream(key, Arrays.copyOfRange(material, 32, 48));
    }

    byte[] downstream(byte[] data) throws IOException {
        fromServer.apply(data, 0, data.length);
        toLocal.apply(data, 0, data.length);
        return data;
    }

    // Read exactly one complete frame. Preserve the quick-ack bit in the forwarded header.
    byte[] upstream(DataInputStream in) throws IOException {
        byte[] header = new byte[tag == SHORT ? 1 : 4];
        in.readFully(header);
        fromLocal.apply(header, 0, header.length);
        int size;
        if (tag != SHORT) {
            size = little(header).getInt() & 0x7fffffff;
        } else if ((header[0] & 127) != 127) {
            size = (header[0] & 127) * 4;
        } else {
            header = Arrays.copyOf(header, 4);
            in.readFully(header, 1, 3);
            fromLocal.apply(header, 1, 3);
            size = (little(header).getInt() >>> 8) * 4;
        }
        if (size < 1 || size > MAX_PACKET) throw new IOException("Invalid frame length");
        byte[] frame = Arrays.copyOf(header, header.length + size);
        in.readFully(frame, header.length, size);
        fromLocal.apply(frame, header.length, size);
        toServer.apply(frame, 0, frame.length);
        return frame;
    }
}
