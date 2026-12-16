package org.linkigram.lite.transport;

import org.json.JSONArray;
import org.json.JSONObject;

final class ChatStoreTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static JSONObject type(String kind) { return new JSONObject().put("@type", kind); }
    private static JSONObject position(String list, String order) {
        return type("chatPosition").put("list", type(list)).put("order", order);
    }
    private static JSONObject chat(long id, String order) {
        return type("chat").put("id", id).put("title", "Chat " + id)
                .put("positions", new JSONArray().put(position("chatListMain", order)));
    }
    private static JSONObject text(String body) {
        return type("messageText").put("text", type("formattedText").put("text", body));
    }
    private static JSONObject message(long chat, long id) {
        return type("message").put("chat_id", chat).put("id", id).put("content", text("text " + id));
    }

    static void runTests() {
        ChatStore s = new ChatStore();
        long a = -1001234567890L, b = 48;
        s.apply(chat(a, "9007199254740993"));
        s.apply(type("updateNewChat").put("chat", chat(b, "9007199254740992")));
        s.apply(type("updateChatPosition").put("chat_id", a).put("position", position("chatListArchive", "0")));
        check(s.chats().size() == 2 && s.chats().get(0).id == a);
        s.apply(type("updateChatPosition").put("chat_id", b).put("position", position("chatListMain", "0")));
        check(s.chats().size() == 1);
        s.select(a);
        s.apply(type("messages").put("lite_chat_id", b).put("messages", new JSONArray()));
        check(!s.exhausted());
        JSONObject history = type("messages").put("lite_chat_id", a).put("messages", new JSONArray()
                .put(message(a, 50)).put(message(b, 50)).put(message(b, 30)).put(message(a, 42)));
        s.apply(history);
        s.apply(type("updateMessageContent").put("chat_id", a).put("message_id", 42).put("new_content", text("правка")));
        s.apply(history);
        check(s.messages().size() == 2 && s.oldest() == 42 && "правка".equals(s.messages().get(0).text()));
        s.apply(message(a, 51).put("sending_state", type("messageSendingStatePending")));
        s.apply(type("updateMessageSendSucceeded").put("old_message_id", 51).put("message", message(b, 52)));
        check(s.messages().size() == 3 && s.messages().get(2).id == 51);
        s.apply(type("updateMessageSendSucceeded").put("old_message_id", 51).put("message", message(a, 55)));
        check(s.messages().size() == 3 && s.messages().get(2).id == 55 && s.messages().get(2).status.isEmpty());
        s.apply(type("updateMessageSendFailed").put("old_message_id", 55).put("message", message(a, 56)));
        check(!s.messages().get(2).status.isEmpty());
        s.apply(type("updateDeleteMessages").put("chat_id", a).put("message_ids", new JSONArray().put(42).put(56)));
        check(s.messages().size() == 1 && s.oldest() == 50);
        s.select(b);
        s.apply(history);
        check(s.messages().isEmpty());
        s.select(a);
        long abandoned = s.beginPage();
        s.select(0);
        s.select(a);
        long reopened = s.beginPage();
        check(!s.acceptPage(history.put("lite_page", abandoned)));
        check(s.loading() && s.messages().isEmpty());
        check(s.acceptPage(history.put("lite_page", reopened)));
        check(!s.loading() && !s.exhausted() && s.oldest() == 42);
        check(!s.acceptPage(history));
        long retry = s.beginPage();
        check(s.acceptPage(type("error").put("lite_chat_id", a).put("lite_page", retry)));
        check(!s.loading() && !s.exhausted());
        check(s.acceptPage(type("messages").put("lite_chat_id", a).put("lite_page", s.beginPage())
                .put("lite_before", 42).put("messages", new JSONArray().put(message(a, 42)))));
        check(s.exhausted() && !s.loading() && s.messages().size() == 2);
        s.clear();
        check(s.current() == null && s.chats().isEmpty());
        System.out.println("PASS: exact chat ordering, history isolation, edits, deduplication, sends and deletes");
    }
}
