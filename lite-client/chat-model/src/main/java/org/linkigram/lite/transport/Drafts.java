package org.linkigram.lite.transport;

import java.util.HashMap;
import java.util.Map;

/** Main-thread only. A submission locks its own composer, never navigation. */
public final class Drafts {
    private static final class Entry {
        String text;
        boolean sending;
        int error;
    }

    private final Map<Long, Entry> entries = new HashMap<>();

    public String text(long id) {
        Entry entry = entries.get(id);
        return entry == null ? "" : entry.text;
    }

    public int error(long id) {
        Entry entry = entries.get(id);
        return entry == null ? 0 : entry.error;
    }

    public boolean sending(long id) {
        Entry entry = entries.get(id);
        return entry != null && entry.sending;
    }

    public void edit(long id, String text) {
        if (id == 0 || sending(id) || text == null || text.length() > 4096) return;
        if (text.isEmpty()) {
            entries.remove(id);
            return;
        }
        Entry entry = entries.get(id);
        if (entry == null) {
            entry = new Entry();
            entries.put(id, entry);
        }
        entry.text = text;
        entry.error = 0;
    }

    public boolean begin(long id) {
        Entry entry = entries.get(id);
        if (entry == null || entry.sending || entry.text.trim().isEmpty()) return false;
        entry.sending = true;
        entry.error = 0;
        return true;
    }

    public void finish(long id, int error) {
        Entry entry = entries.get(id);
        if (entry == null || !entry.sending) return;
        if (error == 0) entries.remove(id);
        else {
            entry.sending = false;
            entry.error = error;
        }
    }

    public void clear() { entries.clear(); }
}
