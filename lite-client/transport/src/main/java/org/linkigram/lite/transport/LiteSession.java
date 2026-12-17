package org.linkigram.lite.transport;

import java.io.Closeable;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One receive loop owns this instance. No raw request API is exposed to the UI. */
public final class LiteSession implements Closeable {
    public enum Step { ROUTING, WAITING, PHONE, CODE, PASSWORD, CHATS, UNSUPPORTED, CLOSED }
    private final ProxyStartup route;
    private final int clientId;
    private Step auth = Step.WAITING;
    private String authRequest;
    private long sequence;
    private boolean loadingStarted;
    private int lastError;
    private final Map<String, Pending> requests = new LinkedHashMap<>();

    // Keep routing metadata only. Never hold the original request or message body.
    private static final class Pending {
        final String method;
        final long chat, page, before;
        Pending(JSONObject request, long page) {
            method = request.optString("@type");
            chat = request.optLong("chat_id");
            this.page = page;
            before = request.optLong("from_message_id");
        }
    }

    LiteSession(ProxyStartup route, int clientId) {
        this.clientId = clientId;
        this.route = route;
    }

    void start(JSONObject parameters, long now) { route.start(parameters, now); }

    public Step step() {
        switch (route.state()) {
            case CLOSED: return Step.CLOSED;
            case READY: return auth;
            default: return Step.ROUTING;
        }
    }

    public boolean submitting() { return authRequest != null && step() == auth; }
    public int lastErrorCode() { return lastError; }

    private static JSONObject type(String kind) throws JSONException {
        return new JSONObject().put("@type", kind);
    }

    private void authorization(JSONObject state) {
        String name = state == null ? "" : state.optString("@type");
        Step next;
        switch (name) {
            case "authorizationStateWaitTdlibParameters": next = Step.WAITING; break;
            case "authorizationStateWaitPhoneNumber": next = Step.PHONE; break;
            case "authorizationStateWaitCode": next = Step.CODE; break;
            case "authorizationStateWaitPassword": next = Step.PASSWORD; break;
            case "authorizationStateReady": next = Step.CHATS; break;
            default: next = Step.UNSUPPORTED;
        }
        if (auth != next) {
            authRequest = null;
            lastError = 0;
            loadingStarted = false;
            requests.clear();
            auth = next;
        }
    }

    /** Never retain user input; TDLib state transitions, not OK replies, advance login. */
    public boolean authenticate(Step expected, String value) throws JSONException {
        if (expected != step() || authRequest != null || value == null || value.isEmpty()) return false;
        JSONObject request;
        switch (expected) {
            case PHONE:
                if (!value.matches("\\+[1-9][0-9]{4,14}")) return false;
                request = type("setAuthenticationPhoneNumber").put("phone_number", value);
                break;
            case CODE: request = type("checkAuthenticationCode").put("code", value); break;
            case PASSWORD: request = type("checkAuthenticationPassword").put("password", value); break;
            default: return false;
        }
        String token = "lite-auth:" + clientId + ":" + (++sequence);
        if (!route.submitVerified(request.put("@extra", token))) return false;
        authRequest = token;
        lastError = 0;
        return true;
    }

    private boolean chatRequest(JSONObject request) throws JSONException {
        return chatRequest(request, 0);
    }

    private boolean chatRequest(JSONObject request, long page) throws JSONException {
        if (step() != Step.CHATS || requests.size() >= 128) return false;
        String token = "lite-chat:" + clientId + ":" + (++sequence);
        if (!route.submitVerified(request.put("@extra", token))) return false;
        requests.put(token, new Pending(request, page));
        return true;
    }

    public boolean loadChats() throws JSONException {
        return chatRequest(type("loadChats").put("chat_list", type("chatListMain")).put("limit", 30));
    }

    public boolean history(long chatId, long before) throws JSONException {
        return history(chatId, before, 0);
    }

    /** Keep TDLib's active-chat state aligned with navigation, including channels. */
    boolean switchChat(long previous, long next) throws JSONException {
        if (step() != Step.CHATS || previous == next) return false;
        int required = (previous == 0 ? 0 : 1) + (next == 0 ? 0 : 1);
        if (requests.size() + required > 128) return false;
        if (previous != 0 && !chatRequest(type("closeChat").put("chat_id", previous))) return false;
        return next == 0 || chatRequest(type("openChat").put("chat_id", next));
    }

    boolean history(long chatId, long before, long page) throws JSONException {
        return chatId != 0 && before >= 0 && chatRequest(type("getChatHistory").put("chat_id", chatId)
                .put("from_message_id", before).put("offset", 0).put("limit", 40).put("only_local", false), page);
    }

    static boolean validText(long chatId, String text) {
        return chatId != 0 && text != null && !text.trim().isEmpty() && text.length() <= 4096;
    }

    public boolean sendText(long chatId, String text) throws JSONException {
        if (!validText(chatId, text)) return false;
        JSONObject formatted = type("formattedText").put("text", text).put("entities", new JSONArray());
        return chatRequest(type("sendMessage").put("chat_id", chatId)
                .put("input_message_content", type("inputMessageText").put("text", formatted)));
    }

    /** Returns true only for current-client chat data that may be handed to the view model. */
    boolean receive(JSONObject event, long now) throws JSONException {
        boolean routing = route.accept(event, now);
        if (step() == Step.CLOSED || event == null || !Integer.valueOf(clientId).equals(event.opt("@client_id"))) {
            return false;
        }
        String kind = event.optString("@type");
        if ("updateAuthorizationState".equals(kind)) {
            authorization(event.optJSONObject("authorization_state"));
        } else if (authRequest != null && authRequest.equals(event.opt("@extra"))) {
            if (!"ok".equals(kind)) {
                lastError = event.optInt("code", -1);
                authRequest = null;
            }
            return false;
        }
        if (step() != Step.CHATS) return false;
        if (!loadingStarted) {
            // Cached updateNewChat events can precede proxy verification. Re-fetch a snapshot.
            loadingStarted = loadChats() && chatRequest(type("getChats")
                    .put("chat_list", type("chatListMain")).put("limit", 30));
            if (!loadingStarted) return false;
        }
        if (routing) return false;
        String token = event.optString("@extra", "");
        Pending pending = requests.remove(token);
        if (pending == null && (event.has("@extra") || !kind.startsWith("update"))) return false;
        String request = pending == null ? null : pending.method;
        if ("loadChats".equals(request) && "error".equals(kind) && event.optInt("code") == 404) return false;
        if (pending != null) {
            // Even empty history pages and errors must be associated with the originating chat.
            event.put("lite_chat_id", pending.chat).put("lite_method", request);
            if ("getChatHistory".equals(request)) {
                event.put("lite_page", pending.page).put("lite_before", pending.before);
            }
        }
        switch (kind) {
            case "chats":
                if (!"getChats".equals(request)) return false;
                JSONArray ids = event.optJSONArray("chat_ids");
                if (ids != null) for (int i = 0; i < Math.min(ids.length(), 30); i++) {
                    long id = ids.optLong(i, 0);
                    if (id != 0 && !chatRequest(type("getChat").put("chat_id", id))) break;
                }
                return false;
            case "chat": return "getChat".equals(request) && pending.chat == event.optLong("id");
            case "messages": return "getChatHistory".equals(request);
            case "message": return "sendMessage".equals(request) && pending.chat == event.optLong("chat_id");
            case "updateNewChat": case "updateChatReadInbox": case "updateChatDraftMessage":
            case "updateChatTitle": case "updateChatPosition": case "updateChatLastMessage":
            case "updateNewMessage": case "updateMessageSendSucceeded": case "updateMessageSendFailed":
            case "updateMessageContent": case "updateDeleteMessages": case "error": return true;
            default: return false;
        }
    }

    @Override public void close() {
        requests.clear();
        authRequest = null;
        route.close();
    }
}
