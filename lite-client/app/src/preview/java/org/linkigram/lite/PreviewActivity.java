package org.linkigram.lite;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

public final class PreviewActivity extends Activity implements ChatPanel.Actions {
    private PreviewData data;
    private ChatPanel panel;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        data = (PreviewData) getLastNonConfigurationInstance();
        if (data == null) data = new PreviewData();
        show();
    }

    private void show() {
        LinearLayout root = new LinearLayout(this);
        root.setFitsSystemWindows(true);
        panel = new ChatPanel(this, data.store, this, true);
        root.addView(panel, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        refresh();
    }

    private void refresh() { panel.update(data.draft(), false, data.hasMoreChats()); }
    @Override public Object onRetainNonConfigurationInstance() { return data; }
    @Override public void onBackPressed() {
        if (data.selected != 0) open(0);
        else finish();
    }
    @Override public void open(long id) { data.open(id); show(); }
    @Override public void edit(String text) { data.edit(text); }
    @Override public void more() { data.more(); refresh(); }
    @Override public void send() { data.add(); refresh(); }
}
