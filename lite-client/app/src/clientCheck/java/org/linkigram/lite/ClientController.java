package org.linkigram.lite;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import org.linkigram.lite.transport.AndroidClient;
import org.linkigram.lite.transport.ChatStore;
import org.linkigram.lite.transport.ClientLoop;
import org.linkigram.lite.transport.Drafts;
import org.linkigram.lite.transport.PendingSends;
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
    boolean hasMoreChats = true;
    final Drafts drafts = new Drafts();
    private final PendingSends pendingSends = new PendingSends();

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
        drafts.clear();
        pendingSends.clear();
        hasMoreChats = true;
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
            boolean endOfChatList = "loadChats".equals(method) && "error".equals(kind)
                    && event.optInt("code") == 404;
            if (endOfChatList) {
                hasMoreChats = false;
                error = 0;
            }
            if ("sendMessage".equals(method) && "error".equals(kind)) {
                if (pendingSends.cancel(chat)) drafts.finish(chat, event.optInt("code", -3));
            } else if ("sendMessage".equals(method) && "message".equals(kind)) {
                Integer result = pendingSends.localMessage(chat, event.optLong("id"));
                if (result != null) drafts.finish(chat, result);
            } else if ("updateMessageSendSucceeded".equals(kind)) {
                JSONObject message = event.optJSONObject("message");
                if (message != null) chat = message.optLong("chat_id");
                if (pendingSends.finish(chat, event.optLong("old_message_id"), 0)) drafts.finish(chat, 0);
            } else if ("updateMessageSendFailed".equals(kind)) {
                JSONObject message = event.optJSONObject("message");
                JSONObject failure = event.optJSONObject("error");
                if (message != null) chat = message.optLong("chat_id");
                int code = failure == null ? -3 : failure.optInt("code", -3);
                if (pendingSends.finish(chat, event.optLong("old_message_id"), code)) {
                    drafts.finish(chat, code);
                }
            }
            if ("error".equals(kind)) {
                if (!endOfChatList && (chat == 0 || (current != null && current.id == chat))) {
                    error = event.optInt("code", -3);
                }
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
        ChatStore.Chat previous = store.current();
        long oldId = previous == null ? 0 : previous.id;
        store.select(id);
        error = 0;
        long newId = store.current() == null ? 0 : store.current().id;
        if (oldId != newId && loop != null && !loop.switchChat(oldId, newId)) {
            store.select(oldId);
            error = -3;
            render();
            return;
        }
        if (newId != 0) more(); else render();
    }

    @Override public void more() {
        ChatStore.Chat current = store.current();
        if (loop == null || store.loading() || store.exhausted() || (current == null && !hasMoreChats)) return;
        boolean accepted;
        if (current == null) accepted = loop.moreChats();
        else {
            accepted = loop.history(current.id, store.oldest(), store.beginPage());
            if (!accepted) store.cancelPage();
        }
        error = accepted ? 0 : -3;
        render();
    }

    @Override public void edit(String text) {
        ChatStore.Chat current = store.current();
        if (current != null) drafts.edit(current.id, text);
    }

    @Override public void send() {
        ChatStore.Chat current = store.current();
        if (current == null || loop == null || !drafts.begin(current.id)) return;
        if (!pendingSends.begin(current.id)) {
            drafts.finish(current.id, -3);
            return;
        }
        error = 0;
        if (!loop.sendText(current.id, drafts.text(current.id))) {
            pendingSends.cancel(current.id);
            drafts.finish(current.id, -3);
        }
        render();
    }
}
