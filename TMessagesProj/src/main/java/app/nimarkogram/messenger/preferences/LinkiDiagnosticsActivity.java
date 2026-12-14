package app.nimarkogram.messenger.preferences;

import android.content.SharedPreferences;
import android.content.Intent;
import android.content.ClipData;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.FileLog;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import app.nimarkogram.messenger.NimarkoConfig;
import app.nimarkogram.messenger.LegacyCrashLog;

/** Read-only, local connection diagnostics. No addresses or credentials are displayed. */
public final class LinkiDiagnosticsActivity extends BasePreferencesActivity {
    private static final int ID_REFRESH = 1;
    private static final int ID_CRASH = 2;
    private boolean openingCrash;

    @Override public String getTitle() { return LocaleController.getString(R.string.NM_Diagnostics); }

    @Override
    public void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        int account = getCurrentAccount();
        int state = ConnectionsManager.getInstance(account).getConnectionState();
        String connection = state == ConnectionsManager.ConnectionStateConnected ? "Подключено"
                : state == ConnectionsManager.ConnectionStateUpdating ? "Обновление соединения"
                : state == ConnectionsManager.ConnectionStateConnecting ? "Подключение…" : "Нет соединения";
        SharedPreferences main = ApplicationLoader.applicationContext
                .getSharedPreferences("mainconfig", android.content.Context.MODE_PRIVATE);
        boolean proxy = main.getBoolean("proxy_enabled", false);
        items.add(UItem.asHeader("Telegram"));
        items.add(UItem.asShadow("Соединение: " + connection));
        items.add(UItem.asShadow("Прокси: " + (proxy ? "включён" : "выключен")));
        items.add(UItem.asHeader("Вход и обход"));
        try {
            boolean bypass = app.nimarkogram.messenger.wsbypass.NimarkoWsBypassConfig.enabled;
            int route = app.nimarkogram.messenger.wsbypass.NimarkoWsBypassConfig.routeMode;
            String routeName = route == app.nimarkogram.messenger.wsbypass.NimarkoWsBypassConfig.ROUTE_RELAY ? "релей"
                    : route == app.nimarkogram.messenger.wsbypass.NimarkoWsBypassConfig.ROUTE_XCFG ? "X-CFG" : "tg-ws";
            String bypassState = !bypass ? "выключен"
                    : app.nimarkogram.messenger.wsbypass.NimarkoWsBypassController.getInstance().getConnectionState();
            items.add(UItem.asShadow("Обход: " + bypassState + " (" + routeName + ")"));
        } catch (Throwable ignored) {
        }
        items.add(UItem.asShadow("Журнал входа: Download/LinkiGram-Legacy-2.6/auth.log"));
        for (String line : app.nimarkogram.messenger.diagnostics.LinkiAuthLog.snapshot(12)) {
            items.add(UItem.asShadow(line));
        }
        items.add(UItem.asHeader("Тексты песен"));
        items.add(UItem.asShadow("Онлайн-поиск: " + (NimarkoConfig.lrclibAllowed() ? "включён" : "выключен")));
        items.add(UItem.asShadow("Эта проверка показывает локальное состояние. Она не отправляет диагностические данные."));
        items.add(UItem.asHeader("Сбои"));
        items.add(UItem.asButton(ID_CRASH, R.drawable.msg_info_solar, "Последний краш-лог"));
        items.add(UItem.asShadow("Просмотр, копирование и отправка последнего отчёта о сбое. Перед отправкой проверь лог: он может содержать личные данные."));
        items.add(UItem.asButton(ID_REFRESH, R.drawable.msg_retry_solar, "Обновить"));
    }

    @Override public void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_REFRESH && listView != null && listView.adapter != null) listView.adapter.update(true);
        else if (item.id == ID_CRASH) openCrash();
    }

    private void openCrash() {
        if (openingCrash || getParentActivity() == null) return;
        openingCrash = true;
        Utilities.globalQueue.postRunnable(() -> {
            String report = LegacyCrashLog.readLastCrash();
            AndroidUtilities.runOnUIThread(() -> {
                openingCrash = false;
                if (isFinished || getParentActivity() == null) return;
                if (report.isEmpty()) {
                    showDialog(new AlertDialog.Builder(getParentActivity())
                            .setTitle("Последний краш-лог")
                            .setMessage("Сохранённого отчёта о сбое пока нет.")
                            .setPositiveButton(LocaleController.getString(R.string.OK), null).create());
                    return;
                }
                TextView text = new TextView(getParentActivity());
                text.setText(report);
                text.setTextSize(12);
                text.setTypeface(Typeface.MONOSPACE);
                text.setTextIsSelectable(true);
                text.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
                text.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(8),
                        AndroidUtilities.dp(20), AndroidUtilities.dp(8));
                ScrollView scroll = new ScrollView(getParentActivity());
                scroll.addView(text);
                showDialog(new AlertDialog.Builder(getParentActivity())
                        .setTitle("Последний краш-лог").setView(scroll)
                        .setPositiveButton(LocaleController.getString(R.string.Copy), (dialog, which) -> {
                            LegacyCrashLog.copyToClipboard(report);
                            BulletinFactory.of(this).createCopyBulletin(
                                    LocaleController.getString(R.string.TextCopied)).show();
                        })
                        .setNeutralButton(LocaleController.getString(R.string.ShareFile),
                                (dialog, which) -> shareCrash(report))
                        .setNegativeButton(LocaleController.getString(R.string.Close), null).create());
            });
        });
    }

    private void shareCrash(String report) {
        // Share a bounded file, not EXTRA_TEXT: large stack traces exceed the
        // Android Binder limit. Keep the file for readers after we leave the page.
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File dir = new File(ApplicationLoader.getFilesDirFixed(), "temp");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("No temp directory");
                File file = new File(dir, "linkigram-last-crash.txt");
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(report.getBytes(StandardCharsets.UTF_8));
                }
                Uri uri = FileProvider.getUriForFile(ApplicationLoader.applicationContext,
                        ApplicationLoader.getApplicationId() + ".provider", file);
                AndroidUtilities.runOnUIThread(() -> {
                    if (isFinished || getParentActivity() == null) return;
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.setClipData(ClipData.newRawUri("LinkiGram crash", uri));
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        getParentActivity().startActivity(Intent.createChooser(send, "Отправить краш-лог"));
                    } catch (Exception error) { shareError(error); }
                });
            } catch (Exception error) {
                AndroidUtilities.runOnUIThread(() -> shareError(error));
            }
        });
    }

    private void shareError(Exception error) {
        FileLog.e(error);
        if (!isFinished && getParentActivity() != null) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info,
                    "Не удалось отправить краш-лог").show();
        }
    }
}
