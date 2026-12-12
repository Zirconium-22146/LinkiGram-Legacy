#!/usr/bin/env python3
"""Run the production lrcmux request and normalized response parser on host Java."""

import argparse
from pathlib import Path

from test_lyrics_providers import NETWORK_FAKE, REFLECTION_HELPERS, run_java_test


MAIN = r'''
package app.exteraless.player;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

public class LrcmuxCheck {
''' + REFLECTION_HELPERS + NETWORK_FAKE + r'''
 static final String URL = "https://api.lrcmux.dev/get?title=Song&level=word&format=json&sources=deezer&artist=Artist&duration=180";
 static final Class<?>[] SIGNATURE = {OnlineLyrics.Query.class, String.class};
 static final String BODY = "{\"track\":{\"title\":\"Song\",\"artist\":\"Artist\",\"duration\":180},\n  \"meta\":{\"level\":\"word\",\"source\":{\"id\":\"deezer\",\"name\":\"Deezer\",\"url\":\"https://www.deezer.com/track/1\"}},\n  \"lines\":[{\"start\":1207,\"end\":2450,\"text\":\"Hello world\",\"words\":[\n            {\"text\":\"Hello\",\"start\":1207,\"end\":1680},{\"text\":\"world\",\"start\":1700,\"end\":2400}]}]}";
 public static void main(String[] args) throws Exception {
  installNetwork();
  OnlineLyrics.Query query = new OnlineLyrics.Query("Artist", "Song", null, 180);
  reply(URL, 200, BODY);
  Lyrics lyrics = found(invoke("requestLrcmux", SIGNATURE, query, "deezer"));
  check(requests.equals(Arrays.asList(URL)), "lrcmux URL");
  check(lyrics.sourceId.equals("deezer") && lyrics.provider.equals("lrcmux · Deezer") &&
        lyrics.sourceUrl.equals("https://www.deezer.com/track/1"), "source fields");
  Lyrics.Line line = lyrics.lines.get(0);
  check(line.time == 1207 && line.endTime == 2450 && line.words.size() == 2 &&
        line.words.get(1).time == 1700 && line.words.get(1).start == 6 &&
        line.words.get(0).endTime == 1680, "millisecond timings");
  reply(URL, 200, BODY.replace("\"text\":\"world\"", "\"text\":\"wrong\""));
  check(!found(invoke("requestLrcmux", SIGNATURE, query, "deezer")).hasWords(), "invalid word retains line");
  reply(URL, 200, BODY.replace("\"artist\":\"Artist\"", "\"artist\":\"Another\""));
  check(invoke("requestLrcmux", SIGNATURE, query, "deezer") == null, "wrong artist");
  reply(URL, 200, BODY.replace("\"duration\":180", "\"duration\":1750"));
  check(invoke("requestLrcmux", SIGNATURE, query, "deezer") == null, "wrong duration");
  reply(URL, 200, BODY.replace("\"level\":\"word\"", "\"level\":\"none\""));
  check(!found(invoke("requestLrcmux", SIGNATURE, query, "deezer")).synced, "plain stays plain");
  System.out.println("lrcmux identity, matching, and word fixtures passed");
 }
}
'''


parser = argparse.ArgumentParser()
parser.add_argument('--json-jar', type=Path, required=True)
args = parser.parse_args()
run_java_test(args.json_jar.resolve(),
              {'app/exteraless/player/LrcmuxCheck.java': MAIN}, 'app.exteraless.player.LrcmuxCheck')
