#!/usr/bin/env python3
"""Run the production checkUpdates method with deterministic queues/API stubs."""
from pathlib import Path
import subprocess
import tempfile
import textwrap

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'TMessagesProj/src/main/java/app/nimarkogram/messenger/updater/NimarkoUpdater.java'
source = SOURCE.read_text()
start = source.index('    public static void checkUpdates(BaseFragment fragment, boolean manual, OnUpdateNotFound onUpdateNotFound, Runnable onUpdateFound, OnCheckFailed onCheckFailed)')
end = source.index('    private static String fetchReleaseJson', start)
method = source[start:end]
fields = source[source.index('    private static volatile boolean checkingForUpdates'):source.index('    public static boolean isUpdateDownloaded')]

HARNESS = r'''
import java.util.*;
import java.util.regex.Pattern;
public class CheckOverlap {
    interface OnUpdateNotFound { void run(); }
    interface OnCheckFailed { void run(); }
    static final Object downloadBindingLock = new Object();
    static final String ENDPOINT = "https://example.test";
    static final long updateCheckInterval = 600000, MAX_APK_BYTES = 536870912;
    static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9._-]+$");
    static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    static boolean downloading, downloadPaused;
    static String version, changelog, downloadURL, expectedSha256, deltaApkUrl, size, uploadDate;
    static int versionCode, mode, networkCalls, sheets;
    static long expectedSizeBytes;
    static JSONObject deltaRelease;
    static Update lastUpdate;
    static boolean hasPersistedDownloadLocked() { return false; }
    static boolean isHttps(String url) { return url.startsWith("https://"); }
    static void checkDirs() {}
    static void cleanOtaDir() {}
    static class BaseFragment { Object getContext() { return this; } }
    static class Queue {
        ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        void postRunnable(Runnable r, long delay) { tasks.add(r); }
        void drain() { while (!tasks.isEmpty()) tasks.remove().run(); }
    }
    static Queue otaQueue = new Queue(), uiQueue = new Queue();
    static class AndroidUtilities {
        static void runOnUIThread(Runnable r) { uiQueue.postRunnable(r, 0); }
        static String formatFileSize(long size) { return "size"; }
    }
    static class FileLog { static void e(Object error) {} }
    static class LinkiUpdateSheet {
        static void show(BaseFragment fragment, Update update) { sheets++; }
    }
    static class NimarkoUpdateConfig {
        static long timestamp;
        static long getUpdateScheduleTimestamp() { return timestamp; }
        static void setUpdateScheduleTimestamp(long value) { timestamp = value; }
        static void setLastUpdateCheckTime(long value) {}
        static boolean getBetaUpdates() { return false; }
        static void setLastUpdate(String v, int code, String u, String c, String s, String d) {}
        static void setUpdateAvailable(boolean value) {}
        static void setUpdateIsDownloading(boolean value) {}
        static void setUpdateVersionName(String value) {}
        static void setUpdateSize(String value) {}
    }
    static class Update {
        Update(String v, int code, String c, String s, String u, String d) {}
        boolean isNew() { return mode == 1; }
    }
    static class JSONObject {
        String optString(String key, String fallback) {
            if (key.equals("tag_name")) return mode == 4 ? "." : "v9.0";
            if (key.equals("browser_download_url")) return "https://example.test/app.apk";
            return fallback;
        }
        long optLong(String key, long fallback) { return 100; }
    }
    static JSONObject findRelease(boolean beta) throws Exception {
        networkCalls++;
        if (mode == 3) throw new Exception("offline");
        return mode == 0 ? null : new JSONObject();
    }
    static JSONObject findApkAsset(JSONObject release) { return mode == 5 ? null : new JSONObject(); }
    static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        BaseFragment fragment = new BaseFragment();
        for (int scenario = 0; scenario <= 5; scenario++) {
            mode = scenario;
            NimarkoUpdateConfig.timestamp = 0;
            networkCalls = sheets = 0;
            int[] first = new int[3], second = new int[3];
            checkUpdates(fragment, false, null, null, null);
            checkUpdates(fragment, true, () -> first[1]++, () -> first[2]++, () -> first[0]++);
            checkUpdates(fragment, true, () -> second[1]++, () -> second[2]++, () -> second[0]++);
            require(otaQueue.tasks.size() == 1, "overlap must not duplicate network request");
            otaQueue.drain();
            require(first[0] + first[1] + first[2] == 0, "callbacks must wait for UI queue");
            uiQueue.drain();
            int result = scenario == 1 ? 2 : scenario == 3 ? 0 : 1;
            require(first[result] == 1 && second[result] == 1, "all manual waiters receive result " + scenario);
            require(Arrays.stream(first).sum() == 1 && Arrays.stream(second).sum() == 1,
                    "exactly one completion per manual request");
            require(networkCalls == 1, "one HTTP check");
            require(sheets == 0, "background must not open an extra sheet over manual screen");
            require(!checkingForUpdates && checkWaiters.isEmpty(), "check always releases state");
            // Failure and early returns must also allow the next manual check.
            checkUpdates(fragment, true, () -> {}, () -> {}, () -> {});
            otaQueue.drain(); uiQueue.drain();
            require(networkCalls == 2, "subsequent manual request can run");
            System.out.println("PASS overlap result scenario " + scenario);
        }
        downloading = true;
        int[] blocked = new int[1];
        checkUpdates(fragment, true, null, null, () -> blocked[0]++);
        uiQueue.drain();
        require(blocked[0] == 1 && otaQueue.tasks.isEmpty(), "download ownership still reports failure");
        System.out.println("PASS active download ownership");
    }
}
'''

if __name__ == '__main__':
    java = HARNESS.replace('    public static void main(String[] args) {',
                           fields + '\n' + method + '\n    public static void main(String[] args) {')
    with tempfile.TemporaryDirectory(prefix='update-overlap-') as folder:
        folder = Path(folder)
        file = folder / 'CheckOverlap.java'
        file.write_text(textwrap.dedent(java))
        subprocess.run(['javac', '-d', str(folder), str(file)], check=True)
        subprocess.run(['java', '-cp', str(folder), 'CheckOverlap'], check=True)
