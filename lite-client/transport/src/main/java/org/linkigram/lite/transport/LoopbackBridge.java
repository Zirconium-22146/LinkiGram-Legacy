package org.linkigram.lite.transport;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Single-use local listener. Only authenticated streams may initiate a WSS connection. */
public final class LoopbackBridge implements Closeable {
    interface Channel extends Closeable { void write(byte[] frame) throws IOException; }
    interface Receiver {
        void deliver(byte[] frame) throws IOException;
        void failed();
    }
    interface Dialer { Channel open(String host, Receiver receiver) throws IOException; }

    private final SecureRandom random = new SecureRandom();
    private final byte[] secret = new byte[16];
    private final Set<Session> sessions = new HashSet<>();
    private final ServerSocket listener = new ServerSocket();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final Runnable failed;
    private final Dialer dialer;
    private boolean closed;
    private boolean accepting = true;

    LoopbackBridge(Dialer dialer, Runnable failed) throws IOException {
        this.dialer = dialer;
        this.failed = failed;
        random.nextBytes(secret);
        try {
            listener.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}), 0), 8);
            new Thread(this::accept, "Lite-local").start();
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    public int port() { return listener.getLocalPort(); }

    synchronized boolean isListening() {
        return !closed && accepting && listener.isBound() && !listener.isClosed();
    }

    synchronized String proxySecret() {
        if (closed) throw new IllegalStateException("Closed");
        StringBuilder out = new StringBuilder("dd");
        for (byte b : secret) out.append(Integer.toHexString(256 + (b & 255)).substring(1));
        return out.toString();
    }

    private void accept() {
        try {
            while (true) {
                Socket socket = listener.accept();
                synchronized (this) {
                    if (closed || sessions.size() >= 8 || !socket.getInetAddress().isLoopbackAddress()) {
                        socket.close();
                        continue;
                    }
                    Session session = new Session(socket, secret.clone());
                    sessions.add(session);
                    new Thread(session, "Lite-stream").start();
                }
            }
        } catch (IOException | RuntimeException e) {
            synchronized (this) { if (closed) return; }
            close();
            failed.run();
        } finally {
            synchronized (this) {
                accepting = false;
                if (sessions.isEmpty()) stopped.countDown();
            }
        }
    }

    @Override public void close() {
        Session[] copy;
        synchronized (this) {
            if (closed) return;
            closed = true;
            Arrays.fill(secret, (byte) 0);
            copy = sessions.toArray(new Session[0]);
        }
        try { listener.close(); } catch (IOException ignored) { }
        for (Session session : copy) session.failed();
    }

    public boolean awaitStopped(long millis) throws InterruptedException {
        return stopped.await(millis, TimeUnit.MILLISECONDS);
    }

    private final class Session implements Runnable, Receiver {
        final Socket socket;
        final byte[] key;
        volatile Channel channel;
        volatile Relay relay;
        volatile Thread worker;
        Session(Socket socket, byte[] key) { this.socket = socket; this.key = key; }

        @Override public void run() {
            worker = Thread.currentThread();
            try {
                socket.setSoTimeout(5000);
                DataInputStream input = new DataInputStream(socket.getInputStream());
                byte[] init = new byte[64];
                input.readFully(init);
                relay = new Relay(init, key, random);
                Arrays.fill(key, (byte) 0);
                for (String host : relay.hosts) {
                    if (socket.isClosed()) return;
                    try { channel = dialer.open(host, this); break; }
                    catch (IOException unavailable) { /* try only another approved WSS hostname */ }
                }
                if (channel == null || socket.isClosed()) return;
                channel.write(relay.init);
                socket.setSoTimeout(120000);
                while (!socket.isClosed()) channel.write(relay.upstream(input));
            } catch (IOException | GeneralSecurityException | RuntimeException failure) {
                // Never log transport data, headers, proxy secrets or peer exceptions.
            } finally {
                Arrays.fill(key, (byte) 0);
                failed();
                synchronized (LoopbackBridge.this) {
                    sessions.remove(this);
                    if (!accepting && sessions.isEmpty()) stopped.countDown();
                }
            }
        }

        @Override public void deliver(byte[] frame) throws IOException {
            OutputStream output = socket.getOutputStream();
            output.write(relay.downstream(frame));
        }

        @Override public void failed() {
            try { socket.close(); } catch (IOException ignored) { }
            Thread thread = worker;
            if (thread != null && thread != Thread.currentThread()) thread.interrupt();
            Channel current = channel;
            if (current != null) try { current.close(); } catch (IOException ignored) { }
        }
    }
}
