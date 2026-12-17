package org.linkigram.lite.transport;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Correlates sendMessage's local result with its later delivery update, per chat. */
public final class PendingSends {
    private static final class Entry {
        long localId;
        final Map<Long, Integer> early = new LinkedHashMap<>();
    }
    private final Map<Long, Entry> entries = new HashMap<>();

    public boolean begin(long chat) {
        if (chat == 0 || entries.containsKey(chat)) return false;
        entries.put(chat, new Entry());
        return true;
    }

    public Integer localMessage(long chat, long message) {
        Entry entry = entries.get(chat);
        if (entry == null || message == 0) return null;
        entry.localId = message;
        Integer result = entry.early.get(message);
        entry.early.clear();
        if (result != null) entries.remove(chat);
        return result;
    }

    /** Early updates wait for the exact local ID from the correlated request reply. */
    public boolean finish(long chat, long oldMessage, int code) {
        Entry entry = entries.get(chat);
        if (entry == null || oldMessage == 0) return false;
        if (entry.localId == 0) {
            if (entry.early.size() == 16) entry.early.remove(entry.early.keySet().iterator().next());
            entry.early.put(oldMessage, code);
            return false;
        }
        if (entry.localId != oldMessage) return false;
        entries.remove(chat);
        return true;
    }

    public boolean cancel(long chat) { return entries.remove(chat) != null; }
    public void clear() { entries.clear(); }
}
