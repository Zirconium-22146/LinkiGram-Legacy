package org.linkigram.lite;

public final class PreviewTest {
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }

    public static void runTests() {
        PreviewData data = new PreviewData();
        check(data.hasMoreChats() && data.store.chats().size() == 8);
        check(data.store.chats().get(0).pinned() && data.store.chats().get(2).group());
        data.more();
        check(!data.hasMoreChats() && data.store.chats().size() == 12);
        data.open(2);
        check(data.store.current().unread() == 0);
        data.edit("Привет 👋");
        data.open(3);
        check(data.draft().isEmpty());
        data.open(2);
        check(data.draft().equals("Привет 👋"));
        data.add();
        data.add();
        check(data.draft().isEmpty() && data.store.messages().size() == 2);
        data.more();
        check(data.store.exhausted() && data.store.messages().size() == 12);
        data.open(0);
        check(data.store.chats().get(0).id == 2 && data.store.chats().get(0).preview().equals("Привет 👋"));
        data.open(2);
        check(data.store.copyableMessageText(data.store.messages().get(1).id).equals("Привет 👋"));
        check(new PreviewData().store.chats().get(0).id == 1);
        System.out.println("PASS: preview navigation, independent drafts, local messages and reset");
    }
}
