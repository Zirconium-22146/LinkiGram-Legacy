package org.linkigram.lite.transport;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/** Drive the real OkHttp callbacks without DNS or network traffic. */
final class WssDialerTest implements WebSocket.Factory, WebSocket, LoopbackBridge.Receiver {
    private static final String HOST = "kws2-1.web.telegram.org";
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private final CountDownLatch started = new CountDownLatch(1);
    private final WssDialer dialer = new WssDialer(this);
    private WebSocketListener listener;
    private Request request;
    private String protocol = "binary";
    private int failures, reads, writes;
    private boolean cancelled, stall, early, rejectWrite;
    private long queued;

    private void handshake() {
        Response.Builder response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(101).message("Switching Protocols");
        if (protocol != null) response.header("Sec-WebSocket-Protocol", protocol);
        listener.onOpen(this, response.build());
    }

    @Override public WebSocket newWebSocket(Request req, WebSocketListener events) {
        check(req.url().toString().equals("https://" + HOST + "/apiws"));
        check("binary".equals(req.header("Sec-WebSocket-Protocol")));
        request = req;
        listener = events;
        started.countDown();
        if (!stall) handshake();
        if (early) listener.onMessage(this, ByteString.encodeUtf8("early"));
        return this;
    }
    @Override public Request request() { return request; }
    @Override public long queueSize() { return queued; }
    @Override public boolean send(String text) { throw new AssertionError(); }
    @Override public boolean send(ByteString data) { writes++; return !rejectWrite; }
    @Override public boolean close(int code, String reason) { throw new AssertionError(); }
    @Override public void cancel() { cancelled = true; }
    @Override public void deliver(byte[] frame) { check(frame.length == 2); reads++; }
    @Override public void failed() { failures++; }

    private void reject(String host) {
        try { dialer.open(host, this); throw new AssertionError(); }
        catch (IOException expected) { }
    }

    static void runTests() throws Exception {
        WssDialerTest bad = new WssDialerTest();
        for (String host : new String[]{"127.0.0.1", "kws6.web.telegram.org", HOST + ".example", HOST + ":80"}) {
            bad.reject(host);
            check(bad.request == null);
        }
        for (String protocol : new String[]{null, "text", "binary, text", "binary"}) {
            WssDialerTest peer = new WssDialerTest();
            peer.protocol = protocol;
            peer.early = "binary".equals(protocol);
            peer.reject(HOST);
            peer.listener.onFailure(peer, new IOException(), null);
            check(peer.cancelled && peer.failures == 0 && peer.reads == 0);
        }
        WssDialerTest peer = new WssDialerTest();
        try (LoopbackBridge.Channel ch = peer.dialer.open(HOST, peer)) {
            ch.write(new byte[64]);
            peer.listener.onMessage(peer, ByteString.encodeUtf8("ok"));
            check(peer.writes == 1 && peer.reads == 1);
            peer.queued = 5L * 1024 * 1024;
            try { ch.write(new byte[4]); throw new AssertionError(); } catch (IOException expected) { }
            check(peer.writes == 1);
            peer.listener.onMessage(peer, "unexpected");
            peer.listener.onClosing(peer, 1000, "");
            peer.listener.onFailure(peer, new IOException(), null);
            peer.listener.onMessage(peer, ByteString.encodeUtf8("ok"));
            check(peer.cancelled && peer.failures == 1 && peer.reads == 1);
        }
        WssDialerTest oversized = new WssDialerTest();
        try (LoopbackBridge.Channel ignored = oversized.dialer.open(HOST, oversized)) {
            oversized.listener.onMessage(oversized, ByteString.of(new byte[Relay.MAX_PACKET + 5]));
            check(oversized.cancelled && oversized.failures == 1 && oversized.reads == 0);
        }
        WssDialerTest retry = new WssDialerTest();
        try (LoopbackBridge.Channel ch = retry.dialer.open(HOST, retry)) {
            retry.rejectWrite = true;
            try { ch.write(new byte[64]); throw new AssertionError(); } catch (IOException expected) { }
        }
        retry.listener.onClosed(retry, 1000, "");
        check(retry.cancelled && retry.failures == 0);
        WssDialerTest stalled = new WssDialerTest();
        stalled.stall = true;
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread thread = new Thread(() -> {
            stalled.reject(HOST);
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        thread.start();
        check(stalled.started.await(2, TimeUnit.SECONDS));
        thread.interrupt();
        thread.join(2000);
        check(!thread.isAlive() && interrupted.get() && stalled.cancelled);
        stalled.handshake();
        stalled.listener.onMessage(stalled, ByteString.encodeUtf8("ok"));
        check(stalled.reads == 0 && stalled.failures == 0);
        System.out.println("PASS: WSS host, handshake, queue pressure, disconnect, cancellation and late callbacks");
    }
}
