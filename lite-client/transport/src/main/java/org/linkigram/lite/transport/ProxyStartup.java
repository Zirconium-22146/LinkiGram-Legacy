package org.linkigram.lite.transport;

import java.io.Closeable;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One TDLib client, one listener and one startup attempt. No login requests here. */
final class ProxyStartup implements Closeable {
    interface Adapter {
        // Enqueue only. Replies are delivered later by the single TDLib receive loop.
        void submit(String json);
        boolean selectPort(int expected, int next);
        void closeClient();
    }

    enum State { NEW, STARTING, VERIFYING, CLEANING, ENABLING, PINGING, CONFIRMING, READY, CLOSED }
    private static final long LIMIT = TimeUnit.SECONDS.toNanos(45);
    private final Adapter adapter;
    private final LoopbackBridge bridge;
    private final int clientId, port;
    private final String prefix;
    private final Set<String> pending = new HashSet<>();
    private final Set<Integer> obsolete = new HashSet<>();
    private State state = State.NEW;
    private long started;
    private int proxyId;
    private boolean installed;

    ProxyStartup(Adapter adapter, LoopbackBridge bridge, int clientId) {
        if (clientId < 1 || adapter == null || bridge == null) throw new IllegalArgumentException();
        this.adapter = adapter;
        this.bridge = bridge;
        this.clientId = clientId;
        this.prefix = "lite-route:" + clientId + ":";
        this.port = bridge.port();
    }

    synchronized State state() {
        if (state != State.CLOSED && !bridge.isListening()) close();
        return state;
    }

    synchronized boolean submitVerified(JSONObject request) {
        if (state() != State.READY) return false;
        switch (request.optString("@type")) {
            case "setAuthenticationPhoneNumber": case "checkAuthenticationCode":
            case "checkAuthenticationPassword": case "loadChats": case "getChats":
            case "getChat": case "getChatHistory": case "openChat": case "closeChat":
            case "sendMessage": break;
            default: return false;
        }
        try {
            adapter.submit(request.toString());
            return true;
        } catch (RuntimeException | LinkageError failure) {
            close();
            return false;
        }
    }

    private static JSONObject type(String name) throws JSONException {
        return new JSONObject().put("@type", name);
    }

    private JSONObject proxy() throws JSONException {
        return type("proxy").put("server", "127.0.0.1").put("port", port)
                .put("type", type("proxyTypeMtproto").put("secret", bridge.proxySecret()));
    }

    private void request(String label, JSONObject object) throws JSONException {
        if (!pending.add(label)) throw new IllegalStateException();
        adapter.submit(object.put("@extra", prefix + label).toString());
    }

    synchronized void start(JSONObject parameters, long now) {
        if (state != State.NEW) throw new IllegalStateException("Single-use startup");
        try {
            if (!"setTdlibParameters".equals(parameters.opt("@type")) || parameters.has("@extra")
                    || port < 1024 || !bridge.isListening() || !adapter.selectPort(0, 0)) { close(); return; }
            started = now;
            state = State.STARTING;
            // These two calls are queued by TDLib until the database has opened.
            request("off", type("setNetworkType").put("type", type("networkTypeNone")));
            request("add", type("addProxy").put("proxy", proxy()).put("enable", true).put("comment", "Lite"));
            request("init", new JSONObject(parameters.toString()));
        } catch (Exception | LinkageError failure) { close(); }
    }

    /** Call even on empty receive iterations. Time is monotonic, in nanoseconds. */
    synchronized void tick(long now) {
        if (state == State.CLOSED || state == State.NEW) return;
        if (!bridge.isListening() || (state != State.READY && now - started >= LIMIT)) close();
    }

    private static int positiveId(Object value) {
        return value instanceof Integer && (Integer) value > 0 ? (Integer) value : 0;
    }

    private boolean matches(JSONObject added) {
        if (added == null || !"addedProxy".equals(added.opt("@type"))
                || !Boolean.TRUE.equals(added.opt("is_enabled")) || proxyId <= 0
                || positiveId(added.opt("id")) != proxyId) return false;
        JSONObject p = added.optJSONObject("proxy");
        if (p == null || !"proxy".equals(p.opt("@type")) || !"127.0.0.1".equals(p.opt("server"))
                || !Integer.valueOf(port).equals(p.opt("port"))) return false;
        JSONObject t = p.optJSONObject("type");
        return t != null && "proxyTypeMtproto".equals(t.opt("@type"))
                && bridge.proxySecret().equals(t.opt("secret"));
    }

    // Only Lite's disabled loopback records are ours to remove. Leave unrelated proxies alone.
    private static boolean oldListener(JSONObject item) {
        if (!"Lite".equals(item.opt("comment"))) return false;
        JSONObject p = item.optJSONObject("proxy");
        if (p == null || !"proxy".equals(p.opt("@type")) || !"127.0.0.1".equals(p.opt("server"))) return false;
        int oldPort = positiveId(p.opt("port"));
        JSONObject t = p.optJSONObject("type");
        return oldPort >= 1024 && oldPort <= 65535 && t != null && "proxyTypeMtproto".equals(t.opt("@type"))
                && t.optString("secret", "").matches("dd[0-9a-f]{32}");
    }

    private boolean verifiedList(JSONObject reply, boolean collect) {
        if (!"addedProxies".equals(reply.opt("@type"))) return false;
        JSONArray list = reply.optJSONArray("proxies");
        if (list == null) return false;
        boolean found = false;
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null || !"addedProxy".equals(item.opt("@type"))) return false;
            int id = positiveId(item.opt("id"));
            if (id == 0 || !seen.add(id)) return false;
            if (Boolean.FALSE.equals(item.opt("is_enabled")) && id != proxyId) {
                if (oldListener(item)) {
                    if (!collect) return false;
                    obsolete.add(id);
                }
                continue;
            }
            if (found || !matches(item)) return false;
            found = true;
        }
        return found;
    }

    private void removeNext() throws JSONException {
        if (obsolete.isEmpty()) {
            request("recheck", type("getProxies"));
            return;
        }
        int id = obsolete.iterator().next();
        obsolete.remove(id);
        request("remove:" + id, type("removeProxy").put("proxy_id", id));
    }

    private boolean sameProxyOption(JSONObject option) {
        // TDLib encodes int64 as a decimal string, unlike addedProxy.id (int32).
        if (option == null || !"optionValueInteger".equals(option.opt("@type"))) return false;
        Object value = option.opt("value");
        return Integer.toString(proxyId).equals(value) || Integer.valueOf(proxyId).equals(value);
    }

    /** Returns false for unrelated updates; the outer receive loop still owns those. */
    synchronized boolean accept(JSONObject reply, long now) {
        tick(now);
        if (state == State.CLOSED || state == State.NEW || reply == null
                || positiveId(reply.opt("@client_id")) != clientId) return false;
        if (installed && "updateOption".equals(reply.opt("@type"))
                && "enabled_proxy_id".equals(reply.opt("name"))) {
            if (!sameProxyOption(reply.optJSONObject("value"))) close();
            return true;
        }
        if ("updateAuthorizationState".equals(reply.opt("@type"))) {
            JSONObject auth = reply.optJSONObject("authorization_state");
            Object name = auth == null ? null : auth.opt("@type");
            if ("authorizationStateClosing".equals(name) || "authorizationStateClosed".equals(name)
                    || "authorizationStateLoggingOut".equals(name)) close();
            return false;
        }
        Object extra = reply.opt("@extra");
        if (!(extra instanceof String) || !((String) extra).startsWith(prefix)) return false;
        String label = ((String) extra).substring(prefix.length());
        if (!pending.remove(label)) return true; // duplicate or stale callback
        try {
            Object kind = reply.opt("@type");
            if (label.startsWith("remove:")) {
                if (state != State.CLEANING || !"ok".equals(kind)) close();
                else removeNext();
                return true;
            }
            switch (label) {
                case "add":
                    proxyId = positiveId(reply.opt("id"));
                    if (!matches(reply)) { close(); return true; }
                    break;
                case "off": case "init":
                    if (!"ok".equals(kind)) { close(); return true; }
                    break;
                case "check": case "recheck":
                    if (!verifiedList(reply, "check".equals(label))) { close(); return true; }
                    if (!obsolete.isEmpty()) {
                        state = State.CLEANING;
                        removeNext();
                        return true;
                    }
                    if (!adapter.selectPort(0, port)) { close(); return true; }
                    installed = true;
                    state = State.ENABLING;
                    request("on", type("setNetworkType").put("type", type("networkTypeOther")));
                    return true;
                case "on":
                    if (!"ok".equals(kind)) { close(); return true; }
                    state = State.PINGING;
                    request("ping", type("pingProxy").put("proxy", proxy()));
                    return true;
                case "ping":
                    Object value = reply.opt("seconds");
                    if (!"seconds".equals(kind) || !(value instanceof Number)
                            || !(((Number) value).doubleValue() > 0 && ((Number) value).doubleValue() < 45)) {
                        close(); return true;
                    }
                    state = State.CONFIRMING;
                    request("confirm", type("getProxies"));
                    return true;
                case "confirm":
                    if (!verifiedList(reply, false)) close(); else state = State.READY;
                    return true;
                default: close(); return true;
            }
            if (pending.isEmpty()) {
                state = State.VERIFYING;
                request("check", type("getProxies"));
            }
        } catch (Exception | LinkageError failure) { close(); }
        return true;
    }

    @Override public synchronized void close() {
        if (state == State.CLOSED) return;
        state = State.CLOSED;
        pending.clear();
        obsolete.clear();
        try {
            if (installed && !adapter.selectPort(port, 0)) throw new IllegalStateException("Route revocation failed");
        } finally {
            try { bridge.close(); } finally { adapter.closeClient(); }
        }
    }
}
