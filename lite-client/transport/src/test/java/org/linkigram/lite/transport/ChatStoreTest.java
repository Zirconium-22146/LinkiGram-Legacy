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
        Drafts drafts = new Drafts();
        drafts.edit(a, "первый");
        check(drafts.begin(a) && !drafts.begin(a));
        drafts.edit(a, "не заменять во время отправки");
        drafts.edit(b, "второй");
        check(drafts.begin(b));
        drafts.finish(b, 0);
        check(drafts.text(b).isEmpty() && drafts.sending(a));
        drafts.finish(a, 429);
        check(!drafts.sending(a) && drafts.error(a) == 429 && drafts.text(a).equals("первый"));
        drafts.edit(b, "новый");
        check(drafts.begin(a) && drafts.error(a) == 0);
        drafts.finish(a, 0);
        check(drafts.text(a).isEmpty() && drafts.text(b).equals("новый"));
        drafts.clear();
        check(drafts.text(b).isEmpty());
        drafts.edit(a, "доставка ожидается");
        check(drafts.begin(a));
        // A sendMessage result is only a local TDLib message, not proof of delivery.
        check(drafts.sending(a) && drafts.text(a).equals("доставка ожидается"));
        drafts.finish(a, 503);
        check(!drafts.sending(a) && drafts.error(a) == 503 && drafts.text(a).equals("доставка ожидается"));
        check(drafts.begin(a));
        drafts.finish(a, 0); // updateMessageSendSucceeded
        check(drafts.text(a).isEmpty());
        PendingSends pending = new PendingSends();
        check(pending.begin(a) && pending.begin(b) && !pending.begin(a));
        pending.localMessage(a, 71);
        check(!pending.finish(a, 70, 0) && pending.finish(a, 71, 0));
        check(!pending.finish(b, 2, 0)); // unrelated old send must not clear this draft
        check(!pending.finish(b, 72, 503)); // delivery update beats request reply
        check(Integer.valueOf(503).equals(pending.localMessage(b, 72)));
        check(!pending.finish(b, 72, 0) && pending.begin(b));
        check(!pending.finish(b, 73, 0));
        check(Integer.valueOf(0).equals(pending.localMessage(b, 73)));
        check(pending.begin(b) && !pending.finish(b, 0, 0));
        check(pending.localMessage(b, 74) == null && !pending.finish(b, 73, 0));
        check(pending.finish(b, 74, 0) && pending.begin(b) && pending.cancel(b));
        JSONObject pinned = chat(a, "9007199254740993");
        pinned.put("type", new JSONObject().put("@type", "chatTypeSupergroup").put("is_channel", false));
        pinned.put("draft_message", new JSONObject().put("input_message_text",
                new JSONObject().put("text", new JSONObject().put("text", "записать позже"))));
        pinned.getJSONArray("positions").getJSONObject(0).put("is_pinned", true);
        pinned.put("last_message", message(a, 50).put("date", 1700000000).put("is_outgoing", true));
        s.apply(pinned);
        s.apply(type("updateNewChat").put("chat", chat(b, "9007199254740992")));
        s.apply(type("updateChatPosition").put("chat_id", a).put("position", position("chatListArchive", "0")));
        check(s.chats().size() == 2 && s.chats().get(0).id == a);
        ChatStore.Chat preview = s.chats().get(0);
        check(preview.pinned() && preview.outgoing() && preview.date() == 1700000000
                && preview.group() && preview.draft().equals("записать позже"));
        s.apply(type("updateChatPosition").put("chat_id", a).put("position", position("chatListMain", "0")));
        check(s.chats().size() == 1 && s.chats().get(0).id == b);
        s.apply(type("updateChatPosition").put("chat_id", a).put("position", position("chatListMain", "0")));
        check(s.chats().size() == 1);
        s.select(a);
        check(!s.current().pinned());
        s.apply(type("messages").put("lite_chat_id", b).put("messages", new JSONArray()));
        check(!s.exhausted());
        JSONObject history = type("messages").put("lite_chat_id", a).put("messages", new JSONArray()
                .put(message(a, 50)).put(message(b, 50)).put(message(b, 30)).put(message(a, 42)));
        s.apply(history);
        s.apply(type("updateMessageContent").put("chat_id", a).put("message_id", 42).put("new_content", text("правка")));
        s.apply(history);
        check(s.messages().size() == 2 && s.oldest() == 42 && "правка".equals(s.messages().get(0).text()));
        check(s.copyableMessageText(42).isEmpty());
        s.apply(message(a, 50).put("can_be_saved", true));
        check(s.copyableMessageText(50).equals("text 50"));
        s.apply(type("updateChatHasProtectedContent").put("chat_id", a).put("has_protected_content", true));
        check(s.copyableMessageText(50).isEmpty());
        s.apply(type("updateChatHasProtectedContent").put("chat_id", a).put("has_protected_content", false));
        check(s.copyableMessageText(50).equals("text 50") && s.copyableMessageText(999).isEmpty());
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
        s.select(a);
        long racing = s.beginPage();
        s.apply(type("updateDeleteMessages").put("chat_id", a).put("message_ids", new JSONArray().put(50)));
        for (long id : new long[]{42, 50}) {
            s.apply(type("updateMessageContent").put("chat_id", a).put("message_id", id)
                    .put("new_content", text("обновлено")));
        }
        s.apply(type("updateDeleteMessages").put("chat_id", b).put("message_ids", new JSONArray().put(42)));
        check(s.acceptPage(history.put("lite_page", racing)));
        check(s.messages().size() == 1 && s.oldest() == 42 && "обновлено".equals(s.messages().get(0).text()));
        s.select(a);
        check(s.acceptPage(history.put("lite_page", s.beginPage())) && s.messages().size() == 2);
        s.clear();
        check(s.current() == null && s.chats().isEmpty());
        System.out.println("PASS: exact chat ordering, history isolation, edits, deduplication, sends and deletes");
    }
}
