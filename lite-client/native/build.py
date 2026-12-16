#!/usr/bin/env python3
"""Build exactly one ARM target in an isolated Linux Actions job."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from verify import ABI, LIB, LOCK, PACKAGE, ROOT, inspect_elf, sdk_tools, sha, stamp


def run(cwd, *args, env=None):
    print('+', *args, flush=True)
    subprocess.run(args, cwd=cwd, env=env, check=True)


def fetch(work):
    td, ssl = LOCK['tdlib'], LOCK['openssl']
    source = work / 'td'
    run(work, 'git', 'init', '-q', source)
    run(source, 'git', 'fetch', '--depth=1', '--no-tags', td['repository'], td['revision'])
    run(source, 'git', 'checkout', '--detach', 'FETCH_HEAD')
    revision = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=source, text=True).strip()
    if revision != td['revision']:
        raise ValueError('Unexpected TDLib revision')
    java = Path('org/drinkless/tdlib/JsonClient.java')
    if (source / 'example/java' / java).read_bytes() != (ROOT / 'app/src/main/java' / java).read_bytes():
        raise ValueError('JSONJava declaration differs from upstream')
    name = 'openssl-' + ssl['version']
    archive = work / (name + '.tar.gz')
    url = f'https://github.com/openssl/openssl/releases/download/{name}/{archive.name}'
    run(work, 'curl', '--fail', '--location', '--retry', '3', '--proto', '=https', '-o', archive, url)
    if sha(archive) != ssl['sha256']:
        raise ValueError('OpenSSL archive hash mismatch')
    run(work, 'tar', '-xzf', archive)
    return source, work / name


def build(work, abi, jobs):
    android = LOCK['android']
    ndk, llvm = sdk_tools()
    cmake_dir = ndk.parent.parent / 'cmake' / android['cmake'] / 'bin'
    cmake = cmake_dir / 'cmake'
    if not cmake.is_file() or not (llvm / 'clang').is_file():
        raise RuntimeError('Install locked Android NDK and CMake first')
    source, ssl = fetch(work)
    api = str(android['minApi'])
    # Only OpenSSL locates the Android compiler through PATH. CMake uses an
    # explicit NDK toolchain for the target and native Linux tools for codegen.
    env = dict(os.environ, ANDROID_NDK_ROOT=str(ndk), ANDROID_NDK=str(ndk),
               PATH=str(llvm) + os.pathsep + os.environ['PATH'])
    prefix = work / 'openssl-static'
    run(ssl, './Configure', ABI[abi]['openssl'], 'no-shared', 'no-tests', 'no-module',
        '--prefix=' + str(prefix), '--libdir=lib', '-D__ANDROID_API__=' + api,
        '-fPIC', '-ffunction-sections', '-fdata-sections', env=env)
    run(ssl, 'make', '-j' + jobs, 'build_libs', env=env)
    (prefix / 'lib').mkdir(parents=True, exist_ok=True)
    for lib in ('libcrypto.a', 'libssl.a'):
        shutil.copyfile(ssl / lib, prefix / 'lib' / lib)
    shutil.copytree(ssl / 'include', prefix / 'include', dirs_exist_ok=True)

    # Host generators must run before CMake switches to the Android toolchain.
    common = [cmake, '-G', 'Ninja', '-DTD_ANDROID_JSON_JAVA=ON',
              '-DTD_GIT_COMMIT_HASH=' + LOCK['tdlib']['revision'], '-DCMAKE_BUILD_TYPE=Release']
    run(work, *common, '-S', source / 'example/android', '-B', 'host', '-DTD_GENERATE_SOURCE_FILES=ON')
    run(work, cmake, '--build', 'host', '--target', 'prepare_cross_compiling', '--parallel', jobs)
    run(work, *common, '-S', ROOT / 'native', '-DTD_SOURCE=' + str(source),
        '-B', 'target', '-DTD_ENABLE_PCH=ON', '-DTD_ENABLE_LTO=OFF',
        '-DCMAKE_TOOLCHAIN_FILE=' + str(ndk / 'build/cmake/android.toolchain.cmake'),
        '-DANDROID_PLATFORM=android-' + api, '-DANDROID_ABI=' + abi,
        '-DANDROID_STL=' + android['stl'], '-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON',
        '-DCMAKE_CXX_FLAGS_RELEASE=-Oz -DNDEBUG', '-DCMAKE_C_FLAGS_RELEASE=-Oz -DNDEBUG',
        '-DOPENSSL_ROOT_DIR=' + str(prefix), '-DOPENSSL_USE_STATIC_LIBS=TRUE',
        '-DOPENSSL_INCLUDE_DIR=' + str(prefix / 'include'),
        '-DOPENSSL_CRYPTO_LIBRARY=' + str(prefix / 'lib/libcrypto.a'),
        '-DOPENSSL_SSL_LIBRARY=' + str(prefix / 'lib/libssl.a'))
    run(work, cmake, '--build', 'target', '--target', 'tdjni', '--parallel', jobs)
    binary = work / 'target/jni' / LIB
    inspect_elf(binary, abi)
    dest = PACKAGE / 'jniLibs' / abi / LIB
    assets = PACKAGE / 'assets' / 'native' / abi
    dest.parent.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(binary, dest)
    shutil.copyfile(ssl / 'LICENSE.txt', assets / 'OpenSSL.txt')
    shutil.copyfile(source / 'LICENSE_1_0.txt', assets / 'TDLib.txt')
    (assets / 'build.json').write_text(json.dumps(stamp(abi, sha(dest)), sort_keys=True, indent=2) + '\n')
    print(abi, dest.stat().st_size, 'bytes', sha(dest))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('abi', choices=ABI)
    parser.add_argument('--jobs', type=int, choices=range(1, 9), default=2)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='lite-td-') as directory:
        build(Path(directory), args.abi, str(args.jobs))
