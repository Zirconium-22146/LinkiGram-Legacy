#!/usr/bin/env python3
"""Exercise the production AI response readers with in-memory Okio bodies."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
NETWORK = ROOT / "TMessagesProj/src/main/java/app/exteraless/ai/network"

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--classpath", required=True, help="org.json, Okio and Kotlin runtime jars")
args = parser.parse_args()
source = (NETWORK / "Client.java").read_text()
methods = source[source.index("    private void readStream("):source.index("    private static String readErrorMessage(")]
constants = "\n".join(line for line in source.splitlines()
                      if "private static final" in line and
                      (" STREAM_SYMBOLS_LIMIT " in line or " REASONING_FIELDS " in line))
fixture = r'''
import java.io.IOException;
import org.json.*;
import okio.Buffer;
import okio.BufferedSource;
import app.exteraless.ai.network.*;

public class Check {
    record ResponseBody(String value) {
        BufferedSource source() { return new Buffer().writeUtf8(value); }
        String string() { return value; }
    }

    static class TextUtils {
        static boolean isEmpty(String value) { return value == null || value.isEmpty(); }
    }

    static class Result implements GenerationCallback {
        String chunks = "", reasoning = "", response;
        int thinking;

        public void onChunk(String value) { chunks += value; }
        public void onReasoning(String value) { reasoning += value; }
        public void onResponse(String value) { response = value; }
        public void onThinking() { thinking++; }
        public void onError(int code, String message) { throw new AssertionError(message); }
    }

    private void notifyThinking(GenerationCallback callback) { callback.onThinking(); }
    private void notifyChunk(GenerationCallback callback, String chunk) { callback.onChunk(chunk); }
    private void notifyReasoning(GenerationCallback callback, String chunk) { callback.onReasoning(chunk); }
    private void notifyResponse(String id, GenerationCallback callback, String text) { callback.onResponse(text); }
    private void notifyError(String id, GenerationCallback callback, int code, String text) { callback.onError(code, text); }

    static void expect(Object actual, Object expected) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) throws Exception {
        Check reader = new Check();
        Result streaming = new Result();
        reader.readStream("", new ResponseBody(
            "data: {\"choices\":[{\"delta\":{\"content\":\"Hello \",\"reasoning_content\":\"plan\"}}]}\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"world\"}}]}"
        ), streaming);
        expect(streaming.response, "Hello world");
        expect(streaming.chunks, "Hello world");
        expect(streaming.reasoning, "plan");
        expect(streaming.thinking, 1);

        Result single = new Result();
        reader.readSingle("", new ResponseBody(
            "{\"choices\":[{\"message\":{\"content\":\"<think>step</think>Answer\",\"reasoning\":\"plan \"}}]}"
        ), single);
        expect(single.response, "Answer");
        expect(single.reasoning, "plan step");
        expect(single.thinking, 1);
    }
'''
with tempfile.TemporaryDirectory(prefix="linkigram-ai-response-") as directory:
    path = Path(directory) / "Check.java"
    path.write_text(fixture + constants + "\n" + methods + "}", encoding="utf-8")
    subprocess.run(["javac", "-encoding", "UTF-8", "-cp", args.classpath, "-d", directory, str(path),
                    str(NETWORK / "ReasoningFilter.java"), str(NETWORK / "GenerationCallback.java")], check=True)
    subprocess.run(["java", "-cp", directory + os.pathsep + args.classpath, "Check"], check=True)
print("PASS: combined AI deltas, final line without newline and non-streaming reasoning")
