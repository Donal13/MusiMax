#!/usr/bin/env bash
# Builds the desktop's native library: FFmpeg, sound output, and on Windows the media keys.
#
#   desktop/native/build.sh [windows] [linux]
#
# Zig compiles for both systems from either (`pip install ziglang`; set ZIG to its zig program if
# the `python` on the path isn't the one it was installed for). JAVA_HOME has to point to any JDK.
# The result lands in desktop/resources and is checked in, so the app builds without this step.
set -euo pipefail
cd "$(dirname "$0")"

ZIG=${ZIG:-$(python -c 'import os, ziglang; print(os.path.join(os.path.dirname(ziglang.__file__), "zig"))')}
JNI=$(mktemp -d -p "$PWD" jni.XXXX)
trap 'rm -rf "$JNI"' EXIT
cp "${JAVA_HOME:?Set JAVA_HOME to a JDK}/include/jni.h" "$JNI/"

build() { # <system> <compiler target> <library> <options>
  local out="../resources/$1-x64" ff="ffmpeg/$1"
  mkdir -p "$out" "$JNI/$1"
  if [ "$1" = windows ]; then
    printf '#define JNIEXPORT __declspec(dllexport)\n#define JNIIMPORT\n#define JNICALL\ntypedef int jint;\ntypedef long long jlong;\ntypedef signed char jbyte;\n'
  else
    printf '#define JNIEXPORT __attribute__((visibility("default")))\n#define JNIIMPORT\n#define JNICALL\ntypedef int jint;\ntypedef long jlong;\ntypedef signed char jbyte;\n'
  fi > "$JNI/$1/jni_md.h"
  "$ZIG" c++ -target "$2" -shared -s -O2 -g0 -std=c++17 -fno-sanitize=undefined -fvisibility=hidden -ffunction-sections -fdata-sections \
    -Wall -Wextra -Wno-unused-parameter -Wno-missing-field-initializers \
    -isystem "$ff/include" -isystem "$JNI" -isystem "$JNI/$1" -isystem . \
    ../../native/musimax.cpp output.cpp windows.cpp \
    "$ff/lib/libavformat.a" "$ff/lib/libavcodec.a" "$ff/lib/libswresample.a" "$ff/lib/libavutil.a" \
    -Wl,--gc-sections "${@:4}" -o "$out/$3"
  # The linker's import library is of no use to a program that is loaded by Java.
  rm -f "$out"/*.lib "$out"/*.pdb
  if grep -aqF "${HOME##*/}" "$out/$3"; then echo "$3 contains your user name" >&2; exit 1; fi
  ls -l "$out/$3"
}

[ $# -gt 0 ] || set -- windows linux
one() {
  case $1 in
    windows) build windows x86_64-windows-gnu musimax.dll -lbcrypt -lole32 -lshell32 -luser32 -ldwmapi -lshcore \
      -lapi-ms-win-core-winrt-l1-1-0 -lapi-ms-win-core-winrt-string-l1-1-0 ;;
    linux) build linux x86_64-linux-gnu.2.28 libmusimax.so -lm -lpthread -ldl ;;
    *) echo "Unknown system $1" >&2; return 1 ;;
  esac
}
jobs=()
for system in "$@"; do
  one "$system" &
  jobs+=($!)
done
for job in "${jobs[@]}"; do wait "$job"; done
