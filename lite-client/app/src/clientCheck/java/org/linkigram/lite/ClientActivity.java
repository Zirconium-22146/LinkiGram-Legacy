package org.linkigram.lite;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.linkigram.lite.transport.ChatStore.Chat;
import org.linkigram.lite.transport.LiteSession.Step;

/** API 21 Views. Keep the composer and list attached while incremental updates arrive. */
public final class ClientActivity extends Activity {
    private ClientController model;
    private Step screen;
    private long chatId;
    private TextView notice;
    private EditText input;
    private Button action;
    private ChatPanel panel;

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
        if (panel != null && panel.closeMessageSearch()) return;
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
        if (screen != Step.CHATS) label(body, "LinkiGram Legacy Lite", 23).setTypeface(Typeface.DEFAULT_BOLD);
        notice = label(body, "", 15);
        notice.setTextColor(0xffac2929);
        input = null;
        action = null;
        panel = null;
        if (screen == Step.CHATS) {
            body.setPadding(0, 0, 0, 0);
            panel = new ChatPanel(this, model.store, model, false);
            body.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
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

    private void render() {
        Chat current = model.store.current();
        long id = current == null ? 0 : current.id;
        if (screen != model.step || chatId != id) {
            screen = model.step;
            chatId = id;
            build();
        }
        int code = model.error == 0 ? model.drafts.error(id) : model.error;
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
        int chatError = model.drafts.error(id);
        panel.update(model.drafts.text(id), model.drafts.sending(id), model.hasMoreChats,
                model.error == 0 ? chatError : model.error);
    }
}
