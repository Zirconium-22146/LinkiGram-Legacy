package org.linkigram.lite;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.linkigram.lite.transport.ConnectionGate;

/** Offline startup shell. No TDLib client or authorization is created here. */
public final class MainActivity extends Activity {
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ConnectionGate gate = new ConnectionGate();
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        addText(content, "LinkiGram Lite", 28);
        addText(content, "Основа нового клиента · 0.1", 18);
        addText(content, "Цель: Android 5.0+, ARMv7 и ARM64. Поддержка пока не подтверждена на устройстве.", 16);
        addText(content, gate.canAuthorize() ? "Подключение разрешено" : "Вход заблокирован", 22);
        addText(content, "Совместимый обход ещё не подключён и не проверен. Прямое подключение отключено. "
                + "Этот прототип не запрашивает номер телефона и не выходит в сеть.", 16);
        addText(content, "Legacy остаётся отдельным приложением. Аккаунты и настройки из неё не переносятся.", 16);
        scroll.addView(content);
        setContentView(scroll);
    }

    private void addText(LinearLayout parent, String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        text.setPadding(0, 0, 0, (int) (16 * getResources().getDisplayMetrics().density));
        parent.addView(text);
    }
}
