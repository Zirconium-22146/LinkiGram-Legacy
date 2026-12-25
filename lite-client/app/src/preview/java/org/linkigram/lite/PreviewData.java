package org.linkigram.lite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.linkigram.lite.transport.ChatStore;
import org.linkigram.lite.transport.Drafts;

/** In-memory fixtures only; no Android context, persistent storage or transport. */
final class PreviewData {
    private static final String[][] CHATS = {
        {"Избранное", "Здесь можно проверить набор текста. Сообщения остаются в памяти до закрытия демо."},
        {"Саша", "Увидимся у входа в парк в шесть?"},
        {"Фото на плёнку", "Завтра проявим последние два рулона 📷"},
        {"Лена", "Я уже в кафе, столик у окна"},
        {"Книжный клуб", "Как вам финал? Без спойлеров до пятницы!"},
        {"Максим", "Спасибо за плейлист!"},
        {"Велопрогулки", "На выходных едем вдоль набережной"},
        {"Марина", "Скину список вечером"},
        {"Дворовая лига", "Тренировка в среду в 19:00"},
        {"Дима", "Я добрался, всё хорошо"},
        {"Походы", "Берём термос и дождевики"},
        {"Оля", "Билеты в театр уже у меня"}
    };
    private static final String[] EARLIER = {"Привет!", "Привет 👋 Как дела?", "Хорошо, только вернулся домой.",
            "Какие планы на выходные?", "Хочу выбраться на прогулку. Ты как?", "Я за! Давай в субботу.",
            "Посмотрим, что с погодой.", "Вроде обещали солнце ☀️", "Тогда договорились!", "Отлично!"};
    final ChatStore store = new ChatStore();
    private final Map<Long, List<String>> notes = new HashMap<>();
    private final Drafts drafts = new Drafts();
    private final long now = System.currentTimeMillis() / 1000;
    private int shown;
    private long order = 100;
    long selected;

    PreviewData() { more(); }

    private static JSONObject type(String name) throws JSONException {
        return new JSONObject().put("@type", name);
    }
    private static JSONArray position(long order) throws JSONException {
        return new JSONArray().put(type("chatPosition").put("list", type("chatListMain"))
                .put("order", Long.toString(order)).put("is_pinned", order == 99));
    }
    private JSONObject message(long chat, long id, String text, boolean outgoing) throws JSONException {
        long date;
        if (id > 11) date = System.currentTimeMillis() / 1000;
        else if (id <= 3) date = now - 2 * 86400L - (4 - id) * 300L;
        else if (id <= 7) date = now - 86400L - (8 - id) * 300L;
        else date = now - (11 - id) * 90L;
        return type("message").put("id", id).put("chat_id", chat).put("is_outgoing", outgoing)
                .put("can_be_saved", true)
                .put("date", date)
                .put("content", type("messageText").put("text", type("formattedText").put("text", text)));
    }

    boolean hasMoreChats() { return shown < CHATS.length; }
    String draft() { return drafts.text(selected); }
    void edit(String value) { drafts.edit(selected, value); }

    void more() {
        try {
            if (selected == 0) {
                int end = Math.min(shown + 8, CHATS.length);
                while (shown < end) {
                    int id = shown + 1;
                    notes.put((long) id, new ArrayList<>());
                    boolean group = id > 1 && (id & 1) != 0;
                    store.apply(type("chat").put("id", id).put("title", CHATS[shown][0])
                            .put("type", type(group ? "chatTypeBasicGroup" : "chatTypePrivate"))
                            .put("unread_count", id == 2 ? 2 : id == 5 ? 1 : 0)
                            .put("positions", position(100 - id))
                            .put("last_message", message(id, 11, CHATS[shown][1], id == 1)));
                    shown++;
                }
            } else if (!store.exhausted()) {
                JSONArray items = new JSONArray();
                for (int i = 0; i < EARLIER.length; i++) {
                    items.put(message(selected, i + 1, EARLIER[i], i % 2 == 1));
                }
                store.apply(type("messages").put("lite_chat_id", selected).put("messages", items));
                store.apply(type("messages").put("lite_chat_id", selected).put("messages", new JSONArray()));
            }
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    void open(long id) {
        if (id < 0 || id > shown) return;
        selected = id;
        store.select(id);
        if (id == 0) return;
        try {
            store.apply(type("updateChatReadInbox").put("chat_id", id).put("unread_count", 0));
            store.apply(message(id, 11, CHATS[(int) id - 1][1], id == 1));
            int next = 12;
            for (String text : notes.get(id)) store.apply(message(id, next++, text, true));
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    void add() {
        String text = draft();
        if (!drafts.begin(selected)) return;
        try {
            List<String> history = notes.get(selected);
            history.add(text);
            JSONObject m = message(selected, 11 + history.size(), text, true);
            store.apply(m);
            store.apply(type("updateChatLastMessage").put("chat_id", selected).put("last_message", m)
                    .put("positions", position(selected == 1 ? 99 : ++order)));
            drafts.finish(selected, 0);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
}
