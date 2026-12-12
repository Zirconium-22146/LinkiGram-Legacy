package app.nimarkogram.messenger.preferences;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.Html;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.nimarkogram.messenger.plugins.ui.PluginsActivity;
import app.nimarkogram.messenger.search.LinkiSettingsSearch;
import app.nimarkogram.messenger.updater.NimarkoUpdater;
import app.nimarkogram.messenger.utils.AppRestartHelper;
import app.nimarkogram.messenger.wsbypass.preferences.WsBypassPreferencesActivity;

import java.util.ArrayList;
import java.util.Locale;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.SettingsSearchCell;
import org.telegram.ui.ProfileActivity.SearchAdapter.SearchResult;
import org.telegram.ui.Components.IconBackgroundColors;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

/**
 * LinkiGram settings hub with an app version card,
 * a search field and a two-column grid of cards.
 *
 * <p>The whole hub is a single custom list item, so the grid can keep the exact
 * look (per-card rounded backgrounds, equal heights) and its own search field.
 */
public class MainPreferencesActivity extends BasePreferencesActivity {

    public static final int ID_GENERAL      = 1;
    public static final int ID_APPEARANCE   = 2;
    public static final int ID_CHATS        = 3;
    public static final int ID_CAMERA       = 4;
    public static final int ID_PRIVACY      = 6;
    public static final int ID_DIAGNOSTICS  = 33;
    public static final int ID_PRIVACY_MODES = 34;

    public static final int ID_RESTART      = 10;

    public static final int ID_PLUGINS        = 20;
    public static final int ID_DEBUG          = 21;
    private static final int ID_EXPERIMENTAL   = 22;
    public static final int ID_NIMARKO_MEDIA  = 23;
    private static final int ID_CHERRYGRAM_FORK = 24;
    public static final int ID_BANNERS        = 25;
    public static final int ID_UPDATES        = 26;
    public static final int ID_WSBYPASS       = 27;
    public static final int ID_TEXTANIM       = 28;
    public static final int ID_PILLSTACK      = 29;
    public static final int ID_SOURCE_CODE    = 30;
    public static final int ID_EASTER         = 31;
    public static final int ID_AYUMOMENTS     = 32;
    public static final int ID_LINKI_SHARE    = 35;
    public static final int ID_MESSAGES       = 36;
    public static final int ID_ABOUT          = 37;
    private static final int ID_AI = 39;
    private static final int ID_BACKGROUND = 40;
    private static final int ID_FOLDERS = 41;
    private static final int ID_BOTTOM_TABS = 42;
    private static final int ID_CHAT_EXTRAS = 43;
    private static final int ID_YOU_CUSTOMIZE = 44;
    private static final int ID_FORCE_CRASH     = 45;

    private static final int ID_DRAWER_MENU   = 2002;

    private int easterEggClicks = 0;
    private long easterEggLastClickTime = 0;

    private static final String SOURCE_REPOSITORY_URL = "https://github.com/Zirconium-22146/LinkiGram-Legacy";
    private static final String CHERRYGRAM_URL = "https://github.com/arslan4k1390/Cherrygram";

    private EditText searchField;
    private SearchResult[] searchCatalog;
    private LinearLayout cardsContainer;
    private String searchQuery = "";
    private View hubView;

    /** One hub entry: a grid card, or a full-width row when {@code subtitle} is 0. */
    private static final class CardDef {
        final int id;
        final IconBackgroundColors colors;
        final int icon;
        final int title;
        final int subtitle;
        final String keywords;

        CardDef(int id, IconBackgroundColors colors, int icon, int title, int subtitle, String keywords) {
            this.id = id;
            this.colors = colors;
            this.icon = icon;
            this.title = title;
            this.subtitle = subtitle;
            this.keywords = keywords;
        }

        boolean matches(String query) {
            if (TextUtils.isEmpty(query)) return true;
            final String needle = normalize(query);
            final String haystack = normalize(LocaleController.getString(title) + " "
                    + (subtitle != 0 ? LocaleController.getString(subtitle) : "") + " " + keywords);
            return haystack.contains(needle);
        }
    }

    @Override
    public View createView(Context context) {
        hubView = null;
        searchCatalog = null;
        final View content = super.createView(context);
        listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        return content;
    }

    @Override
    public void fillItems(ArrayList<UItem> arrayList, UniversalAdapter universalAdapter) {
        if (hubView == null) {
            hubView = createHub(getContext());
        }
        arrayList.add(UItem.asFullyCustom(hubView).setTransparent(true));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
    }

    //region Sections

    private static CardDef card(int id, IconBackgroundColors colors, int icon, int title, int subtitle, String keywords) {
        return new CardDef(id, colors, icon, title, subtitle, keywords);
    }

    private ArrayList<CardDef> mainSection() {
        ArrayList<CardDef> items = new ArrayList<>();
        items.add(card(ID_GENERAL, IconBackgroundColors.BLUE, R.drawable.msg_settings_solar,
                R.string.NM_Cat_General, R.string.NM_HUB_Card_General, "general basic language notifications scroll"));
        items.add(card(ID_APPEARANCE, IconBackgroundColors.PURPLE, R.drawable.msg_theme_solar,
                R.string.NM_Cat_Appearance, R.string.NM_HUB_Card_Appearance, "appearance theme icons chat list folders navigation"));
        items.add(card(ID_WSBYPASS, IconBackgroundColors.GREEN, R.drawable.msg_secret_solar,
                R.string.NM_WSB_Title, R.string.NM_HUB_Card_Bypass, "bypass proxy tunnels ws telegram"));
        items.add(card(ID_CHATS, IconBackgroundColors.BLUE_DEEP, R.drawable.msg_msgbubble3_solar,
                R.string.NM_Cat_Chats, R.string.NM_HUB_Card_Chats, "chats wallpaper night mode animation"));
        items.add(card(ID_MESSAGES, IconBackgroundColors.BLUE, R.drawable.msg_message_solar,
                R.string.NM_Cat_Messages, R.string.NM_HUB_Card_Messages, "messages bubbles menu gestures input media articles"));
        items.add(card(ID_CAMERA, IconBackgroundColors.CYAN, R.drawable.camera_solar,
                R.string.NM_Cat_Camera, R.string.NM_HUB_Card_Camera, "camera video messages quality effects"));
        items.add(card(ID_PRIVACY, IconBackgroundColors.GREEN, R.drawable.msg_secret_solar,
                R.string.NM_Cat_Privacy, R.string.NM_HUB_Card_Privacy, "privacy phone id streamer sessions"));
        items.add(card(ID_PRIVACY_MODES, IconBackgroundColors.GREEN, R.drawable.ghost_solar,
                R.string.NM_QuickPrivacyModes, R.string.NM_HUB_Card_PrivacyModes, "quick privacy stealth modes"));
        items.add(card(ID_AYUMOMENTS, IconBackgroundColors.RED, R.drawable.msg_delete_solar,
                R.string.NM_AyuMoments, R.string.NM_HUB_Card_AyuMoments, "ayu moments ghost deleted"));
        items.add(card(ID_PLUGINS, IconBackgroundColors.PURPLE, R.drawable.msg_plugins,
                R.string.Plugins, R.string.NM_HUB_Card_Plugins, "plugins плагины engine install check"));
        items.add(card(ID_LINKI_SHARE, IconBackgroundColors.GREEN, R.drawable.msg_secret_solar,
                R.string.NM_LS_Title, R.string.NM_HUB_Card_LinkiShare, "linki share nfc profile exchange"));
        items.add(card(ID_AI, IconBackgroundColors.PURPLE, R.drawable.msg_settings_solar,
                R.string.OEAiTitle, R.string.NM_HUB_Card_AI, "ai assistant автоответчик нейросеть"));
        return items;
    }

    private ArrayList<CardDef> miscSection() {
        ArrayList<CardDef> items = new ArrayList<>();
        items.add(card(ID_BACKGROUND, IconBackgroundColors.CYAN, R.drawable.msg_theme_solar,
                R.string.NM_BG_Title, R.string.NM_HUB_Card_Background, "background wallpaper glass стекло фон"));
        items.add(card(ID_FOLDERS, IconBackgroundColors.BLUE, R.drawable.msg_customize,
                R.string.NM_AP_Folders, R.string.NM_HUB_Card_Folders, "folders tabs папки вкладки"));
        items.add(card(ID_BOTTOM_TABS, IconBackgroundColors.BLUE_DEEP, R.drawable.msg_customize,
                R.string.NM_AP_BottomTabs, R.string.NM_HUB_Card_BottomTabs, "navigation bottom tabs навигация"));
        items.add(card(ID_CHAT_EXTRAS, IconBackgroundColors.GREEN, R.drawable.msg_msgbubble3_solar,
                R.string.LX_Title, R.string.NM_HUB_Card_ChatExtras, "chat extras чаты дополнительные"));
        if (app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled()) {
            items.add(card(ID_YOU_CUSTOMIZE, IconBackgroundColors.PURPLE, R.drawable.msg_theme_solar,
                    R.string.LinkiYouCustomize, R.string.NM_HUB_Card_You, "you colors shape цвета"));
        }
        // Full-width action row: no description.
        items.add(card(ID_DRAWER_MENU, IconBackgroundColors.GRAY, R.drawable.msg_customize,
                R.string.LF_Menu, 0, "side menu drawer settings"));
        items.add(card(ID_NIMARKO_MEDIA, IconBackgroundColors.BLUE_DEEP, R.drawable.msg_download_solar,
                R.string.NM_DownloadMedia, R.string.NM_HUB_Card_Media, "media downloader downloads chats channels"));
        items.add(card(ID_BANNERS, IconBackgroundColors.ORANGE, R.drawable.msg_photos_solar,
                R.string.NM_BAN_Title, R.string.NM_HUB_Card_Banners, "banners moderation"));
        items.add(card(ID_TEXTANIM, IconBackgroundColors.PURPLE, R.drawable.msg_edit_solar,
                R.string.NM_TA_Title, R.string.NM_HUB_Card_TextAnim, "text animation effects"));
        items.add(card(ID_PILLSTACK, IconBackgroundColors.CYAN, R.drawable.msg_search_solar,
                R.string.NM_CARDS_Title, R.string.NM_HUB_Card_Cards, "quick info cards chat list"));
        return items;
    }

    private ArrayList<CardDef> advancedSection() {
        ArrayList<CardDef> items = new ArrayList<>();
        items.add(card(ID_EXPERIMENTAL, IconBackgroundColors.ORANGE, R.drawable.msg_settings_solar,
                R.string.NM_EXP_Title, R.string.NM_HUB_Card_Experimental, "experimental beta экспериментальные"));
        items.add(card(ID_DEBUG, IconBackgroundColors.GRAY, R.drawable.msg_info_solar,
                R.string.NM_HUB_Debug, R.string.NM_HUB_Card_Debug, "debug experimental fine tuning"));
        items.add(card(ID_DIAGNOSTICS, IconBackgroundColors.CYAN, R.drawable.msg_info_solar,
                R.string.NM_Diagnostics, R.string.NM_HUB_Card_Diagnostics, "diagnostics logs errors state"));
        items.add(card(ID_SOURCE_CODE, IconBackgroundColors.BLUE_DEEP, R.drawable.msg_link_2_solar,
                R.string.NM_HUB_SourceCode, R.string.NM_HUB_Card_SourceCode, "source code github repository"));
        return items;
    }

    private ArrayList<CardDef> otherSection() {
        ArrayList<CardDef> items = new ArrayList<>();
        items.add(card(ID_RESTART, IconBackgroundColors.ORANGE_DEEP, R.drawable.msg_retry_solar,
                R.string.NM_HUB_Restart, R.string.NM_HUB_Card_Restart, "restart app reboot"));
        items.add(card(ID_UPDATES, IconBackgroundColors.BLUE, R.drawable.msg_info_solar,
                R.string.UP_CheckForUpdates, R.string.NM_HUB_Card_Updates, "updates auto update backup"));
        // Full-width danger row: a deliberate crash for testing the crash log and recovery.
        items.add(card(ID_FORCE_CRASH, IconBackgroundColors.RED, R.drawable.linkigram_crash_power,
                R.string.NM_DBG_ForceCrash, 0, "force crash test exception падение краш ошибка"));
        return items;
    }

    //endregion

    //region Hub view

    private View createHub(Context context) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, AndroidUtilities.dp(16));

        root.addView(createVersionCard(context),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 8, 8, 8));
        root.addView(createSearchBox(context), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 4, 8, 6));

        cardsContainer = new LinearLayout(context);
        cardsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(cardsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        rebuildCards(context);

        root.addView(createFooter(context), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 12, 8, 12, 0));
        return root;
    }

    private void rebuildCards(Context context) {
        if (cardsContainer == null) return;
        cardsContainer.removeAllViews();
        boolean any = addSettingResults(context);
        any |= addSection(context, R.string.AP_Header_General, mainSection());
        any |= addSection(context, R.string.NM_HUB_Header_Misc, miscSection());
        any |= addSection(context, R.string.NM_HUB_Header_Advanced, advancedSection());
        any |= addSection(context, R.string.NM_HUB_Header_Other, otherSection());
        if (!any) {
            TextView empty = new TextView(context);
            empty.setText(LocaleController.getString(R.string.NoResult));
            empty.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, AndroidUtilities.dp(28), 0, AndroidUtilities.dp(28));
            cardsContainer.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    private boolean addSettingResults(Context context) {
        if (normalize(searchQuery).isEmpty()) {
            return false;
        }
        if (searchCatalog == null) {
            searchCatalog = LinkiSettingsSearch.catalog(this);
        }

        boolean found = false;
        final int highlight = getThemedColor(Theme.key_windowBackgroundWhiteBlueText4);
        for (SearchResult result : searchCatalog) {
            final CharSequence label = LinkiSettingsSearch.match(result, searchQuery, highlight);
            if (label == null) {
                continue;
            }
            final SettingsSearchCell cell = new SettingsSearchCell(context);
            cell.setTextAndValueAndIcon(label, result.path, result.iconResId, true);
            cell.setBackground(Theme.getSelectorDrawable(false));
            cell.setFocusable(true);
            cell.setOnClickListener(view -> {
                AndroidUtilities.hideKeyboard(searchField);
                result.openRunnable.run();
            });
            cardsContainer.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            found = true;
        }
        return found;
    }

    private boolean addSection(Context context, int headerRes, ArrayList<CardDef> defs) {
        ArrayList<CardDef> visible = new ArrayList<>();
        for (CardDef def : defs) {
            if (def.matches(searchQuery)) visible.add(def);
        }
        if (visible.isEmpty()) return false;

        HeaderCell header = new HeaderCell(context);
        header.setText(LocaleController.getString(headerRes));
        cardsContainer.addView(header);

        for (int i = 0; i < visible.size(); i++) {
            CardDef first = visible.get(i);
            if (first.subtitle == 0) {
                cardsContainer.addView(createWideRow(context, first));
                continue;
            }
            CardDef second = (i + 1 < visible.size() && visible.get(i + 1).subtitle != 0) ? visible.get(i + 1) : null;
            if (second != null) i++;
            cardsContainer.addView(createCardRow(context, first, second));
        }
        return true;
    }

    private View createCardRow(Context context, CardDef first, CardDef second) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setMeasureWithLargestChildEnabled(true);
        row.setGravity(Gravity.FILL_VERTICAL);
        row.setBaselineAligned(false);
        row.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(4), AndroidUtilities.dp(8), AndroidUtilities.dp(4));

        row.addView(createCard(context, first), cardParams(second != null, true));
        if (second != null) {
            row.addView(createCard(context, second), cardParams(false, false));
        } else {
            View spacer = new View(context);
            row.addView(spacer, cardParams(false, false));
        }
        return row;
    }

    private static LinearLayout.LayoutParams cardParams(boolean hasSibling, boolean left) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f);
        if (hasSibling && left) {
            params.rightMargin = AndroidUtilities.dp(4);
        } else if (!left) {
            params.leftMargin = AndroidUtilities.dp(4);
        }
        return params;
    }

    private View createCard(Context context, CardDef def) {
        return LinkiHubCard.create(context, def.id, def.colors, def.icon,
                LocaleController.getString(def.title), LocaleController.getString(def.subtitle),
                this::handleItemClick);
    }

    private View createWideRow(Context context, CardDef def) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(16), 0);
        row.setBackground(rounded(context, AndroidUtilities.dp(16), cardColor()));
        row.setOnClickListener(v -> handleItemClick(def.id));

        final boolean danger = def.colors == IconBackgroundColors.RED;
        ImageView icon = new ImageView(context);
        icon.setImageResource(def.icon);
        icon.setColorFilter(new android.graphics.PorterDuffColorFilter(
                danger ? 0xFFE5484D : Theme.getColor(Theme.key_windowBackgroundWhiteBlueText),
                android.graphics.PorterDuff.Mode.SRC_IN));
        row.addView(icon, LayoutHelper.createLinear(22, 22, Gravity.CENTER_VERTICAL));

        TextView title = new TextView(context);
        title.setText(LocaleController.getString(def.title));
        title.setTextColor(danger ? 0xFFE5484D : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        title.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        row.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 12, 0, 0, 0));

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(3), AndroidUtilities.dp(8), AndroidUtilities.dp(3));
        wrapper.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 54));
        return wrapper;
    }

    private View createSearchBox(Context context) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
        box.setBackground(rounded(context, AndroidUtilities.dp(16), cardColor()));

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.outline_header_search);
        icon.setColorFilter(new android.graphics.PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), android.graphics.PorterDuff.Mode.SRC_IN));
        box.addView(icon, LayoutHelper.createLinear(20, 20, Gravity.CENTER_VERTICAL));

        searchField = new EditText(context);
        searchField.setBackground(null);
        searchField.setSingleLine(true);
        searchField.setHint(LocaleController.getString(R.string.Search));
        searchField.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        searchField.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        searchField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setText(searchQuery);
        if (!TextUtils.isEmpty(searchQuery)) {
            searchField.setSelection(searchQuery.length());
        }
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString();
                rebuildCards(getContext());
            }
        });
        box.addView(searchField, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 10, 0, 0, 0));

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(2), AndroidUtilities.dp(8), AndroidUtilities.dp(4));
        wrapper.addView(box, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));
        return wrapper;
    }

    private View createFooter(Context context) {
        TextView footer = new TextView(context);
        footer.setText(Html.fromHtml(LocaleController.getString(R.string.NM_HUB_ForkedFromCherrygramSub)));
        footer.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        footer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        footer.setGravity(Gravity.CENTER);
        footer.setOnClickListener(v -> handleEasterEggClick());
        return footer;
    }

    private static android.graphics.drawable.GradientDrawable rounded(Context context, float radius, int color) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setCornerRadius(radius);
        drawable.setColor(color);
        return drawable;
    }

    private static int cardColor() {
        if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled()) {
            return app.nimarkogram.messenger.appearance.ClientTheme.glassColor(
                    app.nimarkogram.messenger.appearance.ClientTheme.SURFACE);
        }
        if (app.nimarkogram.messenger.appearance.ClientTheme.isEnabled()) {
            return app.nimarkogram.messenger.appearance.ClientTheme.color(
                    app.nimarkogram.messenger.appearance.ClientTheme.SURFACE_HIGH);
        }
        return Theme.getColor(Theme.key_windowBackgroundWhite);
    }

    //endregion

    private View createVersionCard(Context context) {
        final float radius = AndroidUtilities.dp(26);
        // Our own cover: the brand blue-violet gradient with soft light ribbons and a
        // cyan glow. The stock Telegram artwork is gone, but the shape and the soft
        // light sweeps stay close to the original card.
        final GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF16224E, 0xFF2A1550}) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Shader ribbon = new RadialGradient(0f, 0f, 1f,
                    new int[] {0xFF16224E, 0xFF1C2A63, 0xFF3D47A8, 0xFF7185FF, 0xFFB6C6FF, 0x006B7DF5},
                    new float[] {0f, 0.62f, 0.84f, 0.94f, 0.975f, 1f}, Shader.TileMode.CLAMP);
            private final Shader cyanGlow = new RadialGradient(0f, 0f, 1f,
                    new int[] {0xFF39C6F2, 0x0039C6F2}, null, Shader.TileMode.CLAMP);
            private final Shader violetGlow = new RadialGradient(0f, 0f, 1f,
                    new int[] {0xFF8A5CFF, 0x008A5CFF}, null, Shader.TileMode.CLAMP);

            @Override
            public void draw(Canvas canvas) {
                super.draw(canvas);
                final Rect bounds = getBounds();
                final float width = bounds.width();
                final float height = bounds.height();
                if (width <= 0 || height <= 0) {
                    return;
                }
                canvas.save();
                canvas.clipRect(bounds);

                canvas.save();
                canvas.translate(bounds.left + width * 0.90f, bounds.top + height * 0.80f);
                canvas.scale(width * 0.62f, height * 0.88f);
                paint.setShader(cyanGlow);
                canvas.drawCircle(0, 0, 1f, paint);
                canvas.restore();

                canvas.save();
                canvas.translate(bounds.left + width * 0.10f, bounds.top + height * 0.08f);
                canvas.scale(width * 0.55f, height * 0.60f);
                paint.setShader(violetGlow);
                canvas.drawCircle(0, 0, 1f, paint);
                canvas.restore();

                canvas.save();
                canvas.translate(bounds.left + width * 0.24f, bounds.top + height * 0.40f);
                canvas.rotate(-32);
                canvas.scale(width * 0.68f, height * 0.80f);
                paint.setShader(ribbon);
                canvas.drawCircle(0, 0, 1f, paint);
                canvas.restore();

                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(AndroidUtilities.dp(1));
                paint.setColor(0x33FFFFFF);
                canvas.save();
                canvas.rotate(-32, bounds.left + width * 0.5f, bounds.top + height * 0.5f);
                canvas.drawOval(bounds.left + width * 0.06f, bounds.top + height * 0.14f,
                        bounds.left + width * 0.96f, bounds.top + height * 0.88f, paint);
                canvas.restore();
                paint.setStyle(Paint.Style.FILL);

                canvas.restore();
            }
        };
        background.setCornerRadius(radius);

        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28FFFFFF),
                background, rounded(context, radius, Color.WHITE)));
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        card.setClipToOutline(true);
        card.setMinimumHeight(AndroidUtilities.dp(232));
        card.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(26),
                AndroidUtilities.dp(20), AndroidUtilities.dp(22));
        card.setOnClickListener(v -> handleItemClick(ID_ABOUT));
        card.setFocusable(true);

        final TextView name = new TextView(context);
        name.setText("LinkiGram");
        name.setTextColor(0xFFF9F7FF);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46);
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        name.setLetterSpacing(-0.05f);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine();
        card.addView(name, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // "Legacy" gets its own line and a script face: the brand stays two words,
        // the second one drawn as a signature under the first.
        final TextView legacy = new TextView(context);
        legacy.setText("Legacy");
        legacy.setTextColor(0xFFE2D3FF);
        legacy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42);
        final android.graphics.Typeface script = AndroidUtilities.getTypeface("fonts/legacy_script.ttf");
        legacy.setTypeface(script != null ? script : android.graphics.Typeface.create("cursive", android.graphics.Typeface.NORMAL));
        legacy.setIncludeFontPadding(false);
        legacy.setGravity(Gravity.CENTER);
        legacy.setSingleLine();
        card.addView(legacy, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                0, -2, 0, 0));

        final String versionName = NimarkoUpdater.getCurrentVersionName();
        final TextView version = new TextView(context);
        version.setText(LocaleController.formatString(R.string.LUS_CurrentVersionShort,
                TextUtils.isEmpty(versionName) ? BuildVars.BUILD_VERSION_STRING : versionName));
        version.setTextColor(0xFFE8E2FF);
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        version.setGravity(Gravity.CENTER);
        card.addView(version, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                0, 8, 0, 0));

        final TextView about = new TextView(context);
        about.setText(LocaleController.getString(R.string.LinkiAboutTitle));
        about.setTextColor(0xFFD9D8F2);
        about.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        about.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        about.setGravity(Gravity.CENTER);
        card.addView(about, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                0, 22, 0, 0));
        return card;
    }

    @Override
    public String getTitle() {
        return LocaleController.getString(R.string.NimarkoGramSettings);
    }

    /** A deliberate crash, behind a confirmation: it exists to test the crash log and recovery. */
    private void confirmForceCrash() {
        final org.telegram.ui.ActionBar.AlertDialog.Builder builder =
                new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity());
        builder.setTitle(LocaleController.getString(R.string.NM_DBG_ForceCrash));
        builder.setMessage(LocaleController.getString(R.string.NM_DBG_ForceCrash_Desc));
        builder.setPositiveButton(LocaleController.getString(R.string.Continue), (dialog, which) -> {
            throw new RuntimeException("LinkiGram: force-crash button");
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void handleItemClick(int id) {
        switch (id) {
            case ID_AI:
                presentFragment(new app.exteraless.ai.ui.AiSettingsActivity());
                break;
            case ID_BACKGROUND:
                presentFragment(new BackgroundPreferencesActivity());
                break;
            case ID_FOLDERS:
                presentFragment(new FoldersPreferencesActivity());
                break;
            case ID_BOTTOM_TABS:
                presentFragment(new BottomTabsPreferencesActivity());
                break;
            case ID_CHAT_EXTRAS:
                presentFragment(new ChatExtrasPreferencesActivity());
                break;
            case ID_YOU_CUSTOMIZE:
                presentFragment(new YouCustomizationActivity());
                break;
            case ID_ABOUT:
                presentFragment(new LinkiAboutActivity());
                break;
            case ID_FORCE_CRASH:
                confirmForceCrash();
                break;
            case ID_DRAWER_MENU:
                presentFragment(new DrawerPreferencesActivity());
                break;
            case ID_LINKI_SHARE:
                presentFragment(new app.nimarkogram.messenger.nfc.LinkiShareActivity());
                break;
            case ID_GENERAL:
                presentFragment(new GeneralPreferencesActivity());
                break;
            case ID_APPEARANCE:
                presentFragment(new AppearancePreferencesActivity());
                break;
            case ID_CHATS:
                presentFragment(new ChatsPreferencesActivity());
                break;
            case ID_MESSAGES:
                presentFragment(new MessagesPreferencesActivity());
                break;
            case ID_CAMERA:
                presentFragment(new CameraPreferencesActivity());
                break;
            case ID_PRIVACY:
                presentFragment(new PrivacyPreferencesActivity());
                break;
            case ID_PRIVACY_MODES:
                presentFragment(new QuickPrivacyModesActivity());
                break;
            case ID_AYUMOMENTS:
                presentFragment(new AyuMomentsPreferencesActivity());
                break;
            case ID_PLUGINS:
                presentFragment(new PluginsActivity());
                break;
            case ID_NIMARKO_MEDIA:
                presentFragment(new NimarkoMediaPreferencesActivity());
                break;
            case ID_BANNERS:
                presentFragment(new BannerPreferencesActivity());
                break;
            case ID_WSBYPASS:
                presentFragment(new WsBypassPreferencesActivity());
                break;
            case ID_PILLSTACK:
                presentFragment(new app.nimarkogram.messenger.infocards.preferences.InfoCardsPreferencesActivity());
                break;
            case ID_TEXTANIM:
                presentFragment(new NimarkoTextAnimPreferencesActivity());
                break;
            case ID_UPDATES:
                app.nimarkogram.messenger.updater.LinkiUpdateSheet.show(this);
                break;
            case ID_DEBUG:
                presentFragment(new DebugPreferencesActivity());
                break;
            case ID_DIAGNOSTICS:
                presentFragment(new LinkiDiagnosticsActivity());
                break;
            case ID_EXPERIMENTAL:
                presentFragment(new ExperimentalPreferencesActivity());
                break;
            case ID_RESTART:
                AppRestartHelper.triggerRebirth(getParentActivity() != null ? getParentActivity() : getContext());
                break;
            case ID_SOURCE_CODE:
                org.telegram.messenger.browser.Browser.openUrl(
                        getParentActivity() != null ? getParentActivity() : getContext(),
                        SOURCE_REPOSITORY_URL);
                break;
            case ID_CHERRYGRAM_FORK:
                org.telegram.messenger.browser.Browser.openUrl(getParentActivity(), CHERRYGRAM_URL);
                break;
            case ID_EASTER:
                handleEasterEggClick();
                break;
            default:
                break;
        }
    }

    @Override
    public void onClick(UItem uItem, View view, int i, float f, float f2) {
        handleItemClick(uItem == null ? 0 : uItem.id);
    }

    private void handleEasterEggClick() {
        long now = System.currentTimeMillis();
        if (now - easterEggLastClickTime > 1500) {
            easterEggClicks = 0;
        }
        easterEggLastClickTime = now;
        easterEggClicks++;
        if (easterEggClicks >= 10) {
            easterEggClicks = 0;
            showEasterEggPhoto();
        }
    }

    private void showEasterEggPhoto() {
        android.content.Context context = getParentActivity() != null ? getParentActivity() : getContext();
        if (context == null) return;
        android.widget.ImageView imageView = new android.widget.ImageView(context);
        android.graphics.drawable.Drawable d = context.getResources().getDrawable(R.drawable.easter_egg);
        imageView.setImageDrawable(d);
        imageView.setAdjustViewBounds(true);
        imageView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        org.telegram.ui.ActionBar.BottomSheet bottomSheet = new org.telegram.ui.ActionBar.BottomSheet(context, false);
        bottomSheet.setCustomView(imageView);
        bottomSheet.setBackgroundColor(0xff000000);
        bottomSheet.show();
    }
}
