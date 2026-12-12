package app.exteraless.player;

import android.text.TextUtils;
import android.util.Base64;
import android.util.LruCache;
import android.util.AtomicFile;

import app.nimarkogram.messenger.NimarkoConfig;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public final class OnlineLyrics {

    public static final int OK = 0;
    public static final int NOT_FOUND = 1;
    public static final int ERROR = 2;
    public static final int PARTIAL = 3;
    public static final int DISABLED = 4;
    static final long REQUEST_TIMEOUT_MS = 60000;

    public interface Callback {
        void onResult(ArrayList<Lyrics> sources, int status);
    }

    public static final class Query {
        public final String artist;
        public final String title;
        public final String originalTitle;
        public final String album;
        public final int duration;

        public Query(String artist, String title, String album, int duration) {
            String a = clean(artist);
            String t = clean(title);
            if (t != null) {
                t = AUDIO_EXT.matcher(t).replaceFirst("").replace('_', ' ').trim();
            }
            if (TextUtils.isEmpty(a) && t != null) {
                int dash = t.indexOf(" - ");
                if (dash > 0) {
                    a = t.substring(0, dash).trim();
                    t = t.substring(dash + 3).trim();
                }
            }
            this.artist = a;
            this.originalTitle = t;
            this.title = stripDecorations(t);
            this.album = clean(album);
            this.duration = duration;
        }

        public String key() {
            return legacyKey() + "\u0001" + keyPart(originalTitle) + "\u0001" + keyPart(album);
        }

        private static String keyPart(String value) {
            return value == null ? "" : value.toLowerCase(Locale.ROOT);
        }

        public String legacyKey() {
            return (artist == null ? "" : artist.toLowerCase(Locale.ROOT)) + "\u0001" + (title == null ? "" : title.toLowerCase(Locale.ROOT)) + "\u0001" + duration;
        }

        public boolean valid() {
            return !TextUtils.isEmpty(title);
        }
    }

    private static final class Found {
        final Lyrics lyrics;

        Found(Lyrics lyrics) {
            this.lyrics = lyrics;
        }
    }

    private static final String LIRIQO = "https://api.liriqo-alfarrizi.my.id/v1/lyrics";
    private static final String LRCLIB = "https://lrclib.net/api/";
    private static final String LRCMUX = "https://api.lrcmux.dev/get";
    private static final String NETEASE = "https://music.163.com/api/";
    private static final String QQ_SEARCH = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp";
    private static final String QQ_LYRIC = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg";
    private static final String KUGOU_SEARCH = "https://krcs.kugou.com/search";
    private static final String KUGOU_DOWNLOAD = "https://lyrics.kugou.com/download";
    private static final String LRC_RED_SEARCH = "https://lrc.red/search.json?q=";
    private static final String LRC_RED_TRACK = "https://lrc.red/s/";
    private static final String BINIMUM = "https://lyrics-api.binimum.org/getLyrics";
    private static final String UNISON = "https://unison.betterlyrics.org/lyrics";
    private static final String BETTER_LYRICS = "https://api.betterlyrics.org/getLyrics";
    private static final String LRCLIB_NAME = "LRCLIB";
    private static final String LRCMUX_NAME = "lrcmux";
    private static final String NETEASE_NAME = "NetEase";
    private static final String QQ_NAME = "QQ Music";
    private static final String KUGOU_NAME = "Kugou";
    private static final String LRC_RED_NAME = "LRC.RED";
    private static final String BINIMUM_NAME = "Binimum";
    private static final String UNISON_NAME = "Unison";
    private static final String BETTER_LYRICS_NAME = "BetterLyrics";
    private static final String BROWSER_UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    /** lrc.red asks clients to identify themselves, so the newer providers do not use the exteraless UA. */
    private static final String LINKIGRAM_UA = "LinkiGram/" + BuildVars.BUILD_VERSION_STRING + " (+https://github.com/Zirconium-22146/LinkiGram-Legacy)";
    private static final int CACHE_VERSION = 13;
    private static final int MAX_DURATION_DIFF = 3;
    private static final int MAX_FALLBACK_DURATION_DIFF = 5;
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern AUDIO_EXT = Pattern.compile("\\.(mp3|m4a|flac|ogg|oga|opus|wav|aac|alac|wma)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECORATION = Pattern.compile("\\s*[(\\[][^)\\]]*(official|lyric|video|audio|visualizer|remaster|hq|hd)[^)\\]]*[)\\]]", Pattern.CASE_INSENSITIVE);
    private static final DispatchQueue queue = new DispatchQueue("lyrics");
    private static final ExecutorService coordinators = Executors.newFixedThreadPool(3);
    private static final long CACHE_TTL_MS = 15 * 60 * 1000L;
    private static final long PARTIAL_TTL_MS = 2 * 60 * 1000L;
    private static final long MISS_TTL_MS = 60 * 1000L;
    private static final long MAX_TIMING_MS = 6 * 60 * 60 * 1000L;
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final LruCache<String, CacheEntry> memory = new LruCache<>(24);
    private static final ConcurrentHashMap<String, Batch> activeBatches = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> retryAfter = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, java.util.concurrent.Semaphore> hostSlots = new ConcurrentHashMap<>();

    private static final class CacheEntry {
        final ArrayList<Lyrics> sources;
        final long savedAt;
        final int status;

        CacheEntry(ArrayList<Lyrics> sources, int status, long savedAt) {
            this.sources = sources;
            this.status = status;
            this.savedAt = savedAt;
        }

        boolean fresh() {
            long age = System.currentTimeMillis() - savedAt;
            long ttl = status == NOT_FOUND ? MISS_TTL_MS : status == PARTIAL ? PARTIAL_TTL_MS : CACHE_TTL_MS;
            return age >= 0 && age < ttl;
        }
    }

    private static CacheEntry freshMemory(String key) {
        CacheEntry entry = memory.get(key);
        return entry != null && entry.fresh() ? entry : null;
    }

    private static final class Batch {
        final LyricsDeadline deadline = new LyricsDeadline(REQUEST_TIMEOUT_MS / 1000);
        final ArrayList<Callback> callbacks = new ArrayList<>();
        ArrayList<Lyrics> latest;
    }

    public static void clearSourceCache() {
        cancelAll();
        memory.evictAll();
        queue.postRunnable(() -> {
            File dir = new File(ApplicationLoader.applicationContext.getCacheDir(), "lrclib");
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) if (file.isFile()) file.delete();
        });
    }

    private OnlineLyrics() {
    }

    private static String clean(String s) {
        if (s == null) {
            return null;
        }
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    private static String stripDecorations(String s) {
        if (s == null) {
            return null;
        }
        String out = DECORATION.matcher(s).replaceAll("").trim();
        return out.isEmpty() ? s : out;
    }

    public static boolean knownMissing(Query query) {
        CacheEntry entry = freshMemory(query.key());
        return entry != null && entry.status == NOT_FOUND;
    }

    public static void loadCached(Query query, Callback callback) {
        String key = query.key();
        CacheEntry hit = freshMemory(key);
        if (hit != null) {
            callback.onResult(hit.sources, hit.status);
            return;
        }
        queue.postRunnable(() -> {
            CacheEntry disk = readDisk(key);
            AndroidUtilities.runOnUIThread(() -> {
                CacheEntry entry = freshMemory(key);
                if (entry == null) entry = disk;
                callback.onResult(entry == null ? null : entry.sources, entry == null ? NOT_FOUND : entry.status);
            });
        });
    }

    public static void refresh(Query query, Callback callback) {
        startBatch(query, callback);
    }

    public static void fetch(Query query, Callback callback) {
        startBatch(query, callback);
    }

    public static void cancel(String key) {
        if (key == null) return;
        Batch batch = activeBatches.remove(key);
        if (batch != null) batch.deadline.cancelAsync();
    }

    public static void cancelAll() {
        for (String key : activeBatches.keySet()) cancel(key);
    }

    // Registration, incremental delivery and final cache commits run on the UI thread.
    private static void startBatch(Query query, Callback callback) {
        if (!NimarkoConfig.lrclibAllowed()) {
            callback.onResult(null, DISABLED);
            return;
        }
        if (!query.valid()) {
            callback.onResult(null, NOT_FOUND);
            return;
        }
        String key = query.key();
        Batch existing = activeBatches.get(key);
        if (existing != null && existing.deadline.active) {
            existing.callbacks.add(callback);
            if (existing.latest != null) callback.onResult(existing.latest, OK);
            return;
        }
        Batch batch = new Batch();
        batch.callbacks.add(callback);
        activeBatches.put(key, batch);
        coordinators.execute(() -> {
            CacheEntry result = fetchAllSources(query, batch);
            AndroidUtilities.runOnUIThread(() -> {
                if (!activeBatches.remove(key, batch) || !NimarkoConfig.lrclibAllowed()) return;
                ArrayList<Lyrics> cacheable = result.sources == null ? null : new ArrayList<>(result.sources);
                if (cacheable != null) cacheable.removeIf(lyrics -> !lyrics.cacheable);
                if (result.status == NOT_FOUND || (cacheable != null && !cacheable.isEmpty())) {
                    int status = cacheable != null && cacheable.size() != result.sources.size() ? PARTIAL : result.status;
                    CacheEntry entry = new CacheEntry(cacheable, status, result.savedAt);
                    memory.put(key, entry);
                    queue.postRunnable(() -> writeDisk(key, entry));
                }
                for (Callback observer : batch.callbacks) observer.onResult(result.sources, result.status);
            });
        });
    }

    private static final class Provider {
        final String name;
        final Callable<ArrayList<Lyrics>> request;

        Provider(String name, Callable<Found> request) {
            this.name = name;
            this.request = () -> {
                Found found = request.call();
                ArrayList<Lyrics> result = new ArrayList<>();
                if (found != null) result.add(found.lyrics);
                return result;
            };
        }

        Provider(String name, Callable<ArrayList<Lyrics>> request, boolean multiple) {
            this.name = name;
            this.request = request;
        }
    }

    private static CacheEntry fetchAllSources(Query query, Batch batch) {
        ArrayList<Lyrics> results = new ArrayList<>();
        AtomicInteger failures = new AtomicInteger();
        boolean completed = runStage(query, batch, results, failures, java.util.Arrays.asList(
                new Provider("lrclib", () -> requestLrclib(query)),
                new Provider("liriqo", () -> requestLiriqo(query), true),
                new Provider("lrcmux", () -> requestLrcmux(query, null)),
                new Provider("netease", () -> requestNetease(query)),
                new Provider("qq", () -> requestQq(query))
        ));
        if (completed) {
            completed = runStage(query, batch, results, failures, java.util.Arrays.asList(
                    new Provider("kugou", () -> requestKugou(query)),
                    new Provider("lrcmux", () -> requestLrcmuxAlternatives(query, results), true),
                    new Provider("lrc.red", () -> {
                        Found found = requestLrcRed(query);
                        return found != null ? found : requestBinimum(query);
                    }),
                    new Provider("unison", () -> requestUnison(query)),
                    new Provider("betterlyrics", () -> requestBetterLyrics(query))
            ));
        }
        batch.deadline.close();
        ArrayList<Lyrics> finished;
        synchronized (results) { finished = new ArrayList<>(results); }
        sortSources(finished);
        dedupeIdentical(finished);
        boolean failed = !completed || failures.get() > 0 || batch.deadline.partial;
        int status = finished.isEmpty() ? (failed ? ERROR : NOT_FOUND) : (failed ? PARTIAL : OK);
        return new CacheEntry(finished.isEmpty() ? null : finished, status, System.currentTimeMillis());
    }

    private static boolean runStage(Query query, Batch batch, ArrayList<Lyrics> results, AtomicInteger failures, java.util.List<Provider> providers) {
        CountDownLatch latch = new CountDownLatch(providers.size());
        for (Provider provider : providers) {
            if (!batch.deadline.active) return false;
            try {
                Future<?> task = LyricsWorkers.submit(() -> collectProvider(query, batch, results, failures, latch, provider));
                batch.deadline.add(task);
            } catch (RejectedExecutionException error) {
                failures.incrementAndGet();
                latch.countDown();
            }
        }
        try {
            while (batch.deadline.active && !latch.await(100, TimeUnit.MILLISECONDS)) { }
            return batch.deadline.active;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void collectProvider(Query query, Batch batch, ArrayList<Lyrics> results,
                                        AtomicInteger failures, CountDownLatch latch, Provider provider) {
        LyricsDeadline.CURRENT.set(batch.deadline);
        try {
            if (!batch.deadline.active) return;
            ArrayList<Lyrics> found = provider.request.call();
            if (found.isEmpty()) return;
            synchronized (results) {
                if (!batch.deadline.active) return;
                results.addAll(found);
                ArrayList<Lyrics> snapshot = new ArrayList<>(results);
                sortSources(snapshot);
                dedupeIdentical(snapshot);
                AndroidUtilities.runOnUIThread(() -> {
                    if (activeBatches.get(query.key()) != batch || !NimarkoConfig.lrclibAllowed()) return;
                    batch.latest = snapshot;
                    for (Callback callback : new ArrayList<>(batch.callbacks)) callback.onResult(snapshot, OK);
                });
            }
        } catch (Exception error) {
            if (batch.deadline.active) {
                failures.incrementAndGet();
                String code = error instanceof HttpFailure ? ((HttpFailure) error).outcome() :
                        error instanceof org.json.JSONException ? "invalid_json" :
                        error instanceof java.net.SocketTimeoutException ? "timeout" : "transport";
                FileLog.d("LinkiLyrics " + provider.name + " " + code);
            }
        } finally {
            LyricsDeadline.CURRENT.remove();
            latch.countDown();
        }
    }

    private static void sortSources(ArrayList<Lyrics> list) {
        Collections.sort(list, (a, b) -> {
            int rankA = a.lines.stream().anyMatch(line -> !line.words.isEmpty()) ? 3 : a.instrumental ? -1 : (a.synced ? 2 : 0);
            int rankB = b.lines.stream().anyMatch(line -> !line.words.isEmpty()) ? 3 : b.instrumental ? -1 : (b.synced ? 2 : 0);
            if (rankA != rankB) {
                return rankB - rankA;
            }
            if (a.providerSyncRank >= 0 && b.providerSyncRank >= 0) {
                if (a.providerSyncRank != b.providerSyncRank) return b.providerSyncRank - a.providerSyncRank;
                int quality = Double.compare(b.providerQuality, a.providerQuality);
                if (quality != 0) return quality;
                String pa = a.provider.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
                String pb = b.provider.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
                boolean preferredA = pa.endsWith("polaris mono") || pa.endsWith("binimum");
                boolean preferredB = pb.endsWith("polaris mono") || pb.endsWith("binimum");
                if (preferredA != preferredB) return preferredA ? -1 : 1;
            }
            return providerPriority(a) - providerPriority(b);
        });
    }

    private static int providerPriority(Lyrics l) {
        String p = l.provider == null ? "" : l.provider;
        if (p.startsWith(LRCLIB_NAME)) return 0;
        if (p.startsWith(LRCMUX_NAME)) return 1;
        if (p.startsWith(NETEASE_NAME)) return 2;
        if (p.startsWith(QQ_NAME)) return 3;
        if (p.startsWith(KUGOU_NAME)) return 4;
        if (p.startsWith(LRC_RED_NAME)) return 5;
        if (p.startsWith(BINIMUM_NAME)) return 5;
        if (p.startsWith(UNISON_NAME)) return 6;
        if (p.startsWith(BETTER_LYRICS_NAME)) return 7;
        return 9;
    }

    /** Binimum and LRC.RED share a backend, so identical bodies would otherwise show twice. */
    private static void dedupeIdentical(ArrayList<Lyrics> list) {
        HashSet<String> catalogs = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            Lyrics lyrics = list.get(i);
            if (catalogs.contains(lyrics.sourceId)) {
                list.remove(i);
                i--;
            } else {
                catalogs.add(lyrics.sourceId);
            }
        }
    }

    private static Found requestLrclib(Query q) throws Exception {
        if (!TextUtils.isEmpty(q.artist)) {
            StringBuilder url = new StringBuilder(LRCLIB).append("get?artist_name=").append(enc(q.artist))
                    .append("&track_name=").append(enc(q.title));
            if (!TextUtils.isEmpty(q.album)) {
                url.append("&album_name=").append(enc(q.album));
            }
            if (q.duration > 0) {
                url.append("&duration=").append(q.duration);
            }
            String body = get(url.toString());
            if (body != null) {
                JSONObject candidate = new JSONObject(body);
                Found found = lrclibScore(candidate, q) < 0 ? null : fromLrclib(candidate);
                if (found != null) {
                    return found;
                }
            }
        }
        StringBuilder url = new StringBuilder(LRCLIB).append("search?track_name=").append(enc(q.title));
        if (!TextUtils.isEmpty(q.artist)) {
            url.append("&artist_name=").append(enc(q.artist));
        }
        String body = get(url.toString());
        if (body == null) {
            return null;
        }
        JSONArray arr = new JSONArray(body);
        Found best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            Found found = o == null ? null : fromLrclib(o);
            if (found == null) {
                continue;
            }
            int match = lrclibScore(o, q);
            if (match < 0) continue;
            int score = match * 4 + (found.lyrics.synced ? 2 : found.lyrics.instrumental ? 0 : 1);
            if (score > bestScore) {
                bestScore = score;
                best = found;
            }
        }
        return best;
    }

    private static int lrclibScore(JSONObject candidate, Query query) {
        return candidateScore(optString(candidate, "trackName"), optString(candidate, "artistName"),
                candidate.optDouble("duration", 0), query);
    }

    private static String optString(JSONObject o, String name) {
        if (o == null || o.isNull(name)) {
            return null;
        }
        String s = o.optString(name, null);
        return TextUtils.isEmpty(s) ? null : s;
    }

    private static Found fromLrclib(JSONObject o) {
        if (o.optBoolean("instrumental", false)) {
            return new Found(Lyrics.instrumental(Lyrics.SOURCE_ONLINE, LRCLIB_NAME));
        }
        Lyrics synced = Lyrics.parse(optString(o, "syncedLyrics"), Lyrics.SOURCE_ONLINE, LRCLIB_NAME);
        if (synced != null && synced.synced) {
            return new Found(synced);
        }
        Lyrics plain = Lyrics.parse(optString(o, "plainLyrics"), Lyrics.SOURCE_ONLINE, LRCLIB_NAME);
        if (plain != null) {
            return new Found(plain);
        }
        return synced != null ? new Found(synced) : null;
    }

    private static ArrayList<Lyrics> requestLiriqo(Query q) throws Exception {
        if (TextUtils.isEmpty(q.artist) || q.duration <= 0) return new ArrayList<>();
        String body = get(LIRIQO + "?title=" + enc(q.originalTitle) + "&artist=" + enc(q.artist) + "&duration=" + q.duration,
                null, LINKIGRAM_UA);
        return body == null ? new ArrayList<>() : parseLiriqo(new JSONObject(body), q);
    }

    private static ArrayList<Lyrics> parseLiriqo(JSONObject response, Query query) throws Exception {
        ArrayList<Lyrics> results = new ArrayList<>();
        if (!response.isNull("error")) throw new org.json.JSONException("LiriQo lookup error");
        JSONArray tracks = response.optJSONArray("tracks");
        JSONObject primary = response.optJSONObject("primary");
        if (tracks == null && primary == null) throw new org.json.JSONException("Missing LiriQo tracks");
        JSONObject metadata = response.optJSONObject("metadata");
        HashSet<String> seen = new HashSet<>();
        int count = tracks == null ? 0 : tracks.length();
        for (int i = 0; i <= count; i++) {
            JSONObject track = i == count ? primary : tracks.optJSONObject(i);
            if (track == null) continue;
            String id = optString(track, "provider");
            if (id == null || seen.contains(id)) continue;
            String name;
            switch (id) {
                case "apple_music_liriqo": name = "Apple Music"; break;
                case "lrclib": name = "LRCLIB"; break;
                default: continue;
            }
            JSONObject match = track.optJSONObject("metadata");
            if (match == null) match = track.has("title") || track.has("artist") || track.has("duration") ? track : metadata;
            if (match == null || match.optDouble("duration", 0) <= 0 ||
                    candidateScore(optString(match, "title"), optString(match, "artist"), match.optDouble("duration", 0), query) < 0) {
                continue;
            }
            String provider = "LiriQo · " + name;
            JSONArray timed = track.optJSONArray("timed");
            String granularity = track.optString("syncLevel");
            boolean nativeWords = track.optBoolean("nativeWordTiming")
                    && ("word".equals(granularity) || "syllable".equals(granularity) || "character".equals(granularity));
            Lyrics lyrics = parseTimedLines(timed, !"plain".equals(granularity), nativeWords, provider);
            if (lyrics == null) lyrics = Lyrics.plain(optString(track, "plain"), Lyrics.SOURCE_ONLINE, provider);
            if (lyrics == null) continue;
            lyrics.sourceId = "apple_music_liriqo".equals(id) ? "apple_music" : "lrclib";
            lyrics.adapterProvider = id;
            lyrics.upstreamProvider = optString(track, "upstreamProvider");
            if (lyrics.upstreamProvider == null) lyrics.upstreamProvider = optString(track, "lyricsSource");
            lyrics.sourceUrl = "https://github.com/AlFarrizi-Studio/LiriQo";
            lyrics.timing = lyrics.hasWords() ? granularity : lyrics.synced ? "line" : "plain";
            lyrics.cacheable = false;
            seen.add(id);
            results.add(lyrics);
        }
        return results;
    }

    private static ArrayList<Lyrics> requestLrcmuxAlternatives(Query query, ArrayList<Lyrics> results) throws Exception {
        ArrayList<Lyrics> alternatives = new ArrayList<>();
        HashSet<String> represented = new HashSet<>();
        synchronized (results) {
            for (Lyrics lyrics : results) represented.add(lyrics.sourceId);
        }
        Exception failure = null;
        for (String id : new String[]{"deezer", "ytmusic", "kugou"}) {
            if (represented.contains(id)) continue;
            try {
                Found found = requestLrcmux(query, id);
                if (found != null) alternatives.add(found.lyrics);
            } catch (Exception error) {
                failure = error;
                if (error instanceof HttpFailure && ((HttpFailure) error).code == 429) break;
            }
        }
        if (failure != null) {
            if (alternatives.isEmpty()) throw failure;
            LyricsDeadline deadline = LyricsDeadline.CURRENT.get();
            if (deadline != null) deadline.partial = true;
        }
        return alternatives;
    }

    private static Found requestLrcmux(Query q, String sourceId) throws Exception {
        StringBuilder url = new StringBuilder(LRCMUX).append("?title=").append(enc(q.originalTitle)).append("&level=word&format=json");
        if (sourceId != null) url.append("&sources=").append(enc(sourceId));
        if (!TextUtils.isEmpty(q.artist)) url.append("&artist=").append(enc(q.artist));
        if (!TextUtils.isEmpty(q.album)) url.append("&album=").append(enc(q.album));
        if (q.duration > 0) url.append("&duration=").append(q.duration);
        String body = get(url.toString());
        if (body == null) return null;
        JSONObject o = new JSONObject(body);
        JSONObject track = o.optJSONObject("track");
        JSONObject meta = o.optJSONObject("meta");
        if (track == null || meta == null) throw new org.json.JSONException("Missing lrcmux metadata");
        if (candidateScore(optString(track, "title"), optString(track, "artist"), track.optDouble("duration", 0), q) < 0) return null;
        JSONObject source = meta.optJSONObject("source");
        String id = source != null ? optString(source, "id") : null;
        if (id == null || (sourceId != null && !sourceId.equals(id))) return null;
        String name = optString(source, "name");
        String provider = LRCMUX_NAME + " · " + (name == null ? id : name);
        String level = meta.optString("level");
        Lyrics lyrics = meta.optBoolean("instrumental", false) ? Lyrics.instrumental(Lyrics.SOURCE_ONLINE, provider) :
                parseTimedLines(o.optJSONArray("lines"), "line".equals(level) || "word".equals(level), "word".equals(level), provider);
        if (lyrics == null) return null;
        lyrics.sourceId = id.toLowerCase(Locale.ROOT);
        lyrics.adapterProvider = id;
        lyrics.sourceUrl = optString(source, "url");
        return new Found(lyrics);
    }

    private static Lyrics parseTimedLines(JSONArray rows, boolean synced, boolean nativeWords, String provider) {
        if (rows == null) return null;
        ArrayList<Lyrics.Line> lines = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String text = row.optString("text", "");
            if (text.trim().isEmpty() && !synced) {
                plain.append('\n');
                continue;
            }
            plain.append(text).append('\n');
            long start = row.optLong("start", -1);
            if (!synced || start < 0 || start > MAX_TIMING_MS) continue;
            long end = row.optLong("end", -1);
            if (end <= start || end > MAX_TIMING_MS) end = -1;
            ArrayList<Lyrics.Word> words = new ArrayList<>();
            JSONArray tokens = nativeWords ? row.optJSONArray("words") : null;
            int cursor = 0;
            long previous = start;
            if (tokens != null) for (int j = 0; j < tokens.length(); j++) {
                JSONObject token = tokens.optJSONObject(j);
                String word = token == null ? "" : token.optString("text", "");
                long time = token == null ? -1 : token.optLong("start", -1);
                long wordEnd = token == null ? -1 : token.optLong("end", -1);
                int offset = word.trim().isEmpty() ? -1 : text.indexOf(word, cursor);
                if (offset < 0 || time < previous || time > MAX_TIMING_MS || (end >= 0 && time >= end)
                        || (wordEnd != -1 && (wordEnd <= time || wordEnd > MAX_TIMING_MS || (end >= 0 && wordEnd > end)))) {
                    words.clear();
                    break;
                }
                words.add(new Lyrics.Word(time, wordEnd, offset, offset + word.length()));
                cursor = offset + word.length();
                previous = time;
            }
            lines.add(new Lyrics.Line(start, end, text, words));
        }
        return !lines.isEmpty() && lines.stream().anyMatch(line -> !line.text.trim().isEmpty())
                ? Lyrics.synced(lines, Lyrics.SOURCE_ONLINE, provider)
                : Lyrics.plain(plain.toString(), Lyrics.SOURCE_ONLINE, provider);
    }

    private static String artistNames(JSONArray artists) {
        if (artists == null) return null;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            String name = optString(artists.optJSONObject(i), "name");
            if (name == null) continue;
            if (names.length() > 0) names.append(", ");
            names.append(name);
        }
        return names.toString();
    }

    private static Found requestNetease(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title)) {
            return null;
        }
        String keyword = (TextUtils.isEmpty(q.artist) ? "" : q.artist + " ") + q.title;
        StringBuilder url = new StringBuilder(NETEASE).append("search/get?s=").append(enc(keyword))
                .append("&type=1&limit=12&offset=0");
        JSONObject o = new JSONObject(get(url.toString(), "https://music.163.com/", BROWSER_UA));
        JSONObject result = o.optJSONObject("result");
        JSONArray songs = result == null ? null : result.optJSONArray("songs");
        if (songs == null || songs.length() == 0) {
            return null;
        }
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject s = songs.optJSONObject(i);
            if (s == null) {
                continue;
            }
            int score = candidateScore(optString(s, "name"), artistNames(s.optJSONArray("artists")), s.optLong("duration", 0) / 1000.0, q);
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        if (best == null) {
            return null;
        }
        long id = best.optLong("id", 0);
        if (id == 0) {
            return null;
        }
        int duration = (int) Math.round(best.optLong("duration", 0) / 1000.0);
        if (q.duration > 0 && duration > 0 && Math.abs(duration - q.duration) > MAX_FALLBACK_DURATION_DIFF) {
            return null;
        }
        JSONObject lo = new JSONObject(get(NETEASE + "song/lyric?id=" + id + "&lv=1&kv=1&tv=-1", "https://music.163.com/", BROWSER_UA));
        JSONObject lrc = lo.optJSONObject("lrc");
        String text = lrc == null ? null : optString(lrc, "lyric");
        if (TextUtils.isEmpty(text)) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(text, Lyrics.SOURCE_ONLINE, NETEASE_NAME);
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestQq(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title)) {
            return null;
        }
        String keyword = (TextUtils.isEmpty(q.artist) ? "" : q.artist + " ") + q.title;
        StringBuilder url = new StringBuilder(QQ_SEARCH).append("?w=").append(enc(keyword))
                .append("&format=json&n=12&p=1&g_tk=5381");
        JSONObject o = new JSONObject(get(url.toString(), "https://y.qq.com/", BROWSER_UA));
        JSONObject data = o.optJSONObject("data");
        JSONObject song = data == null ? null : data.optJSONObject("song");
        JSONArray list = song == null ? null : song.optJSONArray("list");
        if (list == null || list.length() == 0) {
            return null;
        }
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) {
                continue;
            }
            int score = candidateScore(optString(s, "songname"), artistNames(s.optJSONArray("singer")), s.optInt("interval", 0), q);
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        if (best == null) {
            return null;
        }
        int duration = best.optInt("interval", 0);
        if (q.duration > 0 && duration > 0 && Math.abs(duration - q.duration) > MAX_FALLBACK_DURATION_DIFF) {
            return null;
        }
        String mid = optString(best, "songmid");
        if (mid == null) {
            return null;
        }
        StringBuilder lyricUrl = new StringBuilder(QQ_LYRIC).append("?songmid=").append(enc(mid))
                .append("&format=json&nobase64=1&g_tk=5381");
        JSONObject lo = new JSONObject(get(lyricUrl.toString(), "https://y.qq.com/portal/player.html", BROWSER_UA));
        String text = optString(lo, "lyric");
        if (TextUtils.isEmpty(text)) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(text, Lyrics.SOURCE_ONLINE, QQ_NAME);
        if (lyrics != null) lyrics.sourceId = "qq";
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestKugou(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title)) {
            return null;
        }
        String keyword = (TextUtils.isEmpty(q.artist) ? "" : q.artist + " ") + q.title;
        StringBuilder url = new StringBuilder(KUGOU_SEARCH).append("?ver=1&man=yes&client=mobi&keyword=").append(enc(keyword));
        JSONObject o = new JSONObject(get(url.toString(), null, BROWSER_UA));
        JSONArray candidates = o.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            return null;
        }
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < candidates.length(); i++) {
            JSONObject c = candidates.optJSONObject(i);
            if (c == null) {
                continue;
            }
            long raw = c.optLong("duration", 0);
            int score = candidateScore(optString(c, "song"), optString(c, "singer"), raw > 10000 ? raw / 1000.0 : raw, q);
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) {
            return null;
        }
        long raw = best.optLong("duration", 0);
        int duration = raw > 10000 ? (int) Math.round(raw / 1000.0) : (int) raw;
        if (q.duration > 0 && duration > 0 && Math.abs(duration - q.duration) > MAX_FALLBACK_DURATION_DIFF) {
            return null;
        }
        Object id = best.opt("id");
        Object accesskey = best.opt("accesskey");
        if (id == null || accesskey == null) {
            return null;
        }
        StringBuilder download = new StringBuilder(KUGOU_DOWNLOAD).append("?ver=1&client=pc&id=").append(id)
                .append("&accesskey=").append(enc(String.valueOf(accesskey))).append("&fmt=lrc&charset=utf8");
        JSONObject d = new JSONObject(get(download.toString(), null, BROWSER_UA));
        String content = optString(d, "content");
        if (TextUtils.isEmpty(content)) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.decode(content, Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.trim().isEmpty()) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(text, Lyrics.SOURCE_ONLINE, KUGOU_NAME);
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestLrcRed(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title)) {
            return null;
        }
        String keyword = TextUtils.isEmpty(q.artist) ? q.title : q.artist + " " + q.title;
        String body = get(LRC_RED_SEARCH + enc(keyword), "https://lrc.red/", LINKIGRAM_UA);
        if (body == null) {
            return null;
        }
        JSONArray hits = new JSONObject(body).optJSONArray("hits");
        if (hits == null || hits.length() == 0) {
            return null;
        }
        String isrc = null;
        int bestScore = -1;
        for (int i = 0; i < hits.length(); i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null) {
                continue;
            }
            int score = candidateScore(optString(hit, "title"), optString(hit, "artist"), hit.optDouble("duration", 0), q);
            if (score > bestScore) {
                bestScore = score;
                isrc = optString(hit, "isrc");
            }
        }
        if (isrc == null) {
            return null;
        }
        String ttml = get(LRC_RED_TRACK + enc(isrc) + ".ttml", "https://lrc.red/", LINKIGRAM_UA);
        if (ttml == null) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(ttml, Lyrics.SOURCE_ONLINE, LRC_RED_NAME);
        if (lyrics != null) lyrics.sourceUrl = "https://lrc.red/";
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestBinimum(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title) || TextUtils.isEmpty(q.artist)) {
            return null;
        }
        String body = get(BINIMUM + "?track=" + enc(q.title) + "&artist=" + enc(q.artist),
                "https://lyrics.binimum.org/", LINKIGRAM_UA);
        if (body == null) {
            return null;
        }
        JSONArray results = new JSONObject(body).optJSONArray("results");
        if (results == null || results.length() == 0) {
            return null;
        }
        String lyricsUrl = null;
        int bestScore = -1;
        for (int i = 0; i < results.length(); i++) {
            JSONObject result = results.optJSONObject(i);
            if (result == null) {
                continue;
            }
            int score = candidateScore(optString(result, "track_name"), optString(result, "artist_name"),
                    result.optDouble("duration", 0), q);
            if (score > bestScore) {
                bestScore = score;
                lyricsUrl = optString(result, "lyricsUrl");
            }
        }
        if (lyricsUrl == null) {
            return null;
        }
        URL asset = new URL(lyricsUrl);
        if (!"https".equals(asset.getProtocol()) || !"lrc.red".equalsIgnoreCase(asset.getHost())) return null;
        String ttml = get(lyricsUrl, "https://lyrics.binimum.org/", LINKIGRAM_UA);
        if (ttml == null) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(ttml, Lyrics.SOURCE_ONLINE, BINIMUM_NAME);
        if (lyrics != null) {
            lyrics.sourceId = "lrc.red";
            lyrics.sourceUrl = "https://lrc.red/";
        }
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestUnison(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title) || TextUtils.isEmpty(q.artist)) {
            return null;
        }
        StringBuilder url = new StringBuilder(UNISON).append("?song=").append(enc(q.title))
                .append("&artist=").append(enc(q.artist));
        if (!TextUtils.isEmpty(q.album)) {
            url.append("&album=").append(enc(q.album));
        }
        String body = get(url.toString(), "https://unison.betterlyrics.org/", LINKIGRAM_UA);
        if (body == null) {
            return null;
        }
        JSONObject o = new JSONObject(body);
        JSONObject data = o.optJSONObject("data");
        if (!o.optBoolean("success", false) || data == null) {
            return null;
        }
        if (candidateScore(optString(data, "song"), optString(data, "artist"), 0, q) < 0) {
            return null;
        }
        String text = optString(data, "lyrics");
        if (text == null) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(text, Lyrics.SOURCE_ONLINE, UNISON_NAME);
        return lyrics != null ? new Found(lyrics) : null;
    }

    private static Found requestBetterLyrics(Query q) throws Exception {
        if (TextUtils.isEmpty(q.title)) {
            return null;
        }
        StringBuilder url = new StringBuilder(BETTER_LYRICS).append("?s=").append(enc(q.title));
        if (!TextUtils.isEmpty(q.artist)) {
            url.append("&a=").append(enc(q.artist));
        }
        if (!TextUtils.isEmpty(q.album)) {
            url.append("&al=").append(enc(q.album));
        }
        if (q.duration > 0) {
            url.append("&d=").append(q.duration);
        }
        String body = get(url.toString(), "https://betterlyrics.org/", LINKIGRAM_UA);
        if (body == null) {
            return null;
        }
        JSONObject o = new JSONObject(body);
        String text = optString(o, "ttml");
        if (text == null) {
            text = optString(o, "lyrics");
        }
        if (text == null) {
            return null;
        }
        Lyrics lyrics = Lyrics.parse(text, Lyrics.SOURCE_ONLINE, BETTER_LYRICS_NAME);
        return lyrics != null ? new Found(lyrics) : null;
    }

    /** Higher is a better match; negative means the candidate is a different song. */
    private static int candidateScore(String title, String artist, double duration, Query q) {
        String candidateTitle = normalize(stripDecorations(title));
        String queryTitle = normalize(q.title);
        if (candidateTitle.isEmpty() || !candidateTitle.equals(queryTitle) ||
                !versionTags(title).equals(versionTags(q.originalTitle))) return -1;
        if (!TextUtils.isEmpty(q.artist)) {
            String candidateArtist = normalize(artist);
            String queryArtist = normalize(q.artist);
            if (queryArtist.isEmpty() || !candidateArtist.equals(queryArtist)) return -1;
        } else if (q.duration <= 0 || duration <= 0) {
            return -1;
        }
        int score = TextUtils.isEmpty(q.artist) ? 40 : 60;
        if (q.duration > 0 && duration > 0) {
            int diff = (int) Math.abs(Math.round(duration) - q.duration);
            if (diff <= MAX_DURATION_DIFF) {
                score += 30 - diff * 5;
            } else if (diff <= MAX_FALLBACK_DURATION_DIFF) {
                score += 5;
            } else {
                return -1;
            }
        }
        return score;
    }

    private static HashSet<String> versionTags(String title) {
        HashSet<String> tags = new HashSet<>();
        String normalized = normalize(title);
        for (String tag : new String[]{"live", "cover", "remix", "instrumental", "acoustic", "demo", "karaoke", "sped up", "slowed"}) {
            if ((" " + normalized + " ").contains(" " + tag + " ")) tags.add(tag);
        }
        return tags;
    }

    private static String normalize(String value) {
        return value == null ? "" : NOT_WORD.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }


    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    }

    private static String get(String url) throws Exception {
        return get(url, null, null);
    }

    private static final class HttpFailure extends IOException {
        final int code;

        HttpFailure(int code) {
            this.code = code;
        }

        String outcome() {
            if (code == 401 || code == 403) return "access_" + code;
            if (code == 429) return "rate_limited";
            if (code >= 500) return "upstream_" + code;
            return "http_" + code;
        }
    }

    private static String get(String url, String referer, String userAgent) throws Exception {
        URL target = new URL(url);
        String host = target.getHost();
        java.util.concurrent.Semaphore slots = hostSlots.computeIfAbsent(host, unused -> new java.util.concurrent.Semaphore(2));
        if (!slots.tryAcquire(5, TimeUnit.SECONDS)) throw new java.net.SocketTimeoutException();
        try {
            if (!NimarkoConfig.lrclibAllowed() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
            Long until = retryAfter.get(host);
            if (until != null && until > android.os.SystemClock.elapsedRealtime()) throw new HttpFailure(429);
            HttpURLConnection connection = LyricsDeadline.track((HttpURLConnection) target.openConnection());
            try {
                connection.setConnectTimeout(8_000);
                connection.setReadTimeout(10_000);
                connection.setRequestProperty("User-Agent", userAgent != null ? userAgent : LINKIGRAM_UA);
                connection.setRequestProperty("Accept", "application/json");
                if (referer != null) connection.setRequestProperty("Referer", referer);
                int code = connection.getResponseCode();
                if (code == 404) return null;
                if (code == 429 || code == 503) {
                    long delay = retryDelay(connection.getHeaderField("Retry-After"));
                    if (delay > 0) retryAfter.merge(host, android.os.SystemClock.elapsedRealtime() + delay, Math::max);
                }
                if (code < 200 || code >= 300) throw new HttpFailure(code);
                try (InputStream in = connection.getInputStream()) {
                    return readAll(in);
                }
            } finally {
                connection.disconnect();
                LyricsDeadline.untrack(connection);
            }
        } finally {
            slots.release();
        }
    }

    private static long retryDelay(String header) {
        if (header == null) return 30_000;
        try {
            long seconds = Long.parseLong(header.trim());
            return Math.min(Long.MAX_VALUE / 2000L, Math.max(0, seconds)) * 1000L;
        } catch (NumberFormatException ignored) {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
            format.setLenient(false);
            try {
                java.util.Date date = format.parse(header);
                return date == null ? 30_000 : Math.max(0, date.getTime() - System.currentTimeMillis());
            } catch (java.text.ParseException invalid) {
                return 30_000;
            }
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > MAX_RESPONSE_BYTES) throw new IOException("Lyrics response too large");
            out.write(buf, 0, n);
        }
        return out.toString("UTF-8");
    }

    private static File cacheFile(String key) {
        File dir = new File(ApplicationLoader.applicationContext.getCacheDir(), "lrclib");
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return new File(dir, Utilities.MD5(key) + ".json");
    }

    private static CacheEntry readDisk(String key) {
        try {
            File file = cacheFile(key);
            if (file == null || !file.exists()) return null;
            try (FileInputStream in = new AtomicFile(file).openRead()) {
                return decodeCache(new JSONObject(readAll(in)));
            }
        } catch (Exception error) {
            FileLog.d("LinkiLyrics invalid_cache");
            return null;
        }
    }

    private static CacheEntry decodeCache(JSONObject data) throws Exception {
        if (data.optInt("v") != CACHE_VERSION) return null;
        long savedAt = data.getLong("savedAt");
        int status = data.getInt("status");
        if (status != OK && status != PARTIAL && status != NOT_FOUND) return null;
        ArrayList<Lyrics> sources = status == NOT_FOUND ? null : new ArrayList<>();
        CacheEntry entry = new CacheEntry(sources, status, savedAt);
        if (!entry.fresh()) return null;
        if (sources == null) return entry;
        JSONArray records = data.getJSONArray("sources");
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.getJSONObject(i);
            String provider = record.getString("provider");
            JSONArray rows = record.getJSONArray("lines");
            boolean synced = record.getBoolean("synced");
            Lyrics lyrics;
            if (record.getBoolean("instrumental")) {
                lyrics = Lyrics.instrumental(Lyrics.SOURCE_ONLINE, provider);
            } else if (synced) {
                ArrayList<Lyrics.Line> lines = new ArrayList<>();
                for (int j = 0; j < rows.length(); j++) {
                    JSONObject row = rows.getJSONObject(j);
                    long start = row.getLong("start");
                    if (start < 0 || start > MAX_TIMING_MS) continue;
                    ArrayList<Lyrics.Word> words = new ArrayList<>();
                    JSONArray tokens = row.getJSONArray("words");
                    for (int k = 0; k < tokens.length(); k++) {
                        JSONArray token = tokens.getJSONArray(k);
                        words.add(new Lyrics.Word(token.getLong(0), token.getLong(1), token.getInt(2), token.getInt(3)));
                    }
                    lines.add(new Lyrics.Line(start, row.optLong("end", -1), row.getString("text"), words));
                }
                lyrics = lines.isEmpty() ? null : Lyrics.synced(lines, Lyrics.SOURCE_ONLINE, provider);
            } else {
                StringBuilder text = new StringBuilder();
                for (int j = 0; j < rows.length(); j++) text.append(rows.getJSONObject(j).getString("text")).append('\n');
                lyrics = Lyrics.plain(text.toString(), Lyrics.SOURCE_ONLINE, provider);
            }
            if (lyrics == null) continue;
            lyrics.sourceId = record.getString("id");
            lyrics.adapterProvider = optString(record, "adapter");
            lyrics.upstreamProvider = optString(record, "upstream");
            lyrics.sourceUrl = optString(record, "url");
            lyrics.timing = optString(record, "timing");
            sources.add(lyrics);
        }
        return sources.isEmpty() ? null : entry;
    }

    private static JSONObject encodeCache(CacheEntry entry) throws Exception {
        JSONObject data = new JSONObject();
        data.put("v", CACHE_VERSION).put("savedAt", entry.savedAt).put("status", entry.status);
        JSONArray records = new JSONArray();
        if (entry.sources != null) for (Lyrics lyrics : entry.sources) {
            JSONObject record = new JSONObject();
            record.put("provider", lyrics.provider).put("id", lyrics.sourceId).put("adapter", lyrics.adapterProvider)
                    .put("upstream", lyrics.upstreamProvider).put("url", lyrics.sourceUrl).put("timing", lyrics.timing)
                    .put("instrumental", lyrics.instrumental).put("synced", lyrics.synced);
            JSONArray rows = new JSONArray();
            for (Lyrics.Line line : lyrics.lines) {
                JSONArray words = new JSONArray();
                for (Lyrics.Word word : line.words) {
                    words.put(new JSONArray().put(word.time).put(word.endTime).put(word.start).put(word.end));
                }
                rows.put(new JSONObject().put("start", line.time).put("end", line.endTime)
                        .put("text", line.text).put("words", words));
            }
            records.put(record.put("lines", rows));
        }
        return data.put("sources", records);
    }

    private static void writeDisk(String key, CacheEntry entry) {
        File file = cacheFile(key);
        if (file == null) return;
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = null;
        try {
            byte[] bytes = encodeCache(entry).toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_RESPONSE_BYTES) return;
            out = atomic.startWrite();
            out.write(bytes);
            atomic.finishWrite(out);
        } catch (Exception error) {
            if (out != null) atomic.failWrite(out);
            FileLog.d("LinkiLyrics cache_write_failed");
        }
    }
}
