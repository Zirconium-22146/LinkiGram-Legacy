package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.lerp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.Premium.LimitReachedBottomSheet.TYPE_ACCOUNTS;

import org.telegram.messenger.FileLog;
import android.animation.Animator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ShapeDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextPaint;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.math.MathUtils;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.EdgeToEdgeSupportMode;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.ActionBar.ThemeDescription;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.FolderDrawable;
import org.telegram.ui.Components.HintsController;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.LimitReachedBottomSheet;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.BlurredBackgroundWithFadeDrawable;
import org.telegram.ui.Components.blur3.RenderNodeWithHash;
import org.telegram.ui.Components.blur3.capture.IBlur3Hash;
import org.telegram.ui.Components.blur3.capture.IBlur3Capture;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.utils.glass.GlassEngine;
import org.telegram.utils.glass.GlassSettings;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.glass.source.GlassSourceRenderNode;
import org.telegram.ui.Components.chat.ViewPositionWatcher;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.Stories.recorder.HintView2;
import org.telegram.ui.Wallet.WalletActivity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collections;
import java.util.WeakHashMap;

import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;

public class MainTabsActivity extends ViewPagerActivity implements NotificationCenter.NotificationCenterDelegate, FactorAnimator.Target {

    public static final int TABS_COUNT = 4;
    private static final int POSITION_CHATS = 0;
    private static final int POSITION_CONTACTS = 1;
    private static final int POSITION_CHANNELS = 2;
    private static final int POSITION_CALLS = 3;

    private static final int INDEX_CHATS = 0;
    private static final int INDEX_CONTACTS = 1;
    private static final int INDEX_CHANNELS = 2;
    private static final int INDEX_CALLS = 3;

    private int chatsPosition() { return POSITION_CHATS; }
    private int contactsPosition() { return POSITION_CONTACTS; }

    private int indexToPosition(int index) { return index; }

    private static final int ANIMATOR_ID_TABS_VISIBLE = 0;
    private final BoolAnimator animatorTabsVisible = new BoolAnimator(ANIMATOR_ID_TABS_VISIBLE,
        this, CubicBezierInterpolator.EASE_OUT_QUINT, 380, true);
    /** Верхние вкладки: полоса спрятана, пока список чатов прокручивают вниз. */
    private boolean topTabsHiddenByScroll;
    /** Накопленное смещение списка: полоса не дёргается от каждого пикселя. */
    private int topTabsScrollAccum;
    /** Предыдущее значение «полоса должна быть видна» от активного фрагмента. */
    private boolean topTabsVisibleFlag = true;
    private boolean tabsPreviewVisible = true;
    private final WeakHashMap<BaseFragment, MainTabsActivityControllerImpl> tabsControllers = new WeakHashMap<>();
    private MainTabsActivityControllerImpl activeTabsController;
    /** Верхние вкладки: на сколько полоса опущена под блок историй. */
    private int topTabsStoriesOffset;
    private int insetTop;


    private IUpdateLayout updateLayout;
    private boolean dropCallsFragmentAfterPageScroll;

    private UpdateLayoutWrapper updateLayoutWrapper;
    private FrameLayout tabsViewWrapper;
    private MainTabsLayout tabsView;
    private BlurredBackgroundDrawable tabsViewBackground;
    private View tabsNavStrip;
    private boolean tabsDocked;
    private static boolean useGlassTabs() {
        if (!LiteMode.isEnabled(LiteMode.FLAG_LIQUID_GLASS)) {
            return false;
        }
        // LinkiGlass on the You layer: the docked You bar is glass as well.
        if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled()) {
            return true;
        }
        return !app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle()
                && MainTabsLayout.getBottomNavigationMode() == MainTabsLayout.BOTTOM_NAVIGATION_MODE_FLOATING;
    }

    private boolean tabsLiquidGlassEnabled;
    private View fadeView;
    private app.exteraless.player.PlayerMiniView miniPlayer;

    public MainTabsActivity() {
        super();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            iBlur3SourceTabGlass = createTabSource(false);
            iBlur3SourceTabFrosted = createTabSource(true);
        } else {
            iBlur3SourceTabGlass = null;
            iBlur3SourceTabFrosted = null;
        }

        iBlur3SourceColor = new GlassSourceColor();

        Bulletin.Delegate delegate = new Bulletin.Delegate() {
            @Override
            public int getBottomOffset(int tag) {
                if (MainTabsLayout.isTopTabs()) {
                    return navigationBarHeight;
                }
                return navigationBarHeight + dp(app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle()
                        ? 72 : DialogsActivity.MAIN_TABS_HEIGHT + DialogsActivity.MAIN_TABS_MARGIN);
            }
        };

        Bulletin.addDelegate(this, delegate);
        Bulletin.addDelegate(contentView, delegate);
    }

    /** The pages under the tabs: an intermediate node over one or two of them, their glass or their frosted glass. */
    @RequiresApi(api = Build.VERSION_CODES.S)
    private GlassSourceRenderNode createTabSource(boolean frosted) {
        final GlassSourceRenderNode source = new GlassSourceRenderNode(null);
        source.setupRenderer(new RenderNodeWithHash.Renderer() {
            @Override
            public void renderNodeCalculateHash(IBlur3Hash hash) {
                hash.add(getThemedColor(Theme.key_windowBackgroundWhite));
                hash.add(SharedConfig.chatBlurEnabled());

                for (int a = 0, N = fragmentsArr.size(); a < N; a++) {
                    final FragmentState state = fragmentsArr.valueAt(a);
                    final BaseFragment fragment = state.fragment;
                    if (fragment.fragmentView == null) {
                        continue;
                    }
                    if (!ViewPositionWatcher.computeRectInParent(fragment.fragmentView, contentView, fragmentPosition)) {
                        continue;
                    }
                    if (fragmentPosition.right <= 0 || fragmentPosition.left >= fragmentView.getMeasuredWidth()) {
                        continue;
                    }

                    if (fragment instanceof TabFragmentDelegate) {
                        TabFragmentDelegate delegate = (TabFragmentDelegate) fragment;
                        final GlassSourceRenderNode pageSource = frosted ? delegate.getFrostedGlassSource() : delegate.getGlassSource();
                        if (pageSource != null) {
                            hash.addF(fragmentPosition.left);
                            hash.addF(fragmentPosition.top);
                            hash.add(fragment.getClassGuid());
                        }
                    }
                }
            }

            @Override
            public void renderNodeUpdateDisplayList(Canvas canvas) {
                final int width = fragmentView.getMeasuredWidth();
                final int height = fragmentView.getMeasuredHeight();

                canvas.drawColor(getThemedColor(Theme.key_windowBackgroundWhite));

                for (int a = 0, N = fragmentsArr.size(); a < N; a++) {
                    final FragmentState state = fragmentsArr.valueAt(a);
                    final BaseFragment fragment = state.fragment;
                    if (fragment.fragmentView == null) {
                        continue;
                    }
                    if (!ViewPositionWatcher.computeRectInParent(fragment.fragmentView, contentView, fragmentPosition)) {
                        continue;
                    }
                    if (fragmentPosition.right <= 0 || fragmentPosition.left >= fragmentView.getMeasuredWidth()) {
                        continue;
                    }

                    if (fragment instanceof TabFragmentDelegate) {
                        TabFragmentDelegate delegate = (TabFragmentDelegate) fragment;
                        final GlassSourceRenderNode pageSource = frosted ? delegate.getFrostedGlassSource() : delegate.getGlassSource();
                        if (pageSource != null) {
                            canvas.save();
                            canvas.translate(fragmentPosition.left, fragmentPosition.top);
                            pageSource.draw(canvas, 0, 0, width, height);
                            canvas.restore();
                        }
                    }
                }
            }
        });
        return source;
    }

    @Override
    protected FrameLayout createContentView(Context context) {
        return new FrameLayout(context) {
            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                checkUi_tabsPosition();
                checkUi_fadeView();
                blur3_updateFragmentsGlass();
            }

            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                final int color = getEstBackgroundColor();
                if (insetLeft != 0) {
                    canvas.drawRect(0, 0, insetLeft, getHeight(), Theme.fillingPaint(color));
                }
                if (insetRight != 0) {
                    canvas.drawRect(getWidth() - insetRight, 0, getWidth(), getHeight(), Theme.fillingPaint(color));
                }

                super.dispatchDraw(canvas);
                blur3_invalidateBlur();
                blur3_updateFadeColors();
            }
        };
    }

    private int getEstBackgroundColor() {
        return ColorUtils.blendARGB(
                getThemedColor(Theme.key_windowBackgroundGray),
                getThemedColor(Theme.key_windowBackgroundWhite),
                viewPager != null ? viewPager.getPositionVisibility(0) : 1);
    }

    private int getNavigationBarSurfaceColor() {
        int color = app.nimarkogram.messenger.appearance.LinkiGramYouTheme.navigationBarColor(
                ApplicationLoader.applicationContext,
                app.nimarkogram.messenger.appearance.LinkiGramYouTheme.NAV_COLOR_SURFACE,
                getThemedColor(Theme.key_windowBackgroundWhite));
        if (app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled()) {
            if (app.nimarkogram.messenger.NimarkoConfig.mainTabsTintColor != 0) {
                color = app.nimarkogram.messenger.NimarkoConfig.mainTabsTintColor;
            }
            if (app.nimarkogram.messenger.NimarkoConfig.mainTabsSemiTransparent) {
                color = ColorUtils.setAlphaComponent(color, app.nimarkogram.messenger.NimarkoConfig.MAIN_TABS_SEMI_TRANSPARENT_ALPHA);
            }
        }
        return color;
    }

    private boolean tabletLayout;

    /** LinkiGlass on the You layer: the paint of the bottom bar, or null to keep the solid You surface. */
    private android.graphics.drawable.Drawable glassTabsBackground() {
        return app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled() ? tabsViewBackground : null;
    }

    /**
     * The container behind the tab bar. On Linki Glass it must stay transparent: the blurred
     * background drawable is the panel, and an opaque container behind it flattens the glass into
     * a plain dark strip. The solid You surface color is then used only for the system navigation
     * strip, which sits under the bar inside the container's bottom padding.
     */
    private void applyTabsWrapperBackground() {
        if (tabsViewWrapper == null) return;
        if (MainTabsLayout.isTopTabs()) {
            // Контейнер прозрачный и работает как обрезка: фон рисует сама полоса,
            // иначе при уезде вкладок её цвет оставался бы на месте.
            tabsViewWrapper.setBackground(null);
            if (tabsView != null) {
                tabsView.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
            }
            setTabsNavStripVisible(false);
            return;
        }
        final boolean colorOs = app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled();
        final boolean material3 = app.nimarkogram.messenger.appearance.Material3Theme.isEnabled();
        final boolean youDocked = tabsDocked && app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled();
        final boolean glass = youDocked && glassTabsBackground() != null;
        if (colorOs) {
            tabsViewWrapper.setBackground(app.nimarkogram.messenger.appearance.ColorOs17Theme.navigationBarBackgroundDrawable());
            setTabsNavStripVisible(false);
        } else if (material3) {
            // Material 3 dock: a full-width surfaceContainer panel on the strip.
            tabsViewWrapper.setBackground(app.nimarkogram.messenger.appearance.Material3Theme.navigationBarBackgroundDrawable());
            setTabsNavStripVisible(false);
        } else if (glass) {
            tabsViewWrapper.setBackground(null);
            setTabsNavStripVisible(true);
        } else if (youDocked) {
            tabsViewWrapper.setBackgroundColor(getNavigationBarSurfaceColor());
            setTabsNavStripVisible(false);
        } else {
            tabsViewWrapper.setBackground(null);
            setTabsNavStripVisible(false);
        }
    }

    private void setTabsNavStripVisible(boolean visible) {
        if (tabsNavStrip == null) return;
        tabsNavStrip.setBackgroundColor(getNavigationBarSurfaceColor());
        tabsNavStrip.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setTabsNavStripHeight(int height) {
        if (tabsNavStrip == null) return;
        final ViewGroup.LayoutParams params = tabsNavStrip.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            tabsNavStrip.setLayoutParams(params);
        }
    }

    public void updateLayout() {
//        if (tabletLayout == AndroidUtilities.isTablet()) return;
//        tabletLayout = AndroidUtilities.isTablet();
//
//        final boolean isUpdateLayoutVisible = updateLayoutWrapper.isUpdateLayoutVisible();
//        final int updateLayoutHeight = isUpdateLayoutVisible ? dp(UpdateLayoutWrapper.HEIGHT) : 0;
//        int bottomMargin = isUpdateLayoutVisible ? (navigationBarHeight + updateLayoutHeight) : 0;
//        if (tabletLayout) {
//            bottomMargin = Math.max(bottomMargin, navigationBarHeight + dp(DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS));
//        }
//        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.FILL);
//        if (tabletLayout) {
//            lp.leftMargin = dp(6);
//            lp.rightMargin = dp(6);
//            lp.topMargin = dp(6);
//        }
//        lp.bottomMargin = bottomMargin;
//
//        viewPager.setLayoutParams(lp);
//        viewPager.setTabletLayout(tabletLayout);
//        checkUi_fadeView();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateLayout();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (miniPlayer != null) {
            miniPlayer.update(true);
        }
        blur3_updateColors();
        refreshTabsLiquidGlass();
        checkContactsTabBadge();
        checkUnreadCount(true);
        // Вернулись из чата/настроек — полоса верхних вкладок снова на месте.
        if (MainTabsLayout.isTopTabs()) {
            syncActiveTabsController(false);
            restoreTopTabsAfterScroll(false);
        }

        showAccountChangeHint();
    }

    private void checkContactsTabBadge() {
        if (tabsView != null && tabs[INDEX_CONTACTS] != null) {
            final boolean hasPermission = Build.VERSION.SDK_INT >= 23 && ContactsController.hasContactsPermission();
            if (hasPermission) {
                MessagesController.getGlobalNotificationsSettings().edit().putBoolean("askAboutContacts2", true).apply();
            }
            if (Build.VERSION.SDK_INT >= 23 && UserConfig.getInstance(currentAccount).syncContacts && !hasPermission && MessagesController.getGlobalNotificationsSettings().getBoolean("askAboutContacts2", true)) {
                tabs[INDEX_CONTACTS].setCounter("!", true, true);
            } else {
                tabs[INDEX_CONTACTS].setCounter(null, true, true);
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (accountSwitchHint != null) {
            accountSwitchHint.hide();
        }
    }

    @Override
    public View createView(Context context) {
        super.createView(context);
        tabletLayout = false;

        tabsView = new MainTabsLayout(context, resourceProvider);
        tabsView.setClipChildren(false);
        // Material You uses a floating capsule; ColorOS has its own full-width dock.
        final boolean md3Nav = app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle();
        final boolean colorOsNav = app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled();
        final boolean material3Nav = app.nimarkogram.messenger.appearance.Material3Theme.isEnabled();
        final boolean iosNav = app.nimarkogram.messenger.appearance.AppearanceConfig.iosNavigationBarStyle();
        final boolean dockedTabs = (!md3Nav || app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled()
                || material3Nav)
                && MainTabsLayout.getBottomNavigationMode() == MainTabsLayout.BOTTOM_NAVIGATION_MODE_SHOW;
        tabsDocked = dockedTabs;
        final boolean topTabs = MainTabsLayout.isTopTabs();
        final boolean fullWidthTabs = topTabs || colorOsNav || dockedTabs || !md3Nav && iosNav;
        final int tabsPad = topTabs ? 0 : (colorOsNav || md3Nav && dockedTabs ? 0 : md3Nav ? 8 : (dockedTabs ? 0 : DialogsActivity.MAIN_TABS_MARGIN) + 4);
        tabsView.setPadding(dp(tabsPad), dp(topTabs || colorOsNav ? 0 : tabsPad), dp(tabsPad), dp(topTabs || colorOsNav ? 0 : tabsPad));
        tabsView.setMaxWidth(fullWidthTabs ? 0 : dp(md3Nav ? 392 : 328 + DialogsActivity.MAIN_TABS_MARGIN * 2));


        tabs = new GlassTabView[4];
        tabs[INDEX_CHATS] = GlassTabView.createMainTab(context, resourceProvider, GlassTabView.TabAnimation.CHATS, R.string.MainTabsChats);
        tabs[INDEX_CONTACTS] = GlassTabView.createMainTab(context, resourceProvider, GlassTabView.TabAnimation.CONTACTS, R.string.MainTabsContacts);
        tabs[INDEX_CHANNELS] = GlassTabView.createMainTab(context, resourceProvider, GlassTabView.TabAnimation.CHANNELS, R.string.FilterChannels);
        tabs[INDEX_CALLS] = GlassTabView.createMainTab(context, resourceProvider, GlassTabView.TabAnimation.CALLS, R.string.MainTabsCalls);
        tabs[INDEX_CHATS].setOnLongClickListener(this::openFoldersSelector);
        tabs[INDEX_CONTACTS].setOnLongClickListener(this::openContactsSelector);
        tabs[INDEX_CALLS].setOnLongClickListener(this::openCallsSelector);

        // Расстановку вкладок задаёт пользователь в настройках панели.
        final int[] tabOrder = app.nimarkogram.messenger.NimarkoConfig.getTopTabsOrder();
        for (int index : tabOrder) {
            final GlassTabView view = tabs[index];

            final int position = indexToPosition(index);
            view.setOnClickListener(v -> {
                if (viewPager.isManualScrolling() || viewPager.isTouch()) {
                    return;
                }

                if (viewPager.getCurrentPosition() == position) {
                    final BaseFragment fragment = getCurrentVisibleFragment();
                    if (fragment instanceof MainTabsActivity.TabFragmentDelegate) {
                        ((MainTabsActivity.TabFragmentDelegate) fragment).onParentScrollToTop();
                    }
                    return;
                }

                selectTab(position, true);
                viewPager.scrollToPosition(position);
            });

            if (topTabs) {
                view.applyClassicStyle();
            }
            tabsView.addView(view);
            tabsView.setViewVisible(view, true, false);
        }

        // LinkiGram Legacy 1.4: состав полосы вкладок берём из настроек.
        applyTabsConfig(context);
        applyTabsVisibility(false);

        selectTab(viewPager.getCurrentPosition(), false);

        iBlur3SourceColor.setColor(getThemedColor(Theme.key_windowBackgroundWhite));

        final ViewPositionWatcher viewPositionWatcher = new ViewPositionWatcher(contentView);

        BlurredBackgroundDrawableViewFactory iBlur3FactoryGlass = new BlurredBackgroundDrawableViewFactory(
            iBlur3SourceTabGlass != null ? iBlur3SourceTabGlass : iBlur3SourceColor,
            iBlur3SourceTabFrosted != null ? iBlur3SourceTabFrosted : iBlur3SourceColor,
            iBlur3SourceColor);
        iBlur3FactoryGlass.setSourceRootView(viewPositionWatcher, contentView);
        tabsLiquidGlassEnabled = useGlassTabs();
        iBlur3FactoryGlass.setLiquidGlassEffectAllowed(tabsLiquidGlassEnabled);

        tabsViewBackground = iBlur3FactoryGlass.create(tabsView, BlurredBackgroundProviderImpl.mainTabs(resourceProvider));
        tabsViewBackground.setThickness(dp(16));
        tabsViewBackground.setIntensity(1f);
        if (tabsLiquidGlassEnabled) {
            // the Backdrop lens of the bottom navigation (dispersion, ambient highlight, moving light)
            tabsViewBackground.setLiquidGlassMaterial(R.raw.main_tabs_glass_shader);
        }
        tabsViewBackground.setRadius(dp(dockedTabs ? 0 : DialogsActivity.MAIN_TABS_HEIGHT / 2f));
        tabsViewBackground.setPadding(dp(dockedTabs ? 0 : DialogsActivity.MAIN_TABS_MARGIN - 0.334f));
        if (colorOsNav) {
            tabsView.setBackgroundColor(0x00000000);
            tabsView.setElevation(0);
        } else if (md3Nav && dockedTabs) {
            if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled()) {
                tabsView.setBackground(tabsViewBackground);
            } else {
                tabsView.setBackgroundColor(0x00000000);
            }
            tabsView.setElevation(0);
        } else if (md3Nav) {
            final android.graphics.drawable.Drawable glassTabs = glassTabsBackground();
            if (glassTabs != null) {
                tabsView.setBackground(glassTabs);
                tabsView.setElevation(0);
            } else {
                tabsView.setBackground(Theme.createRoundRectDrawable(dp(32), getNavigationBarSurfaceColor()));
                tabsView.setElevation(dp(3));
            }
        } else {
            tabsView.setBackground(tabsViewBackground);
        }

        if (topTabs) {
            // Верхние вкладки — классика: плоская полоса цвета окна, без стекла и капсулы.
            tabsViewBackground = null;
            tabsView.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
            tabsView.setElevation(0);
        }

        BlurredBackgroundDrawableViewFactory iBlur3FactoryFade = new BlurredBackgroundDrawableViewFactory(iBlur3SourceColor);
        iBlur3FactoryFade.setSourceRootView(viewPositionWatcher, contentView);

        fadeView = new View(context);
        BlurredBackgroundWithFadeDrawable fadeDrawable = new BlurredBackgroundWithFadeDrawable(iBlur3FactoryFade.create(fadeView, null));
        fadeDrawable.setFadeHeight(dp(60), true);
        fadeView.setBackground(fadeDrawable);

        contentView.addView(fadeView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.BOTTOM));

        // exteraless MD3 mini player: a floating card above the tab bar. It listens
        // to media notifications itself; checkUi_miniPlayer() only positions it.
        miniPlayer = new app.exteraless.player.PlayerMiniView(context, this, resourceProvider);
        contentView.addView(miniPlayer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, app.exteraless.player.PlayerMiniView.HEIGHT_DP + 16, Gravity.BOTTOM));

        tabsViewWrapper = new FrameLayout(context);
        tabsViewWrapper.setOnClickListener(v -> {});
        // Solid strip under the system navigation buttons only; on Linki Glass the bar above it
        // must stay transparent or the opaque wrapper would hide the glass panel.
        tabsNavStrip = new View(context);
        tabsNavStrip.setBackgroundColor(getNavigationBarSurfaceColor());
        tabsNavStrip.setVisibility(View.GONE);
        tabsViewWrapper.addView(tabsNavStrip, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.BOTTOM));
        tabsViewWrapper.addView(tabsView, LayoutHelper.createFrame(topTabs || colorOsNav || !md3Nav || dockedTabs ? LayoutHelper.MATCH_PARENT : LayoutHelper.WRAP_CONTENT,
                topTabs ? MainTabsLayout.TOP_TABS_HEIGHT_DP
                        : colorOsNav ? 64 : md3Nav ? 64 : dockedTabs ? DialogsActivity.MAIN_TABS_HEIGHT : DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS,
                (topTabs ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL, 0, 0, 0,
                topTabs || colorOsNav || dockedTabs ? 0 : md3Nav ? 8 : 0));
        tabsViewWrapper.setClipToPadding(false);
        tabsViewWrapper.setClipChildren(topTabs);
        // Linkigram Legacy: hide the wrapper too, otherwise the empty container keeps
        // reserving the height of the bar at the bottom of the screen.
        if (app.nimarkogram.messenger.NimarkoConfig.classicUi) {
            tabsViewWrapper.setVisibility(View.GONE);
        }
        contentView.addView(tabsViewWrapper, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                topTabs ? Gravity.TOP : Gravity.BOTTOM));
        applyTabsWrapperBackground();

        updateLayoutWrapper = new UpdateLayoutWrapper(context);
        contentView.addView(updateLayoutWrapper, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

        updateLayout = ApplicationLoader.applicationLoaderInstance.takeUpdateLayout(getParentActivity(), updateLayoutWrapper);
        if (updateLayout != null) {
            updateLayout.updateAppUpdateViews(currentAccount, false);
        }

        updateLayout();
        checkUnreadCount(false);
        checkUi_tabsPosition();
        checkUi_fadeView();
        return contentView;
    }

    private void swapPagerStates(int first, int second) {
        FragmentState firstState = fragmentsArr.get(first);
        FragmentState secondState = fragmentsArr.get(second);
        fragmentsArr.remove(first);
        fragmentsArr.remove(second);
        if (firstState != null) fragmentsArr.put(second, firstState);
        if (secondState != null) fragmentsArr.put(first, secondState);
        if (initialFragmentPosition == first) initialFragmentPosition = second;
        else if (initialFragmentPosition == second) initialFragmentPosition = first;
    }

    private void checkUnreadCount(boolean animated) {
        if (tabsView == null) {
            return;
        }

        final int unreadCount = MessagesStorage.getInstance(currentAccount).getMainUnreadCount();
        if (unreadCount > 0) {
            final String unreadCountFmt = LocaleController.formatNumber(unreadCount, ',');
            tabs[INDEX_CHATS].setCounter(unreadCountFmt, false, animated);
        } else {
            tabs[INDEX_CHATS].setCounter(null, false, animated);
        }
    }

    public boolean openContactsSelector(View anchor) {
        if (getContext() == null || getParentActivity() == null) return false;
        final ItemOptions o = ItemOptions.makeOptions(this, anchor);
        o.add(R.drawable.msg_contact_add, getString(R.string.NewContact), () -> {
            new NewContactBottomSheet(this, getContext()).show();
        });
        o.add(R.drawable.msg_calls, getString(R.string.VoipChatRecentCalls), () -> {
            Bundle args = new Bundle();
            args.putBoolean("needFinishFragment", false);
            presentFragment(new CallLogActivity(args));
        });
        o.setBlur(true);
        o.translate(0, -dp(4));
        o.setGravity(Gravity.LEFT);
        final ShapeDrawable bg = Theme.createRoundRectDrawable(dp(28), getThemedColor(Theme.key_windowBackgroundWhite));
        bg.getPaint().setShadowLayer(dp(6), 0, dp(1), Theme.multAlpha(0xFF000000, 0.15f));
        o.setScrimViewBackground(bg);
        o.show();
        return true;
    }

    public boolean openCallsSelector(View anchor) {
        if (getContext() == null || getParentActivity() == null) return false;
        final ItemOptions o = ItemOptions.makeOptions(this, anchor);
        o.add(R.drawable.menu_call_create, getString(R.string.GroupCallCreate2), () -> CallLogActivity.openCreateCall(this));
        if (getUserConfig().showCallsTab) {
            o.add(R.drawable.msg_archive_hide, getString(R.string.HideCallTab), () -> {
                getUserConfig().setShowCallsTab(false);
                checkUi_callTabVisible(false, true);
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.callTabsVisibleToggled);
            });
        } else {
            o.add(R.drawable.menu_add_tab_24, getString(R.string.GroupCallShowInMainTabs), () -> {
                getUserConfig().setShowCallsTab(true);
                checkUi_callTabVisible(true, true);
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.callTabsVisibleToggled);
            });
        }
        o.setBlur(true);
        o.translate(0, -dp(4));
        final ShapeDrawable bg = Theme.createRoundRectDrawable(dp(28), getThemedColor(Theme.key_windowBackgroundWhite));
        bg.getPaint().setShadowLayer(dp(6), 0, dp(1), Theme.multAlpha(0xFF000000, 0.15f));
        o.setScrimViewBackground(bg);
        o.show();
        return true;
    }

    private Integer pendingFolderId;

    private boolean openFoldersSelector(View anchor) {
        if (getContext() == null || getParentActivity() == null) return false;
        final ArrayList<MessagesController.DialogFilter> filters = getMessagesController().getDialogFilters();
        if (filters == null || filters.size() <= 1) return false;

        final ItemOptions o = ItemOptions.makeOptions(this, anchor);
        for (int i = 0; i < filters.size(); i++) {
            final MessagesController.DialogFilter folder = filters.get(i);
            final ActionBarMenuSubItem folderItem = new ActionBarMenuSubItem(getParentActivity(), 2, false, false, getResourceProvider());
            folderItem.setPadding(dp(18), 0, dp(18), 0);
            CharSequence title = folder.isDefault() ? getString(R.string.FilterAllChats) : folder.name;
            title = Emoji.replaceEmoji(title, folderItem.getTextView().getPaint().getFontMetricsInt(), false);
            if (!folder.isDefault()) {
                title = MessageObject.replaceAnimatedEmoji(title, folder.entities, folderItem.getTextView().getPaint().getFontMetricsInt());
            }
            final int unreadCount = folder.isDefault()
                    ? MessagesStorage.getInstance(currentAccount).getMainUnreadCount()
                    : folder.unreadCount;
            if (unreadCount > 0) {
                final SpannableStringBuilder titleWithCounter = new SpannableStringBuilder(title);
                final int counterStart = titleWithCounter.length();
                titleWithCounter.append(String.valueOf(unreadCount));
                titleWithCounter.setSpan(
                        new FolderCounterSpan(unreadCount, hasUnmutedUnreadDialogs(folder)),
                        counterStart,
                        titleWithCounter.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                );
                title = titleWithCounter;
                folderItem.setContentDescription(
                        TextUtils.concat(
                                folder.isDefault() ? getString(R.string.FilterAllChats) : folder.name,
                                "\n",
                                LocaleController.formatPluralString("AccDescrUnreadCount", unreadCount)
                        )
                );
            }
            folderItem.setEmojiCacheType(folder.title_noanimate ? AnimatedEmojiDrawable.CACHE_TYPE_NOANIMATE_FOLDER : AnimatedEmojiDrawable.CACHE_TYPE_MESSAGES);
            final int color = getMessagesController().folderTags ? folder.color : -1;
            folderItem.setTextAndIcon(title, 0, new FolderDrawable(getContext(), R.drawable.msg_folders, color));
            folderItem.getTextView().setEmojiColor(getThemedColor(Theme.key_featuredStickers_addButton));
            folderItem.setMinimumWidth(160);
            folderItem.setOnClickListener(e -> {
                o.dismiss();
                openFolder(folder.id);
            });
            o.addView(folderItem, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
//        o.setBlur(true);
        o.translate(-dp(8), -dp(4));
        o.setMaxHeight(dp(400));
        final ShapeDrawable bg = Theme.createRoundRectDrawable(dp(28), getThemedColor(Theme.key_windowBackgroundWhite));
        bg.getPaint().setShadowLayer(dp(6), 0, dp(1), Theme.multAlpha(0xFF000000, 0.15f));
        o.setScrimViewBackground(bg);
        o.setGravity(Gravity.LEFT);
        o.show();

        return true;
    }

    private boolean hasUnmutedUnreadDialogs(MessagesController.DialogFilter folder) {
        final MessagesController messagesController = getMessagesController();
        final ArrayList<TLRPC.Dialog> dialogs = folder.isDefault()
                ? messagesController.getDialogs(0)
                : messagesController.getAllDialogs();
        for (int i = 0; i < dialogs.size(); i++) {
            final TLRPC.Dialog dialog = dialogs.get(i);
            if (!folder.isDefault()) {
                long dialogId = dialog.id;
                if (DialogObject.isEncryptedDialog(dialogId)) {
                    final TLRPC.EncryptedChat encryptedChat = messagesController.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
                    if (encryptedChat != null) {
                        dialogId = encryptedChat.user_id;
                    }
                }
                if (!folder.includesDialog(getAccountInstance(), dialogId, dialog)) {
                    continue;
                }
            }
            if ((messagesController.getDialogUnreadCount(dialog) > 0 || dialog.unread_mark)
                    && !messagesController.isDialogMuted(dialog.id, 0)) {
                return true;
            }
        }
        return false;
    }

    private class FolderCounterSpan extends ReplacementSpan {

        private static final float HEIGHT_DP = 17.333f;
        private final String count;
        private final boolean hasUnmutedUnreadDialogs;
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float counterWidth;

        FolderCounterSpan(int count, boolean hasUnmutedUnreadDialogs) {
            this.count = String.valueOf(count);
            this.hasUnmutedUnreadDialogs = hasUnmutedUnreadDialogs;
            textPaint.setTextSize(AndroidUtilities.dpf2(11));
            textPaint.setTypeface(AndroidUtilities.bold());
            counterWidth = Math.max(dp(HEIGHT_DP - 10), textPaint.measureText(this.count)) + dp(10);
        }

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
            return (int) Math.ceil(dp(5) + counterWidth);
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint) {
            final float left = x + dp(5);
            final float centerY = (top + bottom) / 2f + dp(1);
            final float halfHeight = dp(HEIGHT_DP) / 2f;
            backgroundPaint.setColor(getThemedColor(
                hasUnmutedUnreadDialogs ?
                    Theme.key_featuredStickers_addButton :
                    Theme.key_chats_tabUnreadUnactiveBackground
            ));
            textPaint.setColor(getThemedColor(Theme.key_actionBarDefault));
            AndroidUtilities.rectTmp.set(left, centerY - halfHeight, left + counterWidth, centerY + halfHeight);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, halfHeight, halfHeight, backgroundPaint);
            final Paint.FontMetrics fontMetrics = textPaint.getFontMetrics();
            final float baseline = centerY - (fontMetrics.ascent + fontMetrics.descent) / 2f;
            canvas.drawText(count, left + (counterWidth - textPaint.measureText(count)) / 2f, baseline, textPaint);
        }
    }

    private void openFolder(int folderId) {
        if (viewPager.getCurrentPosition() == chatsPosition() && dialogsActivity != null) {
            dialogsActivity.scrollToFolder(folderId);
        } else {
            if (dialogsActivity == null) {
                prepareDialogsActivity(null);
            }
            pendingFolderId = folderId;
            selectTab(chatsPosition(), true);
            viewPager.scrollToPosition(chatsPosition());
        }
    }

    public boolean openAccountSelector(View button) {
        final ArrayList<Integer> accountNumbers = new ArrayList<>();

        accountNumbers.clear();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                accountNumbers.add(a);
            }
        }
        Collections.sort(accountNumbers, (o1, o2) -> {
            long l1 = UserConfig.getInstance(o1).loginTime;
            long l2 = UserConfig.getInstance(o2).loginTime;
            if (l1 > l2) {
                return 1;
            } else if (l1 < l2) {
                return -1;
            }
            return 0;
        });

        ItemOptions o = ItemOptions.makeOptions(this, button);
        if (UserConfig.getActivatedAccountsCount() < UserConfig.MAX_ACCOUNT_COUNT) {
            o.add(R.drawable.msg_addbot, getString(R.string.AddAccount), () -> {
                int freeAccounts = 0;
                Integer availableAccount = null;
                for (int a = UserConfig.MAX_ACCOUNT_COUNT - 1; a >= 0; a--) {
                    if (!UserConfig.getInstance(a).isClientActivated()) {
                        freeAccounts++;
                        if (availableAccount == null) {
                            availableAccount = a;
                        }
                    }
                }
                if (!UserConfig.hasPremiumOnAccounts()) {
                    freeAccounts -= (UserConfig.MAX_ACCOUNT_COUNT - UserConfig.MAX_ACCOUNT_DEFAULT_COUNT);
                }
                if (freeAccounts > 0 && availableAccount != null) {
                    presentFragment(new LoginActivity(availableAccount));
                } else if (!UserConfig.hasPremiumOnAccounts()) {
                    showDialog(new LimitReachedBottomSheet(this, getContext(), TYPE_ACCOUNTS, currentAccount, null));
                }
            });
        }

        if (BuildConfig.DEBUG_PRIVATE_VERSION) {
            o.add(R.drawable.menu_download_round, "Dump Canvas", () -> AndroidUtilities.runOnUIThread(this::dumpCanvas, 1000));
        }

        if (accountNumbers.size() > 0) {
            if (o.getItemsCount() > 0) o.addGap();
            for (int acc : accountNumbers) {
                final int account = acc;
                final View btn = accountView(acc, currentAccount == acc);
                btn.setOnClickListener(v -> {
                    if (currentAccount == account) return;
                    o.dismiss();
                    if (LaunchActivity.instance != null) {
                        LaunchActivity.instance.switchToAccount(account, true);
                    }
                });
                o.addView(btn, LayoutHelper.createLinear(230, 48));
            }
        }

        o.setBlur(true);
        o.translate(0, -dp(4));
        final ShapeDrawable bg = Theme.createRoundRectDrawable(dp(28), getThemedColor(Theme.key_windowBackgroundWhite));
        bg.getPaint().setShadowLayer(dp(6), 0, dp(1), Theme.multAlpha(0xFF000000, 0.15f));
        o.setScrimViewBackground(bg);
        o.show();

        HintsController.Hint.AccountSwitchHint.doNotShowAgain();

        return true;
    }

    public LinearLayout accountView(int account, boolean selected) {
        final LinearLayout btn = new LinearLayout(getContext());
        btn.setOrientation(LinearLayout.HORIZONTAL);
        ThemeBind.selectorBackground(btn, Theme.createRadSelectorDrawable(getThemedColor(Theme.key_listSelector), 0, 0), null, ThemeBind.of(Theme.key_listSelector), getResourceProvider());

        final TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();

        final AvatarDrawable avatarDrawable = new AvatarDrawable();
        avatarDrawable.setInfo(user);

        final FrameLayout avatarContainer = new FrameLayout(getContext()) {
            private final Paint selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override
            protected void dispatchDraw(@NonNull Canvas canvas) {
                if (selected) {
                    selectedPaint.setStyle(Paint.Style.STROKE);
                    selectedPaint.setStrokeWidth(dp(1.33f));
                    selectedPaint.setColor(getThemedColor(Theme.key_featuredStickers_addButton));
                    canvas.drawCircle(getWidth() / 2.0f, getHeight() / 2.0f, dp(16), selectedPaint);
                }
                super.dispatchDraw(canvas);
            }
        };
        btn.addView(avatarContainer, LayoutHelper.createLinear(34, 34, Gravity.CENTER_VERTICAL, 12, 0, 0, 0));

        final BackupImageView avatarView = new BackupImageView(getContext());
        if (selected) {
            avatarView.setScaleX(0.833f);
            avatarView.setScaleY(0.833f);
        }
        avatarView.setRoundRadius(dp(16));
        avatarView.getImageReceiver().setCurrentAccount(account);
        avatarView.setForUserOrChat(user, avatarDrawable);
        avatarContainer.addView(avatarView, LayoutHelper.createLinear(32, 32, Gravity.CENTER, 1, 1, 1, 1));

        final TextView textView = new TextView(getContext());
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        ThemeBind.textColor(textView, Theme.key_dialogTextBlack, getResourceProvider());
        textView.setText(UserObject.getUserName(user));
        textView.setMaxLines(2);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        btn.addView(textView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 13, 0, 14, 0));

        return btn;
    }

    @Override
    protected void onViewPagerScrollEnd() {
        syncActiveTabsController(true);
        if (tabsView != null) {
            setGestureSelectedOverride(0, false);
            selectTab(viewPager.getCurrentPosition(), true);
        }
        blur3_invalidateBlur();

        if (viewPager != null) {
            final int currentPosition = viewPager.getCurrentPosition();
            if (currentPosition != POSITION_CALLS && dropCallsFragmentAfterPageScroll) {
                dropFragmentAtPosition(POSITION_CALLS);
                dropCallsFragmentAfterPageScroll = false;
            }
            if (pendingFolderId != null && currentPosition == chatsPosition() && dialogsActivity != null) {
                dialogsActivity.scrollToFolder(pendingFolderId);
                pendingFolderId = null;
            }
        }

    }

    @Override
    protected void onViewPagerTabAnimationUpdate(boolean manual) {
        final boolean isDragByGesture = !manual;
        syncActiveTabsController(true);

        if (tabsView != null) {
            final float position = viewPager.getPositionAnimated();
            if (isDragByGesture) {
                selectTab(Math.round(position), true);
            }
            setGestureSelectedOverride(position, isDragByGesture);
        }

        checkUi_fadeView();
        blur3_invalidateBlur();
        contentView.invalidate();
    }


    @Override
    protected int getFragmentsCount() {
        return TABS_COUNT;
    }

    @Override
    protected int getStartPosition() {
        return chatsPosition();
    }

    private DialogsActivity dialogsActivity;

    @Override
    public boolean onBackPressed(boolean invoked) {
        final boolean result = super.onBackPressed(invoked);
        if (result) {
            final int startPosition = getStartPosition();
            if (viewPager.getCurrentPosition() != startPosition) {
                if (invoked) {
                    viewPager.scrollToPosition(startPosition);
                }
                return false;
            }
        }
        return result;
    }

    public DialogsActivity prepareDialogsActivity(Bundle bundle) {
        if (bundle == null) {
            bundle = new Bundle();
        }

        // In the classic layout the bottom tab bar is not shown, so the chats list must
        // not reserve space for it and must render the "three lines" menu in its header
        // instead -- that is how navigation worked before the tab bar existed.
        bundle.putBoolean("hasMainTabs", !app.nimarkogram.messenger.NimarkoConfig.classicUi);
        dialogsActivity = new DialogsActivity(bundle);
        dialogsActivity.setMainTabsActivityController(createTabsController(dialogsActivity));
        putFragmentAtPosition(chatsPosition(), dialogsActivity);
        return dialogsActivity;
    }

    @Override
    protected BaseFragment createBaseFragmentAt(int position) {
        if (position == POSITION_CONTACTS) {
            Bundle args = new Bundle();
            args.putBoolean("needPhonebook", true);
            args.putBoolean("needFinishFragment", false);
            args.putBoolean("hasMainTabs", true);
            ContactsActivity contactsActivity = new ContactsActivity(args);
            contactsActivity.setMainTabsActivityController(createTabsController(contactsActivity));
            return contactsActivity;
        } else if (position == POSITION_CHANNELS) {
            // «Каналы» — тот же список чатов, но только каналы (без групп и чатов).
            Bundle args = new Bundle();
            args.putBoolean("hasMainTabs", true);
            args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_CHANNELS_ONLY);
            DialogsActivity channelsActivity = new DialogsActivity(args);
            channelsActivity.setMainTabsActivityController(createTabsController(channelsActivity));
            return channelsActivity;
        } else if (position == POSITION_CALLS) {
            Bundle args = new Bundle();
            args.putBoolean("needFinishFragment", false);
            args.putBoolean("hasMainTabs", true);
            CallLogActivity callLogActivity = new CallLogActivity(args);
            callLogActivity.setMainTabsActivityController(createTabsController(callLogActivity));
            return callLogActivity;
        } else if (position == POSITION_CHATS) {
            Bundle args = new Bundle();
            args.putBoolean("hasMainTabs", true);
            dialogsActivity = new DialogsActivity(args);
            dialogsActivity.setMainTabsActivityController(createTabsController(dialogsActivity));
            return dialogsActivity;
        }
        return null;
    }

    /** [NEWS-PREVIEW] A tab (News) hides the tab bar while its preview stands over the blurred screen. */
    public void setTabsVisibleByTab(boolean visible) {
        tabsPreviewVisible = visible;
        updateTopTabsVisibility(true);
    }

    public DialogsActivity getDialogsActivity() {
        return dialogsActivity;
    }

    /* */

    public GlassTabView[] tabs;

    /**
     * Прокрутка списка внутри вкладки: полоса верхних вкладок уезжает под шапку
     * при движении вниз и возвращается при движении вверх. Небольшой порог
     * отсекает дребезг касания, чтобы панель не мигала.
     */
    public void onTopTabsScrolled(int dy) {
        if (!MainTabsLayout.isTopTabs() || dy == 0 || !topTabsVisibleFlag || !tabsPreviewVisible) {
            return;
        }
        topTabsScrollAccum += dy;
        if (!topTabsHiddenByScroll) {
            if (topTabsScrollAccum > dp(8)) {
                topTabsHiddenByScroll = true;
                topTabsScrollAccum = 0;
                updateTopTabsVisibility(true);
            } else if (topTabsScrollAccum < 0) {
                topTabsScrollAccum = 0;
            }
        } else if (topTabsScrollAccum < -dp(4)) {
            topTabsHiddenByScroll = false;
            topTabsScrollAccum = 0;
            updateTopTabsVisibility(true);
        } else if (topTabsScrollAccum > 0) {
            topTabsScrollAccum = 0;
        }
    }

    /** Истории над вкладками: полоса встаёт сразу под ними, пока они видны. */
    public void setTopTabsStoriesOffset(int offsetPx) {
        if (!MainTabsLayout.isTopTabs()) {
            return;
        }
        if (topTabsStoriesOffset == offsetPx) {
            return;
        }
        topTabsStoriesOffset = offsetPx;
        if (tabsViewWrapper != null) {
            // Сдвиг трансляцией, а не отступами: при прокрутке это каждый кадр,
            // и пересборка разметки здесь ни к чему.
            tabsViewWrapper.setTranslationY(offsetPx);
        }
    }

    public void selectTab(int position, boolean animated) {
        for (int a = 0; a < tabs.length; a++) {
            GlassTabView tab = tabs[a];
            tab.setSelected(indexToPosition(a) == position, animated);
        }
        if (tabsView != null) {
            tabsView.setSelectorToSelectedTab(animated);
        }
    }

    public void setGestureSelectedOverride(float animatedPosition, boolean allow) {
        for (int index = 0; index < tabs.length; index++) {
            final int position = indexToPosition(index);
            final float visibility = Math.max(0, 1f - Math.abs(position - animatedPosition));
            tabs[index].setGestureSelectedOverride(visibility, allow);
        }
        tabsView.setSelectorFollowsPager(allow);
        if (allow) {
            final int fromPosition = (int) Math.floor(animatedPosition);
            final int toPosition = (int) Math.ceil(animatedPosition);
            View from = null;
            View to = null;
            for (int index = 0; index < tabs.length; index++) {
                if (!tabsView.isViewVisible(tabs[index])) {
                    continue;
                }
                final int position = indexToPosition(index);
                if (position == fromPosition) from = tabs[index];
                if (position == toPosition) to = tabs[index];
            }
            tabsView.setSelectorBetween(from != null ? from : to,
                    to != null ? to : from, animatedPosition - fromPosition);
        }
        tabsView.invalidate();
    }


    /* * */

    public interface TabFragmentDelegate {
        default boolean canParentTabsSlide(MotionEvent ev, boolean forward) {
            return false;
        }

        default void onParentScrollToTop() {

        }

        /** Called when the page becomes the one the parent tabs show (News keeps its place then). */
        default void onParentTabAppear() {

        }

        /** Theme key of the page's own background, used by the tab bar's glass. */
        default int getTabGlassBackgroundKey() {
            return Theme.key_windowBackgroundGray;
        }

        default GlassSourceRenderNode getGlassSource() {
            return null;
        }

        default GlassSourceRenderNode getFrostedGlassSource() {
            return null;
        }

        default IBlur3Capture getTabGlassCapture() {
            return null;
        }
    }

    @Override
    protected boolean canScrollForward(MotionEvent ev) {
        return canScrollInternal(ev, true);
    }

    @Override
    protected boolean canScrollBackward(MotionEvent ev) {
        return canScrollInternal(ev, false);
    }

    private boolean canScrollInternal(MotionEvent ev, boolean forward) {
        final BaseFragment fragment = getCurrentVisibleFragment();
        if (fragment instanceof TabFragmentDelegate) {
            final TabFragmentDelegate delegate = (TabFragmentDelegate) fragment;
            return delegate.canParentTabsSlide(ev, forward);

        }

        return false;
    }


    /* * */

    private int navigationBarHeight;
    private int insetLeft;
    private int insetRight;

    /**
     * Верхние вкладки: пейджер занимает весь экран, шапка вкладки сама уходит под
     * статус-бар, а полоса вкладок рисуется отдельным слоем ровно под этой шапкой.
     */
    @NonNull
    private WindowInsetsCompat applyTopTabsInsets(@NonNull View v, @NonNull WindowInsetsCompat insets, @NonNull Insets systemInsets) {
        updateLayoutWrapper.setPadding(0, 0, 0, navigationBarHeight);

        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) viewPager.getLayoutParams();
        if (lp.topMargin != 0 || lp.leftMargin != systemInsets.left || lp.rightMargin != systemInsets.right || lp.bottomMargin != 0) {
            lp.topMargin = 0;
            lp.leftMargin = systemInsets.left;
            lp.rightMargin = systemInsets.right;
            lp.bottomMargin = 0;
            viewPager.setLayoutParams(lp);
        }

        insetTop = systemInsets.top;
        // Полоса встаёт под шапкой: статус-бар + высота ActionBar. Истории, если они
        // есть, опускают её отдельной трансляцией в setTopTabsStoriesOffset().
        final int tabsTop = systemInsets.top + ActionBar.getCurrentActionBarHeight();
        ViewGroup.MarginLayoutParams wrapperLp = (ViewGroup.MarginLayoutParams) tabsViewWrapper.getLayoutParams();
        if (wrapperLp.topMargin != tabsTop || wrapperLp.bottomMargin != 0) {
            wrapperLp.topMargin = tabsTop;
            wrapperLp.bottomMargin = 0;
            tabsViewWrapper.setLayoutParams(wrapperLp);
        }
        tabsViewWrapper.setPadding(systemInsets.left, 0, systemInsets.right, 0);
        setTabsNavStripHeight(0);

        ViewGroup.LayoutParams tabsParams = tabsView.getLayoutParams();
        final int tabsHeight = dp(MainTabsLayout.TOP_TABS_HEIGHT_DP);
        if (tabsParams.height != tabsHeight) {
            tabsParams.height = tabsHeight;
            tabsView.setLayoutParams(tabsParams);
        }
        tabsView.setPadding(0, 0, 0, 0);
        applyTabsWrapperBackground();

        if (fadeView != null) {
            ViewGroup.MarginLayoutParams fadeLp = (ViewGroup.MarginLayoutParams) fadeView.getLayoutParams();
            if (fadeLp.height != 0) {
                fadeLp.height = 0;
                fadeView.setLayoutParams(fadeLp);
            }
        }

        checkUi_tabsPosition();
        checkUi_fadeView();

        // Фрагментам отдаём полные инсеты: шапка снова занимает статус-бар,
        // а контент вкладки отступает под полосу вкладок сам (42dp).
        return super.onApplyWindowInsets(v, insets);
    }

    @NonNull
    @Override
    protected WindowInsetsCompat onApplyWindowInsets(@NonNull View v, @NonNull WindowInsetsCompat insets) {
        final Insets systemInsets = AndroidUtilities.getDefaultWindowInsets(insets, false);

        insetLeft = systemInsets.left;
        insetRight = systemInsets.right;

        navigationBarHeight = systemInsets.bottom;
        if (MainTabsLayout.isTopTabs()) {
            return applyTopTabsInsets(v, insets, systemInsets);
        }
        final boolean isUpdateLayoutVisible = updateLayoutWrapper.isUpdateLayoutVisible();
        final int updateLayoutHeight = isUpdateLayoutVisible ? dp(UpdateLayoutWrapper.HEIGHT) : 0;
        updateLayoutWrapper.setPadding(0, 0, 0, navigationBarHeight);

        ViewGroup.MarginLayoutParams lp;
        {
            final int navigationStyleHeight = app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled() || app.nimarkogram.messenger.appearance.Material3Theme.isEnabled()
                    ? 64 : app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle() ? 72
                    : DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS;
            final int height = navigationBarHeight + updateLayoutHeight + dp(navigationStyleHeight);
            lp = (ViewGroup.MarginLayoutParams) fadeView.getLayoutParams();
            if (lp.height != height) {
                lp.height = height;
                fadeView.setLayoutParams(lp);
            }
        }
        {
            int bottomMargin = isUpdateLayoutVisible ? (navigationBarHeight + updateLayoutHeight) : 0;
            if (tabletLayout && MainTabsLayout.isBottomNavigationVisible()) {
                int tabsHeight = app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled() || app.nimarkogram.messenger.appearance.Material3Theme.isEnabled()
                        ? dp(64) : dp(DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS);
                bottomMargin = Math.max(bottomMargin, navigationBarHeight + tabsHeight);
            }
            lp = (ViewGroup.MarginLayoutParams) viewPager.getLayoutParams();
            if (lp.bottomMargin != bottomMargin || lp.leftMargin != systemInsets.left || lp.rightMargin != systemInsets.right) {
                lp.leftMargin = systemInsets.left;
                lp.rightMargin = systemInsets.right;
                lp.bottomMargin = bottomMargin;
                viewPager.setLayoutParams(lp);
            }
        }

        final boolean materialNavigation = app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle();
        tabsViewWrapper.setPadding(systemInsets.left, 0, systemInsets.right, navigationBarHeight);
        setTabsNavStripHeight(navigationBarHeight);
        if (materialNavigation) {
            ViewGroup.LayoutParams tabsParams = tabsView.getLayoutParams();
            final boolean colorOs = app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled();
            final boolean material3 = app.nimarkogram.messenger.appearance.Material3Theme.isEnabled();
            final boolean fullWidthDock = colorOs || material3;
            int height = dp(64);
            if (tabsParams.height != height) { tabsParams.height = height; tabsView.setLayoutParams(tabsParams); }
            boolean youDocked = tabsDocked && app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled();
            tabsView.setPadding(dp(fullWidthDock || youDocked ? 0 : 8), dp(fullWidthDock || youDocked ? 0 : 8), dp(fullWidthDock || youDocked ? 0 : 8), dp(fullWidthDock || youDocked ? 0 : 8));
            if (fullWidthDock) {
                tabsView.setBackgroundColor(0x00000000);
                tabsView.setElevation(0);
                applyTabsWrapperBackground();
            } else if (youDocked) {
                if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled()
                        && tabsViewBackground != null) {
                    tabsView.setBackground(tabsViewBackground);
                } else {
                    tabsView.setBackgroundColor(0x00000000);
                }
                tabsView.setElevation(0);
                applyTabsWrapperBackground();
            } else {
                final android.graphics.drawable.Drawable glassTabs = glassTabsBackground();
                if (glassTabs != null) {
                    tabsView.setBackground(glassTabs);
                    tabsView.setElevation(0);
                } else {
                    tabsView.setBackground(Theme.createRoundRectDrawable(dp(32), getNavigationBarSurfaceColor()));
                    tabsView.setElevation(dp(3));
                }
                applyTabsWrapperBackground();
            }
        }

        final WindowInsetsCompat consumed = isUpdateLayoutVisible ?
            insets.inset(0, 0, 0, navigationBarHeight) : insets;

        checkUi_tabsPosition();
        checkUi_fadeView();

        return super.onApplyWindowInsets(v, consumed);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.notificationsCountUpdated || id == NotificationCenter.updateInterfaces) {
            checkUnreadCount(fragmentView != null && fragmentView.isAttachedToWindow());
        } else if (id == NotificationCenter.appUpdateLoading) {
            if (updateLayout != null) {
                updateLayout.updateFileProgress(null);
                updateLayout.updateAppUpdateViews(currentAccount, true);
            }
        } else if (id == NotificationCenter.fileLoaded) {
            String path = (String) args[0];
            if (SharedConfig.isAppUpdateAvailable()) {
                String name = FileLoader.getAttachFileName(SharedConfig.pendingAppUpdate.document);
                if (name.equals(path) && updateLayout != null) {
                    updateLayout.updateAppUpdateViews(currentAccount, true);
                }
            }
        } else if (id == NotificationCenter.fileLoadFailed) {
            String path = (String) args[0];
            if (SharedConfig.isAppUpdateAvailable()) {
                String name = FileLoader.getAttachFileName(SharedConfig.pendingAppUpdate.document);
                if (name.equals(path) && updateLayout != null) {
                    updateLayout.updateAppUpdateViews(currentAccount, true);
                }
            }
        } else if (id == NotificationCenter.fileLoadProgressChanged) {
            if (updateLayout != null) {
                updateLayout.updateFileProgress(args);
            }
        } else if (id == NotificationCenter.appUpdateAvailable) {
            if (updateLayout != null && LaunchActivity.instance != null) {
                updateLayout.updateAppUpdateViews(currentAccount, LaunchActivity.instance.getMainFragmentsStackSize() == 1);
            }
        } else if (id == NotificationCenter.needSetDayNightTheme) {
            clearAllHiddenFragments();
        } else if (id == NotificationCenter.callTabsVisibleToggled) {
            // Вкладка звонков в LinkiGram Legacy показывается всегда.
            checkUi_callTabVisible(true, true);
        } else if (id == NotificationCenter.cgTabsUpdated) {
            refreshTabsLiquidGlass();
            if (tabsViewWrapper != null && updateLayoutWrapper != null) {
                checkUi_tabsPosition();
                checkUi_fadeView();
                androidx.core.view.ViewCompat.requestApplyInsets(contentView);
            }
        } else if (id == NotificationCenter.contactsPermissionBadgeCheck) {
            checkContactsTabBadge();
        }
    }

    private NotificationCenter.ObserversGroup observersGroup;

    @Override
    public boolean onFragmentCreate() {
        observersGroup = NotificationCenter.getInstance(currentAccount)
            .createObserversGroup(this)
            .add(NotificationCenter.fileLoaded)
            .add(NotificationCenter.fileLoadProgressChanged)
            .add(NotificationCenter.fileLoadFailed)
            .add(NotificationCenter.notificationsCountUpdated)
            .add(NotificationCenter.updateInterfaces)
            .add(NotificationCenter.callTabsVisibleToggled)
            .add(NotificationCenter.mainUserInfoChanged)
            .add(NotificationCenter.contactsPermissionBadgeCheck)
            .addGlobal(NotificationCenter.appUpdateAvailable)
            .addGlobal(NotificationCenter.appUpdateLoading)
            .addGlobal(NotificationCenter.cgTabsUpdated)
            .addGlobal(NotificationCenter.needSetDayNightTheme);

        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        Bulletin.removeDelegate(this);
        Bulletin.removeDelegate(contentView);

        if (observersGroup != null) {
            observersGroup.removeAllObservers();
            observersGroup = null;
        }

        super.onFragmentDestroy();
    }

    @Override
    public void onFactorChanged(int id, float factor, float fraction, FactorAnimator callee) {
        if (id == ANIMATOR_ID_TABS_VISIBLE) {
            checkUi_tabsPosition();
            checkUi_fadeView();
        }
    }

    private void checkUi_fadeView() {
        if (viewPager == null || fadeView == null) {
            return;
        }

        final float animatedPosition = viewPager.getPositionAnimated();
        float alpha = animatorTabsVisible.getFloatValue();
        if (MainTabsLayout.isTopTabs()) {
            alpha = 0f;
        }
        if (tabletLayout || MainTabsLayout.isBottomNavigationHidden()) {
            alpha = 0.0f;
        }

        fadeView.setAlpha(alpha);
        fadeView.setTranslationY(0);
        fadeView.setVisibility(alpha > 0 ? View.VISIBLE : View.GONE);
    }

    private void checkUi_tabsPosition() {
        if (tabsView == null || tabsViewWrapper == null) {
            return;
        }
        checkUi_miniPlayer();
        if (MainTabsLayout.isTopTabs()) {
            // Верхние вкладки уезжают вверх и прячутся за краем своего контейнера,
            // пока список прокручивают вниз, и возвращаются при движении вверх.
            // Контейнер неподвижен и обрезает полосу по верхней границе, поэтому
            // она не наползает на шапку и не просвечивает историями и списком.
            final float factor = animatorTabsVisible.getFloatValue();
            final boolean shown = factor > 0.001f;
            tabsView.setTranslationY(-dp(MainTabsLayout.TOP_TABS_HEIGHT_DP) * (1f - factor));
            tabsView.setClickable(factor > 0.99f);
            tabsView.setEnabled(factor > 0.99f);
            tabsView.setAlpha(1f);
            tabsView.setVisibility(View.VISIBLE);
            tabsViewWrapper.setTranslationY(topTabsStoriesOffset);
            tabsViewWrapper.setAlpha(1f);
            tabsViewWrapper.setVisibility(shown ? View.VISIBLE : View.GONE);
            tabsViewWrapper.setClickable(shown);
            return;
        }
        final boolean isUpdateLayoutVisible = updateLayoutWrapper.isUpdateLayoutVisible();
        final int updateLayoutHeight = isUpdateLayoutVisible ? dp(UpdateLayoutWrapper.HEIGHT) : 0;
        final int normalY = -(updateLayoutHeight);
        final int hiddenY = normalY + dp(40);

        final boolean bottomNavVisible = MainTabsLayout.isBottomNavigationVisible();
        final float factor = bottomNavVisible ? animatorTabsVisible.getFloatValue() : 0f;
        final float scale = lerp(0.85f, 1f, factor);

        tabsViewWrapper.setTranslationY(lerp(hiddenY, normalY, factor));
        tabsView.setClickable(factor > 0.99f);
        tabsView.setEnabled(factor > 0.99f);
        tabsView.setAlpha(factor);
        tabsView.setVisibility(factor > 0 ? View.VISIBLE : View.GONE);
        tabsViewWrapper.setVisibility(bottomNavVisible ? View.VISIBLE : View.GONE);
    }

    private void checkUi_miniPlayer() {
        if (miniPlayer == null || updateLayoutWrapper == null) {
            return;
        }
        final boolean isUpdateLayoutVisible = updateLayoutWrapper.isUpdateLayoutVisible();
        final int updateLayoutHeight = isUpdateLayoutVisible ? dp(UpdateLayoutWrapper.HEIGHT) : 0;
        final int tabsHeight = MainTabsLayout.isTopTabs() || !MainTabsLayout.isBottomNavigationVisible() ? 0
                : app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled() || app.nimarkogram.messenger.appearance.Material3Theme.isEnabled() ? dp(64)
                : app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle() ? dp(72)
                : dp(MainTabsLayout.isBottomNavigationFloating()
                        ? DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS : DialogsActivity.MAIN_TABS_HEIGHT);
        final float factor = MainTabsLayout.isTopTabs() ? 1f : animatorTabsVisible.getFloatValue();
        miniPlayer.setHostPosition(-(navigationBarHeight + updateLayoutHeight + tabsHeight), factor);
    }

    private void checkUi_callTabVisible(boolean callTabsVisible, boolean animated) {
        // В LinkiGram Legacy видимость вкладок задаётся настройками панели,
        // а не флагом showCallsTab у аккаунта.
        applyTabsVisibility(animated);
    }

    /** Третья вкладка: «Каналы» либо кнопка X-CFG (обход). */
    private void applyTabsConfig(Context context) {
        if (tabs == null || tabs.length <= INDEX_CHANNELS) {
            return;
        }
        final boolean xcfg = app.nimarkogram.messenger.NimarkoConfig.mainTabsThirdXcfg;
        final GlassTabView third = tabs[INDEX_CHANNELS];
        if (!xcfg) {
            return;
        }
        third.setText("X-CFG");
        third.setTabIcon(app.nimarkogram.messenger.xcfg.XcfgController.tabIcon(context));
        third.setOnClickListener(v -> {
            if (viewPager.isManualScrolling() || viewPager.isTouch()) {
                return;
            }
            app.nimarkogram.messenger.xcfg.XcfgController.openMain(currentAccount);
        });
        third.setOnLongClickListener(null);
    }

    /** Видимость вкладок: чаты всегда, остальные — по настройкам панели. */
    private void applyTabsVisibility(boolean animated) {
        if (tabsView == null || tabs == null || tabs.length < TABS_COUNT) {
            return;
        }
        tabsView.setViewVisible(tabs[INDEX_CHATS], true, animated);
        tabsView.setViewVisible(tabs[INDEX_CONTACTS],
                app.nimarkogram.messenger.NimarkoConfig.mainTabsShowContacts, animated);
        tabsView.setViewVisible(tabs[INDEX_CHANNELS],
                app.nimarkogram.messenger.NimarkoConfig.mainTabsThirdXcfg
                        || app.nimarkogram.messenger.NimarkoConfig.mainTabsShowChannels, animated);
        tabsView.setViewVisible(tabs[INDEX_CALLS],
                app.nimarkogram.messenger.NimarkoConfig.mainTabsShowCalls, animated);
    }

    @Override
    public ArrayList<ThemeDescription> getThemeDescriptions() {
        ArrayList<ThemeDescription> themeDescriptions = super.getThemeDescriptions();

        ThemeDescription.ThemeDescriptionDelegate cellDelegate = this::blur3_updateColors;

        return themeDescriptions;
    }

    /* * */

    private MainTabsActivityController createTabsController(BaseFragment owner) {
        MainTabsActivityControllerImpl controller = new MainTabsActivityControllerImpl();
        tabsControllers.put(owner, controller);
        return controller;
    }

    private void syncActiveTabsController(boolean animated) {
        MainTabsActivityControllerImpl controller = tabsControllers.get(getCurrentVisibleFragment());
        if (controller == activeTabsController) {
            return;
        }
        activeTabsController = controller;
        topTabsVisibleFlag = controller == null || controller.visible;
        setTopTabsStoriesOffset(controller == null ? 0 : controller.storiesOffset);
        restoreTopTabsAfterScroll(animated);
    }

    private void restoreTopTabsAfterScroll(boolean animated) {
        topTabsHiddenByScroll = false;
        topTabsScrollAccum = 0;
        updateTopTabsVisibility(animated);
    }

    private class MainTabsActivityControllerImpl implements MainTabsActivityController {
        private boolean visible = true;
        private int storiesOffset;

        private boolean isActive() {
            syncActiveTabsController(true);
            return activeTabsController == this;
        }

        @Override
        public void setTabsVisible(boolean visible) {
            this.visible = visible;
            if (!isActive()) {
                return;
            }
            if (visible && !topTabsVisibleFlag && MainTabsLayout.isTopTabs()) {
                // Поиск/переход закрылись — полоса снова нужна на месте.
                topTabsHiddenByScroll = false;
                topTabsScrollAccum = 0;
            }
            topTabsVisibleFlag = visible;
            updateTopTabsVisibility(true);
        }

        @Override
        public void onTopTabsScrolled(int dy) {
            if (isActive()) {
                MainTabsActivity.this.onTopTabsScrolled(dy);
            }
        }

        @Override
        public void onTopTabsReachedStart() {
            if (isActive()) {
                restoreTopTabsAfterScroll(true);
            }
        }

        @Override
        public void setTopTabsStoriesOffset(int offsetPx) {
            storiesOffset = offsetPx;
            if (isActive()) {
                MainTabsActivity.this.setTopTabsStoriesOffset(offsetPx);
            }
        }
    }

    private void updateTopTabsVisibility(boolean animated) {
        animatorTabsVisible.setValue(topTabsVisibleFlag && tabsPreviewVisible && !topTabsHiddenByScroll, animated);
    }


    /* Slide */

    @Override
    public boolean canBeginSlide() {
        final BaseFragment fragment = getCurrentVisibleFragment();
        return fragment != null && fragment.canBeginSlide();
    }

    @Override
    public void onBeginSlide() {
        super.onBeginSlide();
        final BaseFragment fragment = getCurrentVisibleFragment();
        if (fragment != null) {
            fragment.onBeginSlide();
        }
    }

    @Override
    public void onSlideProgress(boolean isOpen, float progress) {
        final BaseFragment fragment = getCurrentVisibleFragment();
        if (fragment != null) {
            fragment.onSlideProgress(isOpen, progress);
        }
    }

    @Override
    public Animator getCustomSlideTransition(boolean topFragment, boolean backAnimation, float distanceToMove) {
        final BaseFragment fragment = getCurrentVisibleFragment();
        return fragment != null ? fragment.getCustomSlideTransition(topFragment, backAnimation, distanceToMove) : null;
    }

    @Override
    public void prepareFragmentToSlide(boolean topFragment, boolean beginSlide) {
        final BaseFragment fragment = getCurrentVisibleFragment();
        if (fragment != null) {
            fragment.prepareFragmentToSlide(topFragment, beginSlide);
        }
    }


    private HintView2 accountSwitchHint;
    private boolean accountSwitchHintShown;

    private void showAccountChangeHint() {
        // Профильной вкладки больше нет — подсказка о смене аккаунта не нужна.
        accountSwitchHintShown = true;
    }

    /* * */

    private final @NonNull GlassSourceColor iBlur3SourceColor;
    private final @Nullable GlassSourceRenderNode iBlur3SourceTabGlass;
    private final @Nullable GlassSourceRenderNode iBlur3SourceTabFrosted;

    /** The one the tabs draw now; null with the blur off, they are on the color then. */
    @Nullable
    private GlassSourceRenderNode getActiveTabSource() {
        final GlassSettings settings = GlassEngine.getCurrentGlassSettings();
        if (!settings.isBlurEnabled) {
            return null;
        }
        return settings.isLiquidGlassEnabled && Build.VERSION.SDK_INT >= 33 ? iBlur3SourceTabGlass : iBlur3SourceTabFrosted;
    }

    private final RectF fragmentPosition = new RectF();
    private final RectF tabsCapturePosition = new RectF();
    private final Runnable onFragmentGlassCaptured = this::blur3_onFragmentGlassCaptured;

    private void blur3_onFragmentGlassCaptured() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && iBlur3SourceTabGlass != null) {
            iBlur3SourceTabGlass.invalidateRenderer();
            iBlur3SourceTabFrosted.invalidateRenderer();
            blur3_invalidateBlur();
        }
    }

    /** The tabs go to the capture of the page under them: the full width, the place of the shown tabs whatever they do. */
    private void blur3_updateFragmentsGlass() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || iBlur3SourceTabGlass == null || contentView == null) {
            return;
        }

        final int updateLayoutHeight = updateLayoutWrapper != null && updateLayoutWrapper.isUpdateLayoutVisible() ? dp(UpdateLayoutWrapper.HEIGHT) : 0;
        // The capture follows the bar that is actually shown: the floating pill has its margin,
        // a docked bar sits right on the navigation strip and is taller than the pill.
        final int barMargin = tabsDocked ? 0 : dp(DialogsActivity.MAIN_TABS_MARGIN);
        final int barHeight = tabsDocked && tabsView != null && tabsView.getHeight() > 0
                ? tabsView.getHeight() : dp(DialogsActivity.MAIN_TABS_HEIGHT);
        final int bottom = contentView.getHeight() - navigationBarHeight - updateLayoutHeight - barMargin;
        final int top = bottom - barHeight;

        for (int a = 0, N = fragmentsArr.size(); a < N; a++) {
            final BaseFragment fragment = fragmentsArr.valueAt(a).fragment;
            final View view = fragment.fragmentView;
            if (view == null || view.getWidth() <= 0 || !(fragment instanceof TabFragmentDelegate)) {
                continue;
            }
            if (top >= view.getHeight()) {
                fragment.setParentGlass(null, null);
            } else {
                tabsCapturePosition.set(0, top - dp(1), view.getWidth(), bottom + dp(1));
                fragment.setParentGlass(tabsCapturePosition, onFragmentGlassCaptured);
            }
        }
    }

    private void blur3_invalidateBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || iBlur3SourceTabGlass == null || fragmentView == null) {
            return;
        }

        final int width = fragmentView.getMeasuredWidth();
        final int height = fragmentView.getMeasuredHeight();

        blur3_updateFragmentsGlass();
        final GlassSourceRenderNode source = getActiveTabSource();
        if (source != null) {
            source.setSize(width, height);
            source.updateDisplayListIfNeeded();
        }
    }

    private void blur3_updateFadeColors() {
        iBlur3SourceColor.setColor(getEstBackgroundColor());
        if (fadeView != null) {
            fadeView.invalidate();
        }
    }

    private void refreshTabsLiquidGlass() {
        if (tabsView == null || contentView == null) {
            return;
        }
        if (MainTabsLayout.isTopTabs()) {
            tabsViewBackground = null;
            if (tabsView != null) {
                tabsView.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
                tabsView.setElevation(0);
                tabsView.invalidate();
            }
            applyTabsWrapperBackground();
            return;
        }
        boolean enabled = useGlassTabs();
        if (enabled == tabsLiquidGlassEnabled) {
            return;
        }
        tabsLiquidGlassEnabled = enabled;
        BlurredBackgroundDrawableViewFactory factory = new BlurredBackgroundDrawableViewFactory(
                iBlur3SourceTabGlass != null ? iBlur3SourceTabGlass : iBlur3SourceColor,
                iBlur3SourceTabFrosted != null ? iBlur3SourceTabFrosted : iBlur3SourceColor,
                iBlur3SourceColor);
        factory.setSourceRootView(new ViewPositionWatcher(contentView), contentView);
        factory.setLiquidGlassEffectAllowed(enabled);
        tabsViewBackground = factory.create(tabsView, BlurredBackgroundProviderImpl.mainTabs(resourceProvider));
        tabsViewBackground.setThickness(dp(16));
        tabsViewBackground.setIntensity(1f);
        if (enabled) {
            tabsViewBackground.setLiquidGlassMaterial(R.raw.main_tabs_glass_shader);
        }
        tabsViewBackground.setRadius(dp(tabsDocked ? 0 : DialogsActivity.MAIN_TABS_HEIGHT / 2f));
        tabsViewBackground.setPadding(dp(tabsDocked ? 0 : DialogsActivity.MAIN_TABS_MARGIN - 0.334f));
        if (app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled() || app.nimarkogram.messenger.appearance.Material3Theme.isEnabled()) {
            tabsView.setBackgroundColor(0x00000000);
            applyTabsWrapperBackground();
        } else if (tabsDocked && app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled()) {
            if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled() && tabsViewBackground != null) {
                tabsView.setBackground(tabsViewBackground);
            } else {
                tabsView.setBackgroundColor(0x00000000);
            }
            applyTabsWrapperBackground();
        } else {
            applyTabsWrapperBackground();
            final android.graphics.drawable.Drawable glassTabs = glassTabsBackground();
            tabsView.setBackground(glassTabs != null ? glassTabs
                    : app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle()
                    ? Theme.createRoundRectDrawable(dp(32), getNavigationBarSurfaceColor()) : tabsViewBackground);
        }
        tabsView.invalidate();
    }

    private void blur3_updateColors() {
        blur3_updateFadeColors();
        if (tabsViewBackground != null) {
            tabsViewBackground.updateColors();
        }
        blur3_invalidateBlur();
        if (fadeView != null) {
            fadeView.invalidate();
        }
        if (tabsView != null) {
            if (MainTabsLayout.isTopTabs()) {
                tabsView.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
                applyTabsWrapperBackground();
            } else if (app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled() || app.nimarkogram.messenger.appearance.Material3Theme.isEnabled()) {
                tabsView.setBackgroundColor(0x00000000);
                applyTabsWrapperBackground();
            } else if (tabsDocked && app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled()) {
                if (app.nimarkogram.messenger.appearance.ClientTheme.glassEnabled() && tabsViewBackground != null) {
                    tabsView.setBackground(tabsViewBackground);
                } else {
                    tabsView.setBackgroundColor(0x00000000);
                }
                applyTabsWrapperBackground();
            } else if (app.nimarkogram.messenger.appearance.AppearanceConfig.newNavigationBarStyle()) {
                final android.graphics.drawable.Drawable glassTabs = glassTabsBackground();
                tabsView.setBackground(glassTabs != null ? glassTabs
                        : Theme.createRoundRectDrawable(dp(32), getNavigationBarSurfaceColor()));
            }
            tabsView.invalidate();
        }
        if (tabs != null) {
            for (GlassTabView tabView : tabs) {
                tabView.updateColorsLottie();
            }
        }
    }

    @Override
    public EdgeToEdgeSupportMode getEdgeToEdgeSupportMode() {
        return EdgeToEdgeSupportMode.FULL;
    }

    @Override
    public void onThemeColorsChanged() {
        try {
            super.onThemeColorsChanged();
            blur3_updateColors();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** theme editor: colors this page shows (former ThemeDescription keys) */
    @Override
    public void addThemeColorKeys(HashSet<Integer> keys) {
        super.addThemeColorKeys(keys);
        keys.add(Theme.key_dialogBackground);
        keys.add(Theme.key_windowBackgroundWhite);
    }
}
