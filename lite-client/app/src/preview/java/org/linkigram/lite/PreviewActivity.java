package org.linkigram.lite;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import org.linkigram.lite.crypto.CtrStream;

public final class PreviewActivity extends Activity implements ChatPanel.Actions {
    private PreviewData data;
    private ChatPanel panel;
    private Boolean crypto;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        data = (PreviewData) getLastNonConfigurationInstance();
        if (data == null) data = new PreviewData();
        show();
        new Thread(() -> {
            boolean passed = CtrStream.supported();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                crypto = passed;
                panel.offlineCheck(passed);
            });
        }, "Lite-AES-check").start();
    }

    private void show() {
        LinearLayout root = new LinearLayout(this);
        root.setFitsSystemWindows(true);
        panel = new ChatPanel(this, data.store, this, true);
        if (crypto != null) panel.offlineCheck(crypto);
        root.addView(panel, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        refresh();
    }

    private void refresh() { panel.update(data.draft(), false, data.hasMoreChats()); }
    @Override public Object onRetainNonConfigurationInstance() { return data; }
    @Override public void onBackPressed() {
        if (panel != null && panel.closeListSearch()) return;
        if (panel != null && panel.closeMessageSearch()) return;
        if (data.selected != 0) open(0);
        else finish();
    }
    @Override public void open(long id) { data.open(id); show(); }
    @Override public void edit(String text) { data.edit(text); }
    @Override public void more() { data.more(); refresh(); }
    @Override public void send() { data.add(); refresh(); }
}
