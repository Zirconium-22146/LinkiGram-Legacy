package org.linkigram.lite;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import org.linkigram.lite.transport.ChatStore;
import org.linkigram.lite.transport.ChatStore.Chat;
import org.linkigram.lite.transport.ChatStore.Message;

/** The same Android views render local fixtures and the verified client's projection. */
final class ChatPanel extends LinearLayout {
    interface Actions {
        void open(long id);
        void more();
        void edit(String text);
        void send();
    }

    private final ChatStore store;
    private final boolean thread;
    private final TextView title, empty, status, notice;
    private final ListView list;
    private final Rows rows = new Rows();
    private final Button more;
    private Button send;
    private EditText input;
    private boolean updating;

    ChatPanel(Context context, ChatStore store, Actions actions, boolean offline) {
        super(context);
        this.store = store;
        thread = store.current() != null;
        setOrientation(VERTICAL);
        setBackgroundColor(thread ? 0xffeaf1f6 : 0xffffffff);
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xff205e85);
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));
        if (thread) {
            Button back = button("‹", () -> actions.open(0));
            back.setTextSize(28);
            back.setTextColor(0xffffffff);
            back.setContentDescription("К чатам");
            bar.addView(back, new LayoutParams(dp(48), dp(48)));
        }
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setPadding(dp(8), dp(4), dp(8), dp(4));
        title = text(19, 0xffffffff);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(title);
        status = text(13, 0xffd4ecff);
        status.setText(offline ? "Демо · без сети" : "Через обход");
        labels.addView(status);
        bar.addView(labels, new LayoutParams(0, -2, 1));
        more = button(thread ? "Раньше" : "Ещё", actions::more);
        more.setTextColor(0xffffffff);
        bar.addView(more);
        addView(bar, new LayoutParams(-1, -2));

        notice = text(14, 0xffa32121);
        notice.setPadding(dp(12), dp(5), dp(12), dp(5));
        notice.setVisibility(GONE);
        addView(notice, new LayoutParams(-1, -2));

        empty = text(16, 0xff506b7e);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(20), 0, dp(8));
        addView(empty);
        list = new ListView(context);
        list.setSaveEnabled(false);
        list.setDividerHeight(0);
        list.setAdapter(rows);
        addView(list, new LayoutParams(-1, 0, 1));
        if (!thread) {
            list.setOnItemClickListener((parent, view, index, id) -> actions.open(id));
            return;
        }
        list.setStackFromBottom(true);
        LinearLayout composer = new LinearLayout(context);
        composer.setBackgroundColor(0xffffffff);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(10), 0, dp(6), 0);
        input = new EditText(context);
        input.setHint(offline ? "Только на этом устройстве" : "Сообщение");
        input.setSaveEnabled(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4096)});
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (!updating) actions.edit(s.toString());
                send.setEnabled(input.isEnabled() && !s.toString().trim().isEmpty());
            }
        });
        composer.addView(input, new LayoutParams(0, -2, 1));
        send = button(offline ? "Добавить" : "Отправить", actions::send);
        composer.addView(send);
        addView(composer, new LayoutParams(-1, -2));
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    void offlineCheck(boolean passed) {
        status.setText(passed ? "Демо · без сети · AES ✓" : "Демо · без сети · сбой AES");
    }

    private TextView text(int size, int color) {
        TextView label = new TextView(getContext());
        label.setTextSize(size);
        label.setTextColor(color);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }

    private Button button(String label, Runnable click) {
        Button button = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextColor(0xff16608e);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    void update(String draft, boolean sending, boolean hasMoreChats) {
        update(draft, sending, hasMoreChats, 0);
    }

    void update(String draft, boolean sending, boolean hasMoreChats, int error) {
        title.setText(thread ? store.current().title() : "LinkiGram Lite");
        notice.setVisibility(error == 0 ? GONE : VISIBLE);
        notice.setText(error == -3 ? "Не получилось выполнить действие. Попробуй ещё раз."
                : error == 429 ? "Слишком много попыток. Попробуй позже."
                : "Telegram отклонил запрос. Код: " + error);
        more.setVisibility((thread ? store.exhausted() : !hasMoreChats) ? GONE : VISIBLE);
        more.setEnabled(!store.loading());
        if (thread) {
            if (!draft.contentEquals(input.getText())) {
                updating = true;
                input.setText(draft);
                input.setSelection(input.length());
                updating = false;
            }
            input.setEnabled(!sending);
            send.setEnabled(!sending && !draft.trim().isEmpty());
        }
        int first = list.getFirstVisiblePosition();
        int y = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        boolean bottom = rows.isEmpty() || list.getLastVisiblePosition() >= rows.getCount() - 1;
        long anchor = first >= 0 && first < rows.getCount() ? rows.getItemId(first) : 0;
        long previousOldest = rows.isEmpty() ? 0 : rows.getItemId(0);
        rows.data = thread ? store.messages() : store.chats();
        rows.notifyDataSetChanged();
        empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
        empty.setText(store.loading() ? "Загружаем историю…" : thread ? "Нет сообщений" : "Пока нет чатов");
        if (rows.isEmpty()) return;
        if (thread && bottom && (previousOldest == 0 || previousOldest == rows.getItemId(0))) {
            list.setSelection(rows.getCount() - 1);
        } else if (thread || first > 0) {
            for (int i = 0; i < rows.getCount(); i++) if (rows.getItemId(i) == anchor) {
                list.setSelectionFromTop(i, y);
                break;
            }
        }
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private final class Rows extends BaseAdapter {
        private List<?> data = Collections.emptyList();
        @Override public boolean hasStableIds() { return true; }
        @Override public int getCount() { return data.size(); }
        @Override public Object getItem(int i) { return data.get(i); }
        @Override public long getItemId(int i) {
            Object item = getItem(i);
            return item instanceof Chat ? ((Chat) item).id : ((Message) item).id;
        }
        @Override public View getView(int i, View recycled, ViewGroup parent) {
            LinearLayout row = (LinearLayout) recycled;
            if (row == null) {
                row = new LinearLayout(getContext());
                if (thread) {
                    TextView bubble = new TextView(getContext());
                    bubble.setTextSize(16);
                    bubble.setTextColor(0xff192c39);
                    row.addView(bubble, new LayoutParams(-2, -2));
                } else {
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), dp(11), dp(14), dp(11));
                    TextView avatar = text(20, 0xffffffff);
                    avatar.setGravity(Gravity.CENTER);
                    row.addView(avatar, new LayoutParams(dp(46), dp(46)));
                    LinearLayout summary = new LinearLayout(getContext());
                    summary.setOrientation(VERTICAL);
                    summary.setPadding(dp(12), 0, dp(8), 0);
                    TextView name = text(17, 0xff172d3d);
                    name.setTypeface(Typeface.DEFAULT_BOLD);
                    summary.addView(name);
                    summary.addView(text(15, 0xff577083));
                    row.addView(summary, new LayoutParams(0, -2, 1));
                    TextView badge = text(13, 0xffffffff);
                    badge.setBackground(shape(0xff207eb7, 14));
                    badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                    row.addView(badge);
                }
            }
            if (thread) {
                Message m = (Message) getItem(i);
                TextView bubble = (TextView) row.getChildAt(0);
                row.setGravity(m.outgoing ? Gravity.END : Gravity.START);
                row.setPaddingRelative(dp(m.outgoing ? 46 : 10), dp(3), dp(m.outgoing ? 10 : 46), dp(3));
                bubble.setBackground(shape(m.outgoing ? 0xffd3f3df : 0xffffffff, 14));
                bubble.setPadding(dp(12), dp(8), dp(12), dp(8));
                bubble.setText(m.text() + (m.status.isEmpty() ? "" : "\n" + m.status));
            } else {
                Chat c = (Chat) getItem(i);
                TextView avatar = (TextView) row.getChildAt(0);
                int[] colors = {0xff2c7aad, 0xff6c64a8, 0xff217e72, 0xffab5b42};
                avatar.setBackground(shape(colors[(int) (c.id & 3)], 24));
                avatar.setText(c.title().substring(0, c.title().offsetByCodePoints(0, 1)));
                LinearLayout summary = (LinearLayout) row.getChildAt(1);
                ((TextView) summary.getChildAt(0)).setText(c.title());
                ((TextView) summary.getChildAt(1)).setText(c.preview());
                TextView badge = (TextView) row.getChildAt(2);
                badge.setVisibility(c.unread() > 0 ? VISIBLE : GONE);
                badge.setText(Integer.toString(c.unread()));
            }
            return row;
        }
    }
}
