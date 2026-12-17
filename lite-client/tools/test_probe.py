"""Offline request contract, linker failures and packaging regressions."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'native'))
from verify import ABI, LIB, LOCK, check_apk, payload, sha, stamp, symbols


def reject(call, *args):
    try:
        call(*args)
    except ValueError:
        return
    raise AssertionError('Invalid input accepted')


with tempfile.TemporaryDirectory() as tmp:
    base = Path(tmp)
    harness = base / 'ProbeTest.java'
    harness.write_text(r'''
package org.linkigram.lite;
public class ProbeTest {
    static void check(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        String version = args[0], sha = args[1];
        int[] count = {0};
        String result = TdProbe.check(request -> {
            switch (count[0]++) {
                case 0: check(request.equals("{\"@type\":\"getOption\",\"name\":\"version\"}")); return version;
                case 1: check(request.equals("{\"@type\":\"getOption\",\"name\":\"commit_hash\"}")); return sha;
                default: throw new AssertionError();
            }
        }, version, sha);
        check(count[0] == 2 && result.contains(version) && result.contains(sha.substring(0, 8)));
        check(TdProbe.check(r -> null, version, sha).startsWith("Ошибка"));
        check(TdProbe.check(r -> version, version, sha).startsWith("Ошибка"));
        check(TdProbe.check(r -> {throw new UnsatisfiedLinkError();}, version, sha).startsWith("Ошибка"));
        check(TdProbe.check(r -> {throw new Exception();}, version, sha).startsWith("Ошибка"));
    }
}
''')
    src = ROOT / 'app/src/main/java/org/linkigram/lite/TdProbe.java'
    subprocess.run(['javac', '--release', '8', '-d', tmp, src, harness], check=True)
    subprocess.run(['java', '-cp', tmp, 'org.linkigram.lite.ProbeTest', LOCK['tdlib']['version'],
                    LOCK['tdlib']['revision']], check=True)
    sample = '''1: 0 0 FUNC GLOBAL DEFAULT UND read@LIBC (2)
2: 0 0 FUNC WEAK DEFAULT UND optional
3: 0 0 FUNC GLOBAL DEFAULT 10 JNI_OnLoad'''
    assert symbols(sample, True) == {'read'} and symbols(sample, False) == {'JNI_OnLoad'}
    reject(payload, base)
    apk = base / 'probe.apk'
    with ZipFile(apk, 'w') as archive:
        for abi in ABI:
            binary = base / 'jniLibs' / abi / LIB
            binary.parent.mkdir(parents=True)
            binary.write_bytes(abi.encode())
            archive.write(binary, f'lib/{abi}/{LIB}')
            assets = base / 'assets/native' / abi
            assets.mkdir(parents=True)
            for name in ('TDLib.txt', 'OpenSSL.txt'):
                (assets / name).write_text('test')
            (assets / 'build.json').write_text(json.dumps(stamp(abi, sha(binary))))
            for f in assets.iterdir():
                archive.write(f, f.relative_to(base))
    check_apk(apk, base)
    with ZipFile(apk, 'a') as archive:
        archive.writestr('lib/x86/libextra.so', b'bad')
    reject(check_apk, apk, base)
    binary.write_bytes(b'changed')
    reject(payload, base)
print('PASS: offline probe, wrong revision, JNI failure, ARM package and tamper checks')
