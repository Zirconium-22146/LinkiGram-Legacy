package org.linkigram.lite.transport;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One local MTProxy stream and one binary WebSocket stream. No Telegram account keys. */
final class Relay {
    private static final int PADDED = 0xdddddddd, INTERMEDIATE = 0xeeeeeeee, SHORT = 0xefefefef;
    private static final int MAX_PACKET = 4 * 1024 * 1024;
    private final Cipher fromLocal, toLocal, toServer, fromServer;
    private final int tag;
    final byte[] init = new byte[64];
    final String[] hosts;

    Relay(byte[] header, byte[] secret, SecureRandom random) throws GeneralSecurityException, IOException {
        if (header.length != 64 || secret.length != 16) throw new IOException("Invalid header");
        fromLocal = stream(header, false, secret);
        toLocal = stream(header, true, secret);
        ByteBuffer decoded = little(apply(fromLocal, header));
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
        System.arraycopy(apply(toServer, init), 56, init, 56, 8);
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

    private static Cipher stream(byte[] header, boolean reverse, byte[] secret) throws GeneralSecurityException {
        byte[] material = new byte[48];
        for (int i = 0; i < 48; i++) material[i] = header[reverse ? 55 - i : 8 + i];
        byte[] key = Arrays.copyOf(material, 32);
        if (secret != null) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(key);
            key = hash.digest(secret);
        }
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(material, 32, 16));
        return cipher;
    }

    private static byte[] apply(Cipher cipher, byte[] input) throws IOException {
        if (input.length == 0) return input;
        byte[] output = cipher.update(input);
        if (output == null || output.length != input.length) throw new IOException("Buffered CTR provider");
        return output;
    }

    byte[] downstream(byte[] data) throws IOException {
        return apply(toLocal, apply(fromServer, data));
    }

    // Read exactly one complete frame. Preserve the quick-ack bit in the forwarded header.
    byte[] upstream(DataInputStream in) throws IOException {
        byte[] header = new byte[tag == SHORT ? 1 : 4];
        in.readFully(header);
        header = apply(fromLocal, header);
        int size;
        if (tag != SHORT) {
            size = little(header).getInt() & 0x7fffffff;
        } else if ((header[0] & 127) != 127) {
            size = (header[0] & 127) * 4;
        } else {
            byte[] rest = new byte[3];
            in.readFully(rest);
            header = Arrays.copyOf(header, 4);
            System.arraycopy(apply(fromLocal, rest), 0, header, 1, 3);
            size = (little(header).getInt() >>> 8) * 4;
        }
        if (size < 1 || size > MAX_PACKET) throw new IOException("Invalid frame length");
        byte[] body = new byte[size];
        in.readFully(body);
        byte[] frame = Arrays.copyOf(header, header.length + size);
        System.arraycopy(apply(fromLocal, body), 0, frame, header.length, size);
        return apply(toServer, frame);
    }
}
