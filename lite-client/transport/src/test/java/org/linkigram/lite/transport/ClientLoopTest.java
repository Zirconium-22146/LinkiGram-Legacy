package org.linkigram.lite.transport;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Simulate TDLib's single global queue, including delayed shutdown and concurrent starts. */
final class ClientLoopTest implements ClientLoop.NativeClient, ClientLoop.Observer {
    private static void check(boolean result) { if (!result) throw new AssertionError(); }
    private static JSONObject type(String name) { return new JSONObject().put("@type", name); }
    private final BlockingQueue<String> incoming = new LinkedBlockingQueue<>();
    private final BlockingQueue<LiteSession.Step> steps = new LinkedBlockingQueue<>();
    private final BlockingQueue<Integer> errors = new LinkedBlockingQueue<>();
    private volatile int active;
    private int creates, phones;
    private JSONObject proxy;
    private ClientLoop loop;
    private Thread worker;
    private boolean delayClose;
    private Runnable fail;

    private void enqueue(JSONObject event) { incoming.add(event.put("@client_id", 7).toString()); }
    private void auth(String state) {
        enqueue(type("updateAuthorizationState").put("authorization_state", type("authorizationState" + state)));
    }
    @Override public int create() { creates++; return 7; }
    @Override public void submit(int id, String json) {
        check(id == 7);
        JSONObject request = new JSONObject(json);
        JSONObject response = type("ok");
        switch (request.getString("@type")) {
            case "addProxy":
                proxy = type("addedProxy").put("proxy", request.getJSONObject("proxy"))
                        .put("id", 20).put("is_enabled", true);
                response = new JSONObject(proxy.toString());
                break;
            case "setTdlibParameters": auth("WaitPhoneNumber"); break;
            case "setNetworkType": break;
            case "getProxies": response = type("addedProxies").put("proxies", new JSONArray().put(proxy)); break;
            case "pingProxy": response = type("seconds").put("seconds", 0.2); break;
            case "setAuthenticationPhoneNumber":
                check(active != 0 && ++phones == 1);
                auth("WaitCode");
                break;
            case "close":
                check(active == 0);
                if (!delayClose) auth("Closed");
                return;
            default: throw new AssertionError();
        }
        enqueue(response.put("@extra", request.getString("@extra")));
    }
    @Override public String receive(double timeout) {
        check(Thread.currentThread() == worker);
        try { return incoming.poll(50, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { throw new AssertionError(e); }
    }
    @Override public boolean selectPort(int expected, int next) {
        check(active == expected);
        active = next;
        return true;
    }
    @Override public void state(LiteSession.Step step, boolean busy, int error) {
        if (step == LiteSession.Step.PHONE && !busy) {
            check(loop.authenticate(step, "+12025550123"));
            check(!loop.authenticate(step, "+12025550123"));
        }
        if (step == LiteSession.Step.CLOSED) errors.add(error);
        if (!busy) steps.add(step);
    }
    @Override public void chat(JSONObject event) { throw new AssertionError(); }

    private void start() {
        loop = new ClientLoop(this, this, type("setTdlibParameters"), failure -> {
            fail = failure;
            return new LoopbackBridge((host, receiver) -> { throw new AssertionError(); }, failure);
        });
        worker = new Thread(loop, "test-receiver");
        worker.setDaemon(true);
        worker.start();
    }
    private void expect(LiteSession.Step step) throws Exception {
        check(steps.poll(5, TimeUnit.SECONDS) == step);
    }
    private void expectClosed(int error) throws Exception {
        expect(LiteSession.Step.CLOSED);
        worker.join(3000);
        check(!worker.isAlive() && errors.remove() == error && active == 0);
        check(!loop.sendText(11, "blocked"));
    }
    private void expectCode() throws Exception {
        expect(LiteSession.Step.ROUTING);
        expect(LiteSession.Step.PHONE);
        expect(LiteSession.Step.CODE);
        check(phones == 1 && creates == 1 && active != 0);
    }
    static void runTests() throws Exception {
        ClientLoopTest first = new ClientLoopTest();
        first.delayClose = true;
        first.start();
        first.expectCode();
        first.loop.close();
        ClientLoopTest concurrent = new ClientLoopTest();
        concurrent.start();
        concurrent.expectClosed(-2);
        check(concurrent.creates == 0);
        first.auth("Closed");
        first.expectClosed(0);
        ClientLoopTest restarted = new ClientLoopTest();
        restarted.start();
        restarted.expectCode();
        restarted.fail.run();
        restarted.expectClosed(-1);
        System.out.println("PASS: single receiver, duplicate login suppression, delayed close, restart and listener loss");
    }
}
