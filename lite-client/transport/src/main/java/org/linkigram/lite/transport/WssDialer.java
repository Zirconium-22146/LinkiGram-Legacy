package org.linkigram.lite.transport;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/** The only external transport. No plaintext, redirects, arbitrary destinations or raw TCP fallback. */
public final class WssDialer implements LoopbackBridge.Dialer {
    private final OkHttpClient client = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build();

    public LoopbackBridge listen(Runnable listenerFailure) throws IOException {
        return new LoopbackBridge(this, listenerFailure);
    }

    @Override public LoopbackBridge.Channel open(String host, LoopbackBridge.Receiver receiver) throws IOException {
        if (!host.matches("kws[1-5](-1)?\\.web\\.telegram\\.org")) throw new IOException("Unsupported route");
        Request request = new Request.Builder().url("wss://" + host + "/apiws")
                .header("Sec-WebSocket-Protocol", "binary").build();
        Stream events = new Stream(receiver);
        WebSocket socket = client.newWebSocket(request, events);
        try {
            if (events.ready.await(10, TimeUnit.SECONDS) && events.claim()) return events;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        events.abandon(socket);
        throw new IOException("WSS startup failed");
    }

    private static final class Stream extends WebSocketListener implements LoopbackBridge.Channel {
        final CountDownLatch ready = new CountDownLatch(1);
        private boolean discarded;
        private volatile boolean claimed;
        final LoopbackBridge.Receiver receiver;
        volatile WebSocket socket;

        Stream(LoopbackBridge.Receiver receiver) { this.receiver = receiver; }

        synchronized boolean claim() {
            claimed = socket != null && !discarded;
            return claimed;
        }

        synchronized void abandon(WebSocket ws) {
            discarded = true;
            claimed = false;
            ws.cancel();
        }

        @Override public synchronized void onOpen(WebSocket ws, Response response) {
            if (discarded || !"binary".equals(response.header("Sec-WebSocket-Protocol"))) {
                ws.cancel();
            } else {
                socket = ws;
            }
            ready.countDown();
        }

        @Override public void onMessage(WebSocket ws, ByteString bytes) {
            if (!claimed) return;
            try { receiver.deliver(bytes.toByteArray()); }
            catch (IOException | RuntimeException error) { fail(ws); }
        }
        @Override public void onMessage(WebSocket ws, String text) { fail(ws); }
        @Override public void onClosing(WebSocket ws, int code, String reason) { fail(ws); }
        @Override public void onClosed(WebSocket ws, int code, String reason) { fail(ws); }
        @Override public void onFailure(WebSocket ws, Throwable error, Response response) { fail(ws); }

        private void fail(WebSocket ws) {
            boolean notify;
            synchronized (this) {
                notify = claimed;
                claimed = false;
                discarded = true;
            }
            ready.countDown();
            ws.cancel();
            if (notify) receiver.failed();
        }

        @Override public void write(byte[] frame) throws IOException {
            if (!claimed || !socket.send(ByteString.of(frame))) throw new IOException("Closed WSS");
        }
        @Override public void close() {
            abandon(socket);
        }
    }
}
