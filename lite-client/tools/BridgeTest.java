package org.linkigram.lite.transport;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.linkigram.lite.crypto.CtrStream;

/** Real localhost sockets with a deterministic, in-memory remote endpoint. */
public final class BridgeTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    static byte[] transform(byte[] init, byte[] key, boolean reverse, byte[] data) throws Exception {
        byte[] material = init.clone();
        if (reverse) for (int i = 0; i < 64; i++) material[i] = init[63-i];
        byte[] aes = Arrays.copyOfRange(material, 8, 40);
        if (key != null) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(aes);
            aes = sha.digest(key);
        }
        Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aes, "AES"), new IvParameterSpec(material, 40, 16));
        return cipher.doFinal(data);
    }

    static byte[] concat(byte[] first, byte[] second) {
        byte[] result = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    static byte[] localHeader(short dc, int tag) {
        byte[] init = new byte[64];
        for (int i = 0; i < 64; i++) init[i] = (byte)(i+1);
        ByteBuffer.wrap(init).order(ByteOrder.LITTLE_ENDIAN).putInt(56, tag).putShort(60, dc);
        return init;
    }

    static byte[] wire(byte[] init, byte[] key, byte[] body) throws Exception {
        byte[] result = transform(init, key, false, concat(init, body));
        System.arraycopy(init, 0, result, 0, 56);
        return result;
    }

    static final class Fake implements LoopbackBridge.Dialer {
        final BlockingQueue<byte[]> frames = new LinkedBlockingQueue<>();
        final AtomicInteger attempts = new AtomicInteger();
        volatile LoopbackBridge.Receiver receiver;
        @Override public LoopbackBridge.Channel open(String host, LoopbackBridge.Receiver callback) throws IOException {
            attempts.incrementAndGet();
            if (host.equals("kws2-1.web.telegram.org")) throw new IOException("Simulated WSS failure");
            check(host.equals("kws2.web.telegram.org"));
            receiver = callback;
            return new LoopbackBridge.Channel() {
                public void write(byte[] frame) { frames.add(frame); }
                public void close() { }
            };
        }
        byte[] next() throws Exception {
            byte[] frame = frames.poll(3, TimeUnit.SECONDS);
            check(frame != null);
            return frame;
        }
    }

    static Socket connect(LoopbackBridge bridge) throws IOException {
        Socket local = new Socket("127.0.0.1", bridge.port());
        local.setSoTimeout(3000);
        return local;
    }

    static void fragments() throws Exception {
        check(CtrStream.supported());
        byte[] secret = new byte[16];
        SecureRandom random = new SecureRandom();
        random.nextBytes(secret);
        for (int tag : new int[]{0xefefefef, 0xdddddddd, 0xeeeeeeee}) {
            byte[] init = localHeader((short)2, tag);
            int length = tag == 0xdddddddd ? 32771 : 32768;
            byte[] packet = new byte[length + 4];
            random.nextBytes(packet);
            ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(tag == 0xefefefef ? ((length / 4) << 8) | 255 : length | 0x80000000);
            byte[] body = concat(packet, packet);
            byte[] data = wire(init, secret, body);
            Relay relay = new Relay(Arrays.copyOf(data, 64), secret, random);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 64, body.length) {
                @Override public int read(byte[] b, int off, int len) { return super.read(b, off, Math.min(len, 7)); }
            });
            byte[] out = concat(relay.upstream(in), relay.upstream(in));
            byte[] plain = transform(relay.init, null, false, concat(relay.init, out));
            check(in.read() == -1 && Arrays.equals(body, Arrays.copyOfRange(plain, 64, plain.length)));
            byte[] reply = transform(relay.init, null, true, body);
            int position = 0;
            for (int chunk : new int[]{0, 1, 2, 3, 9, 1, 17, 8191, 8192, 8193, Integer.MAX_VALUE}) {
                int n = Math.min(chunk, reply.length - position);
                byte[] fragment = Arrays.copyOfRange(reply, position, position+n);
                System.arraycopy(relay.downstream(fragment), 0, reply, position, n);
                position += n;
            }
            check(position == reply.length && Arrays.equals(body, transform(init, secret, true, reply)));
        }
        System.out.println("PASS: AES-256 CTR known answer, fragmented reads, extended headers and chunk boundaries");
    }

    public static void main(String[] args) throws Exception {
        fragments();
        Fake remote = new Fake();
        AtomicInteger failures = new AtomicInteger();
        try (LoopbackBridge bridge = new LoopbackBridge(remote, failures::incrementAndGet)) {
            String value = bridge.proxySecret();
            check(value.matches("dd[0-9a-f]{32}"));
            byte[] secret = new byte[16];
            for (int i = 0; i < 16; i++) secret[i] = (byte)Integer.parseInt(value.substring(2+i*2,4+i*2),16);
            for (int dc : new int[]{0, 6, 10001, 2}) {
                try (Socket socket = connect(bridge)) {
                    byte[] init = localHeader((short)dc, 0xdddddddd);
                    socket.getOutputStream().write(wire(init, dc == 2 ? new byte[16] : secret, new byte[0]));
                    check(socket.getInputStream().read() == -1);
                }
            }
            check(remote.attempts.get() == 0);
            int[] tags = {0xdddddddd, 0xeeeeeeee, 0xefefefef};
            for (int tag : tags) try (Socket socket = connect(bridge)) {
                byte[] init = localHeader((short)-2, tag);
                byte[] packet = tag == 0xefefefef ? new byte[]{(byte)129,1,2,3,4}
                        : new byte[]{4,0,0,(byte)128,1,2,3,4};
                byte[] body = concat(packet, packet);
                byte[] data = wire(init, secret, body);
                socket.getOutputStream().write(data, 0, 65);
                socket.getOutputStream().write(data, 65, data.length - 65);
                byte[] first = remote.next();
                byte[] forwarded = concat(remote.next(), remote.next());
                byte[] decoded = transform(first, null, false, concat(first, forwarded));
                check(Arrays.equals(Arrays.copyOfRange(decoded,56,62), Arrays.copyOfRange(init,56,62)));
                check(Arrays.equals(body, Arrays.copyOfRange(decoded,64,decoded.length)));
                byte[] reply = transform(first, null, true, body);
                remote.receiver.deliver(Arrays.copyOf(reply, 3));
                remote.receiver.deliver(Arrays.copyOfRange(reply, 3, reply.length));
                byte[] raw = new byte[reply.length];
                new DataInputStream(socket.getInputStream()).readFully(raw);
                check(Arrays.equals(transform(init, secret, true, raw), body));
                remote.receiver.failed();
                check(socket.getInputStream().read() == -1);
            }
            check(remote.attempts.get() == 6);
            bridge.close();
            check(bridge.awaitStopped(2000) && failures.get() == 0);
        }
        CountDownLatch dialing = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        LoopbackBridge.Dialer stalled = (host, receiver) -> {
            dialing.countDown();
            try { new CountDownLatch(1).await(10, TimeUnit.SECONDS); }
            catch (InterruptedException stopped) { cancelled.countDown(); }
            throw new IOException("Cancelled");
        };
        try (LoopbackBridge bridge = new LoopbackBridge(stalled, failures::incrementAndGet);
             Socket local = connect(bridge)) {
            byte[] key = new byte[16];
            String hex = bridge.proxySecret();
            for (int i = 0; i < 16; i++) key[i] = (byte)Integer.parseInt(hex.substring(2+i*2,4+i*2),16);
            local.getOutputStream().write(wire(localHeader((short)2, 0xdddddddd), key, new byte[0]));
            check(dialing.await(3, TimeUnit.SECONDS));
            bridge.close();
            check(bridge.awaitStopped(2000) && cancelled.getCount() == 0 && failures.get() == 0);
        }
        System.out.println("PASS: loopback, invalid DC/secret, WSS retry, three formats, bidirectional frames and dial cancellation");
    }
}
