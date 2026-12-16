package org.linkigram.lite.transport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Main-thread projection. Retain only chat summaries and one open conversation. */
public final class ChatStore {
    public static final class Chat {
        public final long id;
        private long order, lastId;
        private String title = "", preview = "";
        private int unread;

        Chat(long id) { this.id = id; }
        public String title() { return title.isEmpty() ? Long.toString(id) : title; }
        public String preview() { return preview; }
        public int unread() { return unread; }

        void position(JSONObject p) {
            JSONObject list = p == null ? null : p.optJSONObject("list");
            if (list == null || !"chatListMain".equals(list.opt("@type"))) return;
            // Android optLong(String) converts decimal strings via double and loses low bits.
            try { order = Long.parseLong(p.optString("order")); }
            catch (NumberFormatException ignored) { order = 0; }
        }
        void positions(JSONArray all) {
            order = 0;
            if (all != null) for (int i = 0; i < all.length(); i++) position(all.optJSONObject(i));
        }
        void last(JSONObject message) {
            lastId = message == null ? 0 : message.optLong("id");
            preview = message == null ? "" : summary(body(message.optJSONObject("content")));
        }
    }

    public static final class Message {
        public final long id;
        public final boolean outgoing;
        public final String status;
        private String text;
        public String text() { return text; }

        Message(JSONObject m, boolean failed) {
            id = m.optLong("id");
            outgoing = m.optBoolean("is_outgoing");
            text = body(m.optJSONObject("content"));
            JSONObject sending = m.optJSONObject("sending_state");
            if (failed || (sending != null && "messageSendingStateFailed".equals(sending.opt("@type")))) {
                status = "Не отправлено";
            } else status = sending == null ? "" : "Отправляется…";
        }
    }

    private static String body(JSONObject content) {
        if (content == null) return "[Сообщение]";
        boolean text = "messageText".equals(content.opt("@type"));
        JSONObject formatted = content.optJSONObject(text ? "text" : "caption");
        String value = formatted == null ? "" : formatted.optString("text", "");
        return text ? value : "[Вложение]" + (value.isEmpty() ? "" : " " + value);
    }

    private static String summary(String text) {
        return (text.length() > 120 ? text.substring(0, 120) + "…" : text).replace('\n', ' ');
    }

    private final Map<Long, Chat> chats = new HashMap<>();
    private final TreeMap<Long, Message> messages = new TreeMap<>();
    private long selected;
    private boolean exhausted;

    public Chat current() { return chats.get(selected); }
    public boolean exhausted() { return exhausted; }
    public long oldest() { return messages.isEmpty() ? 0 : messages.firstKey(); }
    public List<Message> messages() { return new ArrayList<>(messages.values()); }
    public List<Chat> chats() {
        List<Chat> visible = new ArrayList<>();
        for (Chat c : chats.values()) if (c.order > 0) visible.add(c);
        Collections.sort(visible, (a, b) -> a.order == b.order
                ? Long.compare(b.id, a.id) : Long.compare(b.order, a.order));
        return visible;
    }

    public void select(long id) {
        selected = chats.containsKey(id) ? id : 0;
        messages.clear();
        exhausted = false;
    }

    public void clear() {
        chats.clear();
        select(0);
    }

    private void append(JSONObject m, long oldId, boolean failed, boolean history) {
        if (m == null || selected == 0 || m.optLong("chat_id") != selected) return;
        long id = m.optLong("id");
        if (id == 0 || (history && messages.containsKey(id))) return;
        if (oldId != 0) messages.remove(oldId);
        messages.put(id, new Message(m, failed));
    }

    public void apply(JSONObject event) {
        String kind = event.optString("@type");
        long chatId = event.optLong("chat_id");
        Chat chat = chats.get(chatId);
        switch (kind) {
            case "chat": case "updateNewChat":
                JSONObject c = "chat".equals(kind) ? event : event.optJSONObject("chat");
                if (c == null || c.optLong("id") == 0) return;
                Chat row = new Chat(c.optLong("id"));
                row.title = c.optString("title", "");
                row.unread = c.optInt("unread_count");
                row.last(c.optJSONObject("last_message"));
                row.positions(c.optJSONArray("positions"));
                chats.put(row.id, row);
                break;
            case "updateChatTitle":
                if (chat != null) chat.title = event.optString("title", "");
                break;
            case "updateChatReadInbox":
                if (chat != null) chat.unread = event.optInt("unread_count");
                break;
            case "updateChatPosition":
                if (chat != null) chat.position(event.optJSONObject("position"));
                break;
            case "updateChatLastMessage": case "updateChatDraftMessage":
                if (chat == null) return;
                if ("updateChatLastMessage".equals(kind)) chat.last(event.optJSONObject("last_message"));
                chat.positions(event.optJSONArray("positions"));
                break;
            case "messages":
                if (selected == 0 || selected != event.optLong("lite_chat_id")) return;
                JSONArray page = event.optJSONArray("messages");
                if (page == null) return;
                if (page.length() == 0) exhausted = true;
                for (int i = 0; i < page.length(); i++) append(page.optJSONObject(i), 0, false, true);
                break;
            case "message": case "updateNewMessage": case "updateMessageSendSucceeded":
            case "updateMessageSendFailed":
                append("message".equals(kind) ? event : event.optJSONObject("message"),
                        event.optLong("old_message_id"), "updateMessageSendFailed".equals(kind), false);
                break;
            case "updateMessageContent":
                long id = event.optLong("message_id");
                String value = body(event.optJSONObject("new_content"));
                if (chat != null && chat.lastId == id) chat.preview = summary(value);
                Message edited = messages.get(id);
                if (selected == chatId && edited != null) edited.text = value;
                break;
            case "updateDeleteMessages":
                if (event.optBoolean("from_cache")) return;
                JSONArray ids = event.optJSONArray("message_ids");
                if (ids == null) return;
                for (int i = 0; i < ids.length(); i++) {
                    long deleted = ids.optLong(i, 0);
                    if (chat != null && chat.lastId == deleted) chat.last(null);
                    if (selected == chatId) messages.remove(deleted);
                }
                break;
        }
    }
}
