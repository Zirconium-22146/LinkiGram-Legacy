package org.linkigram.lite;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import org.linkigram.lite.transport.ChatStore.Chat;
import org.linkigram.lite.transport.LiteSession.Step;

/** API 21 Views. Keep the composer and list attached while incremental updates arrive. */
public final class ClientActivity extends Activity {
    private static final int BLUE = 0xff527da3, ACCENT = 0xff338abd;
    private static final int INK = 0xff222222, MUTED = 0xff758493;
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
        if (panel != null && panel.closeListSearch()) return;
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

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setText(text);
        view.setPadding(0, dp(6), 0, dp(6));
        parent.addView(view);
        return view;
    }

    private Button primary(LinearLayout parent, String text, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(16);
        button.setTextColor(0xffffffff);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable background = new GradientDrawable();
        background.setColor(ACCENT);
        background.setCornerRadius(dp(6));
        button.setBackground(background);
        button.setOnClickListener(v -> click.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, dp(48)));
        return button;
    }

    private EditText field(String hint, int type) {
        EditText field = new EditText(this);
        field.setSaveEnabled(false);
        field.setHint(hint);
        field.setInputType(type);
        field.setTextSize(17);
        field.setSingleLine(true);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xfff1f5f8);
        background.setCornerRadius(dp(6));
        field.setBackground(background);
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        return field;
    }

    private String stepSubtitle(Step step) {
        switch (step) {
            case ROUTING: return "Подключение через обход";
            case WAITING: return "Проверка аккаунта";
            case PHONE: return "Ваш номер телефона";
            case CODE: return "Код входа";
            case PASSWORD: return "Облачный пароль";
            case UNSUPPORTED: return "Вход недоступен";
            case CLOSED: return "Соединение закрыто";
            default: return "Вход в аккаунт";
        }
    }

    private void build() {
        panel = null;
        notice = null;
        input = null;
        action = null;
        if (screen == Step.CHATS) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setFitsSystemWindows(true);
            panel = new ChatPanel(this, model.store, model, false);
            body.addView(panel, new LinearLayout.LayoutParams(-1, -1));
            setContentView(body);
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(0xffffffff);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BLUE);
        bar.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("LinkiGram Legacy Lite");
        title.setTextSize(19);
        title.setTextColor(0xffffffff);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(title);
        TextView status = new TextView(this);
        status.setText(stepSubtitle(screen));
        status.setTextSize(13);
        status.setTextColor(0xffd4ecff);
        labels.addView(status);
        bar.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(16), dp(20), dp(16));
        notice = label(body, "", 15, 0xffac2929);
        input = null;
        action = null;
        switch (screen) {
            case ROUTING: {
                ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                progress.setIndeterminate(true);
                body.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
                label(body, "Проверяем подключение через обход…", 17, INK);
                break;
            }
            case WAITING: {
                ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                progress.setIndeterminate(true);
                body.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
                label(body, "Проверяем состояние аккаунта…", 17, INK);
                break;
            }
            case PHONE:
                label(body, "Ваш номер телефона", 22, INK).setTypeface(Typeface.DEFAULT_BOLD);
                label(body, "Укажи номер с кодом страны, начиная с +", 15, MUTED);
                input = field("Номер телефона", InputType.TYPE_CLASS_PHONE);
                break;
            case CODE:
                label(body, "Введите код", 22, INK).setTypeface(Typeface.DEFAULT_BOLD);
                label(body, "Код входа отправлен в Telegram. Введи его ниже.", 15, MUTED);
                input = field("Код входа", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                break;
            case PASSWORD:
                label(body, "Двухэтапная аутентификация", 22, INK).setTypeface(Typeface.DEFAULT_BOLD);
                label(body, "Для аккаунта включена двухэтапная аутентификация. Введи облачный пароль.", 15, MUTED);
                input = field("Облачный пароль", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                break;
            case UNSUPPORTED:
                label(body, "Вход недоступен", 22, INK).setTypeface(Typeface.DEFAULT_BOLD);
                label(body, "Этот способ входа пока не поддерживается.", 17, INK);
                break;
            case CLOSED:
                label(body, "Соединение закрыто", 22, INK).setTypeface(Typeface.DEFAULT_BOLD);
                if (model.error == -4) label(body, "Проверочная сборка. Вход отключён.", 17, INK);
                else if (model.error == -2) label(body, "Перезапусти приложение после закрытия клиента.", 17, INK);
                else {
                    label(body, "Соединение закрыто. Для входа нужно проверить обход заново.", 17, INK);
                    LinearLayout gap = new LinearLayout(this);
                    body.addView(gap, new LinearLayout.LayoutParams(-1, dp(12)));
                    primary(body, "Повторить", this::retry);
                }
                break;
            default: throw new IllegalStateException();
        }
        if (input != null) {
            body.addView(input, new LinearLayout.LayoutParams(-1, dp(52)));
            LinearLayout gap = new LinearLayout(this);
            body.addView(gap, new LinearLayout.LayoutParams(-1, dp(12)));
            action = primary(body, "Продолжить", () -> {
                String value = input.getText().toString();
                if (screen == Step.PHONE) value = value.replaceAll("[ ()-]", "");
                if (screen != Step.PASSWORD) value = value.trim();
                if (value.isEmpty()) { input.setError("Заполни поле"); return; }
                if (screen != Step.PHONE) input.setText("");
                model.login(screen, value);
            });
            TextView footer = label(body, "Подключено через обход", 14, MUTED);
            footer.setGravity(Gravity.CENTER);
            footer.setPadding(0, dp(18), 0, 0);
        }
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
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
        if (notice != null) {
            notice.setVisibility(code == 0 || screen == Step.CLOSED ? View.GONE : View.VISIBLE);
            notice.setText(code == -3 ? "Проверь ввод или повтори действие позже."
                    : code == 429 ? "Слишком много попыток. Попробуй позже."
                    : "Telegram отклонил запрос. Код: " + code);
        }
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
