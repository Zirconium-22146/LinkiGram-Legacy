package org.linkigram.lite.transport;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

/** Owns the process-wide TDLib response queue. Run once on a background thread. */
public final class ClientLoop implements Closeable, Runnable {
    public interface NativeClient {
        int create();
        void submit(int id, String json);
        String receive(double timeout);
        boolean selectPort(int expected, int next);
    }
    public interface Observer {
        void state(LiteSession.Step step, boolean submitting, int errorCode);
        void chat(JSONObject event);
    }
    interface ListenerFactory { LoopbackBridge listen(Runnable failure) throws IOException; }
    private interface Action { boolean apply(LiteSession session) throws JSONException; }
    private static final AtomicBoolean OWNED = new AtomicBoolean();
    private static final long DRAIN_LIMIT = TimeUnit.SECONDS.toNanos(10);
    private final AtomicBoolean started = new AtomicBoolean();
    private final ArrayBlockingQueue<Action> actions = new ArrayBlockingQueue<>(16);
    private final NativeClient client;
    private final Observer observer;
    private final ListenerFactory factory;
    private JSONObject parameters;
    private volatile boolean stopping;
    private volatile boolean listenerFailed;
    private volatile LiteSession.Step step = LiteSession.Step.ROUTING;
    private volatile boolean busy;
    private boolean authQueued;
    private int error;

    public ClientLoop(NativeClient client, Observer observer, JSONObject parameters) throws JSONException {
        this(client, observer, parameters, new WssDialer()::listen);
    }

    ClientLoop(NativeClient client, Observer observer, JSONObject parameters, ListenerFactory factory)
            throws JSONException {
        if (client == null || observer == null || factory == null) throw new IllegalArgumentException();
        this.client = client;
        this.observer = observer;
        this.factory = factory;
        this.parameters = new JSONObject(parameters.toString());
    }

    public synchronized boolean authenticate(LiteSession.Step screen, String value) {
        if (stopping || busy || authQueued || step != screen || (screen != LiteSession.Step.PHONE
                && screen != LiteSession.Step.CODE && screen != LiteSession.Step.PASSWORD)) return false;
        authQueued = actions.offer(s -> {
            boolean accepted = s.authenticate(screen, value);
            publish(s);
            synchronized (ClientLoop.this) { authQueued = false; }
            return accepted;
        });
        return authQueued;
    }

    public synchronized boolean history(long chat, long before) {
        return history(chat, before, 0);
    }

    public synchronized boolean history(long chat, long before, long page) {
        return !stopping && step == LiteSession.Step.CHATS && chat != 0 && before >= 0
                && actions.offer(s -> {
                    if (!s.history(chat, before, page)) {
                        observer.chat(rejected("getChatHistory", chat).put("lite_page", page));
                    }
                    return true;
                });
    }

    private static JSONObject rejected(String method, long chat) throws JSONException {
        return new JSONObject().put("@type", "error").put("code", -3)
                .put("lite_chat_id", chat).put("lite_method", method);
    }

    public synchronized boolean moreChats() {
        return !stopping && step == LiteSession.Step.CHATS && actions.offer(LiteSession::loadChats);
    }

    public synchronized boolean switchChat(long previous, long next) {
        return !stopping && step == LiteSession.Step.CHATS && previous != next
                && actions.offer(s -> {
                    if (!s.switchChat(previous, next)) {
                        observer.chat(rejected("openChat", next));
                    }
                    return true;
                });
    }

    public synchronized boolean sendText(long chat, String value) {
        return !stopping && step == LiteSession.Step.CHATS && LiteSession.validText(chat, value)
                && actions.offer(s -> {
                    if (!s.sendText(chat, value)) observer.chat(rejected("sendMessage", chat));
                    return true;
                });
    }

    @Override public synchronized void close() {
        stopping = true;
        actions.clear();
    }

    private void publish(LiteSession session) {
        LiteSession.Step next = session.step();
        boolean sending = session.submitting();
        int code = session.lastErrorCode();
        if (next != step || sending != busy || error != code) {
            synchronized (this) {
                if (step != next) {
                    actions.clear();
                    authQueued = false;
                }
                step = next;
                busy = sending;
            }
            error = code;
            observer.state(next, sending, code);
        }
    }

    private static boolean closedEvent(JSONObject event, int id) {
        if (event == null || !Integer.valueOf(id).equals(event.opt("@client_id"))
                || !"updateAuthorizationState".equals(event.opt("@type"))) return false;
        JSONObject state = event.optJSONObject("authorization_state");
        return state != null && "authorizationStateClosed".equals(state.opt("@type"));
    }

    private final class Endpoint implements ProxyStartup.Adapter {
        final int id;
        boolean closing, closed;
        Endpoint(int id) { this.id = id; }
        @Override public void submit(String request) {
            if (stopping || closing || closed) throw new IllegalStateException();
            client.submit(id, request);
        }
        @Override public boolean selectPort(int expected, int next) {
            return client.selectPort(expected, next);
        }
        @Override public void closeClient() {
            if (closing || closed) return;
            closing = true;
            client.submit(id, "{\"@type\":\"close\"}");
        }
        JSONObject next() throws JSONException {
            String raw = client.receive(0.1);
            JSONObject event = raw == null ? null : new JSONObject(raw);
            if (closedEvent(event, id)) closed = true;
            return event;
        }
        boolean drain() throws JSONException {
            closeClient();
            long start = System.nanoTime();
            while (!closed && System.nanoTime() - start < DRAIN_LIMIT) next();
            return closed;
        }
    }

    @Override public void run() {
        if (!started.compareAndSet(false, true)) throw new IllegalStateException("Single-use loop");
        if (!OWNED.compareAndSet(false, true)) {
            close();
            parameters = null;
            observer.state(LiteSession.Step.CLOSED, false, -2);
            return;
        }
        Endpoint endpoint = null;
        LoopbackBridge bridge = null;
        LiteSession session = null;
        boolean clean = false;
        int failure = 0;
        try {
            if (stopping) return;
            observer.state(step, false, 0);
            bridge = factory.listen(() -> { listenerFailed = true; close(); });
            if (stopping || !client.selectPort(0, 0)) throw new IOException();
            int id = client.create();
            if (id <= 0) throw new IOException();
            endpoint = new Endpoint(id);
            session = new LiteSession(new ProxyStartup(endpoint, bridge, id), id);
            session.start(parameters, System.nanoTime());
            parameters = null;
            while (!stopping && session.step() != LiteSession.Step.CLOSED) {
                JSONObject event = endpoint.next();
                if (stopping) break;
                boolean display = session.receive(event, System.nanoTime());
                if (session.step() == LiteSession.Step.CLOSED) break;
                publish(session);
                if (!stopping && display) observer.chat(event);
                Action action = actions.poll();
                if (!stopping && action != null) {
                    boolean accepted = action.apply(session);
                    if (!accepted) observer.state(session.step(), session.submitting(), -3);
                    publish(session);
                }
            }
            if (!stopping || listenerFailed) failure = -1;
        } catch (Exception | LinkageError unavailable) {
            failure = -1;
        } finally {
            close();
            parameters = null;
            try {
                if (session != null) session.close();
                if (bridge != null) bridge.close();
                boolean drained = endpoint == null || endpoint.drain();
                clean = drained && (bridge == null || bridge.awaitStopped(2500))
                        && (endpoint == null || client.selectPort(0, 0));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception | LinkageError unavailable) {
                failure = -1;
            }
            // An unconfirmed shutdown must not hand the same global receive queue to a new account.
            if (clean) OWNED.set(false);
            step = LiteSession.Step.CLOSED;
            observer.state(step, false, clean ? failure : -2);
        }
    }
}
