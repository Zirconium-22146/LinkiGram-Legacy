package org.linkigram.lite.transport;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Uses the real listener identity but never opens an external connection. */
public final class ProxyStartupTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static JSONObject type(String kind) { return new JSONObject().put("@type", kind); }

    private static final class Test implements ProxyStartup.Adapter, AutoCloseable {
        final List<JSONObject> calls = new ArrayList<>();
        final LoopbackBridge bridge;
        final ProxyStartup startup;
        final LiteSession session;
        int active, closed;
        boolean rejectInstall;

        Test() throws Exception {
            bridge = new LoopbackBridge((host, receiver) -> { throw new AssertionError(); },
                    () -> { throw new AssertionError(); });
            startup = new ProxyStartup(this, bridge, 17);
            session = new LiteSession(startup, 17);
            session.start(type("setTdlibParameters"), 0);
            check(calls.size() == 3 && active == 0);
            check(call(0, "setNetworkType").getJSONObject("type").getString("@type").equals("networkTypeNone"));
            JSONObject add = call(1, "addProxy");
            check(add.getBoolean("enable"));
            check(add.getJSONObject("proxy").getInt("port") == bridge.port());
            check(add.getJSONObject("proxy").getJSONObject("type").getString("secret").equals(bridge.proxySecret()));
            call(2, "setTdlibParameters");
        }

        @Override public void submit(String json) { calls.add(new JSONObject(json)); }
        @Override public boolean selectPort(int expected, int next) {
            if (active != expected || (rejectInstall && next != 0)) return false;
            check(next == 0 || next == bridge.port());
            active = next;
            return true;
        }
        @Override public void closeClient() { check(active == 0); closed++; }
        JSONObject call(int index, String name) {
            JSONObject value = calls.get(index);
            check(name.equals(value.opt("@type")));
            return value;
        }
        JSONObject added() {
            return type("addedProxy").put("id", 11).put("is_enabled", true)
                    .put("proxy", new JSONObject(calls.get(1).getJSONObject("proxy").toString()));
        }
        JSONObject list() { return type("addedProxies").put("proxies", new JSONArray().put(added())); }
        JSONObject previous(int id) {
            JSONObject entry = added().put("id", id).put("comment", "Lite").put("is_enabled", false);
            entry.getJSONObject("proxy").put("port", 41001).getJSONObject("type")
                    .put("secret", "dd0123456789abcdef0123456789abcdef");
            return entry;
        }
        void reply(int index, JSONObject payload) {
            payload.put("@extra", calls.get(index).getString("@extra"));
            check(!startup.accept(payload.put("@client_id", 99), 1));
            check(startup.accept(payload.put("@client_id", 17), 2));
        }
        void initialize() {
            reply(2, type("ok"));
            reply(2, type("ok"));
            reply(1, added());
            check(calls.size() == 3 && active == 0);
            reply(0, type("ok"));
            call(3, "getProxies");
            check(active == 0);
        }
        void ping() {
            initialize();
            reply(3, list());
            check(active == bridge.port());
            check(call(4, "setNetworkType").getJSONObject("type").getString("@type").equals("networkTypeOther"));
            reply(4, type("ok"));
            check(call(5, "pingProxy").getJSONObject("proxy").similar(added().getJSONObject("proxy")));
            check(startup.state() == ProxyStartup.State.PINGING);
        }
        void expectClosed() {
            check(startup.state() == ProxyStartup.State.CLOSED && active == 0 && closed == 1);
            check(!startup.accept(type("ok").put("@client_id", 17).put("@extra", calls.get(0).get("@extra")), 3));
        }
        void auth(String suffix) {
            check(!session.receive(type("updateAuthorizationState").put("@client_id", 17)
                    .put("authorization_state", type("authorizationState" + suffix)), 3));
        }
        void finishRoute() {
            ping();
            reply(5, type("seconds").put("seconds", 0.1));
            check(!session.receive(list().put("@client_id", 17).put("@extra", calls.get(6).get("@extra")), 3));
        }
        JSONObject update(JSONObject value) {
            return type("updateOption").put("name", "enabled_proxy_id")
                    .put("value", value).put("@client_id", 17);
        }
        @Override public void close() throws Exception {
            startup.close();
            expectClosed();
            check(bridge.awaitStopped(2000));
        }
    }

    public static void main(String[] args) throws Exception {
        org.linkigram.lite.PreviewTest.runTests();
        ChatStoreTest.runTests();
        WssDialerTest.runTests();
        ClientLoopTest.runTests();
        try (Test t = new Test()) {
            LiteSession s = t.session;
            t.auth("WaitPhoneNumber");
            check(s.step() == LiteSession.Step.ROUTING && !s.authenticate(LiteSession.Step.PHONE, "+12025550123"));
            t.finishRoute();
            check(!s.authenticate(LiteSession.Step.CODE, "12345"));
            check(!s.authenticate(LiteSession.Step.PHONE, "bad"));
            check(s.authenticate(LiteSession.Step.PHONE, "+12025550123"));
            check(!s.authenticate(LiteSession.Step.PHONE, "+12025550123"));
            JSONObject phone = t.call(7, "setAuthenticationPhoneNumber");
            s.receive(type("ok").put("@extra", phone.get("@extra")).put("@client_id",17), 4);
            check(s.step() == LiteSession.Step.PHONE && s.submitting());
            t.auth("WaitCode");
            check(s.authenticate(LiteSession.Step.CODE, "12345"));
            JSONObject code = t.call(8, "checkAuthenticationCode");
            s.receive(type("error").put("code",400).put("@extra", code.get("@extra")).put("@client_id",17), 5);
            check(s.lastErrorCode() == 400 && !s.submitting());
            check(s.authenticate(LiteSession.Step.CODE, "54321"));
            t.auth("WaitPassword");
            check(!s.sendText(1, "blocked") && s.authenticate(LiteSession.Step.PASSWORD, "fixture"));
            t.call(10, "checkAuthenticationPassword");
            t.auth("Ready");
            t.call(11, "loadChats");
            t.call(12, "getChats");
        }
        try (Test t = new Test()) {
            LiteSession s = t.session;
            t.auth("Ready"); // TDLib restored a local account before the bridge was ready.
            check(!s.loadChats() && !s.history(1, 0) && !s.sendText(1, "blocked"));
            check(!s.receive(type("updateNewChat").put("@client_id", 17), 2));
            check(t.calls.size() == 3);
            t.finishRoute();
            t.call(7, "loadChats");
            long id = -1001234567890L;
            s.receive(type("chats").put("@client_id",17).put("@extra",t.call(8, "getChats").get("@extra"))
                    .put("chat_ids", new JSONArray().put(id)), 4);
            check(t.call(9, "getChat").getLong("chat_id") == id);
            s.receive(type("chats").put("@client_id",17).put("@extra",t.calls.get(8).get("@extra"))
                    .put("chat_ids", new JSONArray().put(id)), 4);
            check(t.calls.size() == 10);
            check(s.switchChat(0, id) && t.call(10, "openChat").getLong("chat_id") == id);
            check(s.switchChat(id, id + 1));
            check(t.call(11, "closeChat").getLong("chat_id") == id);
            check(t.call(12, "openChat").getLong("chat_id") == id + 1);
            check(s.switchChat(id + 1, 0));
            check(t.call(13, "closeChat").getLong("chat_id") == id + 1);
            JSONObject complete = type("error").put("code",404).put("@client_id",17)
                    .put("@extra",t.calls.get(7).get("@extra"));
            check(s.receive(complete, 4) && "loadChats".equals(complete.getString("lite_method"))
                    && complete.getLong("lite_chat_id") == 0);
            check(s.history(id, 1234, 77) && !s.sendText(id, "   "));
            check(t.call(14, "getChatHistory").getLong("chat_id") == id);
            check(!t.calls.get(14).has("lite_page") && t.calls.get(14).getLong("from_message_id") == 1234);
            JSONObject page = type("messages").put("messages", new JSONArray()).put("@client_id",17)
                    .put("@extra", t.calls.get(14).get("@extra"));
            check(s.receive(page, 5) && page.getLong("lite_chat_id") == id);
            check(page.getLong("lite_page") == 77 && page.getLong("lite_before") == 1234);
            check(!s.receive(page, 5));
            check(s.sendText(id, "Привет 👋"));
            check(t.call(15, "sendMessage").getJSONObject("input_message_content")
                    .getJSONObject("text").getString("text").equals("Привет 👋"));
            JSONObject error = type("error").put("code", 400).put("@client_id",17)
                    .put("@extra", t.calls.get(15).get("@extra"));
            check(s.receive(error, 5) && error.getLong("lite_chat_id") == id
                    && "sendMessage".equals(error.getString("lite_method")));
            for (int i = 10; i <= 13; i++) s.receive(type("ok").put("@client_id", 17)
                    .put("@extra", t.calls.get(i).get("@extra")), 5);
            int beforeFullQueue = t.calls.size();
            for (int i = 0; i < 127; i++) check(s.loadChats());
            check(!s.loadChats());
            check(!s.switchChat(id, id + 1) && t.calls.size() == beforeFullQueue + 127);
            check(!s.receive(type("updateNewMessage").put("@client_id", 99), 5));
            check(s.receive(type("updateNewMessage").put("@client_id", 17), 6));
            s.receive(t.update(type("optionValueEmpty")), 7);
            check(s.step() == LiteSession.Step.CLOSED && !s.sendText(id, "blocked") && t.calls.size() == 143);
        }
        System.out.println("PASS: login, 2FA, stale callbacks, early session restore, history and text routing");
        try (Test t = new Test()) {
            t.initialize();
            JSONObject keep = t.previous(19).put("comment", "personal");
            JSONObject other = t.previous(20);
            other.getJSONObject("proxy").put("server", "192.0.2.1");
            JSONObject snapshot = t.list();
            snapshot.getJSONArray("proxies").put(t.previous(8)).put(keep).put(other).put(t.previous(9));
            t.reply(3, snapshot);
            check(t.active == 0 && t.startup.state() == ProxyStartup.State.CLEANING);
            int first = t.call(4, "removeProxy").getInt("proxy_id");
            t.reply(4, type("ok"));
            t.reply(4, type("ok"));
            int second = t.call(5, "removeProxy").getInt("proxy_id");
            check((first == 8 && second == 9) || (first == 9 && second == 8));
            check(t.calls.size() == 6 && t.active == 0);
            t.reply(5, type("ok"));
            t.call(6, "getProxies");
            check(t.active == 0);
            JSONObject clean = t.list();
            clean.getJSONArray("proxies").put(keep).put(other);
            t.reply(6, clean);
            check(t.active == t.bridge.port());
            t.reply(7, type("ok"));
            t.reply(8, type("seconds").put("seconds", 0.2));
            t.reply(9, clean);
            check(t.startup.state() == ProxyStartup.State.READY);
        }
        for (int failure = 0; failure < 4; failure++) try (Test t = new Test()) {
            t.initialize();
            JSONObject snapshot = t.list();
            snapshot.getJSONArray("proxies").put(t.previous(8));
            if (failure == 0) snapshot.getJSONArray("proxies").put(t.previous(8));
            t.reply(3, snapshot);
            switch (failure) {
                case 0: check(t.calls.size() == 4); break;
                case 1: t.reply(4, type("error")); break;
                case 2: t.reply(4, type("ok")); t.reply(5, snapshot); break;
                case 3: t.startup.tick(TimeUnit.SECONDS.toNanos(45)); break;
            }
            t.expectClosed();
        }
        System.out.println("PASS: stale Lite proxy cleanup before port installation, recheck and failure handling");
        try (Test t = new Test()) {
            t.ping();
            t.reply(5, type("seconds").put("seconds", 0.125));
            t.call(6, "getProxies");
            check(t.startup.state() == ProxyStartup.State.CONFIRMING);
            t.reply(6, t.list());
            check(t.startup.state() == ProxyStartup.State.READY && t.calls.size() == 7);
        }
        for (int index = 0; index < 3; index++) try (Test t = new Test()) {
            t.reply(index, type("error"));
            t.expectClosed();
        }
        for (String fault : new String[]{"host", "port", "secret", "type", "disabled", "id", "duplicate", "empty", "guard"}) {
            try (Test t = new Test()) {
                t.initialize();
                JSONObject list = t.list();
                JSONArray proxies = list.getJSONArray("proxies");
                JSONObject item = proxies.getJSONObject(0);
                JSONObject proxy = item.getJSONObject("proxy");
                switch (fault) {
                    case "host": proxy.put("server", "192.0.2.1"); break;
                    case "port": proxy.put("port", 443); break;
                    case "secret": proxy.getJSONObject("type").put("secret", "wrong"); break;
                    case "type": proxy.put("type", type("proxyTypeSocks5")); break;
                    case "disabled": item.put("is_enabled", false); break;
                    case "id": item.put("id", 12); break;
                    case "duplicate": proxies.put(t.added().put("id", 12)); break;
                    case "empty": proxies.remove(0); break;
                    case "guard": t.rejectInstall = true; break;
                    default: throw new AssertionError();
                }
                t.reply(3, list);
                check(t.calls.size() == 4);
                t.expectClosed();
            }
        }
        for (int failure = 0; failure < 4; failure++) try (Test t = new Test()) {
            t.ping();
            switch (failure) {
                case 0: t.startup.tick(TimeUnit.SECONDS.toNanos(45)); break;
                case 1: t.reply(5, type("error")); break;
                case 2: t.reply(5, type("seconds").put("seconds", 0)); break;
                case 3:
                    t.reply(5, type("seconds").put("seconds", 0.1));
                    t.reply(6, type("addedProxies").put("proxies", new JSONArray()));
                    break;
            }
            t.expectClosed();
        }
        for (int loss = 0; loss < 5; loss++) try (Test t = new Test()) {
            t.ping();
            t.reply(5, type("seconds").put("seconds", 0.125));
            t.reply(6, t.list());
            check(t.startup.accept(t.update(type("optionValueInteger").put("value", "11")), 3));
            check(!t.startup.accept(t.update(type("optionValueEmpty")).put("@client_id", 99), 4));
            check(t.startup.state() == ProxyStartup.State.READY);
            switch (loss) {
                case 0: t.startup.accept(t.update(type("optionValueEmpty")), 5); break;
                case 1: t.startup.accept(t.update(type("optionValueInteger").put("value", "12")), 5); break;
                case 2: t.bridge.close(); t.startup.tick(5); break;
                case 3: t.startup.accept(t.update(type("optionValueString").put("value", "11")), 5); break;
                case 4:
                    check(!t.startup.accept(type("updateAuthorizationState").put("@client_id", 17)
                            .put("authorization_state", type("authorizationStateClosing")), 5));
                    break;
            }
            t.expectClosed();
        }
        System.out.println("PASS: queued setup, correlated replies, strict route checks, explicit ping, timeout and route loss");
    }
}
