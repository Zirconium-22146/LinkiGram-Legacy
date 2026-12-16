package org.linkigram.lite;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import org.linkigram.lite.transport.AndroidClient;
import org.linkigram.lite.transport.ChatStore;
import org.linkigram.lite.transport.ClientLoop;
import org.linkigram.lite.transport.LiteSession.Step;

/** Retained across configuration changes. Only the main thread updates the projection. */
final class ClientController implements ClientLoop.Observer, ChatPanel.Actions {
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile ClientLoop loop;
    private volatile boolean disposed;
    private Runnable view;
    private boolean scheduled;
    final ChatStore store = new ChatStore();
    Step step = Step.ROUTING;
    boolean busy;
    int error;
    String draft = "";
    private long sending;

    ClientController(Context app) {
        if (BuildConfig.LITE_API_ID <= 0) {
            step = Step.CLOSED;
            error = -4;
            return;
        }
        new Thread(() -> {
            try {
                loop = new ClientLoop(new AndroidClient(), this, ClientParameters.create(app));
                if (disposed) loop.close();
                loop.run();
            } catch (Exception | LinkageError unavailable) {
                state(Step.CLOSED, false, -1);
            }
        }, "Lite-TDLib").start();
    }

    void attach(Runnable render) { view = render; }

    void dispose() {
        disposed = true;
        view = null;
        if (loop != null) loop.close();
        main.removeCallbacksAndMessages(null);
        clear();
    }

    private void clear() {
        store.clear();
        draft = "";
        sending = 0;
    }

    private void render() {
        if (view != null && !disposed) view.run();
    }

    @Override public void state(Step next, boolean submitting, int code) {
        main.post(() -> {
            if (disposed) return;
            if (next != Step.CHATS) clear();
            step = next;
            busy = submitting;
            error = code;
            render();
        });
    }

    @Override public void chat(JSONObject event) {
        main.post(() -> {
            if (disposed || step != Step.CHATS) return;
            ChatStore.Chat current = store.current();
            String kind = event.optString("@type");
            String method = event.optString("lite_method", "");
            long chat = event.optLong("lite_chat_id");
            boolean history = "getChatHistory".equals(method);
            if (history && !store.acceptPage(event)) return;
            if (chat != 0 && current != null && current.id == chat) {
                if ("sendMessage".equals(method) && sending == chat) {
                    sending = 0;
                    if ("message".equals(kind)) draft = "";
                }
            }
            if ("error".equals(kind)) {
                if (chat == 0 || (current != null && current.id == chat)) error = event.optInt("code", -3);
            } else if (!history) store.apply(event);
            // A cold start can deliver hundreds of updates in one frame.
            if (!scheduled) {
                scheduled = true;
                main.postDelayed(() -> { scheduled = false; render(); }, 32);
            }
        });
    }

    void login(Step screen, String value) {
        if (busy || screen != step) return;
        busy = loop != null && loop.authenticate(screen, value);
        error = busy ? 0 : -3;
        render();
    }

    @Override public void open(long id) {
        if (sending != 0) return;
        store.select(id);
        draft = "";
        error = 0;
        if (store.current() != null) more(); else render();
    }

    @Override public void more() {
        ChatStore.Chat current = store.current();
        if (loop == null || store.loading() || store.exhausted()) return;
        boolean accepted;
        if (current == null) accepted = loop.moreChats();
        else {
            accepted = loop.history(current.id, store.oldest(), store.beginPage());
            if (!accepted) store.cancelPage();
        }
        error = accepted ? 0 : -3;
        render();
    }

    boolean sending() { return sending != 0; }

    @Override public void edit(String text) { draft = text; }

    @Override public void send() {
        ChatStore.Chat current = store.current();
        if (current == null || sending != 0 || loop == null) return;
        if (loop.sendText(current.id, draft)) {
            sending = current.id;
            error = 0;
        } else error = -3;
        render();
    }
}
