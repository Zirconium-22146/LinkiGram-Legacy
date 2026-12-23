package org.linkigram.lite.transport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Shared, network-independent projection of summaries and one open conversation. */
public final class ChatStore {
    public static final class Chat {
        public final long id;
        private long order, lastId;
        private String title = "", preview = "";
        private int unread;
        private int date;
        private boolean pinned, outgoing, group, protectedContent;
        private String draft = "";

        Chat(long id) { this.id = id; }
        public String title() { return title.isEmpty() ? Long.toString(id) : title; }
        public String preview() { return preview; }
        public int unread() { return unread; }
        public int date() { return date; }
        public boolean pinned() { return pinned; }
        public boolean outgoing() { return outgoing; }
        public boolean group() { return group; }
        public String draft() { return draft; }

        void position(JSONObject p) {
            JSONObject list = p == null ? null : p.optJSONObject("list");
            if (list == null || !"chatListMain".equals(list.opt("@type"))) return;
            // Android optLong(String) converts decimal strings via double and loses low bits.
            try { order = Long.parseLong(p.optString("order")); }
            catch (NumberFormatException ignored) { order = 0; }
            pinned = order != 0 && p.optBoolean("is_pinned");
        }
        void positions(JSONArray all) {
            order = 0;
            pinned = false;
            if (all != null) for (int i = 0; i < all.length(); i++) position(all.optJSONObject(i));
        }
        void last(JSONObject message) {
            lastId = message == null ? 0 : message.optLong("id");
            date = message == null ? 0 : message.optInt("date");
            outgoing = message != null && message.optBoolean("is_outgoing");
            preview = message == null ? "" : summary(body(message.optJSONObject("content")));
        }
    }

    public static final class Message {
        public final long id;
        public final boolean outgoing;
        public final int date;
        public final String status;
        private String text;
        private final boolean canBeSaved;
        public String text() { return text; }

        Message(JSONObject m, boolean failed) {
            id = m.optLong("id");
            outgoing = m.optBoolean("is_outgoing");
            date = m.optInt("date");
            canBeSaved = m.optBoolean("can_be_saved");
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
    // A page can race changes to messages that haven't been rendered yet. Null means deleted.
    private final Map<Long, String> pageChanges = new HashMap<>();
    private long selected;
    private long page;
    private boolean loading;
    private boolean exhausted;

    public Chat current() { return chats.get(selected); }
    public String copyableMessageText(long id) {
        Chat chat = current();
        Message message = messages.get(id);
        return chat != null && !chat.protectedContent && message != null && message.canBeSaved
                ? message.text() : "";
    }
    public boolean exhausted() { return exhausted; }
    public boolean loading() { return loading; }
    public long beginPage() {
        if (selected == 0 || loading || exhausted) throw new IllegalStateException();
        loading = true;
        return ++page;
    }
    public void cancelPage() {
        loading = false;
        pageChanges.clear();
    }

    /** Match the individual request, including when the same chat is reopened. */
    public boolean acceptPage(JSONObject event) {
        if (!loading || event.optLong("lite_page") != page || selected != event.optLong("lite_chat_id")) {
            return false;
        }
        if ("messages".equals(event.opt("@type"))) apply(event);
        cancelPage();
        return true;
    }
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
        cancelPage();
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
        if (oldId != 0) {
            messages.remove(oldId);
            if (loading) pageChanges.put(oldId, null);
        }
        Message row = new Message(m, failed);
        if (history && pageChanges.containsKey(id)) {
            String updated = pageChanges.get(id);
            if (updated == null) return;
            row.text = updated;
        }
        messages.put(id, row);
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
                JSONObject chatType = c.optJSONObject("type");
                if (chatType != null) {
                    String typeName = chatType.optString("@type");
                    row.group = "chatTypeBasicGroup".equals(typeName)
                            || ("chatTypeSupergroup".equals(typeName)
                            && !chatType.optBoolean("is_channel"));
                }
                row.unread = c.optInt("unread_count");
                row.protectedContent = c.optBoolean("has_protected_content");
                JSONObject initialDraft = c.optJSONObject("draft_message");
                JSONObject initialText = initialDraft == null ? null : initialDraft.optJSONObject("input_message_text");
                JSONObject initialFormatted = initialText == null ? null : initialText.optJSONObject("text");
                row.draft = initialFormatted == null ? "" : summary(initialFormatted.optString("text", ""));
                row.last(c.optJSONObject("last_message"));
                row.positions(c.optJSONArray("positions"));
                chats.put(row.id, row);
                break;
            case "updateChatTitle":
                if (chat != null) chat.title = event.optString("title", "");
                break;
            case "updateChatHasProtectedContent":
                if (chat != null) chat.protectedContent = event.optBoolean("has_protected_content");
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
                JSONObject draft = event.optJSONObject("draft_message");
                JSONObject draftText = draft == null ? null : draft.optJSONObject("input_message_text");
                JSONObject formatted = draftText == null ? null : draftText.optJSONObject("text");
                chat.draft = formatted == null ? "" : summary(formatted.optString("text", ""));
                chat.positions(event.optJSONArray("positions"));
                break;
            case "messages":
                if (selected == 0 || selected != event.optLong("lite_chat_id")) return;
                JSONArray page = event.optJSONArray("messages");
                if (page == null) return;
                long before = event.optLong("lite_before");
                for (int i = 0; i < page.length(); i++) append(page.optJSONObject(i), 0, false, true);
                // TDLib's offset 0 can include the cursor itself on the final page.
                exhausted = page.length() == 0 || (before > 0 && oldest() >= before);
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
                if (selected == chatId && loading && (!pageChanges.containsKey(id) || pageChanges.get(id) != null)) {
                    pageChanges.put(id, value);
                }
                break;
            case "updateDeleteMessages":
                if (event.optBoolean("from_cache")) return;
                JSONArray ids = event.optJSONArray("message_ids");
                if (ids == null) return;
                for (int i = 0; i < ids.length(); i++) {
                    long deleted = ids.optLong(i, 0);
                    if (chat != null && chat.lastId == deleted) chat.last(null);
                    if (selected == chatId) {
                        messages.remove(deleted);
                        if (loading) pageChanges.put(deleted, null);
                    }
                }
                break;
        }
    }
}
