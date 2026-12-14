#!/usr/bin/env python3
"""Execute production top-tab state/controller methods with a small Java harness.

Tests visibility targets and ownership, not Android rendering or frame timing.
"""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
text = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivity.java").read_text()
interface = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivityController.java").read_text()


def block(signature):
    start = text.index(signature)
    brace = text.index("{", start)
    depth = 1
    for pos in range(brace + 1, len(text)):
        if text[pos] == "{":
            depth += 1
        elif text[pos] == "}":
            depth -= 1
            if depth == 0:
                return text[start:pos + 1]
    raise AssertionError(f"Unclosed block {signature}")


methods = "\n".join(block(signature) for signature in (
    "public void setTabsVisibleByTab(",
    "public void onTopTabsScrolled(",
    "public void setTopTabsStoriesOffset(",
    "private MainTabsActivityController createTabsController(",
    "private void syncActiveTabsController(",
    "private void restoreTopTabsAfterScroll(",
    "private class MainTabsActivityControllerImpl ",
    "private void updateTopTabsVisibility(",
))
assert "topTabsHiddenByScroll =" not in block("public void selectTab("), \
    "Pager animation frames must not reset scroll state"
resume = block("public void onResume()")
assert "restoreTopTabsAfterScroll(false)" in resume
assert "topTabsVisibleFlag = true" not in resume
dialogs = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java").read_text()
listener = dialogs[dialogs.index("viewPage.listView.setOnScrollListener(new RecyclerView.OnScrollListener() {"):]
listener = listener[:listener.index("viewPage.archivePullViewState")]
assert "else if (wasManualScroll && dy != 0)" in listener, "Data/layout changes must not hide tabs"
assert "viewPage == viewPages[0]" in listener, "Outgoing folder page must not drive tab hiding"
assert listener.count("mainTabsActivityController.onTopTabsReachedStart()") == 2, \
    "List start must restore tabs during scroll and on idle"
launch = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java").read_text()
switch_start = launch.index("public void switchToAccount(int account, boolean removeAll, GenericProvider")
switch_end = launch.index("\n    /**", switch_start)
switch = launch[switch_start:switch_end]
assert "if (NimarkoConfig.classicUi)" in switch, "Account switch must preserve classic UI branch"
assert "new DialogsActivity(classicArgs)" in switch, "Classic UI must keep its dialogs root"
assert "new MainTabsActivity()" in switch, "Tabbed UI must restore the tabs root after account switch"

harness = r'''
import java.util.WeakHashMap;
public class MainTabsActivity {
    static class BaseFragment {}
    static class MainTabsLayout { static boolean isTopTabs() { return true; } }
    static class Animator {
        boolean value = true;
        void setValue(boolean value, boolean animated) { this.value = value; }
    }
    static class Wrapper { void setTranslationY(int offset) {} }
    final Animator animatorTabsVisible = new Animator();
    Wrapper tabsViewWrapper;
    boolean topTabsHiddenByScroll, tabsPreviewVisible = true, topTabsVisibleFlag = true;
    int topTabsScrollAccum, topTabsStoriesOffset;
    final WeakHashMap<BaseFragment, MainTabsActivityControllerImpl> tabsControllers = new WeakHashMap<>();
    MainTabsActivityControllerImpl activeTabsController;
    BaseFragment current;
    BaseFragment getCurrentVisibleFragment() { return current; }
    int dp(int value) { return value; }
    void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    void check() {
        BaseFragment chats = new BaseFragment(), channels = new BaseFragment();
        MainTabsActivityController a = createTabsController(chats), b = createTabsController(channels);
        current = chats;
        syncActiveTabsController(false);
        a.onTopTabsScrolled(9);
        require(!animatorTabsVisible.value, "downward user scroll hides tabs");
        a.onTopTabsScrolled(-5);
        require(animatorTabsVisible.value, "upward scroll restores tabs");
        a.setTabsVisible(false);
        a.onTopTabsScrolled(-30);
        require(!animatorTabsVisible.value, "search stays hidden during scroll");
        b.setTabsVisible(true);
        b.onTopTabsReachedStart();
        require(!animatorTabsVisible.value, "hidden page cannot reveal search tabs");
        a.onTopTabsReachedStart();
        require(!animatorTabsVisible.value, "reaching list start respects search");
        a.setTabsVisible(true);
        require(animatorTabsVisible.value, "closing search restores tabs");
        b.setTopTabsStoriesOffset(100);
        require(topTabsStoriesOffset == 0, "hidden page cannot move stories offset");
        a.setTopTabsStoriesOffset(20);
        require(topTabsStoriesOffset == 20, "active page controls stories offset");
        a.onTopTabsScrolled(20);
        syncActiveTabsController(true);
        require(!animatorTabsVisible.value, "same-page pager frames preserve scroll hiding");
        current = channels;
        syncActiveTabsController(true);
        require(animatorTabsVisible.value && topTabsStoriesOffset == 100,
            "switch restores tabs and cached destination offset");
        a.setTabsVisible(false);
        a.onTopTabsScrolled(20);
        require(animatorTabsVisible.value, "old page cannot hide new page");
        current = chats;
        syncActiveTabsController(true);
        require(!animatorTabsVisible.value, "return to search restores cached visibility");
        a.setTabsVisible(true);
        a.onTopTabsScrolled(9);
        a.onTopTabsReachedStart();
        require(animatorTabsVisible.value, "programmatic scroll to start restores tabs");
        setTabsVisibleByTab(false);
        a.setTabsVisible(true);
        a.onTopTabsReachedStart();
        require(!animatorTabsVisible.value, "preview hides independently from child state");
        setTabsVisibleByTab(true);
        require(animatorTabsVisible.value, "closing preview restores allowed tabs");
        a.setTabsVisible(false);
        restoreTopTabsAfterScroll(false);
        require(!animatorTabsVisible.value, "resume reset respects active search");
        a.setTabsVisible(true);
        a.onTopTabsScrolled(9);
        restoreTopTabsAfterScroll(false);
        require(animatorTabsVisible.value, "resume resets scroll hiding");
        System.out.println("PASS: production tab visibility, inactive owners, cached state, preview, list start and resume");
    }
    public static void main(String[] args) { new MainTabsActivity().check(); }
'''
with tempfile.TemporaryDirectory(prefix="top-tabs-") as temporary:
    directory = Path(temporary)
    (directory / "MainTabsActivity.java").write_text(harness + methods + "\n}\n")
    (directory / "MainTabsActivityController.java").write_text(interface.replace("package org.telegram.ui;", ""))
    subprocess.run(["javac", "MainTabsActivity.java", "MainTabsActivityController.java"], cwd=directory, check=True)
    subprocess.run(["java", "MainTabsActivity"], cwd=directory, check=True)
