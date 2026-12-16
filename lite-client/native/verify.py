#!/usr/bin/env python3
"""Audit JNI in each builder, then verify the merged inputs and packaged APK."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / 'native/dependencies.json').read_text())
PACKAGE = ROOT / '.native/package'
LIB = 'libtdjsonjava.so'
ABI = {
    'arm64-v8a': dict(machine='AArch64', bits='ELF64', triple='aarch64-linux-android', openssl='android-arm64'),
    'armeabi-v7a': dict(machine='ARM', bits='ELF32', triple='arm-linux-androideabi', openssl='android-arm'),
}


def sha(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def sdk_tools():
    sdk = Path(os.environ['ANDROID_HOME']).resolve()
    ndk = sdk / 'ndk' / LOCK['android']['ndk']
    return ndk, ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin'


def stamp(abi, digest):
    recipe = {name: sha(ROOT / 'native' / name) for name in
              ('build.py', 'CMakeLists.txt', 'route_guard.c', 'route_probe.c')}
    return dict(abi=abi, inputs=LOCK, recipe=recipe, sha256=digest)


def symbols(text, undefined):
    result = set()
    for line in text.splitlines():
        parts = line.split()
        if len(parts) < 8 or not parts[0].endswith(':') or parts[4] not in ('GLOBAL', 'WEAK'):
            continue
        if (parts[6] == 'UND') != undefined or (undefined and parts[4] == 'WEAK'):
            continue
        result.add(parts[7].split('@')[0])
    return result


def inspect_elf(path, abi):
    _, llvm = sdk_tools()
    def read(file, *args):
        return subprocess.check_output([llvm / 'llvm-readelf', '-W', *args, file], text=True)
    spec = ABI[abi]
    header = read(path, '-h')
    for key, value in [('Machine', spec['machine']), ('Class', spec['bits']), ('Type', 'DYN')]:
        if not re.search(rf'{key}:\s+{value}\b', header):
            raise ValueError(f'{abi}: unexpected {key}')
    loads = [l.split() for l in read(path, '-l').splitlines() if l.strip().startswith('LOAD ')]
    if not loads or (abi == 'arm64-v8a' and any(int(l[-1], 0) < 16384 for l in loads)):
        raise ValueError(f'{abi}: missing or misaligned load segment')
    dyn = read(path, '-d')
    deps = re.findall(r'\(NEEDED\).*?\[([^]]+)\]', dyn)
    if not deps or 'TEXTREL' in dyn:
        raise ValueError(f'{abi}: missing dependencies or text relocations')
    syms = read(path, '--dyn-syms')
    required = {'JNI_OnLoad', 'Java_org_linkigram_lite_transport_NativeRoute_changePort',
                'Java_org_linkigram_lite_transport_NativeRoute_routesLinked'}
    if not required.issubset(symbols(syms, False)):
        raise ValueError('Missing JNI entry point or route guard')
    imports = symbols(syms, True)
    stubs = llvm.parent / 'sysroot/usr/lib' / spec['triple'] / str(LOCK['android']['minApi'])
    for name in deps:
        if not re.fullmatch(r'lib[a-zA-Z0-9_+.-]+\.so', name) or not (stubs / name).is_file():
            raise ValueError(f'{abi}: non-platform dependency {name}')
        imports -= symbols(read(stubs / name, '--dyn-syms'), False)
    if imports:
        raise ValueError(f'{abi}: strong imports missing from API 21: {sorted(imports)}')
    print(abi, 'JNI_OnLoad, segments, API 21 direct dependencies:', *deps)


def payload(base=PACKAGE):
    libs = base / 'jniLibs'
    expected = {libs / abi / LIB for abi in ABI}
    if {p for p in libs.rglob('*') if p.is_file()} != expected:
        raise ValueError('Expected exactly two ARM JNI libraries')
    for abi in ABI:
        binary = libs / abi / LIB
        assets = base / 'assets/native' / abi
        if json.loads((assets / 'build.json').read_text()) != stamp(abi, sha(binary)):
            raise ValueError(f'{abi}: stale lock or changed library')
        for name in ('OpenSSL.txt', 'TDLib.txt'):
            if not (assets / name).read_text().strip():
                raise ValueError(f'{abi}: missing license')


def check_apk(path, base=PACKAGE):
    payload(base)
    with ZipFile(path) as apk:
        actual = sorted(n for n in apk.namelist() if n.startswith('lib/'))
        expected = sorted(f'lib/{abi}/{LIB}' for abi in ABI)
        if actual != expected or apk.testzip():
            raise ValueError('Unexpected or corrupt native APK contents')
        for abi in ABI:
            with apk.open(f'lib/{abi}/{LIB}') as f:
                digest = hashlib.file_digest(f, 'sha256').hexdigest()
            if digest != sha(base / 'jniLibs' / abi / LIB):
                raise ValueError(f'{abi}: APK differs from verified binary')
            for name in ('OpenSSL.txt', 'TDLib.txt', 'build.json'):
                member = f'assets/native/{abi}/{name}'
                if apk.read(member) != (base / member).read_bytes():
                    raise ValueError(f'{member}: APK metadata mismatch')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('target', help='payload or path to the native debug APK')
    arg = parser.parse_args().target
    if arg == 'payload':
        payload()
    else:
        check_apk(Path(arg))
    print('PASS:', arg)
