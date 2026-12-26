package org.linkigram.lite;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.linkigram.lite.transport.ChatStore;
import org.linkigram.lite.transport.ChatStore.Chat;
import org.linkigram.lite.transport.ChatStore.Message;

/** The same Android views render local fixtures and the verified client's projection. */
final class ChatPanel extends LinearLayout {
    private static final int BLUE = 0xff527da3, ACCENT = 0xff338abd;
    private static final int INK = 0xff222222, MUTED = 0xff758493;
    private static final int[] AVATAR_COLORS = {0xff5b9bd5, 0xff9b79c8, 0xff56aa88,
            0xffdb8972, 0xff6a95ba, 0xff68a8a4};
    private static final String[] FILTERS = {"Все чаты", "Непрочитанные", "Группы", "Закреплённые"};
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
    private final String mode;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat day = new SimpleDateFormat("d MMM", Locale.getDefault());
    private final SimpleDateFormat fullDay = new SimpleDateFormat("d MMMM", Locale.getDefault());
    private final SimpleDateFormat fullDate = new SimpleDateFormat("d MMMM yyyy", Locale.getDefault());
    private final SimpleDateFormat yearKey = new SimpleDateFormat("yyyy", Locale.US);
    private final SimpleDateFormat dateKey = new SimpleDateFormat("yyyyDDD", Locale.US);
    private String today;
    private String query = "";
    private int filter;
    private final Button[] filterTabs = new Button[FILTERS.length];
    private final View[] filterLines = new View[FILTERS.length];
    private LinearLayout searchBar, listSearchBar, composer;
    private EditText searchField, listSearchField;
    private HorizontalScrollView filterStrip;
    private boolean listSearching;
    private String messageQuery = "";
    private boolean searchingMessages;
    private Button send, jump;
    private int headerCount;
    private EditText input;
    private boolean updating;

    ChatPanel(Context context, ChatStore store, Actions actions, boolean offline) {
        super(context);
        this.store = store;
        thread = store.current() != null;
        mode = offline ? "Демо · без сети" : "Через обход";
        setOrientation(VERTICAL);
        setBackgroundColor(0xffffffff);
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BLUE);
        bar.setElevation(dp(2));
        if (thread) {
            bar.addView(icon("‹", "К чатам", () -> { if (!closeMessageSearch()) actions.open(0); }),
                    new LayoutParams(dp(48), dp(56)));
            TextView avatar = avatar(16);
            bindAvatar(avatar, store.current());
            bar.addView(avatar, new LayoutParams(dp(38), dp(38)));
        } else {
            bar.addView(icon("≡", "Меню", this::menu), new LayoutParams(dp(56), dp(56)));
        }
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setPadding(dp(8), dp(4), dp(8), dp(4));
        title = text(19, 0xffffffff);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(title);
        status = text(13, 0xffd4ecff);
        status.setText(mode);
        labels.addView(status);
        bar.addView(labels, new LayoutParams(0, -2, 1));
        if (!thread) {
            bar.addView(icon("⌕", "Поиск по чатам", this::openListSearch), new LayoutParams(dp(48), dp(56)));
        } else {
            bar.addView(icon("⌕", "Поиск по сообщениям", this::openMessageSearch),
                    new LayoutParams(dp(48), dp(56)));
        }
        addView(bar, new LayoutParams(-1, dp(56)));
        if (thread) {
            searchBar = new LinearLayout(context);
            searchBar.setGravity(Gravity.CENTER_VERTICAL);
            searchBar.setPaddingRelative(dp(12), 0, 0, 0);
            searchField = new EditText(context);
            searchField.setSingleLine(true);
            searchField.setHint("Поиск по загруженной истории");
            searchField.setTextSize(16);
            searchField.setSaveEnabled(false);
            searchField.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) {
                    messageQuery = s.toString().trim();
                    if (searchingMessages) {
                        showRows();
                        list.setSelection(0);
                    }
                }
            });
            searchBar.addView(searchField, new LayoutParams(0, dp(48), 1));
            Button close = button("×", this::closeMessageSearch);
            close.setContentDescription("Закрыть поиск");
            searchBar.addView(close, new LayoutParams(dp(48), dp(48)));
            searchBar.setVisibility(GONE);
            addView(searchBar, new LayoutParams(-1, dp(48)));
        } else {
            listSearchBar = new LinearLayout(context);
            listSearchBar.setGravity(Gravity.CENTER_VERTICAL);
            listSearchBar.setPaddingRelative(dp(12), 0, 0, 0);
            listSearchField = new EditText(context);
            listSearchField.setSingleLine(true);
            listSearchField.setHint("Поиск по чатам");
            listSearchField.setTextSize(16);
            listSearchField.setSaveEnabled(false);
            listSearchField.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) {
                    if (!listSearching) return;
                    query = s.toString().trim();
                    updateTitle();
                    showRows();
                    list.setSelection(0);
                }
            });
            listSearchBar.addView(listSearchField, new LayoutParams(0, dp(48), 1));
            Button close = button("×", this::closeListSearch);
            close.setContentDescription("Закрыть поиск");
            listSearchBar.addView(close, new LayoutParams(dp(48), dp(48)));
            listSearchBar.setVisibility(GONE);
            addView(listSearchBar, new LayoutParams(-1, dp(48)));
            addFilterTabs();
        }
        more = button(thread ? "Загрузить предыдущие сообщения" : "Загрузить ещё чаты", actions::more);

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
        if (thread) {
            list.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xffcedfce, 0xffb5cdd1}));
            list.addHeaderView(more, null, false);
            headerCount = 1;
            FrameLayout host = new FrameLayout(context);
            host.addView(list, new FrameLayout.LayoutParams(-1, -1));
            jump = button("↓", () -> list.smoothScrollToPosition(rows.getCount() - 1 + headerCount));
            jump.setTextColor(BLUE);
            jump.setTextSize(22);
            jump.setPadding(0, 0, 0, 0);
            jump.setContentDescription("К последним сообщениям");
            jump.setBackground(shape(0xf2ffffff, 24));
            jump.setVisibility(GONE);
            FrameLayout.LayoutParams jumpParams = new FrameLayout.LayoutParams(dp(44), dp(44),
                    Gravity.BOTTOM | Gravity.END);
            jumpParams.setMargins(0, 0, dp(12), dp(12));
            host.addView(jump, jumpParams);
            addView(host, new LayoutParams(-1, 0, 1));
            list.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override public void onScrollStateChanged(AbsListView view, int scrollState) {
                    updateJump(view);
                }
                @Override public void onScroll(AbsListView view, int firstVisibleItem,
                        int visibleItemCount, int totalItemCount) {
                    updateJump(view);
                }
            });
        } else {
            list.addFooterView(more, null, false);
            addView(list, new LayoutParams(-1, 0, 1));
        }
        list.setAdapter(rows);
        if (!thread) {
            list.setOnItemClickListener((parent, view, index, id) -> actions.open(id));
            return;
        }
        list.setStackFromBottom(true);
        list.setOnItemLongClickListener((parent, view, index, id) -> {
            Object item = parent.getItemAtPosition(index);
            if (!(item instanceof Message)) return false;
            long messageId = ((Message) item).id;
            if (store.copyableMessageText(messageId).isEmpty()) return false;
            showMessageActions(store.current().id, messageId);
            return true;
        });
        composer = new LinearLayout(context);
        composer.setBackgroundColor(0xffffffff);
        composer.setElevation(dp(3));
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(16), 0, dp(4), 0);
        input = new EditText(context);
        input.setHint("Сообщение");
        input.setTextSize(16);
        input.setBackgroundColor(0x00000000);
        input.setMinHeight(dp(52));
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
        send = button("➤", actions::send);
        send.setTextSize(23);
        send.setPadding(0, 0, 0, 0);
        send.setContentDescription(offline ? "Добавить в демо" : "Отправить сообщение");
        composer.addView(send, new LayoutParams(dp(52), dp(52)));
        addView(composer, new LayoutParams(-1, -2));
    }

    private void updateJump(AbsListView view) {
        if (jump == null || searchingMessages || rows.isEmpty()) {
            if (jump != null) jump.setVisibility(GONE);
            return;
        }
        jump.setVisibility(view.canScrollVertically(1) ? VISIBLE : GONE);
    }

    private String separator(int seconds) {
        long now = System.currentTimeMillis();
        String key = dateKey.format(new Date(seconds * 1000L));
        if (key.equals(dateKey.format(new Date(now)))) return "Сегодня";
        if (key.equals(dateKey.format(new Date(now - 86400000L)))) return "Вчера";
        Date value = new Date(seconds * 1000L);
        return yearKey.format(value).equals(yearKey.format(new Date(now))) ? fullDay.format(value)
                : fullDate.format(value);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView avatar(int size) {
        TextView view = text(size, 0xffffffff);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private void bindAvatar(TextView view, Chat chat) {
        String title = chat.title().trim();
        view.setText(title.isEmpty() ? "?" : title.substring(0, title.offsetByCodePoints(0, 1)));
        int color = AVATAR_COLORS[(int) ((chat.id & Long.MAX_VALUE) % AVATAR_COLORS.length)];
        view.setBackground(shape(color, 50));
    }

    private Button icon(String glyph, String description, Runnable click) {
        Button view = button(glyph, click);
        view.setTextColor(0xffffffff);
        view.setTextSize(29);
        view.setPadding(0, 0, 0, 0);
        view.setContentDescription(description);
        return view;
    }

    private void menu() {
        Dialog drawer = new Dialog(getContext());
        drawer.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout items = new LinearLayout(getContext());
        items.setOrientation(VERTICAL);
        items.setBackgroundColor(0xffffffff);
        LinearLayout profile = new LinearLayout(getContext());
        profile.setOrientation(VERTICAL);
        profile.setGravity(Gravity.BOTTOM);
        profile.setPadding(dp(18), 0, dp(18), dp(14));
        profile.setBackgroundColor(BLUE);
        TextView name = text(20, 0xffffffff);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setText("LinkiGram Legacy Lite");
        profile.addView(name);
        TextView hint = text(13, 0xffd4ecff);
        hint.setText(status.getText());
        profile.addView(hint);
        items.addView(profile, new LayoutParams(-1, dp(112)));
        drawerItem(items, "Все чаты", () -> {
            drawer.dismiss();
            closeListSearch();
            selectFilter(0);
        });
        drawerItem(items, "Поиск по чатам", () -> { drawer.dismiss(); openListSearch(); });
        drawerItem(items, "О приложении", () -> {
            drawer.dismiss();
            new AlertDialog.Builder(getContext()).setTitle("LinkiGram Legacy Lite")
                    .setMessage(status.getText()).setPositiveButton("Закрыть", null).show();
        });
        drawer.setContentView(items);
        drawer.show();
        Window window = drawer.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.START | Gravity.TOP);
            window.setLayout(Math.min(dp(304), Math.max(dp(160), getWidth() - dp(56))), -1);
        }
    }

    private void drawerItem(LinearLayout items, String label, Runnable action) {
        Button entry = button(label, action);
        entry.setTextSize(16);
        entry.setTextColor(INK);
        entry.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        entry.setPaddingRelative(dp(24), 0, dp(12), 0);
        items.addView(entry, new LayoutParams(-1, dp(50)));
    }

    private void addFilterTabs() {
        filterStrip = new HorizontalScrollView(getContext());
        filterStrip.setFillViewport(true);
        filterStrip.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = new LinearLayout(getContext());
        for (int i = 0; i < FILTERS.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(getContext());
            item.setOrientation(VERTICAL);
            Button tab = button(FILTERS[i], () -> selectFilter(index));
            tab.setSingleLine(true);
            tab.setMinWidth(dp(76));
            tab.setPaddingRelative(dp(12), 0, dp(12), 0);
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22338abd), null,
                    shape(0xffffffff, 0)));
            filterTabs[i] = tab;
            item.addView(tab, new LayoutParams(-1, dp(46)));
            filterLines[i] = new View(getContext());
            item.addView(filterLines[i], new LayoutParams(-1, dp(2)));
            tabs.addView(item, new LayoutParams(-2, -1, 1));
        }
        filterStrip.addView(tabs);
        addView(filterStrip, new LayoutParams(-1, dp(48)));
        styleFilterTabs();
    }

    private void styleFilterTabs() {
        for (int i = 0; i < FILTERS.length; i++) {
            boolean selected = filter == i;
            filterTabs[i].setSelected(selected);
            filterTabs[i].setTextColor(selected ? ACCENT : MUTED);
            filterLines[i].setBackgroundColor(selected ? ACCENT : 0xffe6ebef);
        }
    }

    private void selectFilter(int index) {
        filter = index;
        styleFilterTabs();
        showRows();
        list.setSelection(0);
        filterTabs[index].requestRectangleOnScreen(
                new Rect(0, 0, filterTabs[index].getWidth(), filterTabs[index].getHeight()));
    }

    private void openMessageSearch() {
        searchingMessages = true;
        list.setStackFromBottom(false);
        composer.setVisibility(GONE);
        jump.setVisibility(GONE);
        searchBar.setVisibility(VISIBLE);
        searchField.requestFocus();
        InputMethodManager keyboard = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
    }

    boolean closeMessageSearch() {
        if (!searchingMessages) return false;
        searchingMessages = false;
        list.setStackFromBottom(true);
        InputMethodManager keyboard = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        searchField.setText("");
        searchBar.setVisibility(GONE);
        composer.setVisibility(VISIBLE);
        showRows();
        if (!rows.isEmpty()) list.setSelection(rows.getCount()); // Includes the history header.
        return true;
    }

    private void showMessageActions(long chatId, long messageId) {
        new AlertDialog.Builder(getContext())
                .setItems(new String[]{"Копировать текст"}, (dialog, which) -> {
                    if (store.current() == null || store.current().id != chatId) return;
                    String text = store.copyableMessageText(messageId);
                    if (text.isEmpty()) return;
                    ClipboardManager clipboard = (ClipboardManager) getContext()
                            .getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Сообщение", text));
                }).show();
    }

    private void openListSearch() {
        if (listSearching) return;
        listSearching = true;
        filterStrip.setVisibility(GONE);
        listSearchBar.setVisibility(VISIBLE);
        listSearchField.requestFocus();
        InputMethodManager keyboard = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(listSearchField, InputMethodManager.SHOW_IMPLICIT);
    }

    boolean closeListSearch() {
        if (!listSearching) return false;
        listSearching = false;
        InputMethodManager keyboard = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(listSearchField.getWindowToken(), 0);
        listSearchField.setText("");
        listSearchBar.setVisibility(GONE);
        filterStrip.setVisibility(VISIBLE);
        query = "";
        updateTitle();
        showRows();
        if (!rows.isEmpty()) list.setSelection(0);
        return true;
    }

    void offlineCheck(boolean passed) {
        status.setText(passed ? "Демо · без сети · AES ✓" : "Демо · без сети · сбой AES");
    }

    private void updateTitle() {
        if (thread) {
            title.setText(messageQuery.isEmpty() ? store.current().title() : "Поиск: " + messageQuery);
        } else {
            title.setText(query.isEmpty() ? "LinkiGram Legacy Lite" : "Поиск: " + query);
        }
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
        updateTitle();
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
        showRows();
    }

    private void showRows() {
        int header = thread ? 1 : 0;
        int first = list.getFirstVisiblePosition() - header;
        int y = list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop();
        boolean bottom = rows.isEmpty() || list.getLastVisiblePosition() >= rows.getCount() - 1 + header;
        long anchor = first >= 0 && first < rows.getCount() ? rows.getItemId(first) : 0;
        long previousOldest = rows.isEmpty() ? 0 : rows.getItemId(0);
        rows.data = thread ? matchingMessages() : matchingChats();
        today = dateKey.format(new Date());
        rows.notifyDataSetChanged();
        empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
        if (store.loading()) empty.setText("Загружаем историю…");
        else if (thread) empty.setText(messageQuery.isEmpty() ? "Нет сообщений"
                : "В загруженной истории ничего не найдено");
        else if (!query.isEmpty()) empty.setText("В загруженных чатах ничего не найдено");
        else empty.setText(filter == 0 ? "Пока нет чатов" : "В этой вкладке пока нет чатов");
        if (rows.isEmpty()) return;
        if (thread && !searchingMessages && bottom && (previousOldest == 0 || previousOldest == rows.getItemId(0))) {
            list.setSelection(rows.getCount() - 1 + header);
        } else if (thread || first > 0) {
            for (int i = 0; i < rows.getCount(); i++) if (rows.getItemId(i) == anchor) {
                list.setSelectionFromTop(i + header, y);
                break;
            }
        }
        list.post(() -> updateJump(list));
    }

    private List<Message> matchingMessages() {
        List<Message> messages = store.messages();
        if (messageQuery.isEmpty()) return messages;
        String needle = messageQuery.toLowerCase(Locale.ROOT);
        List<Message> matches = new ArrayList<>();
        for (Message message : messages) {
            if (message.text().toLowerCase(Locale.ROOT).contains(needle)) matches.add(message);
        }
        return matches;
    }

    private List<Chat> matchingChats() {
        List<Chat> chats = store.chats();
        if (query.isEmpty() && filter == 0) return chats;
        String needle = query.toLowerCase(Locale.ROOT);
        List<Chat> matches = new ArrayList<>();
        for (Chat chat : chats) {
            boolean textMatch = query.isEmpty() || chat.title().toLowerCase(Locale.ROOT).contains(needle)
                    || chat.preview().toLowerCase(Locale.ROOT).contains(needle)
                    || chat.draft().toLowerCase(Locale.ROOT).contains(needle);
            boolean filterMatch = filter == 0 || filter == 1 && chat.unread() > 0
                    || filter == 2 && chat.group() || filter == 3 && chat.pinned();
            if (textMatch && filterMatch) matches.add(chat);
        }
        return matches;
    }

    private String timestamp(int seconds, boolean timeOnly) {
        if (seconds <= 0) return "";
        Date value = new Date(seconds * 1000L);
        return (timeOnly || dateKey.format(value).equals(today) ? clock : day).format(value);
    }

    private CharSequence highlight(String value, String needle) {
        if (needle == null || needle.isEmpty()) return value;
        String lower = value.toLowerCase(Locale.ROOT);
        String query = needle.toLowerCase(Locale.ROOT);
        if (query.isEmpty()) return value;
        int start = lower.indexOf(query);
        if (start < 0) return value;
        SpannableString result = new SpannableString(value);
        while (start >= 0) {
            result.setSpan(new BackgroundColorSpan(0xffffe58a), start, start + query.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            start = lower.indexOf(query, start + query.length());
        }
        return result;
    }

    private GradientDrawable bubbleShape(int color, boolean outgoing) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        float r = dp(10), tail = dp(4);
        background.setCornerRadii(outgoing
                ? new float[]{r, r, r, r, tail, tail, r, r}
                : new float[]{r, r, r, r, r, r, tail, tail});
        return background;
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
                    row.setOrientation(VERTICAL);
                    TextView date = text(12, 0xffffffff);
                    date.setGravity(Gravity.CENTER);
                    date.setBackground(shape(0x88566b7a, 12));
                    date.setPadding(dp(10), dp(3), dp(10), dp(3));
                    LayoutParams dateParams = new LayoutParams(-2, -2);
                    dateParams.gravity = Gravity.CENTER_HORIZONTAL;
                    dateParams.topMargin = dp(4);
                    dateParams.bottomMargin = dp(4);
                    row.addView(date, dateParams);
                    LinearLayout bubbleRow = new LinearLayout(getContext());
                    LinearLayout bubble = new LinearLayout(getContext());
                    bubble.setOrientation(VERTICAL);
                    TextView content = new TextView(getContext());
                    content.setTextSize(16);
                    content.setTextColor(INK);
                    bubble.addView(content);
                    TextView info = text(11, MUTED);
                    info.setGravity(Gravity.END);
                    bubble.addView(info, new LayoutParams(-1, -2));
                    bubbleRow.addView(bubble, new LayoutParams(-2, -2));
                    row.addView(bubbleRow, new LayoutParams(-1, -2));
                } else {
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(12), dp(8), dp(12), 0);
                    row.addView(avatar(20), new LayoutParams(dp(52), dp(52)));
                    LinearLayout summary = new LinearLayout(getContext());
                    summary.setOrientation(VERTICAL);
                    summary.setPadding(dp(12), 0, 0, 0);
                    TextView name = text(17, INK);
                    name.setTypeface(Typeface.DEFAULT_BOLD);
                    summary.addView(pair(name, text(12, MUTED)));
                    TextView badge = text(12, 0xffffffff);
                    badge.setBackground(shape(ACCENT, 12));
                    badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                    summary.addView(pair(text(15, MUTED), badge), new LayoutParams(-1, dp(30)));
                    View divider = new View(getContext());
                    divider.setBackgroundColor(0xffe6ebef);
                    summary.addView(divider, new LayoutParams(-1, dp(1)));
                    row.addView(summary, new LayoutParams(0, -2, 1));
                }
            }
            if (thread) {
                Message m = (Message) getItem(i);
                Message previous = i > 0 ? (Message) getItem(i - 1) : null;
                boolean showDate = previous == null
                        || !dateKey.format(new Date(previous.date * 1000L))
                        .equals(dateKey.format(new Date(m.date * 1000L)));
                boolean grouped = previous != null && !showDate && previous.outgoing == m.outgoing
                        && m.date - previous.date < 300;
                TextView date = (TextView) row.getChildAt(0);
                date.setVisibility(showDate ? VISIBLE : GONE);
                if (showDate) date.setText(separator(m.date));
                LinearLayout bubbleRow = (LinearLayout) row.getChildAt(1);
                LinearLayout bubble = (LinearLayout) bubbleRow.getChildAt(0);
                bubbleRow.setGravity(m.outgoing ? Gravity.END : Gravity.START);
                bubbleRow.setPaddingRelative(dp(m.outgoing ? 46 : 10), dp(grouped ? 2 : 8),
                        dp(m.outgoing ? 10 : 46), 0);
                bubble.setBackground(bubbleShape(m.outgoing ? 0xffefffde : 0xffffffff, m.outgoing));
                bubble.setPadding(dp(10), dp(6), dp(10), dp(4));
                ((TextView) bubble.getChildAt(0)).setText(highlight(m.text(), messageQuery));
                TextView info = (TextView) bubble.getChildAt(1);
                String meta = timestamp(m.date, true);
                if (!m.status.isEmpty()) meta += (meta.isEmpty() ? "" : "  ") + m.status;
                else if (m.outgoing && !meta.isEmpty()) meta += "  ✓";
                info.setText(meta);
                info.setVisibility(meta.isEmpty() ? GONE : VISIBLE);
            } else {
                Chat c = (Chat) getItem(i);
                bindAvatar((TextView) row.getChildAt(0), c);
                LinearLayout summary = (LinearLayout) row.getChildAt(1);
                LinearLayout heading = (LinearLayout) summary.getChildAt(0);
                LinearLayout detail = (LinearLayout) summary.getChildAt(1);
                ((TextView) heading.getChildAt(0)).setText(highlight(c.title(), query));
                String stamp = timestamp(c.date(), false);
                ((TextView) heading.getChildAt(1)).setText(c.pinned() ? (stamp.isEmpty() ? "◆" : "◆  " + stamp) : stamp);
                boolean hasDraft = !c.draft().isEmpty();
                String preview = hasDraft ? "Черновик: " + c.draft() : c.preview();
                TextView previewView = (TextView) detail.getChildAt(0);
                previewView.setTextColor(hasDraft ? 0xffc0392b : MUTED);
                previewView.setText(highlight((!hasDraft && c.outgoing() ? "Ты: " : "") + preview, query));
                TextView badge = (TextView) detail.getChildAt(1);
                badge.setVisibility(c.unread() > 0 ? VISIBLE : GONE);
                badge.setText(c.unread() > 999 ? "999+" : Integer.toString(c.unread()));
            }
            return row;
        }
    }

    private LinearLayout pair(TextView left, TextView right) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams space = new LayoutParams(0, -2, 1);
        space.setMarginEnd(dp(6));
        row.addView(left, space);
        row.addView(right, new LayoutParams(-2, -2));
        return row;
    }
}
