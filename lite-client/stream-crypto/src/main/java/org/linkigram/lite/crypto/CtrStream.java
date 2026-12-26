package org.linkigram.lite.crypto;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.ShortBufferException;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Single direction, single owner. Never ask the provider for a partial AES block. */
public final class CtrStream {
    private static final int BLOCK = 16, CHUNK = 8192;
    private static final byte[] ZERO = new byte[BLOCK];
    private final Cipher cipher;
    private final byte[] tail = new byte[BLOCK];
    private final byte[] scratch = new byte[CHUNK + BLOCK];
    private int used = BLOCK;

    public CtrStream(byte[] key, byte[] iv) throws GeneralSecurityException {
        if (key.length != 32 || iv.length != BLOCK) throw new IllegalArgumentException();
        cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
    }

    private void blocks(byte[] input, int offset, int size) throws IOException {
        try {
            if (cipher.update(input, offset, size, scratch, 0) != size) {
                throw new IOException("Incomplete AES block");
            }
        } catch (ShortBufferException e) { throw new IOException(e); }
    }

    /** In-place, with bounded scratch space even for large frames. Discard on failure. */
    public void apply(byte[] data, int offset, int size) throws IOException {
        if (offset < 0 || size < 0 || offset > data.length - size) throw new IndexOutOfBoundsException();
        int end = offset + size;
        while (offset < end && used < BLOCK) data[offset++] ^= tail[used++];
        while (end - offset >= BLOCK) {
            int n = Math.min(CHUNK, (end - offset) / BLOCK * BLOCK);
            blocks(data, offset, n);
            System.arraycopy(scratch, 0, data, offset, n);
            offset += n;
        }
        if (offset < end) {
            // CTR on zeros gives the next block's mask. Keep its unused suffix for the next call.
            blocks(ZERO, 0, BLOCK);
            System.arraycopy(scratch, 0, tail, 0, BLOCK);
            used = 0;
            while (offset < end) data[offset++] ^= tail[used++];
        }
    }

    private static byte[] hex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(value.substring(2*i, 2*i+2), 16);
        return bytes;
    }

    /** NIST SP 800-38A F.5.5. Fixed public test vector, no sockets or user data. */
    public static boolean supported() {
        try {
            CtrStream stream = new CtrStream(
                    hex("603deb1015ca71be2b73aef0857d77811f352c073b6108d72d9810a30914dff4"),
                    hex("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff"));
            byte[] data = hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51"
                    + "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710");
            int offset = 0;
            for (int n : new int[]{1, 3, 0, 29, 4, 27}) {
                stream.apply(data, offset, n);
                offset += n;
            }
            return Arrays.equals(data, hex("601ec313775789a5b7a7f504bbf3d228f443e3ca4d62b59aca84e990cacaf5c5"
                    + "2b0930daa23de94ce87017ba2d84988ddfc9c58db67aada613c2dd08457941a6"));
        } catch (GeneralSecurityException | IOException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }
}
