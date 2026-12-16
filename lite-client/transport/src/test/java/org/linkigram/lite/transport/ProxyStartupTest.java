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
        int active, closed;
        boolean rejectInstall;

        Test() throws Exception {
            bridge = new LoopbackBridge((host, receiver) -> { throw new AssertionError(); },
                    () -> { throw new AssertionError(); });
            startup = new ProxyStartup(this, bridge, 17);
            startup.start(type("setTdlibParameters"), 0);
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
