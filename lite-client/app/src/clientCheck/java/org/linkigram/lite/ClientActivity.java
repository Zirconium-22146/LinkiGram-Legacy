package org.linkigram.lite;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import org.linkigram.lite.transport.ChatStore.Chat;
import org.linkigram.lite.transport.ChatStore.Message;
import org.linkigram.lite.transport.LiteSession.Step;

/** API 21 Views. Keep the composer and list attached while incremental updates arrive. */
public final class ClientActivity extends Activity {
    private ClientController model;
    private Step screen;
    private long chatId;
    private TextView title, notice, empty;
    private EditText input;
    private Button action, more;
    private ListView list;
    private Rows rows;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        model = (ClientController) getLastNonConfigurationInstance();
        if (model == null) model = new ClientController(getApplicationContext());
        model.attach(this::render);
        render();
    }

    @Override public Object onRetainNonConfigurationInstance() { return model; }

    @Override protected void onDestroy() {
        model.attach(null);
        if (!isChangingConfigurations()) model.dispose();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (chatId != 0) model.open(0);
        else super.onBackPressed();
    }

    private void retry() {
        model.dispose();
        model = new ClientController(getApplicationContext());
        model.attach(this::render);
        screen = null;
        render();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        result.setPadding(dp(16), dp(12), dp(16), dp(12));
        return result;
    }

    private TextView label(LinearLayout parent, String text, int size) {
        TextView view = new TextView(this);
        view.setTextSize(size);
        view.setTextColor(0xff182d3d);
        view.setText(text);
        view.setPadding(0, dp(4), 0, dp(4));
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String text, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setOnClickListener(v -> click.run());
        parent.addView(button);
        return button;
    }

    private EditText field(String hint, int type) {
        EditText field = new EditText(this);
        field.setSaveEnabled(false);
        field.setHint(hint);
        field.setInputType(type);
        return field;
    }

    private void build() {
        LinearLayout body = column();
        body.setFitsSystemWindows(true);
        if (chatId != 0) button(body, "‹  Чаты", () -> model.open(0));
        title = label(body, "LinkiGram Lite", 23);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        notice = label(body, "", 15);
        notice.setTextColor(0xffac2929);
        input = null;
        action = null;
        rows = null;
        list = null;
        if (screen == Step.CHATS) {
            conversation(body);
            setContentView(body);
            return;
        }
        switch (screen) {
            case ROUTING: label(body, "Проверяем подключение через обход…", 17); break;
            case WAITING: label(body, "Проверяем состояние аккаунта…", 17); break;
            case PHONE:
                label(body, "Укажи номер с кодом страны, начиная с +", 17);
                input = field("Номер телефона", InputType.TYPE_CLASS_PHONE);
                break;
            case CODE:
                label(body, "Введи код входа из Telegram", 17);
                input = field("Код входа", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                break;
            case PASSWORD:
                label(body, "Для аккаунта включена двухэтапная аутентификация", 17);
                input = field("Облачный пароль", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                break;
            case UNSUPPORTED:
                label(body, "Этот способ входа пока не поддерживается.", 17);
                break;
            case CLOSED:
                if (model.error == -4) label(body, "Проверочная сборка. Вход отключён.", 17);
                else if (model.error == -2) label(body, "Перезапусти приложение после закрытия клиента.", 17);
                else {
                    label(body, "Соединение закрыто. Для входа нужно проверить обход заново.", 17);
                    button(body, "Повторить", this::retry);
                }
                break;
            default: throw new IllegalStateException();
        }
        if (input != null) {
            input.setSingleLine(true);
            body.addView(input);
            action = button(body, "Продолжить", () -> {
                String value = input.getText().toString();
                if (screen == Step.PHONE) value = value.replaceAll("[ ()-]", "");
                if (screen != Step.PASSWORD) value = value.trim();
                if (value.isEmpty()) { input.setError("Заполни поле"); return; }
                if (screen != Step.PHONE) input.setText("");
                model.login(screen, value);
            });
            label(body, "Подключено через обход", 14);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        setContentView(scroll);
    }

    private void conversation(LinearLayout body) {
        more = button(body, chatId == 0 ? "Ещё чаты" : "Ранние сообщения", () -> model.more());
        empty = label(body, "", 16);
        list = new ListView(this);
        rows = new Rows();
        list.setAdapter(rows);
        list.setSaveEnabled(false);
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (chatId == 0) {
            list.setOnItemClickListener((parent, view, index, id) -> model.open(id));
            return;
        }
        LinearLayout composer = new LinearLayout(this);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        input = field("Сообщение", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4096)});
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { model.draft = s.toString(); }
        });
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        action = button(composer, "Отправить", () -> model.send());
        body.addView(composer);
    }

    private void render() {
        Chat current = model.store.current();
        long id = current == null ? 0 : current.id;
        if (screen != model.step || chatId != id) {
            screen = model.step;
            chatId = id;
            build();
        }
        int code = model.error;
        notice.setVisibility(code == 0 || screen == Step.CLOSED ? View.GONE : View.VISIBLE);
        notice.setText(code == -3 ? "Проверь ввод или повтори действие позже."
                : code == 429 ? "Слишком много попыток. Попробуй позже."
                : "Telegram отклонил запрос. Код: " + code);
        if (screen != Step.CHATS) {
            if (action != null) {
                input.setEnabled(!model.busy);
                action.setEnabled(!model.busy);
                action.setText(model.busy ? "Проверка…" : "Продолжить");
            }
            return;
        }
        title.setText(current == null ? "Чаты" : current.title());
        more.setEnabled(!model.historyPending && !model.store.exhausted());
        if (current != null) {
            if (!model.draft.contentEquals(input.getText())) {
                input.setText(model.draft);
                input.setSelection(input.length());
            }
            action.setEnabled(!model.sending());
            input.setEnabled(!model.sending());
        }
        int first = list.getFirstVisiblePosition();
        int y = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        boolean atBottom = rows.getCount() == 0 || list.getLastVisiblePosition() >= rows.getCount() - 1;
        long anchor = first >= 0 && first < rows.getCount() ? rows.getItemId(first) : 0;
        rows.refresh();
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(model.historyPending ? "Загружаем историю…" : current == null ? "Пока нет чатов" : "Нет сообщений");
        if (current != null && !rows.isEmpty()) {
            if (atBottom) list.setSelection(rows.getCount() - 1);
            else for (int i = 0; i < rows.getCount(); i++) if (rows.getItemId(i) == anchor) {
                list.setSelectionFromTop(i, y);
                break;
            }
        }
    }

    private final class Rows extends BaseAdapter {
        private List<?> data = Collections.emptyList();
        void refresh() {
            data = chatId == 0 ? model.store.chats() : model.store.messages();
            notifyDataSetChanged();
        }
        @Override public boolean hasStableIds() { return true; }
        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int i) { return data.get(i); }
        @Override public long getItemId(int i) {
            Object item = getItem(i);
            return item instanceof Chat ? ((Chat) item).id : ((Message) item).id;
        }
        @Override public View getView(int i, View recycled, ViewGroup parent) {
            TextView row = recycled == null ? new TextView(ClientActivity.this) : (TextView) recycled;
            row.setPadding(dp(8), dp(12), dp(8), dp(12));
            row.setTextSize(16);
            row.setTextColor(0xff182d3d);
            Object item = getItem(i);
            if (item instanceof Chat) {
                Chat chat = (Chat) item;
                row.setMaxLines(2);
                row.setText(chat.title() + (chat.unread() == 0 ? "" : " · " + chat.unread()) + "\n" + chat.preview());
            } else {
                Message m = (Message) item;
                row.setGravity(m.outgoing ? Gravity.END : Gravity.START);
                row.setBackgroundColor(m.outgoing ? 0xffe5f5ff : 0xffffffff);
                row.setText(m.text() + (m.status.isEmpty() ? "" : "\n" + m.status));
            }
            return row;
        }
    }
}
