package org.linkigram.lite;

import android.content.Context;
import android.os.Build;
import android.util.Base64;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Called on the receiver thread, before opening the local listener. */
final class ClientParameters {
    private ClientParameters() { }

    private static File directory(File parent, String name) throws IOException {
        File child = new File(parent, name);
        if (!child.isDirectory() && !child.mkdir()) throw new IOException();
        return child;
    }

    // Kept in private no-backup storage. Never silently replace an existing DB's key.
    private static synchronized String key(File root, File database) throws IOException {
        File key = new File(root, "database.key");
        byte[] bytes = new byte[32];
        try {
            if (key.exists()) {
                try (DataInputStream in = new DataInputStream(new FileInputStream(key))) {
                    in.readFully(bytes);
                    if (in.read() != -1) throw new IOException();
                }
            } else {
                String[] files = database.list();
                if (files == null || files.length != 0) throw new IOException();
                new SecureRandom().nextBytes(bytes);
                File temp = new File(root, "database.key.new");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(bytes);
                    out.getFD().sync();
                }
                if (!temp.renameTo(key)) throw new IOException();
            }
            return Base64.encodeToString(bytes, Base64.NO_WRAP);
        } finally { Arrays.fill(bytes, (byte) 0); }
    }

    static JSONObject create(Context app) throws IOException, JSONException {
        if (BuildConfig.LITE_API_ID <= 0 || !BuildConfig.LITE_API_HASH.matches("[0-9a-fA-F]{32}")) {
            throw new IllegalStateException();
        }
        File parent = app.getNoBackupFilesDir();
        if (parent == null) throw new IOException();
        File root = directory(parent, "lite");
        File database = directory(root, "database");
        File files = directory(root, "files");
        String language = Locale.getDefault().getLanguage();
        return new JSONObject().put("@type", "setTdlibParameters").put("use_test_dc", false)
                .put("database_directory", database.getAbsolutePath())
                .put("files_directory", files.getAbsolutePath())
                .put("database_encryption_key", key(root, database))
                .put("use_file_database", true).put("use_chat_info_database", true)
                .put("use_message_database", true).put("use_secret_chats", false)
                .put("api_id", BuildConfig.LITE_API_ID).put("api_hash", BuildConfig.LITE_API_HASH)
                .put("system_language_code", language.isEmpty() ? "en" : language)
                .put("device_model", Build.MODEL).put("system_version", "Android " + Build.VERSION.RELEASE)
                .put("application_version", BuildConfig.VERSION_NAME);
    }
}
