package org.linkigram.lite;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.drinkless.tdlib.JsonClient;
import org.json.JSONException;
import org.json.JSONObject;
import org.linkigram.lite.crypto.CtrStream;
import org.linkigram.lite.transport.ConnectionGate;
import org.linkigram.lite.transport.NativeRoute;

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
        addText(content, "LinkiGram Legacy Lite", 28);
        addText(content, BuildConfig.NATIVE_PROBE ? "Проверка TDLib" : "Основа нового клиента · 0.1", 18);
        addText(content, "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT, 16);
        if (BuildConfig.NATIVE_PROBE) {
            TextView status = addText(content, "Загрузка библиотеки…", 16);
            new Thread(() -> {
                String aes = CtrStream.supported() ? "AES-CTR работает" : "Ошибка AES-CTR";
                String result = TdProbe.check(MainActivity::readOption,
                        BuildConfig.TD_VERSION, BuildConfig.TD_REVISION);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) status.setText(aes + "\n" + result);
                });
            }, "Lite-TDLib-check").start();
        } else {
            addText(content, "В этой сборке нет библиотеки TDLib.", 16);
        }
        addText(content, gate.canAuthorize() ? "Подключение разрешено" : "Вход заблокирован", 22);
        addText(content, "Совместимый обход ещё не подключён и не проверен. Прямое подключение отключено. "
                + "Этот прототип не запрашивает номер телефона и не выходит в сеть.", 16);
        addText(content, "Legacy остаётся отдельным приложением. Аккаунты и настройки из неё не переносятся.", 16);
        scroll.addView(content);
        setContentView(scroll);
    }

    private static String readOption(String request) throws JSONException {
        String json = JsonClient.execute(request);
        if (!NativeRoute.isBlocked()) throw new IllegalStateException("Unexpected active route");
        if (json == null) return null;
        JSONObject result = new JSONObject(json);
        Object value = result.opt("value");
        return "optionValueString".equals(result.opt("@type")) && value instanceof String
                ? (String) value : null;
    }

    private TextView addText(LinearLayout parent, String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        text.setPadding(0, 0, 0, (int) (16 * getResources().getDisplayMetrics().density));
        parent.addView(text);
        return text;
    }
}
