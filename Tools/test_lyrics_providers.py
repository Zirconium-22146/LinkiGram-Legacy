#!/usr/bin/env python3
"""Run production lyrics providers, cache, and playback-search lifecycle on host Java."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
player = root / 'TMessagesProj/src/main/java/app/exteraless/player'

xml_fake = r'''package org.xmlpull.v1;
public interface XmlPullParser {
 int START_TAG=2, END_TAG=3, TEXT=4, END_DOCUMENT=1, DOCDECL=10;
 String FEATURE_PROCESS_NAMESPACES="http://xmlpull.org/v1/doc/features.html#process-namespaces";
 void setFeature(String name, boolean state) throws XmlPullParserException;
 void setInput(java.io.Reader reader) throws XmlPullParserException;
 int next() throws XmlPullParserException, java.io.IOException;
 String getName();
 String getAttributeValue(String namespace, String name);
 String getText();
 int getDepth();
}'''

xml_exception_fake = r'''package org.xmlpull.v1;
public class XmlPullParserException extends Exception {
 public XmlPullParserException(String message) { super(message); }
}'''

android_xml_fake = r'''package android.util;
import javax.xml.stream.*;
import java.io.Reader;
public final class Xml {
 public static org.xmlpull.v1.XmlPullParser newPullParser() { return new Pull(); }
 static final class Pull implements org.xmlpull.v1.XmlPullParser {
  private XMLStreamReader reader;
  private int depth = 0;
  private int lastDepth = 0;
  public void setFeature(String name, boolean state) { }
  public void setInput(Reader input) throws org.xmlpull.v1.XmlPullParserException {
   try { reader = XMLInputFactory.newInstance().createXMLStreamReader(input); }
   catch (XMLStreamException e) { throw new org.xmlpull.v1.XmlPullParserException(e.toString()); }
  }
  public int next() throws java.io.IOException {
   try {
    while (true) {
     int event = reader.next();
     switch (event) {
      case XMLStreamConstants.START_ELEMENT: depth++; lastDepth = depth; return START_TAG;
      case XMLStreamConstants.END_ELEMENT: lastDepth = depth; depth--; return END_TAG;
      case XMLStreamConstants.CHARACTERS:
      case XMLStreamConstants.CDATA:
      case XMLStreamConstants.SPACE:
      case XMLStreamConstants.ENTITY_REFERENCE: return TEXT;
      case XMLStreamConstants.END_DOCUMENT: return END_DOCUMENT;
      case XMLStreamConstants.DTD: return DOCDECL;
      default: break;
     }
    }
   } catch (XMLStreamException e) { throw new java.io.IOException(e.toString()); }
  }
  public String getName() { return reader.getLocalName(); }
  public String getAttributeValue(String namespace, String name) { return reader.getAttributeValue(namespace, name); }
  public String getText() { return reader.getText(); }
  public int getDepth() { return lastDepth; }
 }
}'''

textutils_fake = r'''package android.text;
public final class TextUtils {
 public static boolean isEmpty(CharSequence value) { return value == null || value.length() == 0; }
}'''

ttml_main = r'''import app.exteraless.player.Lyrics;
public class TtmlCheck {
 static Lyrics parse(String path) throws Exception {
  String text = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)), "UTF-8");
  return Lyrics.parse(text, Lyrics.SOURCE_ONLINE, "test");
 }
 static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
 static void check(String path, String expectedFirst) throws Exception {
  Lyrics lyrics = parse(path);
  require(lyrics != null, path + ": no lyrics parsed");
  require(lyrics.synced, path + ": not synced");
  require(lyrics.lines.size() >= 2, path + ": too few lines");
  require(lyrics.lines.get(0).text.contains(expectedFirst), path + ": first line " + lyrics.lines.get(0).text);
  long previous = -1;
  for (Lyrics.Line line : lyrics.lines) {
   require(line.time >= previous, path + ": line times are not sorted");
   previous = line.time;
   require(!line.words.isEmpty(), path + ": line without word timing: " + line.text);
   for (Lyrics.Word word : line.words) {
    require(word.time > 0, path + ": word without time");
    require(word.start == 0 || word.start > 0 && word.start < word.end && word.end <= line.text.length(), path + ": word range");
   }
  }
 }
 static void checkStructure(String path) throws Exception {
  Lyrics lyrics = parse(path);
  require(lyrics != null, path + ": no lyrics parsed");
  require(lyrics.synced, path + ": not synced");
  require(lyrics.lines.size() >= 2, path + ": too few lines");
  int words = 0;
  long previous = -1;
  for (Lyrics.Line line : lyrics.lines) {
   require(line.time >= previous, path + ": line times are not sorted");
   previous = line.time;
   words += line.words.size();
  }
  require(words >= lyrics.lines.size(), path + ": word timing lost");
  System.out.println(path + ": " + lyrics.lines.size() + " lines, " + words + " words");
 }
 public static void main(String[] args) throws Exception {
  check(args[0], "alpha");
  check(args[1], "bravo");
  check(args[2], "charlie");
  for (int i = 3; i < args.length; i++) checkStructure(args[i]);
  System.out.println("ttml fixtures passed");
 }
}'''

lrc_red_fixture = (
    '<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" '
    'xmlns:lrc="http://lrc.red/lyric-ttml-internal" lrc:timing="Word" xml:lang="en">'
    '<head><metadata><ttm:agent type="person" xml:id="v1"><ttm:name type="full">Tester</ttm:name>'
    '</ttm:agent></metadata></head><body dur="3:33.107"><div begin="18.834" end="34.908" lrc:songPart="Verse">'
    '<p begin="18.834" end="22.088" lrc:key="L1" ttm:agent="v1">'
    '<span begin="18.834" end="19.086">alpha</span> <span begin="19.086" end="19.336">beta</span>'
    '<span ttm:role="x-bg"><span begin="19.336" end="19.600">(ooh</span>'
    '<span begin="19.600" end="19.900">ooh)</span></span></p>'
    '<p begin="22.100" end="25.000" lrc:key="L2" ttm:agent="v1">'
    '<span begin="22.100" end="22.600">gamma</span> <span begin="22.600" end="23.100">delta</span></p>'
    '</div></body></tt>')

better_lyrics_fixture = (
    '<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" '
    'xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word" xml:lang="en">'
    '<head><metadata><ttm:agent type="person" xml:id="v1"><ttm:name type="full">Tester</ttm:name>'
    '</ttm:agent></metadata></head><body dur="3:58.640"><div begin="19.764" end="59.300" itunes:songPart="Verse">'
    '<p begin="0:19.764" end="0:23.000"><span begin="0:19.764" end="0:20.100">bravo</span>'
    '<span begin="0:20.100" end="0:20.500">here</span></p>'
    '<p begin="0:23.000" end="0:26.000"><span begin="0:23.000" end="0:23.500">we</span>'
    '<span begin="0:23.500" end="0:24.000">go</span></p>'
    '</div></body></tt>')

unison_fixture = (
    '<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" '
    'xmlns:ttp="http://www.w3.org/ns/ttml#parameter" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" '
    'ttp:timeBase="media" itunes:timing="Word"><head><metadata><ttm:title>Fixture</ttm:title></metadata></head>'
    '<body dur="4:18.718"><div><p begin="0:21.124" end="0:24.000">'
    '<span begin="0:21.124" end="0:21.700">charlie</span> <span begin="0:21.700" end="0:22.200">knows</span></p>'
    '<p end="0:27.000"><span begin="0:24.500" end="0:25.000">no</span>'
    '<span begin="0:25.000" end="0:25.400">begin</span></p></div></body></tt>')


ANDROID_FAKES = {
    'android/os/SystemClock.java': '''
package android.os;
public final class SystemClock {
 public static long elapsedRealtime() { return System.nanoTime() / 1_000_000; }
}''',
    'android/util/Base64.java': '''
package android.util;
public final class Base64 {
 public static final int DEFAULT = 0;
 public static byte[] decode(String value, int flags) { return java.util.Base64.getMimeDecoder().decode(value); }
}''',
    'android/util/LruCache.java': '''
package android.util;
public final class LruCache<K,V> {
 private final java.util.Map<K,V> map = new java.util.HashMap<>();
 public LruCache(int capacity) {}
 public synchronized V get(K key) { return map.get(key); }
 public synchronized V put(K key, V value) { return map.put(key, value); }
 public synchronized void evictAll() { map.clear(); }
}''',
    'android/util/AtomicFile.java': '''
package android.util;
import java.io.*;
import java.nio.file.*;
public final class AtomicFile {
 private final File file, pending;
 public AtomicFile(File file) { this.file = file; pending = new File(file + ".new"); }
 public FileInputStream openRead() throws IOException { return new FileInputStream(file); }
 public FileOutputStream startWrite() throws IOException { return new FileOutputStream(pending); }
 public void finishWrite(FileOutputStream out) throws IOException {
  out.close();
  Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
 }
 public void failWrite(FileOutputStream out) {
  try { out.close(); } catch (IOException ignored) { }
  pending.delete();
 }
}''',
    'app/nimarkogram/messenger/NimarkoConfig.java': '''
package app.nimarkogram.messenger;
public final class NimarkoConfig {
 public static volatile boolean allowed = true;
 public static boolean lrclibAllowed() { return allowed; }
}''',
    'org/telegram/messenger/AndroidUtilities.java': '''
package org.telegram.messenger;
public final class AndroidUtilities {
 public static final java.util.concurrent.BlockingQueue<Runnable> ui = new java.util.concurrent.LinkedBlockingQueue<>();
 public static void runOnUIThread(Runnable runnable) { ui.add(runnable); }
}''',
    'org/telegram/messenger/ApplicationLoader.java': '''
package org.telegram.messenger;
public final class ApplicationLoader {
 public static final ApplicationLoader applicationContext = new ApplicationLoader();
 public java.io.File getCacheDir() { return new java.io.File(System.getProperty("fixture.cache")); }
}''',
    'org/telegram/messenger/BuildVars.java': '''
package org.telegram.messenger;
public final class BuildVars { public static final String BUILD_VERSION_STRING = "fixture"; }
''',
    'org/telegram/messenger/DispatchQueue.java': '''
package org.telegram.messenger;
public final class DispatchQueue {
 public DispatchQueue(String name) {}
 public void postRunnable(Runnable runnable) { runnable.run(); }
}''',
    'org/telegram/messenger/FileLog.java': '''
package org.telegram.messenger;
public final class FileLog {
 public static final java.util.List<String> logs = new java.util.concurrent.CopyOnWriteArrayList<>();
 public static void d(String value) { logs.add(value); }
}''',
    'org/telegram/messenger/Utilities.java': '''
package org.telegram.messenger;
public final class Utilities { public static String MD5(String key) { return Integer.toHexString(key.hashCode()); } }
''',
}

REFLECTION_HELPERS = '''
 static Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
  java.lang.reflect.Method method = OnlineLyrics.class.getDeclaredMethod(name, types);
  method.setAccessible(true);
  try {
   return method.invoke(null, args);
  } catch (java.lang.reflect.InvocationTargetException error) {
   throw (Exception) error.getCause();
  }
 }
 static Lyrics found(Object result) throws Exception {
  if (result == null) return null;
  java.lang.reflect.Field field = result.getClass().getDeclaredField("lyrics");
  field.setAccessible(true);
  return (Lyrics) field.get(result);
 }
 static void check(boolean condition, String reason) {
  if (!condition) throw new AssertionError(reason);
 }
'''

NETWORK_FAKE = '''
 static final class Reply {
  final int code;
  final String body, retryAfter;
  Reply(int code, String body, String retryAfter) {
   this.code = code;
   this.body = body;
   this.retryAfter = retryAfter;
  }
 }

 static final Map<String, Reply> replies = new java.util.concurrent.ConcurrentHashMap<>();
 static final List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
 static volatile java.util.function.Function<URL, Reply> hook = url -> null;
 static void reply(String url, int code, String body) {
  replies.put(url, new Reply(code, body, null));
 }
 static void installNetwork() {
  java.net.URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler() {
   @Override protected URLConnection openConnection(URL url) {
    return new HttpURLConnection(url) {
     private Reply result;
     public void connect() {}
     public void disconnect() {}
     public boolean usingProxy() { return false; }
     public int getResponseCode() {
      requests.add(url.toString());
      result = hook.apply(url);
      if (result == null) result = replies.getOrDefault(url.toString(), new Reply(404, "", null));
      return result.code;
     }
     public String getHeaderField(String name) { return result.retryAfter; }
     public InputStream getInputStream() {
      return new ByteArrayInputStream(result.body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
     }
    };
   }
  });
 }
'''

PROVIDER_MAIN = r'''
package app.exteraless.player;

import app.nimarkogram.messenger.NimarkoConfig;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;

public class ProviderCheck {
''' + REFLECTION_HELPERS + NETWORK_FAKE + r'''
 static final Class<?> Q = OnlineLyrics.Query.class;
 static final OnlineLyrics.Query query = new OnlineLyrics.Query("Fixture Artist", "Paper Moon", "Fixture Album", 180);
 static final String LRCLIB = "https://lrclib.net/api/get?artist_name=Fixture%20Artist&track_name=Paper%20Moon&album_name=Fixture%20Album&duration=180";
 static final String LIRIQO = "https://api.liriqo-alfarrizi.my.id/v1/lyrics?title=Paper%20Moon&artist=Fixture%20Artist&duration=180";
 static final String METADATA = "{\"title\":\"Paper Moon\",\"artist\":\"Fixture Artist\",\"duration\":180}";
 static final String LRCLIB_FIXTURE = "{\"trackName\":\"Paper Moon\",\"artistName\":\"Fixture Artist\",\"duration\":180,\"syncedLyrics\":\"[00:01.237]Paper sky\"}";
 static final String LIRIQO_FIXTURE = String.format("{\"metadata\":%s,\"tracks\":[\n   {\"provider\":\"apple_music_liriqo\",\"upstreamProvider\":\"Apple Music\",\"syncLevel\":\"syllable\",\"nativeWordTiming\":true,\n    \"timed\":[{\"start\":4030,\"end\":5000,\"text\":\"after\"},\n             {\"start\":1237,\"end\":2300,\"text\":\"月 月 🌙\\nsky\",\"words\":[\n                {\"start\":1237,\"end\":1351,\"text\":\"月\"},{\"start\":1500,\"end\":1600,\"text\":\"月\"},{\"start\":1650,\"end\":2000,\"text\":\"🌙\"}]}]},\n   {\"provider\":\"lrclib\",\"syncLevel\":\"line\",\"timed\":[{\"start\":1550,\"text\":\"Other paper sky\"}]},\n   {\"provider\":\"kuwo\",\"nativeWordTiming\":true,\"plain\":\"Unverified adapter\"},\n   {\"provider\":\"migu\",\"plain\":\"Unverified adapter\"},\n   {\"provider\":\"petitlyrics\",\"plain\":\"Unverified adapter\"}\n ],\"primary\":{\"provider\":\"apple_music_liriqo\",\"plain\":\"Already listed\"}}", METADATA);

 static void matching() throws Exception {
  Class<?>[] signature = {String.class, String.class, double.class, Q};
  check((int) invoke("candidateScore", signature, "Paper Moon", "Fixture Artist", 180.0, query) >= 0, "exact");
  check((int) invoke("candidateScore", signature, "Paper Moon", "Other Artist", 181.0, query) < 0, "different artist");
  check((int) invoke("candidateScore", signature, "Paper Moon", "Fixture Artist", 186.0, query) < 0, "different track length");
  for (String variant : Arrays.asList("Live", "Cover", "Remix", "Instrumental", "Official Audio Live")) {
   check((int) invoke("candidateScore", signature, "Paper Moon (" + variant + ")", "Fixture Artist", 180.0, query) < 0,
         "different version: " + variant);
  }
  check(!query.key().equals(new OnlineLyrics.Query(query.artist, query.title, "Other Album", 180).key()), "album key");
  check(!query.key().equals(new OnlineLyrics.Query(query.artist, query.title + " (Official Audio)", query.album, 180).key()), "original title key");
  check((long) invoke("retryDelay", new Class<?>[]{String.class}, "12") == 12_000L, "Retry-After seconds");
 }

 @SuppressWarnings("unchecked")
 static void newProviderAndCache() throws Exception {
  reply(LIRIQO, 200, LIRIQO_FIXTURE);
  ArrayList<Lyrics> lyrics = (ArrayList<Lyrics>) invoke("requestLiriqo", new Class<?>[]{Q}, query);
  check(lyrics.size() == 2, "LiriQo primary and unconfirmed providers");
  Lyrics apple = lyrics.get(0);
  Lyrics.Line line = apple.lines.get(0);
  check(apple.hasWords() && apple.timing.equals("syllable") && apple.upstreamProvider.equals("Apple Music"), "native timing and attribution");
  check(!apple.cacheable && line.time == 1237 && line.endTime == 2300 && line.text.contains("\n"), "line ordering, bounds and newline");
  check(line.words.get(1).start == 2 && line.words.get(2).end == 6 && line.words.get(0).endTime == 1351, "Unicode, repeated words, segment end");

  JSONObject noNative = new JSONObject(LIRIQO_FIXTURE);
  noNative.getJSONArray("tracks").getJSONObject(0).put("nativeWordTiming", false);
  ArrayList<Lyrics> lineOnly = (ArrayList<Lyrics>) invoke("parseLiriqo", new Class<?>[]{JSONObject.class, Q}, noNative, query);
  check(lineOnly.get(0).synced && !lineOnly.get(0).hasWords(), "native flag required");
  JSONObject broken = new JSONObject(LIRIQO_FIXTURE);
  broken.getJSONArray("tracks").getJSONObject(0).getJSONArray("timed").getJSONObject(1).getJSONArray("words").getJSONObject(1).put("end", 1499);
  lineOnly = (ArrayList<Lyrics>) invoke("parseLiriqo", new Class<?>[]{JSONObject.class, Q}, broken, query);
  check(lineOnly.get(0).synced && !lineOnly.get(0).hasWords(), "invalid words keep line timing");
  JSONObject mismatch = new JSONObject(LIRIQO_FIXTURE).put("primary", JSONObject.NULL);
  mismatch.getJSONArray("tracks").getJSONObject(0).put("metadata", new JSONObject(METADATA).put("title", "Paper Moon (Live)"));
  ArrayList<Lyrics> matched = (ArrayList<Lyrics>) invoke("parseLiriqo", new Class<?>[]{JSONObject.class, Q}, mismatch, query);
  check(matched.size() == 1 && matched.get(0).sourceId.equals("lrclib"), "per-track metadata rejects a mismatched candidate");

  Class<?> cache = Class.forName("app.exteraless.player.OnlineLyrics$CacheEntry");
  java.lang.reflect.Constructor<?> constructor = cache.getDeclaredConstructor(ArrayList.class, int.class, long.class);
  constructor.setAccessible(true);
  long now = System.currentTimeMillis();
  Object entry = constructor.newInstance(lyrics, OnlineLyrics.PARTIAL, now);
  JSONObject encoded = (JSONObject) invoke("encodeCache", new Class<?>[]{cache}, entry);
  Object decoded = invoke("decodeCache", new Class<?>[]{JSONObject.class}, encoded);
  java.lang.reflect.Field field = cache.getDeclaredField("sources");
  field.setAccessible(true);
  Lyrics restored = ((ArrayList<Lyrics>) field.get(decoded)).get(0);
  check(restored.lines.get(0).words.get(0).endTime == 1351 && restored.lines.get(0).time == 1237 &&
        restored.lines.get(0).endTime == 2300 && restored.upstreamProvider.equals("Apple Music") &&
        restored.sourceId.equals("apple_music") && restored.sourceUrl.equals(apple.sourceUrl), "exact cache round trip");
  check(invoke("decodeCache", new Class<?>[]{JSONObject.class}, encoded.put("v", 12)) == null, "old cache version rejected");
  Object extinct = constructor.newInstance(null, OnlineLyrics.NOT_FOUND, now - 61_000);
  check(invoke("decodeCache", new Class<?>[]{JSONObject.class}, invoke("encodeCache", new Class<?>[]{cache}, extinct)) == null, "negative TTL");
 }

 static void existingProviders() throws Exception {
  String ttml = "<tt><body><p begin='1.237s' end='2s'><span begin='1.237s' end='1.911s'>Synthetic</span></p></body></tt>";
  reply("https://lrc.red/search.json?q=Fixture%20Artist%20Paper%20Moon", 200,
        new JSONObject().put("hits", new JSONArray().put(new JSONObject(METADATA).put("isrc", "FIXTURE"))).toString());
  reply("https://lrc.red/s/FIXTURE.ttml", 200, ttml);
  Lyrics red = found(invoke("requestLrcRed", new Class<?>[]{Q}, query));
  check(red != null && red.sourceUrl.equals("https://lrc.red/") && red.lines.get(0).words.get(0).endTime == 1911, "LRC.RED and TTML bounds");
  reply("https://lyrics-api.binimum.org/getLyrics?track=Paper%20Moon&artist=Fixture%20Artist", 200,
        new JSONObject().put("results", new JSONArray().put(new JSONObject().put("track_name", "Paper Moon")
          .put("artist_name", "Fixture Artist").put("duration", 180).put("lyricsUrl", "https://lrc.red/s/FIXTURE.ttml"))).toString());
  Lyrics binimum = found(invoke("requestBinimum", new Class<?>[]{Q}, query));
  check(binimum != null && binimum.sourceId.equals(red.sourceId), "Binimum shares catalog");
  reply("https://unison.betterlyrics.org/lyrics?song=Paper%20Moon&artist=Fixture%20Artist&album=Fixture%20Album", 200,
        new JSONObject().put("success", true).put("data", new JSONObject().put("song", "Paper Moon")
          .put("artist", "Fixture Artist").put("lyrics", ttml)).toString());
  check(found(invoke("requestUnison", new Class<?>[]{Q}, query)) != null, "Unison uses original adapter");
  reply("https://api.betterlyrics.org/getLyrics?s=Paper%20Moon&a=Fixture%20Artist&al=Fixture%20Album&d=180", 200,
        new JSONObject().put("ttml", ttml).toString());
  check(found(invoke("requestBetterLyrics", new Class<?>[]{Q}, query)) != null, "BetterLyrics uses original adapter");
  replies.clear();
 }

 static void drainUntil(java.util.function.BooleanSupplier done) throws Exception {
  long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
  while (!done.getAsBoolean() && System.nanoTime() < end) {
   Runnable callback = AndroidUtilities.ui.poll(100, TimeUnit.MILLISECONDS);
   if (callback != null) callback.run();
  }
  check(done.getAsBoolean(), "Timed out waiting for UI callback");
 }

 static void batches() throws Exception {
  requests.clear();
  reply(LRCLIB, 200, LRCLIB_FIXTURE);
  replies.put(LIRIQO, new Reply(429, "", "30"));
  hook = url -> url.getHost().equals("api.betterlyrics.org") ? new Reply(403, "", null) : null;
  List<Integer> first = new ArrayList<>();
  List<Integer> joined = new ArrayList<>();
  OnlineLyrics.fetch(query, (sources, status) -> first.add(status));
  OnlineLyrics.fetch(query, (sources, status) -> joined.add(status));
  drainUntil(() -> first.contains(OnlineLyrics.PARTIAL));
  check(first.equals(joined) && first.get(0) == OnlineLyrics.OK, "single flight and progressive delivery");
  check(Collections.frequency(requests, LRCLIB) == 1 && Collections.frequency(requests, LIRIQO) == 1, "one request per batch");
  check(requests.stream().noneMatch(url -> url.contains("musixmatch")), "no invalid lrcmux requests");
  check(FileLog.logs.contains("LinkiLyrics liriqo rate_limited") && FileLog.logs.contains("LinkiLyrics betterlyrics access_403"),
        "distinct safe network outcomes");
  OnlineLyrics.loadCached(query, (sources, status) -> {
   check(status == OnlineLyrics.PARTIAL && sources != null && sources.get(0).lines.get(0).time == 1237, "usable partial cache");
  });
  first.clear();
  OnlineLyrics.refresh(query, (sources, status) -> first.add(status));
  drainUntil(() -> first.contains(OnlineLyrics.PARTIAL));
  check(Collections.frequency(requests, LIRIQO) == 1, "429 backoff applies to refresh");

  replies.clear();
  CountDownLatch oldStarted = new CountDownLatch(1);
  CountDownLatch releaseOld = new CountDownLatch(1);
  java.util.concurrent.atomic.AtomicBoolean old = new java.util.concurrent.atomic.AtomicBoolean(true);
  hook = url -> {
   if (url.toString().equals(LRCLIB) && old.compareAndSet(true, false)) {
    oldStarted.countDown();
    try { releaseOld.await(4, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    return new Reply(200, LRCLIB_FIXTURE.replace("Paper sky", "Cancelled generation"), null);
   }
   if (url.toString().equals(LRCLIB)) return new Reply(200, LRCLIB_FIXTURE, null);
   return null;
  };
  List<Lyrics> visible = new ArrayList<>();
  OnlineLyrics.refresh(query, (sources, status) -> { throw new AssertionError("cancelled generation published"); });
  check(oldStarted.await(4, TimeUnit.SECONDS), "first A began");
  OnlineLyrics.cancel(query.key());
  OnlineLyrics.Query other = new OnlineLyrics.Query("Other Artist", "Other Song", null, 180);
  OnlineLyrics.fetch(other, (sources, status) -> { throw new AssertionError("B published after cancellation"); });
  OnlineLyrics.cancel(other.key());
  OnlineLyrics.refresh(query, (sources, status) -> {
   if (sources != null) visible.addAll(sources);
  });
  releaseOld.countDown();
  drainUntil(() -> !visible.isEmpty());
  check(visible.stream().allMatch(item -> item.lines.get(0).text.equals("Paper sky")), "A → B → A latest batch");
  OnlineLyrics.cancelAll();
  NimarkoConfig.allowed = false;
  int count = requests.size();
  OnlineLyrics.refresh(query, (sources, status) -> check(status == OnlineLyrics.DISABLED, "refresh respects consent"));
  Thread.sleep(100);
  check(requests.size() == count, "no sockets after disabling");
 }

 public static void main(String[] args) throws Exception {
  installNetwork();
  matching();
  newProviderAndCache();
  existingProviders();
  batches();
  System.out.println("Provider, matching, cache, cancellation, consent and network fixtures passed");
  System.exit(0);
 }
}
'''


def run_java_test(jar, files, main, args=(), setup=None):
    javac = shutil.which('javac')
    if not javac:
        raise SystemExit('javac is required')
    java = os.environ.get('JAVA') or str(Path(javac).with_name('java.exe' if os.name == 'nt' else 'java'))
    common = {
        'org/xmlpull/v1/XmlPullParser.java': xml_fake,
        'org/xmlpull/v1/XmlPullParserException.java': xml_exception_fake,
        'android/util/Xml.java': android_xml_fake,
        'android/text/TextUtils.java': textutils_fake,
    } | ANDROID_FAKES | files
    with tempfile.TemporaryDirectory() as tmp:
        directory = Path(tmp)
        paths = []
        for name, code in common.items():
            path = directory / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(code, encoding='utf-8')
            paths.append(path)
        paths += [player / (name + '.java') for name in
                  ('Lyrics', 'WordLyricsParser', 'OnlineLyrics', 'LyricsDeadline', 'LyricsWorkers')]
        classpath = os.pathsep.join([str(jar), tmp])
        fixture_args = setup(directory) if setup else []
        subprocess.run([javac, '-encoding', 'UTF-8', '-cp', str(jar), '-d', tmp, *map(str, paths)], check=True)
        subprocess.run([java, '-Dfixture.cache=' + tmp, '-cp', classpath, main, *args, *fixture_args],
                       check=True, timeout=25)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--json-jar', type=Path, required=True)
    parser.add_argument('--live-dir', type=Path, help='optional directory of TTML responses to structure-check')
    args = parser.parse_args()
    run_java_test(args.json_jar.resolve(),
                  {'app/exteraless/player/ProviderCheck.java': PROVIDER_MAIN},
                  'app.exteraless.player.ProviderCheck')

    def fixtures(directory):
        paths = []
        for name, fixture in [('lrc_red.ttml', lrc_red_fixture), ('better_lyrics.ttml', better_lyrics_fixture),
                              ('unison.ttml', unison_fixture)]:
            path = directory / name
            path.write_text(fixture, encoding='utf-8')
            paths.append(str(path))
        if args.live_dir:
            paths += [str(path) for path in sorted(args.live_dir.glob('*.ttml'))]
        return paths

    run_java_test(args.json_jar.resolve(), {'TtmlCheck.java': ttml_main}, 'TtmlCheck', setup=fixtures)


if __name__ == '__main__':
    main()
