 
package app.nimarkogram.messenger.updater;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;

import androidx.core.app.NotificationCompat;
import androidx.core.content.FileProvider;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.TypefaceSpan;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public class NimarkoUpdater {

    // Releases of this fork, the ones this build may install. Pointing at upstream would
    // offer timaa130704/LinkiGram builds, which are a different app with a different key.
    private static final String GITHUB_REPO = "Zirconium-22146/LinkiGram-Legacy";
    private static final String ENDPOINT = "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";

    public static final DispatchQueue otaQueue = new DispatchQueue("nimarkoOtaQueue");

    public static String downloadURL = null;
    public static String version, changelog, size, uploadDate;
    public static int versionCode;
    public static long expectedSizeBytes = 0;   
    public static String expectedSha256 = null; 
    private static final long MAX_APK_BYTES = 512L * 1024L * 1024L;
    private static volatile JSONObject deltaRelease;
    private static volatile String deltaApkUrl;
    private static final java.util.regex.Pattern SHA256_PATTERN =
            java.util.regex.Pattern.compile("^[0-9a-fA-F]{64}$");

    public static boolean isApkValid(File file) {
        String wantHash = wantedApkHash();
        
        if (Looper.myLooper() == Looper.getMainLooper()) return false;
        return validateApkFully(file, wantHash);
    }

    private static String wantedApkHash() {
        String wantHash = expectedSha256;
        if (wantHash == null || wantHash.isEmpty()) wantHash = NimarkoUpdateConfig.getApkSha256();
        return wantHash == null ? "" : wantHash.toLowerCase(Locale.ROOT);
    }

    private static boolean validateApkFully(File file, String wantHash) {
        if (file == null || !file.exists() || file.length() <= 0) return false;
        if (file.length() > MAX_APK_BYTES) return false;
        if (expectedSizeBytes > 0 && file.length() != expectedSizeBytes) return false;
        String contentDigest = sha256OfFile(file);
        if (contentDigest == null) return false;
        if (wantHash != null && !wantHash.isEmpty()) {
            if (!SHA256_PATTERN.matcher(wantHash).matches()) return false;
            if (!contentDigest.equalsIgnoreCase(wantHash)) return false;
        }
        if (matchesValidatedDigest(file, wantHash, contentDigest)) return true;
        try {
            String signer = trustedSignerFingerprint(file);
            boolean trustedPackage = signer != null;
            if (trustedPackage) rememberValidatedApk(file, wantHash, contentDigest, signer);
            return trustedPackage;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    private static String trustedSignerFingerprint(File file) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        android.content.pm.PackageManager pm = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28
                ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                : android.content.pm.PackageManager.GET_SIGNATURES;
        android.content.pm.PackageInfo archive = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        android.content.pm.PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        if (archive == null || installed == null
                || !context.getPackageName().equals(archive.packageName)) {
            return null;
        }
        if (versionCode > 0 && androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archive) != versionCode) {
            return null;
        }
        android.content.pm.Signature[] archiveSignatures = signaturesOf(archive);
        android.content.pm.Signature[] installedSignatures = signaturesOf(installed);
        if (archiveSignatures.length == 0 || installedSignatures.length == 0) return null;
        for (android.content.pm.Signature archiveSignature : archiveSignatures) {
            for (android.content.pm.Signature installedSignature : installedSignatures) {
                if (archiveSignature.equals(installedSignature)) return signatureSha256(archiveSignature);
            }
        }
        return null;
    }

    private static String signatureSha256(android.content.pm.Signature signature) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(signature.toByteArray());
        StringBuilder out = new StringBuilder(digest.length * 2);
        for (byte b : digest) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    private static android.content.pm.Signature[] signaturesOf(android.content.pm.PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            android.content.pm.Signature[] signatures = info.signingInfo.hasMultipleSigners()
                    ? info.signingInfo.getApkContentsSigners()
                    : info.signingInfo.getSigningCertificateHistory();
            return signatures == null ? new android.content.pm.Signature[0] : signatures;
        }
        return info.signatures == null ? new android.content.pm.Signature[0] : info.signatures;
    }

    private static final class ValidatedApk {
        final String path;
        final String expectedHash;
        final String contentDigest;
        final String signer;
        final long expectedLength;
        final int expectedVersionCode;

        ValidatedApk(File file, String expectedHash, String contentDigest, String signer) {
            this.path = file.getAbsolutePath();
            this.expectedHash = expectedHash;
            this.contentDigest = contentDigest;
            this.signer = signer;
            this.expectedLength = expectedSizeBytes;
            this.expectedVersionCode = versionCode;
        }
    }

    private static volatile ValidatedApk validatedApk;

    private static boolean isApkValidatedCached(File file, String wantHash) {
        if (file == null || !file.isFile() || file.length() <= 0 || file.length() > MAX_APK_BYTES
                || wantHash == null || Looper.myLooper() == Looper.getMainLooper()) return false;
        if (expectedSizeBytes > 0 && file.length() != expectedSizeBytes) return false;
        String norm = wantHash.toLowerCase(Locale.ROOT);
        if (!norm.isEmpty() && !SHA256_PATTERN.matcher(norm).matches()) return false;
        String digest = sha256OfFile(file);
        return digest != null && matchesValidatedDigest(file, norm, digest);
    }

    private static boolean matchesValidatedDigest(File file, String wantHash, String contentDigest) {
        ValidatedApk cached = validatedApk;
        String norm = wantHash == null ? "" : wantHash.toLowerCase(Locale.ROOT);
        return file != null && cached != null && cached.signer != null && contentDigest != null
                && cached.path.equals(file.getAbsolutePath())
                && cached.expectedLength == expectedSizeBytes
                && cached.expectedVersionCode == versionCode
                && norm.equals(cached.expectedHash)
                && contentDigest.equalsIgnoreCase(cached.contentDigest);
    }

    private static void rememberValidatedApk(File file, String wantHash, String contentDigest, String signer) {
        if (file == null || contentDigest == null || signer == null) return;
        validatedApk = new ValidatedApk(file,
                wantHash == null ? "" : wantHash.toLowerCase(Locale.ROOT), contentDigest, signer);
    }

    public static String sha256OfFile(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 14];
            int read;
            while ((read = in.read(buf)) != -1) md.update(buf, 0, read);
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    public static String getCurrentVersionName() {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            FileLog.e(e);
            return "";
        }
    }

    public static int getCurrentVersionCode() {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            android.content.pm.PackageInfo pInfo = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return (int) androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pInfo);
        } catch (Exception e) {
            FileLog.e(e);
            return 0;
        }
    }
    public static File otaPath, versionPath, apkFile;

    public static long id = 1L;
    private static final long updateCheckInterval = 10 * 60 * 1000L;
    private static volatile boolean updateDownloaded = false;
    private static volatile boolean checkingForUpdates = false;
    // Guarded by downloadBindingLock. Manual screens join an in-flight check
    // instead of being silently dropped and left in STATE_CHECKING forever.
    private static final java.util.ArrayList<java.util.function.IntConsumer> checkWaiters =
            new java.util.ArrayList<>();
    private static final int CHECK_FAILED = 0, CHECK_LATEST = 1, CHECK_AVAILABLE = 2;

    public static boolean isUpdateDownloaded() {
        
        return updateDownloaded && apkFile != null && apkFile.isFile();
    }

    public static Update getOrRestoreLastUpdate() {
        if (lastUpdate != null) return lastUpdate;
        String v = NimarkoUpdateConfig.getLastUpdateVersion();
        String url = NimarkoUpdateConfig.getLastUpdateUrl();
        if (v == null || v.isEmpty() || url == null || url.isEmpty()) return null;
        lastUpdate = new Update(
                v,
                NimarkoUpdateConfig.getLastUpdateVersionCode(),
                NimarkoUpdateConfig.getLastUpdateChangelog(),
                NimarkoUpdateConfig.getLastUpdateSize(),
                url,
                NimarkoUpdateConfig.getLastUpdateDate());
        return lastUpdate;
    }

    private static Runnable progressRunnable;

    public interface OnUpdateNotFound { void run(); }

    public static boolean checkDirs() {
        try {
            otaPath = new File(ApplicationLoader.applicationContext.getExternalFilesDir(null), "ota");
            
            if (version == null || version.isEmpty()) version = NimarkoUpdateConfig.getUpdateVersionName();
            if (version == null || version.isEmpty()) { updateDownloaded = false; return false; }
            versionPath = new File(otaPath, version);
            if (!versionPath.exists() && !versionPath.mkdirs() && !versionPath.exists()) {
                updateDownloaded = false; return false;
            }
            apkFile = new File(versionPath, "update.apk");
            if (Looper.myLooper() == Looper.getMainLooper()) {
                updateDownloaded = isApkValidatedCached(apkFile, wantedApkHash());
                if (apkFile.exists() && !updateDownloaded) otaQueue.postRunnable(NimarkoUpdater::checkDirs);
                return true;
            }
            
            boolean valid = isApkValid(apkFile);
            if (apkFile.exists() && !valid) {
                apkFile.delete();
            }
            updateDownloaded = valid;
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            updateDownloaded = false;
            return false;
        }
    }

    public static void checkUpdates(BaseFragment fragment, boolean manual) {
        checkUpdates(fragment, manual, null, null, null);
    }

    private static boolean launchChecked = false;

    private static final java.util.regex.Pattern VERSION_PATTERN =
            java.util.regex.Pattern.compile("^[A-Za-z0-9._-]+$");

    private static final java.util.regex.Pattern RELEASE_VERSION_PATTERN =
            java.util.regex.Pattern.compile("[0-9]+(?:\\.[0-9]+)*[A-Za-z]*(?:-[A-Za-z0-9][A-Za-z0-9._-]*)?");

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    public interface OnCheckFailed { void run(); }

    public static void checkOnLaunch(BaseFragment fragment) {
        // Once per process, then the shared interval below keeps repeat launches quiet.
        if (launchChecked || !NimarkoUpdateConfig.getAutoOTA()) return;
        launchChecked = true;
        if (fragment == null || fragment.getContext() == null) return;
        // Every cold start asks GitHub, as promised in the update settings. The shared
        // interval still throttles the in-app repeats.
        NimarkoUpdateConfig.setUpdateScheduleTimestamp(0L);
        checkUpdates(fragment, false);
    }

    public static void checkUpdates(BaseFragment fragment, boolean manual, OnUpdateNotFound onUpdateNotFound, Runnable onUpdateFound) {
        checkUpdates(fragment, manual, onUpdateNotFound, onUpdateFound, null);
    }

    public static void checkUpdates(BaseFragment fragment, boolean manual, OnUpdateNotFound onUpdateNotFound, Runnable onUpdateFound, OnCheckFailed onCheckFailed) {
        if (ENDPOINT == null || ENDPOINT.trim().isEmpty()) {
            if (onCheckFailed != null) {
                AndroidUtilities.runOnUIThread(onCheckFailed::run);
            } else if (onUpdateNotFound != null) {
                AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
            }
            return;
        }
        
        long lastThrottle = NimarkoUpdateConfig.getUpdateScheduleTimestamp();
        if (System.currentTimeMillis() - lastThrottle < updateCheckInterval && !manual) {
            return;
        }
        
        synchronized (downloadBindingLock) {
            boolean downloadOwned = downloading || downloadPaused || hasPersistedDownloadLocked();
            if (checkingForUpdates && !downloadOwned) {
                if (manual) {
                    checkWaiters.add(result -> {
                        if (result == CHECK_AVAILABLE) {
                            if (onUpdateFound != null) onUpdateFound.run();
                            else if (fragment != null && fragment.getContext() != null)
                                LinkiUpdateSheet.show(fragment, lastUpdate);
                        } else if (result == CHECK_FAILED && onCheckFailed != null) {
                            onCheckFailed.run();
                        } else if (onUpdateNotFound != null) {
                            onUpdateNotFound.run();
                        }
                    });
                }
                return;
            }
            if (!checkingForUpdates && !downloadOwned) {
                checkingForUpdates = true;
            } else {
                if (manual && downloadOwned) {
                    if (onCheckFailed != null) {
                        AndroidUtilities.runOnUIThread(onCheckFailed::run);
                    } else if (onUpdateNotFound != null) {
                        AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
                    }
                }
                return;
            }
        }
        
        otaQueue.postRunnable(() -> {
            int checkResult = CHECK_FAILED;
            try {
                NimarkoUpdateConfig.setLastUpdateCheckTime(System.currentTimeMillis());
                // Without this the throttle above never engages and every launch hits the API.
                NimarkoUpdateConfig.setUpdateScheduleTimestamp(System.currentTimeMillis());
                try {
                    JSONObject obj = findRelease(NimarkoUpdateConfig.getBetaUpdates());
                    if (obj == null) {
                        lastUpdate = null;
                        NimarkoUpdateConfig.setLastUpdate("", 0, "", "", "", "");
                        NimarkoUpdateConfig.setUpdateAvailable(false);
                        if (onUpdateNotFound != null) AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
                        checkResult = CHECK_LATEST;
                        return;
                    }
                    version = obj.optString("tag_name", "");
                    if (version.startsWith("v")) version = version.substring(1);
                    version = version.replaceAll("[^A-Za-z0-9._-]", "");
                    if (version == null || version.isEmpty() || version.equals(".") || version.equals("..") || !VERSION_PATTERN.matcher(version).matches()) {
                        FileLog.e("NimarkoUpdater: rejecting unsafe version from GitHub: " + version);
                        version = "";
                        if (onUpdateNotFound != null) AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
                        checkResult = CHECK_LATEST;
                        return;
                    }
                    versionCode = 0;
                    changelog = obj.optString("body", "");
                    if (changelog == null) changelog = "";
                    downloadURL = "";
                    long sizeBytes = 0;
                    JSONObject apk = findApkAsset(obj);
                    if (apk != null) {
                        downloadURL = apk.optString("browser_download_url", "");
                        sizeBytes = apk.optLong("size", 0);
                    }
                    if (downloadURL == null || downloadURL.isEmpty() || !isHttps(downloadURL)) {
                        FileLog.e("NimarkoUpdater: no https apk asset found in GitHub release");
                        version = "";
                        downloadURL = "";
                        if (onUpdateNotFound != null) AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
                        checkResult = CHECK_LATEST;
                        return;
                    }
                    if (sizeBytes < 0 || sizeBytes > MAX_APK_BYTES) {
                        throw new java.io.IOException("invalid APK size: " + sizeBytes);
                    }
                    expectedSizeBytes = sizeBytes;
                    expectedSha256 = null;
                    String digest = apk.optString("digest", "");
                    if (digest.startsWith("sha256:") && SHA256_PATTERN.matcher(digest.substring(7)).matches()) {
                        expectedSha256 = digest.substring(7);
                    }
                    deltaRelease = obj;
                    deltaApkUrl = downloadURL;
                    if (expectedSizeBytes <= 0 && expectedSha256 == null) {
                        throw new java.io.IOException("update has neither size nor sha256");
                    }
                    size = sizeBytes > 0 ? AndroidUtilities.formatFileSize(sizeBytes) : "";
                    uploadDate = obj.optString("published_at", "");
                    if (uploadDate == null) uploadDate = "";

                    Update update = new Update(version, versionCode, changelog, size, downloadURL, uploadDate);
                    lastUpdate = update;
                    checkResult = update.isNew() ? CHECK_AVAILABLE : CHECK_LATEST;
                
                    NimarkoUpdateConfig.setLastUpdate(version, versionCode, downloadURL, changelog, size, uploadDate);
                    if (update.isNew() && fragment != null && fragment.getContext() != null) {
                        checkDirs();
                        final boolean manualScreenWaiting;
                        synchronized (downloadBindingLock) {
                            manualScreenWaiting = !checkWaiters.isEmpty();
                        }
                        AndroidUtilities.runOnUIThread(() -> {
                            if (onUpdateFound != null) {
                                onUpdateFound.run();
                            } else {
                                // A manual screen already waiting for this result
                                // owns its UI; do not open another sheet over it.
                                if (!manual && manualScreenWaiting) return;
                                LinkiUpdateSheet.show(fragment, update);
                            }
                        });
                        NimarkoUpdateConfig.setUpdateIsDownloading(false);
                        NimarkoUpdateConfig.setUpdateAvailable(true);
                        if (version != null && !version.isEmpty()) NimarkoUpdateConfig.setUpdateVersionName(version);
                        NimarkoUpdateConfig.setUpdateSize(size);
                    } else {
                        if (onUpdateNotFound != null) AndroidUtilities.runOnUIThread(onUpdateNotFound::run);
                        cleanOtaDir();
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                    checkResult = CHECK_FAILED;
                    if (onCheckFailed != null) AndroidUtilities.runOnUIThread(onCheckFailed::run);
                }
            } finally {
                final int result = checkResult;
                final java.util.ArrayList<java.util.function.IntConsumer> waiters;
                synchronized (downloadBindingLock) {
                    checkingForUpdates = false;
                    waiters = new java.util.ArrayList<>(checkWaiters);
                    checkWaiters.clear();
                }
                AndroidUtilities.runOnUIThread(() -> {
                    for (java.util.function.IntConsumer waiter : waiters) {
                        try { waiter.accept(result); }
                        catch (Exception error) { FileLog.e(error); }
                    }
                });
            }
        }, 200);
    }

    private static String fetchReleaseJson(String endpoint) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URI(endpoint).toURL().openConnection();
        try {
            connection.setRequestProperty("User-Agent", "LinkiGram-OTA");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            if (connection.getResponseCode() != 200) throw new java.io.IOException("GitHub HTTP " + connection.getResponseCode());
            if (connection.getContentLengthLong() > MAX_RESPONSE_BYTES) throw new java.io.IOException("response body too large");
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (bytes.size() + read > MAX_RESPONSE_BYTES) throw new java.io.IOException("response body too large");
                    bytes.write(buffer, 0, read);
                }
            }
            return bytes.toString(StandardCharsets.UTF_8.name());
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject findApkAsset(JSONObject release) {
        org.json.JSONArray assets = release.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && asset.optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")
                    && isHttps(asset.optString("browser_download_url"))
                    && asset.optLong("size") > 0 && asset.optLong("size") <= MAX_APK_BYTES) return asset;
        }
        return null;
    }

    private static JSONObject findRelease(boolean includeBeta) throws Exception {
        if (!includeBeta) return new JSONObject(fetchReleaseJson(ENDPOINT));
        JSONObject newest = null;
        // GitHub lists by creation time, so inspect all pages instead of taking entry 0.
        for (int page = 1; ; page++) {
            org.json.JSONArray releases = new org.json.JSONArray(fetchReleaseJson(
                    "https://api.github.com/repos/" + GITHUB_REPO + "/releases?per_page=100&page=" + page));
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null || release.optBoolean("draft")) continue;
                String tag = release.optString("tag_name", "").replaceFirst("^v", "");
                if (!RELEASE_VERSION_PATTERN.matcher(tag).matches()) continue;
                if (findApkAsset(release) == null) continue;
                int order = newest == null ? 1 : compareVersions(tag, newest.optString("tag_name").replaceFirst("^v", ""));
                if (order > 0 || (order == 0 && newest.optBoolean("prerelease") && !release.optBoolean("prerelease"))) {
                    newest = release;
                }
            }
            if (releases.length() < 100) return newest;
        }
    }

    private static volatile boolean downloadCanceled = false;
    public static volatile Update lastUpdate;   
    private static volatile boolean downloading = false;
    private static volatile boolean downloadPaused = false;   
    private static volatile long pausedBytes = 0;             
    private static volatile String downloadLink;              
    private static volatile int dlRealProgress = 0;   
    private static int dlShownProgress = 0;           
    
    private static volatile HttpURLConnection activeConnection;
    
    private static volatile int downloadGeneration = 0;
    private static volatile int activeDownloadGeneration = -1;
    public interface DownloadUiOwner {
        void onDownloadComplete();
        void onDownloadError();
    }

    public static final class DownloadUiState {
        public final boolean downloading;
        public final boolean paused;
        public final boolean finished;
        public final int progress;

        private DownloadUiState(boolean downloading, boolean paused, boolean finished, int progress) {
            this.downloading = downloading;
            this.paused = paused;
            this.finished = finished;
            this.progress = progress;
        }
    }

    private static final class DownloadUiBinding {
        final long ownerToken;
        final int generation;
        final WeakReference<ButtonWithCounterView> button;
        final WeakReference<DownloadUiOwner> owner;

        DownloadUiBinding(long ownerToken, int generation, ButtonWithCounterView button,
                          DownloadUiOwner owner) {
            this.ownerToken = ownerToken;
            this.generation = generation;
            this.button = new WeakReference<>(button);
            this.owner = new WeakReference<>(owner);
        }
    }

    private static final Object downloadBindingLock = new Object();
    private static long nextBindingToken;
    private static DownloadUiBinding activeBinding;

    private static boolean hasPersistedDownloadLocked() {
        if (!NimarkoUpdateConfig.getUpdateIsDownloading()) return false;
        String link = NimarkoUpdateConfig.getPausedDownloadLink();
        String targetVersion = NimarkoUpdateConfig.getPausedDownloadVersion();
        return link != null && !link.isEmpty()
                && targetVersion != null && !targetVersion.isEmpty();
    }

    public static long bindDownloadUi(ButtonWithCounterView button, DownloadUiOwner owner) {
        if (button == null || owner == null) return 0L;
        final long token;
        final int generation;
        synchronized (downloadBindingLock) {
            token = ++nextBindingToken;
            generation = downloadGeneration;
            activeBinding = new DownloadUiBinding(token, generation, button, owner);
        }
        if (downloading) {
            startProgressSmoother(generation);
        }
        return token;
    }

    public static void unbindDownloadUi(long ownerToken) {
        synchronized (downloadBindingLock) {
            if (activeBinding != null && activeBinding.ownerToken == ownerToken) {
                activeBinding = null;
                stopProgressSmoother();
            }
        }
    }

    public static DownloadUiState getDownloadUiState() {
        synchronized (downloadBindingLock) {
            int progress = Math.max(dlShownProgress, dlRealProgress);
            if (progress <= 0) {
                progress = Math.max(0, Math.round(NimarkoUpdateConfig.getUpdateDownloadingProgress()));
            }
            boolean paused = downloadPaused || !downloading && hasPersistedDownloadLocked();
            return new DownloadUiState(downloading, paused, updateDownloaded,
                    Math.max(0, Math.min(100, progress)));
        }
    }

    public static void downloadApk(Context context, String link, String title, long ownerToken) {
        if (context == null) return;
        
        Context appContext = context.getApplicationContext();
        
        if (updateDownloaded && apkFile != null && apkFile.exists()) {
            installApk(context, apkFile.getAbsolutePath());
            return;
        }
        final int generation;
        synchronized (downloadBindingLock) {
            
            if (activeBinding == null || activeBinding.ownerToken != ownerToken
                    || downloading || downloadPaused || hasPersistedDownloadLocked()) {
                return;
            }
            downloading = true;
            generation = ++downloadGeneration;
            activeDownloadGeneration = generation;
            ButtonWithCounterView button = activeBinding.button.get();
            DownloadUiOwner owner = activeBinding.owner.get();
            activeBinding = button != null && owner != null
                    ? new DownloadUiBinding(ownerToken, generation, button, owner) : null;
            if (activeBinding == null) {
                downloading = false;
                activeDownloadGeneration = -1;
                return;
            }
            
            if (apkFile != null && apkFile.exists()) apkFile.delete();
            updateDownloaded = false;
            downloadCanceled = false;
            downloadPaused = false;
            pausedBytes = 0;
            downloadLink = link;
            dlRealProgress = 0;
            dlShownProgress = 0;
            NimarkoUpdateConfig.setPausedDownloadLink(link);
            NimarkoUpdateConfig.setPausedDownloadVersion(version);
            NimarkoUpdateConfig.setPausedDownloadOffset(0);
            NimarkoUpdateConfig.setPausedDownloadSize(expectedSizeBytes);
            NimarkoUpdateConfig.setPausedDownloadSha256(expectedSha256);
            NimarkoUpdateConfig.setUpdateIsDownloading(true);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
        }
        AndroidUtilities.runOnUIThread(() -> {
            updateBoundButton(generation, 0, false);
            startProgressSmoother(generation);
        });
        nmDownloadLoop(appContext, link, 0, generation, false);
    }

    private static void nmDownloadLoop(Context context, String link, long startOffset,
                                       int myGeneration, boolean resume) {
        otaQueue.postRunnable(() -> {
            HttpURLConnection connection = null;
            try {
                if (myGeneration != downloadGeneration) return;
                File baseDir = new File(context.getExternalFilesDir(null), "ota/" + version);
                if (!baseDir.exists() && !baseDir.mkdirs() && !baseDir.exists()) {
                    throw new IllegalStateException("Cannot create dir: " + baseDir.getAbsolutePath());
                }
                File outFile = new File(baseDir, "update.apk");

                lastNotifProgress = -1;
                boolean rebuilt = tryDeltaUpdate(context, link, outFile, myGeneration);
                long expectedTotal = expectedSizeBytes;
                long downloaded = rebuilt ? outFile.length() : 0;
                if (!rebuilt) {
                long offset = resume && outFile.exists() ? outFile.length() : startOffset;
                if (offset > 0 && (!outFile.exists()
                        || expectedSizeBytes > 0 && offset >= expectedSizeBytes)) {
                    offset = 0;
                }
                connection = openApkConnection(link, offset);
                if (myGeneration != downloadGeneration) return;
                activeConnection = connection;   
                final boolean append = offset > 0 && connection.getResponseCode() == 206;
                if (!append) offset = 0;   
                long total = connection.getContentLengthLong();
                if (append && total > 0) total += offset;   
                
                expectedTotal = expectedSizeBytes > 0 ? expectedSizeBytes : total;
                if (expectedTotal > MAX_APK_BYTES) {
                    throw new java.io.IOException("invalid download length: " + expectedTotal);
                }
                showProgressNotification(context, expectedTotal > 0 ? (int) (offset * 100L / expectedTotal) : 0);

                downloaded = offset;
                byte[] buf = new byte[1 << 14];
                try (InputStream in = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(outFile, append)) {
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        if (downloadCanceled) {
                            outFile.delete();
                            return;
                        }
                        if (downloadPaused) {
                            pausedBytes = downloaded;
                            out.flush();
                            out.getFD().sync();   
                            
                            NimarkoUpdateConfig.setPausedDownloadOffset(downloaded);
                            showPausedNotification(context, expectedTotal > 0 ? (int) (downloaded * 100L / expectedTotal) : 0);
                            return;   
                        }
                        out.write(buf, 0, read);
                        downloaded += read;
                        if ((expectedTotal > 0 && downloaded > expectedTotal) || downloaded > MAX_APK_BYTES) {
                            throw new java.io.IOException("download exceeded expected length");
                        }
                        if (expectedTotal > 0) {
                            dlRealProgress = (int) (downloaded * 100L / expectedTotal);
                            NimarkoUpdateConfig.setUpdateDownloadingProgress(dlRealProgress);
                            NimarkoUpdateConfig.setPausedDownloadOffset(downloaded);
                            if (dlRealProgress != lastNotifProgress && (dlRealProgress % 5 == 0 || dlRealProgress >= 99)) {
                                lastNotifProgress = dlRealProgress;
                                showProgressNotification(context, dlRealProgress);
                            }
                        }
                    }
                    
                    out.flush();
                    out.getFD().sync();
                }

                if (expectedTotal > 0 && downloaded != expectedTotal) {
                    throw new java.io.IOException("incomplete download " + downloaded + "/" + expectedTotal);
                }
                }

                boolean hashVerified = false;
                if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                    String got = sha256OfFile(outFile);
                    if (got == null || !got.equalsIgnoreCase(expectedSha256)) {
                        outFile.delete();
                        throw new java.io.IOException("sha256 mismatch: expected="
                                + expectedSha256 + " got=" + got);
                    }
                    hashVerified = true;
                    
                    NimarkoUpdateConfig.setApkSha256(expectedSha256);
                } else {
                    
                    NimarkoUpdateConfig.setApkSha256(null);
                }

                boolean sizeVerified = (expectedSizeBytes > 0 && outFile.length() == expectedSizeBytes)
                        || (expectedTotal > 0 && downloaded == expectedTotal);   
                if (!hashVerified && !sizeVerified) {
                    outFile.delete();
                    throw new java.io.IOException("unverifiable download: no sha256 and size unknown/mismatch");
                }

                if (myGeneration != downloadGeneration) {
                    return;
                }

                String warmHash = wantedApkHash();
                if (!validateApkFully(outFile, warmHash)) {
                    outFile.delete();
                    throw new java.io.IOException("APK package/signature validation failed");
                }

                synchronized (downloadBindingLock) {
                    if (myGeneration != downloadGeneration || downloadCanceled || downloadPaused) {
                        return;
                    }
                    dlRealProgress = 100;
                    apkFile = outFile;
                    versionPath = baseDir;
                    updateDownloaded = true;
                    downloading = false;
                    activeDownloadGeneration = -1;
                    NimarkoUpdateConfig.setUpdateIsDownloading(false);
                    NimarkoUpdateConfig.clearPausedDownload();
                }
                showReadyNotification(context, outFile);   
                AndroidUtilities.runOnUIThread(() -> {
                    if (myGeneration != downloadGeneration || !updateDownloaded) return;
                    stopProgressSmoother();
                    updateBoundButton(myGeneration, 100, false);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
                    dispatchDownloadComplete(myGeneration);
                });
            } catch (Exception e) {
                FileLog.e(e);
                
                if (downloadCanceled || downloadPaused || myGeneration != downloadGeneration) {
                    
                    if (downloadPaused && !downloadCanceled && myGeneration == downloadGeneration) {
                        try {
                            File baseDir = new File(context.getExternalFilesDir(null), "ota/" + version);
                            File outFile = new File(baseDir, "update.apk");
                            long onDisk = outFile.exists() ? outFile.length() : 0;
                            pausedBytes = onDisk;
                            NimarkoUpdateConfig.setPausedDownloadOffset(onDisk);
                            long expected = expectedSizeBytes;
                            showPausedNotification(context, expected > 0 ? (int) (onDisk * 100L / expected) : 0);
                        } catch (Throwable ignore) {}
                    }
                    return;
                }
                synchronized (downloadBindingLock) {
                    if (myGeneration != downloadGeneration || downloadCanceled || downloadPaused) {
                        return;
                    }
                    updateDownloaded = false;
                    downloading = false;
                    activeDownloadGeneration = -1;
                    NimarkoUpdateConfig.setUpdateIsDownloading(false);
                    NimarkoUpdateConfig.clearPausedDownload();
                    cancelUpdateNotification();
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (myGeneration != downloadGeneration || downloading || downloadPaused) return;
                    stopProgressSmoother();
                    updateBoundButtonError(myGeneration);
                    dispatchDownloadError(myGeneration);
                });
            } finally {
                
                synchronized (downloadBindingLock) {
                    if (activeDownloadGeneration == myGeneration) {
                        downloading = false;
                        activeDownloadGeneration = -1;
                    }
                }
                if (activeConnection == connection) activeConnection = null;
                if (connection != null) connection.disconnect();
            }
        }, 50);
    }

    private static JSONObject releaseAsset(JSONObject release, String name) {
        org.json.JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && name.equals(asset.optString("name"))
                    && isHttps(asset.optString("browser_download_url"))) return asset;
        }
        return null;
    }

    private static String deltaHash(JSONObject object, String key) throws Exception {
        String hash = object.getString(key).toLowerCase(Locale.ROOT);
        if (!SHA256_PATTERN.matcher(hash).matches()) throw new java.io.IOException("Invalid delta hash");
        return hash;
    }

    private static void checkDeltaActive(int generation) throws java.io.IOException {
        if (generation != downloadGeneration || downloadCanceled || downloadPaused) {
            throw new java.io.InterruptedIOException("Delta paused or cancelled");
        }
    }

    /** Never changes the full-download URL: old bases, missing metadata and bad patches fall back to APK. */
    private static boolean tryDeltaUpdate(Context context, String fullUrl, File outFile, int generation) throws Exception {
        JSONObject release = deltaRelease;
        if (release == null || !fullUrl.equals(deltaApkUrl) || outFile.length() > 0) return false;
        JSONObject manifestAsset = releaseAsset(release, "linkigram-delta.json");
        if (manifestAsset == null || manifestAsset.optLong("size") <= 0
                || manifestAsset.optLong("size") > MAX_RESPONSE_BYTES) return false;
        File patch = null;
        File restored = new File(outFile.getParentFile(), "delta-result.tmp");
        try {
            checkDeltaActive(generation);
            android.content.pm.ApplicationInfo info = context.getApplicationInfo();
            if (info.splitSourceDirs != null && info.splitSourceDirs.length != 0) return false;
            File base = new File(info.sourceDir);
            JSONObject manifest = new JSONObject(readDeltaManifest(manifestAsset.getString("browser_download_url"), generation));
            if (!"linkigram-delta".equals(manifest.getString("format")) || manifest.getInt("version") != 1) return false;
            JSONObject target = manifest.getJSONObject("target");
            JSONObject fullAsset = releaseAsset(release, target.getString("name"));
            if (fullAsset == null || !fullUrl.equals(fullAsset.getString("browser_download_url"))
                    || !version.equals(target.getString("versionName"))
                    || target.getLong("size") != expectedSizeBytes || expectedSizeBytes <= 0) return false;
            String targetHash = deltaHash(target, "sha256");
            if (expectedSha256 != null && !targetHash.equalsIgnoreCase(expectedSha256)) return false;
            long targetCode = target.getLong("versionCode");
            if (targetCode <= getCurrentVersionCode() || targetCode > Integer.MAX_VALUE) return false;
            org.json.JSONArray patches = manifest.getJSONArray("patches");
            if (patches.length() > 32) return false;
            String baseHash = sha256OfFile(base);
            checkDeltaActive(generation);
            for (int i = 0; i < patches.length(); i++) {
                JSONObject entry = patches.getJSONObject(i);
                if (entry.getLong("fromSize") != base.length()
                        || !deltaHash(entry, "fromSha256").equals(baseHash)) continue;
                JSONObject asset = releaseAsset(release, entry.getString("name"));
                long patchSize = entry.getLong("size");
                if (asset == null || patchSize <= 0 || patchSize >= expectedSizeBytes * 85 / 100
                        || patchSize != asset.getLong("size")) return false;
                String patchHash = deltaHash(entry, "sha256");
                patch = new File(context.getCacheDir(), "ota-" + patchHash + ".lgdelta");
                if (outFile.getParentFile().getUsableSpace() < expectedSizeBytes + patchSize + 16L * 1024 * 1024) return false;
                downloadDeltaFile(context, asset.getString("browser_download_url"), patch, patchSize, generation);
                if (!patchHash.equals(sha256OfFile(patch))) throw new java.io.IOException("Delta download hash mismatch");
                ApkDelta.apply(base, patch, restored, new ApkDelta.Control() {
                    public void check() throws java.io.IOException { checkDeltaActive(generation); }
                    public void progress(long written, long total) {
                        dlRealProgress = 80 + (int) (written * 19 / total);
                    }
                });
                checkDeltaActive(generation);
                if (restored.length() != expectedSizeBytes || !targetHash.equals(sha256OfFile(restored))) {
                    throw new java.io.IOException("Restored APK does not match release");
                }
                android.content.pm.PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(restored.getPath(), 0);
                if (archive == null || androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archive) != targetCode
                        || !version.equals(archive.versionName) || trustedSignerFingerprint(restored) == null) {
                    throw new java.io.IOException("Restored APK package/version/signer mismatch");
                }
                synchronized (downloadBindingLock) {
                    checkDeltaActive(generation);
                    expectedSha256 = targetHash;
                    versionCode = (int) targetCode;
                    NimarkoUpdateConfig.setPausedDownloadSha256(targetHash);
                    if (!restored.renameTo(outFile)) throw new java.io.IOException("Cannot commit delta APK");
                }
                patch.delete();
                FileLog.d("LinkiGram OTA: delta reconstructed and verified");
                return true;
            }
        } catch (Exception error) {
            if ((downloadCanceled || generation != downloadGeneration) && patch != null) patch.delete();
            checkDeltaActive(generation); // pause/cancel is not a failed patch; do not start full download
            FileLog.e(error);
            if (patch != null) patch.delete();
            dlRealProgress = 0;
            dlShownProgress = 0;
            FileLog.d("LinkiGram OTA: delta unavailable, falling back to full APK");
        } finally {
            restored.delete();
        }
        checkDeltaActive(generation);
        return false;
    }

    private static String readDeltaManifest(String url, int generation) throws Exception {
        HttpURLConnection connection = openApkConnection(url);
        activeConnection = connection;
        try (InputStream in = connection.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) {
                checkDeltaActive(generation);
                if (out.size() + n > MAX_RESPONSE_BYTES) throw new java.io.IOException("Delta manifest too large");
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        } finally {
            if (activeConnection == connection) activeConnection = null;
            connection.disconnect();
        }
    }

    private static void downloadDeltaFile(Context context, String url, File file, long size, int generation) throws Exception {
        long offset = file.length();
        if (offset == size) return;
        if (offset > size) { file.delete(); offset = 0; }
        HttpURLConnection connection = openApkConnection(url, offset);
        activeConnection = connection;
        try {
            boolean append = offset > 0 && connection.getResponseCode() == 206;
            if (!append) offset = 0;
            String range = connection.getHeaderField("Content-Range");
            if (append && (range == null || !range.startsWith("bytes " + offset + "-"))) {
                throw new java.io.IOException("Invalid delta range");
            }
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(file, append)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    checkDeltaActive(generation);
                    if (n > size - offset) throw new java.io.IOException("Delta exceeds declared size");
                    out.write(buffer, 0, n);
                    offset += n;
                    dlRealProgress = (int) (offset * 80 / size);
                    NimarkoUpdateConfig.setUpdateDownloadingProgress(dlRealProgress);
                    if (dlRealProgress != lastNotifProgress && dlRealProgress % 5 == 0) {
                        lastNotifProgress = dlRealProgress;
                        showProgressNotification(context, dlRealProgress);
                    }
                }
                out.getFD().sync();
            }
            if (offset != size) throw new java.io.IOException("Incomplete delta download");
        } finally {
            if (activeConnection == connection) activeConnection = null;
            connection.disconnect();
        }
    }

    private static HttpURLConnection openApkConnection(String link) throws Exception {
        return openApkConnection(link, 0);
    }

    private static boolean isHttps(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            String scheme = new URI(url).getScheme();
            return scheme != null && scheme.equalsIgnoreCase("https");
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection openApkConnection(String link, long rangeStart) throws Exception {
        String current = link;
        
        if (!isHttps(current)) throw new java.io.IOException("refusing non-https download url: " + current);
        for (int i = 0; i < 5; i++) {
            HttpURLConnection c = (HttpURLConnection) new URI(current).toURL().openConnection();
            c.setRequestProperty("User-Agent", "LinkiGram-OTA");
            c.setRequestProperty("Accept-Encoding", "identity");
            if (rangeStart > 0) c.setRequestProperty("Range", "bytes=" + rangeStart + "-");   
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            
            c.setInstanceFollowRedirects(false);
            c.connect();
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new java.io.IOException("redirect without Location");
                current = new URI(current).resolve(loc).toString();
                
                if (!isHttps(current)) throw new java.io.IOException("refusing non-https redirect target: " + current);
                continue;
            }
            if (code != 200 && code != 206) {   
                c.disconnect();
                throw new java.io.IOException("HTTP " + code);
            }
            return c;
        }
        throw new java.io.IOException("too many redirects");
    }

    private static void startProgressSmoother(int generation) {
        if (generation != downloadGeneration || boundButton(generation) == null) return;
        stopProgressSmoother();
        if (generation != downloadGeneration || boundButton(generation) == null) return;
        progressRunnable = new Runnable() {
            @Override
            public void run() {
                if (downloadCanceled || generation != downloadGeneration
                        || boundButton(generation) == null) return;
                if (dlShownProgress < dlRealProgress) {
                    dlShownProgress += Math.max(1, (dlRealProgress - dlShownProgress) / 6);
                    if (dlShownProgress > dlRealProgress) dlShownProgress = dlRealProgress;
                    updateBoundButton(generation, dlShownProgress, false);
                }
                AndroidUtilities.runOnUIThread(this, 16);
            }
        };
        AndroidUtilities.runOnUIThread(progressRunnable, 16);
    }

    private static void stopProgressSmoother() {
        if (progressRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(progressRunnable);
            progressRunnable = null;
        }
    }

    private static ButtonWithCounterView boundButton(int generation) {
        synchronized (downloadBindingLock) {
            if (activeBinding == null || activeBinding.generation != generation) return null;
            return activeBinding.button.get();
        }
    }

    private static DownloadUiOwner boundOwner(int generation) {
        synchronized (downloadBindingLock) {
            if (activeBinding == null || activeBinding.generation != generation) return null;
            return activeBinding.owner.get();
        }
    }

    private static void updateBoundButton(int generation, int progress, boolean animated) {
        ButtonWithCounterView button = boundButton(generation);
        if (button != null) {
            button.setText(LocaleController.formatString(R.string.AppUpdateDownloading, progress), animated);
        }
    }

    private static void updateBoundButtonError(int generation) {
        ButtonWithCounterView button = boundButton(generation);
        if (button != null) {
            button.setText(LocaleController.getString(R.string.UP_DownloadFailed), true);
        }
    }

    private static void dispatchDownloadComplete(int generation) {
        DownloadUiOwner owner = boundOwner(generation);
        if (owner != null) owner.onDownloadComplete();
    }

    private static void dispatchDownloadError(int generation) {
        DownloadUiOwner owner = boundOwner(generation);
        if (owner != null) owner.onDownloadError();
    }

    private static final int UPDATE_NOTIF_ID = 0x4E47;          
    private static final String UPDATE_CHANNEL = "nimarko_updates";
    private static int lastNotifProgress = -1;

    private static void ensureUpdateChannel(NotificationManager nm) {
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(UPDATE_CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(UPDATE_CHANNEL,
                    LocaleController.getString(R.string.NM_UpdateReady), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private static void showProgressNotification(Context context, int progress) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            ensureUpdateChannel(nm);
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, UPDATE_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(LocaleController.getString(R.string.NM_UpdateDownloading))
                    .setProgress(100, Math.max(0, progress), progress <= 0)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    
                    .setContentIntent(openUpdateScreenIntent(context))
                    .addAction(0, LocaleController.getString(R.string.NM_UpdatePause), pauseResumeIntent(context, true))
                    .addAction(0, LocaleController.getString(R.string.Cancel), cancelDownloadIntent(context));
            if (nm != null) nm.notify(UPDATE_NOTIF_ID, b.build());
        } catch (Throwable ignore) {}
    }

    private static void showPausedNotification(Context context, int progress) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            ensureUpdateChannel(nm);
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, UPDATE_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(LocaleController.getString(R.string.NM_UpdatePaused))
                    .setProgress(100, Math.max(0, progress), false)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setContentIntent(openUpdateScreenIntent(context))
                    .addAction(0, LocaleController.getString(R.string.NM_UpdateResume), pauseResumeIntent(context, false))
                    .addAction(0, LocaleController.getString(R.string.Cancel), cancelDownloadIntent(context));
            if (nm != null) nm.notify(UPDATE_NOTIF_ID, b.build());
        } catch (Throwable ignore) {}
    }

    private static PendingIntent pauseResumeIntent(Context context, boolean pause) {
        Intent i = new Intent(context, NimarkoUpdaterReceiver.class);
        i.setAction(pause ? NimarkoUpdaterReceiver.ACTION_PAUSE : NimarkoUpdaterReceiver.ACTION_RESUME);
        return PendingIntent.getBroadcast(context, pause ? 4 : 5, i, nmPiFlags());
    }

    private static int nmPiFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

    private static PendingIntent openUpdateScreenIntent(Context context) {
        Intent open = new Intent(context, org.telegram.ui.LaunchActivity.class);
        open.setAction("app.nimarkogram.messenger.OPEN_UPDATE");
        open.putExtra("nm_open_update", true);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 2, open, nmPiFlags());
    }

    private static PendingIntent cancelDownloadIntent(Context context) {
        Intent cancel = new Intent(context, NimarkoUpdaterReceiver.class);
        cancel.setAction(NimarkoUpdaterReceiver.ACTION_CANCEL);
        return PendingIntent.getBroadcast(context, 3, cancel, nmPiFlags());
    }

    private static void showReadyNotification(Context context, File apk) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            ensureUpdateChannel(nm);
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, UPDATE_CHANNEL)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(LocaleController.getString(R.string.NM_UpdateReady))
                    .setContentText(LocaleController.formatString(R.string.NM_UpdateReadyText, version == null ? "" : version))
                    .setAutoCancel(true)
                    .setContentIntent(openUpdateScreenIntent(context))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT);
            if (nm != null) nm.notify(UPDATE_NOTIF_ID, b.build());
        } catch (Throwable ignore) {}
    }

    private static void cancelUpdateNotification() {
        try {
            NotificationManager nm = (NotificationManager) ApplicationLoader.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(UPDATE_NOTIF_ID);
        } catch (Throwable ignore) {}
    }

    public static void installApk(Context context, String path) {
        if (context == null || path == null) return;
        File file = new File(path);
        if (!file.exists()) return;
        Context applicationContext = context.getApplicationContext();
        if (applicationContext == null) {
            applicationContext = ApplicationLoader.applicationContext;
        }
        final Context appContext = applicationContext;
        final WeakReference<Activity> activityRef =
                new WeakReference<>(AndroidUtilities.findActivity(context));
        String wantHash = wantedApkHash();
        if (!isApkValidatedCached(file, wantHash)) {
            otaQueue.postRunnable(() -> {
                boolean valid = validateApkFully(file, wantHash);
                AndroidUtilities.runOnUIThread(() -> {
                    if (valid) launchInstaller(appContext, activityRef, file);
                    else rejectInvalidApk(file);
                });
            });
            return;
        }
        launchInstaller(appContext, activityRef, file);
    }

    private static void rejectInvalidApk(File file) {
        if (file != null) file.delete();
        updateDownloaded = false;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
    }

    private static boolean canShowInstallerDialog(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed()) {
            return false;
        }
        return activity.getWindow() != null
                && activity.getWindow().getDecorView() != null
                && activity.getWindow().getDecorView().isAttachedToWindow()
                && activity.getWindow().getDecorView().getWindowToken() != null;
    }

    private static Activity resolveInstallerActivity(WeakReference<Activity> activityRef) {
        Activity activity = activityRef == null ? null : activityRef.get();
        if (canShowInstallerDialog(activity)) {
            return activity;
        }
        activity = AndroidUtilities.getActivity();
        return canShowInstallerDialog(activity) ? activity : null;
    }

    private static void launchInstaller(Context context, WeakReference<Activity> activityRef, File file) {
        if (context == null || file == null || !file.exists()) return;
        Intent install = new Intent(Intent.ACTION_VIEW);
        Uri fileUri;
        if (Build.VERSION.SDK_INT >= 24) {
            fileUri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", file);
        } else {
            fileUri = Uri.fromFile(file);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ApplicationLoader.applicationContext.getPackageManager().canRequestPackageInstalls()) {
            Activity activity = resolveInstallerActivity(activityRef);
            if (activity == null) {
                showReadyNotification(context, file);
                return;
            }
            try {
                AlertsCreator.createApkRestrictedDialog(activity, null).show();
            } catch (android.view.WindowManager.BadTokenException e) {
                FileLog.e(e);
                showReadyNotification(context, file);
            }
            return;
        }
        if (fileUri != null) {
            install.setDataAndType(fileUri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (install.resolveActivity(context.getPackageManager()) != null) {
                context.startActivity(install);
                cancelUpdateNotification();
            }
        }
    }

    public static String getOtaDirSize() {
        if (!checkDirs()) return "0 B";
        return AndroidUtilities.formatFileSize(Utilities.getDirSize(otaPath.getAbsolutePath(), 5, true), true, false);
    }

    public static void cleanOtaDir() {
        if (!checkDirs()) return;
        cleanFolder(otaPath);
    }

    public static void cleanFolder(File folder) {
        if (folder == null) return;
        if (folder.isDirectory()) {
            File[] files = folder.listFiles();
            if (files != null) for (File f : files) cleanFolder(f);
        }
        try { folder.delete(); } catch (Exception e) { FileLog.e(e); }
    }

    public static SpannableStringBuilder replaceTags(CharSequence str) {
        try {
            int start, end;
            StringBuilder stringBuilder = new StringBuilder(str);
            SpannableStringBuilder spannableStringBuilder = new SpannableStringBuilder(str);
            String symbol = "", font = "fonts/rregular.ttf";
            for (int i = 0; i < 3; i++) {
                font = switch (i) {
                    case 0 -> { symbol = "**"; yield "fonts/rmedium.ttf"; }
                    case 1 -> { symbol = "_"; yield "fonts/ritalic.ttf"; }
                    case 2 -> { symbol = "`"; yield "fonts/rmono.ttf"; }
                    default -> font;
                };
                while ((start = stringBuilder.indexOf(symbol)) != -1) {
                    stringBuilder.replace(start, start + symbol.length(), "");
                    spannableStringBuilder.replace(start, start + symbol.length(), "");
                    end = stringBuilder.indexOf(symbol);
                    if (end >= 0) {
                        stringBuilder.replace(end, end + symbol.length(), "");
                        spannableStringBuilder.replace(end, end + symbol.length(), "");
                        spannableStringBuilder.setSpan(new TypefaceSpan(AndroidUtilities.getTypeface(font)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
            }
            return spannableStringBuilder;
        } catch (Exception e) {
            FileLog.e(e);
        }
        return new SpannableStringBuilder(str);
    }

    public static void cancelDownload(Context context, long downloadId) {
        final int canceledGeneration;
        final HttpURLConnection c;
        synchronized (downloadBindingLock) {
            if (!downloading && !downloadPaused && !hasPersistedDownloadLocked()) return;
            canceledGeneration = downloadGeneration;
            downloadCanceled = true;
            downloadPaused = false;
            pausedBytes = 0;
            
            downloadGeneration++;
            c = activeConnection;
            cancelUpdateNotification();
            NimarkoUpdateConfig.setUpdateIsDownloading(false);
            NimarkoUpdateConfig.setUpdateDownloadingProgress(0f);
            NimarkoUpdateConfig.clearPausedDownload();
        }
        
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignore) {}
        }
        stopProgressSmoother();
        AndroidUtilities.runOnUIThread(() -> {
            updateBoundButtonError(canceledGeneration);
            dispatchDownloadError(canceledGeneration);
        });
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
    }

    public static void pauseDownload() {
        final HttpURLConnection c;
        synchronized (downloadBindingLock) {
            if (!downloading || downloadPaused) return;
            downloadPaused = true; 
            c = activeConnection;
        }
        
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignore) {}
        }
        stopProgressSmoother();
    }

    public static void resumeDownload(Context context) {
        if (context == null) return;
        final int resumedGeneration;
        final long resumeFrom;
        final String resumedLink;
        synchronized (downloadBindingLock) {
            
            if (downloadLink == null || (version == null || version.isEmpty())) {
                String savedLink = NimarkoUpdateConfig.getPausedDownloadLink();
                String savedVersion = NimarkoUpdateConfig.getPausedDownloadVersion();
                if (savedLink != null && !savedLink.isEmpty()) {
                    if (downloadLink == null) downloadLink = savedLink;
                    if ((version == null || version.isEmpty()) && savedVersion != null && !savedVersion.isEmpty()) {
                        version = savedVersion;
                    }
                    downloadPaused = true;   
                }
            }
            
            if (expectedSizeBytes <= 0) {
                long savedSize = NimarkoUpdateConfig.getPausedDownloadSize();
                if (savedSize > 0) expectedSizeBytes = savedSize;
            }
            if (expectedSha256 == null || expectedSha256.isEmpty()) {
                String savedHash = NimarkoUpdateConfig.getPausedDownloadSha256();
                if (savedHash != null && !savedHash.isEmpty()) expectedSha256 = savedHash;
            }
            if (downloadLink == null || version == null || version.isEmpty() || !downloadPaused) return;

            long candidate = pausedBytes;
            try {
                File partial = new File(new File(context.getExternalFilesDir(null), "ota/" + version), "update.apk");
                long onDisk = partial.exists() ? partial.length() : 0;
                if (onDisk < candidate || candidate <= 0) candidate = onDisk;
                pausedBytes = candidate;
            } catch (Exception e) {
                FileLog.e(e);
            }

            downloadPaused = false;
            downloading = true;
            resumedGeneration = ++downloadGeneration;
            activeDownloadGeneration = resumedGeneration;
            downloadCanceled = false;
            if (activeBinding != null) {
                ButtonWithCounterView button = activeBinding.button.get();
                DownloadUiOwner owner = activeBinding.owner.get();
                activeBinding = button != null && owner != null
                        ? new DownloadUiBinding(activeBinding.ownerToken, resumedGeneration, button, owner)
                        : null;
            }
            resumeFrom = pausedBytes;
            resumedLink = downloadLink;
            NimarkoUpdateConfig.setUpdateIsDownloading(true);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
        }
        AndroidUtilities.runOnUIThread(() -> startProgressSmoother(resumedGeneration));
        nmDownloadLoop(context.getApplicationContext(), resumedLink, resumeFrom,
                resumedGeneration, true);
    }

    public static class Update {
        public final String version, size, downloadURL, uploadDate, changelog;
        public final int versionCode;

        public Update(String version, int versionCode, String changelog, String size, String downloadURL, String uploadDate) {
            this.version = version;
            this.versionCode = versionCode;
            this.changelog = changelog;
            this.size = size;
            this.downloadURL = downloadURL;
            this.uploadDate = uploadDate;
        }

        public boolean isNew() {
            boolean isNew = versionCode > getCurrentVersionCode()
                    || (version != null && !version.isEmpty()
                    && compareVersions(version, getCurrentVersionName()) > 0);
            NimarkoUpdateConfig.setUpdateAvailable(isNew);
            return isNew;
        }
    }

    private static int compareVersions(String a, String b) {
        String[] left = a.replaceFirst("^v", "").split("-", 2);
        String[] right = b.replaceFirst("^v", "").split("-", 2);
        // A letter appended to the release number is a revision (2.10.3a).
        final java.util.regex.Pattern revision = java.util.regex.Pattern.compile("(?<=[0-9])[a-zA-Z]+$");
        final java.util.regex.Matcher leftRevision = revision.matcher(left[0]);
        final java.util.regex.Matcher rightRevision = revision.matcher(right[0]);
        final String leftSuffix = leftRevision.find() ? leftRevision.group() : "";
        final String rightSuffix = rightRevision.find() ? rightRevision.group() : "";
        String[] pa = left[0].substring(0, left[0].length() - leftSuffix.length()).split("\\.");
        String[] pb = right[0].substring(0, right[0].length() - rightSuffix.length()).split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            String na = i < pa.length ? pa[i] : "0";
            String nb = i < pb.length ? pb[i] : "0";
            if (!na.matches("[0-9]+") || !nb.matches("[0-9]+")) return a.compareToIgnoreCase(b);
            int order = new java.math.BigInteger(na).compareTo(new java.math.BigInteger(nb));
            if (order != 0) return order;
        }
        final int revisionOrder = leftSuffix.compareToIgnoreCase(rightSuffix);
        if (revisionOrder != 0) return revisionOrder;
        if (left.length != right.length) return left.length == 1 ? 1 : -1;
        if (left.length == 1) return 0;
        String la = left[1].toLowerCase(Locale.ROOT), lb = right[1].toLowerCase(Locale.ROOT);
        String[] stages = {"dev", "alpha", "beta", "rc"};
        int ra = stages.length, rb = stages.length;
        for (int i = 0; i < stages.length; i++) {
            if (la.startsWith(stages[i])) ra = i;
            if (lb.startsWith(stages[i])) rb = i;
        }
        if (ra != rb) return Integer.compare(ra, rb);
        java.util.regex.Matcher ma = java.util.regex.Pattern.compile("[0-9]+|[a-z]+").matcher(la);
        java.util.regex.Matcher mb = java.util.regex.Pattern.compile("[0-9]+|[a-z]+").matcher(lb);
        while (true) {
            boolean ha = ma.find(), hb = mb.find();
            if (!ha || !hb) return Boolean.compare(ha, hb);
            String ta = ma.group(), tb = mb.group();
            int order = ta.matches("[0-9]+") && tb.matches("[0-9]+")
                    ? new java.math.BigInteger(ta).compareTo(new java.math.BigInteger(tb)) : ta.compareTo(tb);
            if (order != 0) return order;
        }
    }
}
