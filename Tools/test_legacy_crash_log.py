#!/usr/bin/env python3
"""Exercise the production crash reader with minimal Android API stubs and javac.

No Android SDK required. Covers fallback, newest-copy selection and bounded reads.
"""
from pathlib import Path
import shutil
import subprocess
import tempfile
import textwrap

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'TMessagesProj/src/main/java/app/nimarkogram/messenger/LegacyCrashLog.java'

STUBS = {
    'android/content/Context.java': '''
        package android.content;
        public class Context {
            public static final String CLIPBOARD_SERVICE = "clipboard";
            public java.io.File files;
            public java.io.File[] media;
            public Context getApplicationContext() { return this; }
            public java.io.File getFilesDir() { return files; }
            public java.io.File[] getExternalMediaDirs() { return media; }
            public Object getSystemService(String name) { return null; }
            public ContentResolver getContentResolver() { return new ContentResolver(); }
        }
    ''',
    'android/content/ContentResolver.java': '''
        package android.content;
        public class ContentResolver {
            public int delete(android.net.Uri u, String q, String[] a) { return 0; }
            public android.net.Uri insert(android.net.Uri u, ContentValues v) { return null; }
            public java.io.OutputStream openOutputStream(android.net.Uri u) { return null; }
        }
    ''',
    'android/content/ContentValues.java': '''
        package android.content;
        public class ContentValues { public void put(String k, String v) {} }
    ''',
    'android/content/ClipData.java': '''
        package android.content;
        public class ClipData {
            public static ClipData newPlainText(String l, String t) { return new ClipData(); }
        }
    ''',
    'android/content/ClipboardManager.java': '''
        package android.content;
        public class ClipboardManager { public void setPrimaryClip(ClipData c) {} }
    ''',
    'android/net/Uri.java': 'package android.net; public class Uri {}',
    'android/os/Build.java': '''
        package android.os;
        public class Build {
            public static final String MANUFACTURER = "test", MODEL = "test";
            public static class VERSION { public static final String RELEASE = "test";
                public static final int SDK_INT = 36; }
            public static class VERSION_CODES { public static final int Q = 29; }
        }
    ''',
    'android/os/Environment.java': '''
        package android.os;
        public class Environment {
            public static final String DIRECTORY_DOWNLOADS = "Download";
            public static java.io.File downloads;
            public static java.io.File getExternalStoragePublicDirectory(String s) { return downloads; }
        }
    ''',
    'android/provider/MediaStore.java': '''
        package android.provider;
        public class MediaStore {
            public static class Downloads {
                public static final android.net.Uri EXTERNAL_CONTENT_URI = new android.net.Uri();
            }
            public static class MediaColumns {
                public static final String DISPLAY_NAME = "name", RELATIVE_PATH = "path", MIME_TYPE = "mime";
            }
        }
    ''',
    'android/util/Log.java': '''
        package android.util;
        public class Log {
            public static int e(String t, String m) { return 0; }
            public static int e(String t, String m, Throwable e) { return 0; }
        }
    ''',
    'org/telegram/messenger/BuildVars.java': '''
        package org.telegram.messenger;
        public class BuildVars { public static final String BUILD_VERSION_STRING = "1.6"; }
    ''',
    'app/nimarkogram/messenger/NimarkoConfig.java': '''
        package app.nimarkogram.messenger;
        public class NimarkoConfig {
            public static final String APP_NAME = "LinkiGram";
            public static final int VERSION_CODE = 20261213;
        }
    ''',
    'ReaderCheck.java': '''
        import java.io.File;
        import java.nio.file.Files;
        import java.nio.charset.StandardCharsets;
        import app.nimarkogram.messenger.LegacyCrashLog;
        public class ReaderCheck {
            static void check(boolean ok, String name) {
                if (!ok) throw new AssertionError(name);
                System.out.println("PASS " + name);
            }
            static void put(File file, String value, long time) throws Exception {
                file.getParentFile().mkdirs();
                Files.write(file.toPath(), value.getBytes(StandardCharsets.UTF_8));
                check(file.setLastModified(time), "set timestamp");
            }
            public static void main(String[] args) throws Exception {
                check(LegacyCrashLog.readLastCrash().isEmpty(), "before install");
                File root = new File(args[0]);
                android.content.Context context = new android.content.Context();
                context.files = new File(root, "internal");
                context.files.mkdirs();
                android.os.Environment.downloads = new File(root, "Download");
                context.media = null;
                LegacyCrashLog.install(context);
                check(LegacyCrashLog.readLastCrash().isEmpty(), "no crash");
                File internal = new File(context.files, "crash.txt");
                put(internal, "internal лог", 10000);
                check(LegacyCrashLog.readLastCrash().equals("internal лог"), "internal fallback and UTF-8");
                File media = new File(root, "media");
                context.media = new File[] { null, media };
                File external = new File(media, "diagnostics/crash.txt");
                put(external, "new external", 20000);
                check(LegacyCrashLog.readLastCrash().equals("new external"), "all media dirs and newest");
                File download = new File(android.os.Environment.downloads, "LinkiGram-Legacy-2.6/crash.txt");
                put(download, "new download", 30000);
                check(LegacyCrashLog.readLastCrash().equals("new download"), "download fallback");
                put(download, "", 40000);
                check(LegacyCrashLog.readLastCrash().equals("new external"), "empty newer copy ignored");
                put(external, "x".repeat(256 * 1024), 50000);
                check(LegacyCrashLog.readLastCrash().length() == 256 * 1024, "exact limit not truncated");
                put(external, "x".repeat(512 * 1024), 60000);
                String bounded = LegacyCrashLog.readLastCrash();
                check(bounded.startsWith("x".repeat(256 * 1024))
                    && bounded.endsWith("[Report truncated at 256 KiB]")
                    && bounded.length() < 263000, "oversize bounded and marked");
                Files.delete(external.toPath());
                Files.createDirectory(external.toPath());
                check(LegacyCrashLog.readLastCrash().equals("internal лог"), "unreadable copy ignored");
            }
        }
    ''',
}

if __name__ == '__main__':
    if not shutil.which('javac') or not shutil.which('java'):
        raise SystemExit('JDK required for this standalone reader test')
    with tempfile.TemporaryDirectory(prefix='legacy-crash-') as folder:
        folder = Path(folder)
        sources = []
        for name, content in STUBS.items():
            target = folder / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(textwrap.dedent(content), encoding='utf-8')
            sources.append(str(target))
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', str(folder), *sources, str(SOURCE)], check=True)
        subprocess.run(['java', '-cp', str(folder), 'ReaderCheck', str(folder / 'data')], check=True)
