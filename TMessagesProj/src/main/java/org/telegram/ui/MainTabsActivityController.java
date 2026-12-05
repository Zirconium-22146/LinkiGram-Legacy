package org.telegram.ui;

public interface MainTabsActivityController {
    void setTabsVisible(boolean visible);

    /** Верхние вкладки: прокрутка списка внутри вкладки (dy > 0 — вниз). */
    void onTopTabsScrolled(int dy);

    /** Верхние вкладки: на сколько опустить полосу, если над ней стоят истории. */
    void setTopTabsStoriesOffset(int offsetPx);
}
