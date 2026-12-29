#!/usr/bin/env bash
# Builds projectM, which draws the MilkDrop visuals of the Windows version.
#
#   tools/projectm/build.sh <projectm-source-dir> <glew-source-dir>
#
# Made with libprojectM 4.1.8 and GLEW 2.2.0 (their release archives, unpacked). Compiled by Zig from
# any system: `pip install ziglang`, and set ZIG to its zig program if the `python` on the path isn't
# the one it was installed for. CMake and Ninja are those of the Android SDK, unless CMAKE_BIN says otherwise.
#
# The result (static libraries + headers) lands in desktop/native/projectm/windows and is checked in,
# so the app builds without this step. projectM is LGPL 2.1, which is why it gets a library of its own.
set -euo pipefail

SRC=$(cd "${1:?usage: build.sh <projectm-source-dir> <glew-source-dir>}" && pwd)
GLEW=$(cd "${2:?usage: build.sh <projectm-source-dir> <glew-source-dir>}" && pwd)
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT="$ROOT/desktop/native/projectm/windows"
ZIG=${ZIG:-$(python -c 'import os, ziglang; print(os.path.join(os.path.dirname(ziglang.__file__), "zig"))')}
case "$(uname -s)" in
  Linux) SDK=${ANDROID_HOME:-$HOME/Android/Sdk}; path() { echo "$1"; } ;;
  Darwin) SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}; path() { echo "$1"; } ;;
  *) SDK=${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}; path() { cygpath -m "$1"; } ;;
esac
SDK=$(path "$SDK") ZIG=$(path "$ZIG")
CMAKE_BIN=${CMAKE_BIN:-$(ls -d "$SDK"/cmake/*/bin | tail -1)}
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
W=$(path "$WORK")

TARGET="-target x86_64-windows-gnu -O2 -g0 -fno-sanitize=undefined -ffunction-sections -fdata-sections"
"$ZIG" cc $TARGET -DGLEW_STATIC -isystem "$(path "$GLEW")/include" -c "$(path "$GLEW")/src/glew.c" -o "$W/glew.o"
"$ZIG" ar qc "$W/libglew32.a" "$W/glew.o"

cat > "$WORK/zig.cmake" <<T
set(CMAKE_SYSTEM_NAME Windows)
set(CMAKE_SYSTEM_PROCESSOR x86_64)
set(CMAKE_C_COMPILER "$ZIG" cc)
set(CMAKE_CXX_COMPILER "$ZIG" c++)
set(CMAKE_C_FLAGS_INIT "$TARGET -DGLEW_STATIC")
set(CMAKE_CXX_FLAGS_INIT "$TARGET -DGLEW_STATIC")
set(CMAKE_AR "$ZIG")
set(CMAKE_RANLIB "$ZIG")
set(CMAKE_USER_MAKE_RULES_OVERRIDE "$W/rules.cmake")
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
T
cat > "$WORK/rules.cmake" <<T
foreach(L C CXX)
  set(CMAKE_\${L}_ARCHIVE_CREATE "<CMAKE_AR> ar qc <TARGET> <OBJECTS>")
  set(CMAKE_\${L}_ARCHIVE_APPEND "<CMAKE_AR> ar q <TARGET> <OBJECTS>")
  set(CMAKE_\${L}_ARCHIVE_FINISH "<CMAKE_RANLIB> ranlib <TARGET>")
endforeach()
T
"$CMAKE_BIN/cmake" -S "$(path "$SRC")" -B "$W/build" -G Ninja -DCMAKE_MAKE_PROGRAM="$(ls "$CMAKE_BIN"/ninja* | head -1)" \
  -DCMAKE_TOOLCHAIN_FILE="$W/zig.cmake" -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE=-DNDEBUG -DCMAKE_C_FLAGS_RELEASE=-DNDEBUG \
  -DCMAKE_INSTALL_PREFIX="$W/out" -DBUILD_SHARED_LIBS=OFF -DENABLE_PLAYLIST=OFF -DENABLE_SYSTEM_PROJECTM_EVAL=OFF -DENABLE_INSTALL=ON \
  -DGLEW_INCLUDE_DIR="$(path "$GLEW")/include" -DGLEW_STATIC_LIBRARY_RELEASE="$W/libglew32.a" -DGLEW_SHARED_LIBRARY_RELEASE="$W/libglew32.a" -DGLEW_USE_STATIC_LIBS=ON
"$CMAKE_BIN/cmake" --build "$W/build" --target install

rm -rf "$OUT"
mkdir -p "$OUT/lib"
cp -r "$WORK/out/include" "$OUT/"
mkdir -p "$OUT/include/GL"
cp "$GLEW"/include/GL/{glew,wglew}.h "$OUT/include/GL/"
cp "$WORK/libglew32.a" "$OUT/lib/"
find "$WORK/out" "$WORK/build" -name '*.a' -exec cp -n {} "$OUT/lib/" \;
# Zig notes in each object where it was made. Blank that out, keeping its length.
perl -0777 -pi -e 's{[A-Za-z]:/[^\0]{1,400}?/tmp/(?=[0-9a-f]+-[\w-]+\.obj\0)}{"." x length($&)}ge' "$OUT"/lib/*.a
if grep -aqF "${HOME##*/}" "$OUT"/lib/*.a; then echo "The libraries contain your user name" >&2; exit 1; fi
# Everything in the library, and under which terms. It goes with the program.
LICENCES="$ROOT/desktop/resources/windows-x64/visuals"
mkdir -p "$LICENCES"
{
  echo "MusiMax draws its visuals with these libraries, all of them in musimax-visuals.dll. Its source, and how to"
  echo "build it with another version of projectM, is in the folders desktop/native and tools/projectm of MusiMax."
  for part in "projectM:$SRC/COPYING" "projectM, the GNU Lesser General Public License:$SRC/LICENSE.txt" "projectm-eval:$SRC/vendor/projectm-eval/LICENSE.md" \
    "HLSLParser:$SRC/vendor/hlslparser/LICENSE" "GLEW:$GLEW/LICENSE.txt"; do
    printf '\n\n======== %s ========\n\n' "${part%%:*}"
    cat "${part#*:}"
  done
  printf '\n\n======== Others ========\n\nGLM, copyright (c) 2005 G-Truc Creation, under the MIT License.\n'
  printf 'SOIL2, by Jonathan Dummer and Martin Lucas Golini, with stb_image by Sean Barrett, under the MIT License or in the public\ndomain; its ETC1 code is copyright (c) 2009 Google Inc., under the Apache License 2.0.\n'
  printf '\nThe presets were made and shared freely by many authors, named in the titles, for MilkDrop by Ryan Geiss.\n'
  printf 'The projectM team collected them, and regards them as public domain; hardly any has a licence of its own.\n'
} > "$LICENCES/LICENCES.txt"
ls -l "$OUT/lib"
