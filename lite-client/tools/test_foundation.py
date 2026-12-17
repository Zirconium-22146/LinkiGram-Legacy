#!/usr/bin/env python3
"""Host policy checks; not an Android build or device test."""
from pathlib import Path
import json
import os
import subprocess
import tempfile
import sys
import re
import shutil
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
for path in (ROOT / 'app/src').rglob('AndroidManifest.xml'):
    assert not any(x.tag.startswith('uses-permission') for x in ET.parse(path).getroot()), path
app = manifest.find("application")
assert app.get(ANDROID + "allowBackup") == "false"
assert app.get(ANDROID + "usesCleartextTraffic") == "false"
assert app.find("activity").get(ANDROID + "exported") == "true"
build = (ROOT / "app/build.gradle").read_text()
assert "applicationId 'org.linkigram.lite'" in build
assert "applicationIdSuffix '.debug'" in build
assert "minSdk 21" in build
assert "clientCheckImplementation project(':transport')" in build
assert "debugImplementation project(':chat-model')" in build
assert "debugImplementation project(':transport')" not in build
for source in ('app/src/preview', 'app/src/chatUi', 'chat-model/src/main', 'stream-crypto/src/main'):
    for java in (ROOT / source).rglob('*.java'):
        assert not re.search(r'\b(JsonClient|ClientLoop|NativeRoute|okhttp3|java\.net)\b', java.read_text()), java
assert "'compileClientCheckJavaWithJavac'" in build
assert "'LITE_API_ID', '0'" in build
for abi in ("armeabi-v7a", "arm64-v8a"):
    assert abi in build
for name in ("LITE_KEYSTORE_PATH", "LITE_KEYSTORE_PASSWORD", "LITE_KEY_ALIAS", "LITE_KEY_PASSWORD"):
    assert name in build
assert "throw new GradleException" in build
assert "signingConfigs.debug" not in build
settings = (ROOT / "settings.gradle").read_text()
assert "include ':app'" in settings
assert "TMessagesProj" not in settings and "buildSrc" not in settings
lock = json.loads((ROOT / "native/dependencies.json").read_text())
assert len(lock["tdlib"]["revision"]) == 40
assert lock["android"]["minApi"] == 21
assert lock["tdlib"]["interface"] == "JSONJava"
wrapper = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text()
assert "gradle-8.9-bin.zip" in wrapper and "distributionSha256Sum=" in wrapper
activity = (ROOT / "app/src/main/java/org/linkigram/lite/MainActivity.java").read_text()
assert 'if (BuildConfig.NATIVE_PROBE)' in activity
assert 'JsonClient.execute(request)' in activity
for java in (ROOT / 'app/src/main/java/org/linkigram').rglob('*.java'):
    assert not re.search(r'\b(createClientId|send|receive)\s*\(', java.read_text()), java
assert set(lock['android']['abis']) == {'arm64-v8a', 'armeabi-v7a'}
assert re.fullmatch('[a-f0-9]{64}', lock['openssl']['sha256'])
source = ROOT / "app/src/main/java/org/linkigram/lite/transport/ConnectionGate.java"
with tempfile.TemporaryDirectory(prefix="lite-foundation-") as temp:
    directory = Path(temp)
    harness = directory / "GateTest.java"
    harness.write_text("""
import org.linkigram.lite.transport.ConnectionGate;
public class GateTest {
    public static void main(String[] args) {
        ConnectionGate gate = new ConnectionGate();
        if (gate.canAuthorize()) throw new AssertionError("Authorization enabled");
        if (gate.getState() != ConnectionGate.State.TRANSPORT_NOT_IMPLEMENTED)
            throw new AssertionError("Unexpected state");
        try {
            gate.requireAuthorizationAllowed();
            throw new AssertionError("Fail-closed guard did not throw");
        } catch (IllegalStateException expected) { }
        if (gate.canAuthorize()) throw new AssertionError("Guard changed state");
    }
}
""")
    subprocess.run(["javac", "--release", "8", "-d", temp, str(source), str(harness)], check=True)
    subprocess.run(["java", "-cp", temp, "GateTest"], check=True)
    compiler = shutil.which('cc') or shutil.which('tcc')
    if not compiler:
        raise RuntimeError('Host C compiler required to check TDLib routing')
    test = directory / 'route-test'
    subprocess.run([compiler, '-pthread', str(ROOT / 'native/test_route_guard.c'), '-o', test], check=True)
    subprocess.run([test], check=True)
    print('PASS: default-deny sockets, loopback port restriction, route revocation and numeric DNS')
    if shutil.which('cc'):
        # GNU ld and lld implement --wrap. Deliberately omit each flag in turn to
        # ensure the probe can detect an incorrectly linked binary without I/O.
        functions = ('socket', 'connect', 'getaddrinfo')
        for omitted in (None, *functions):
            flags = ['-Wl,--wrap=' + name for name in functions if name != omitted]
            if omitted:
                flags.append(f'-D__real_{omitted}={omitted}')
            subprocess.run(['cc', '-O2', '-pthread', '-DROUTE_HOST_TEST', *flags,
                            ROOT / 'native/route_guard.c', ROOT / 'native/route_probe.c', '-o', test], check=True)
            assert subprocess.run([test]).returncode == int(omitted is not None), omitted
        print('PASS: actual linker wrapping and independent missing-wrapper cases')
    elif os.environ.get('GITHUB_ACTIONS') == 'true':
        raise RuntimeError('CI requires a C compiler with --wrap support')
    transport = ROOT / 'transport/src/main/java/org/linkigram/lite/transport'
    crypto = ROOT / 'stream-crypto/src/main/java/org/linkigram/lite/crypto/CtrStream.java'
    subprocess.run(['javac', '--release', '8', '-d', temp, crypto, transport / 'Relay.java',
                    transport / 'LoopbackBridge.java', ROOT / 'tools/BridgeTest.java'], check=True)
    subprocess.run(['java', '-cp', temp, 'org.linkigram.lite.transport.BridgeTest'], check=True, timeout=30)
print("PASS: offline manifest, independent identity, signing contract, native pin and production deny gate")
subprocess.run([sys.executable, str(ROOT / 'tools/test_probe.py')], check=True)
