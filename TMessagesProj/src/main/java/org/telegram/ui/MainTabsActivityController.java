package org.telegram.ui;

public interface MainTabsActivityController {
    void setTabsVisible(boolean visible);

    /** Верхние вкладки: прокрутка списка внутри вкладки (dy > 0 — вниз). */
    void onTopTabsScrolled(int dy);
}
