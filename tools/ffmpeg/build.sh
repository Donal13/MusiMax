#!/usr/bin/env bash
# Builds the trimmed, audio-only FFmpeg that MusiMax links into its native library.
#
#   tools/ffmpeg/build.sh <abi> <ffmpeg-source-dir> [jobs]
#
# <abi> is arm64-v8a, armeabi-v7a or x86_64 for Android, windows or linux for the desktop. The
# source tree is built in place, so give each ABI its own copy; separate copies can be built at the
# same time. Works on Linux, macOS and in Git Bash on Windows (it uses the make that ships with the
# NDK). Paths must not contain spaces.
#
# The desktop versions are compiled by Zig, from any of these systems: `pip install ziglang`, and
# set ZIG to its zig program if the `python` on the path isn't the one it was installed for.
#
# The result (static libraries + headers) lands in app/src/main/cpp/ffmpeg/<abi> or
# desktop/native/ffmpeg/<abi>, and is checked in so the app builds without this step. Only
# LGPL 2.1+ parts of FFmpeg are enabled.
set -euo pipefail

ABI=${1:?usage: build.sh <abi> <ffmpeg-source-dir> [jobs]}
SRC=$(cd "${2:?usage: build.sh <abi> <ffmpeg-source-dir> [jobs]}" && pwd)
JOBS=${3:-4}
API=26
NDK_VERSION=28.2.13676358
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SHARED="$ROOT/app/src/main/cpp/ffmpeg"

EXE=
case "$(uname -s)" in
  Linux) HOST=linux-x86_64; SDK=${ANDROID_HOME:-$HOME/Android/Sdk} ;;
  Darwin) HOST=darwin-x86_64; SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk} ;;
  *) HOST=windows-x86_64; EXE=.exe; SDK=$(cygpath -m "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}") ;;
esac
NDK=${ANDROID_NDK_HOME:-$SDK/ndk/$NDK_VERSION}
BIN=$NDK/toolchains/llvm/prebuilt/$HOST/bin
MAKE=$NDK/prebuilt/$HOST/bin/make$EXE

android() { # <compiler target> <configure options>
  SYSTEM=android
  CC="$BIN/clang$EXE --target=$1"
  CXX="$BIN/clang++$EXE --target=$1"
  AR=$BIN/llvm-ar$EXE NM=$BIN/llvm-nm$EXE RANLIB=$BIN/llvm-ranlib$EXE STRIP=$BIN/llvm-strip$EXE
  ARCH=("${@:2}")
}
desktop() { # <FFmpeg's name for the system> <compiler target>
  SYSTEM=$1
  SHARED="$ROOT/desktop/native/ffmpeg"
  ZIG=${ZIG:-$(python -c 'import os, ziglang; print(os.path.join(os.path.dirname(ziglang.__file__), "zig").replace("\\", "/"))')}
  CC="$ZIG cc -target $2 -g0 -fno-sanitize=undefined"
  CXX="$ZIG c++ -target $2 -g0 -fno-sanitize=undefined"
  # Zig has no nm or strip, and nothing here needs them.
  AR="$ZIG ar" NM=true RANLIB="$ZIG ranlib" STRIP=true
  # The hand-written assembly needs nasm. Without it a song still decodes in a second or two.
  ARCH=(--arch=x86_64 --disable-x86asm)
}
case "$ABI" in
  arm64-v8a) android aarch64-linux-android$API --arch=aarch64 --cpu=armv8-a ;;
  armeabi-v7a) android armv7a-linux-androideabi$API --arch=arm --cpu=armv7-a --enable-neon ;;
  # x86_64 only serves emulators, so it goes without the hand-written assembly (needs nasm).
  x86_64) android x86_64-linux-android$API --arch=x86_64 --disable-x86asm ;;
  windows) desktop mingw64 x86_64-windows-gnu ;;
  # An old glibc, so it runs on every distribution of the last years.
  linux) desktop linux x86_64-linux-gnu.2.28 ;;
  *) echo "Unknown ABI $ABI" >&2; exit 1 ;;
esac
OUT="$SHARED/$ABI"

DEMUXERS=aa,aac,ac3,aiff,amr,amrnb,amrwb,ape,asf,asf_o,au,avi,caf,dsf,dts,dtshd,eac3,flac,flv,iff,loas,matroska,mov,mp3,mpc,mpc8,mpegps,mpegts,nut,ogg,oma,pcm_s16le,qcp,rm,shorten,tak,truehd,tta,voc,w64,wav,wv,xwma
DECODERS=aac,aac_latm,ac3,adpcm_g722,adpcm_g726,adpcm_ima_qt,adpcm_ima_wav,adpcm_ms,adpcm_yamaha,alac,als,amrnb,amrwb,ape,atrac1,atrac3,atrac3al,atrac3p,atrac3pal,cook,dca,dsd_lsbf,dsd_lsbf_planar,dsd_msbf,dsd_msbf_planar,eac3,flac,g723_1,g729,gsm,gsm_ms,ilbc,mace3,mace6,metasound,mlp,mp1float,mp2float,mp3float,mp3adufloat,mp3on4float,mpc7,mpc8,msnsiren,nellymoser,opus,pcm_alaw,pcm_bluray,pcm_dvd,pcm_f32be,pcm_f32le,pcm_f64be,pcm_f64le,pcm_lxf,pcm_mulaw,pcm_s16be,pcm_s16be_planar,pcm_s16le,pcm_s16le_planar,pcm_s24be,pcm_s24le,pcm_s24le_planar,pcm_s32be,pcm_s32le,pcm_s32le_planar,pcm_s8,pcm_s8_planar,pcm_u16be,pcm_u16le,pcm_u8,qcelp,qdm2,ra_144,ra_288,ralf,shorten,sipr,speex,tak,truehd,truespeech,tta,twinvq,vorbis,wavpack,wmalossless,wmapro,wmav1,wmav2,wmavoice
PARSERS=aac,aac_latm,ac3,amr,cook,dca,flac,g723_1,g729,gsm,mlp,mpegaudio,opus,sipr,tak,vorbis

cd "$SRC"
# A temp path both the shell and Windows compilers understand.
mkdir -p tmp
TMPDIR=$SRC/tmp
[ -n "$EXE" ] && TMPDIR=$(cygpath -m "$TMPDIR")
export TMPDIR
# A linker option for programs that Zig doesn't know. Only libraries are built here.
sed -i.bak 's/-Wl,--pic-executable,-e,mainCRTStartup//' configure
# Host tools aren't used by this configuration, but configure insists on a working host compiler.
./configure \
  --host-cc="$CC" \
  --prefix="$SRC/out" \
  --target-os=$SYSTEM --enable-cross-compile "${ARCH[@]}" \
  --cc="$CC" --cxx="$CXX" --ar="$AR" --nm="$NM" --ranlib="$RANLIB" --strip="$STRIP" \
  --enable-static --disable-shared --enable-pic --disable-debug \
  --disable-autodetect --disable-programs --disable-doc --disable-network \
  --disable-avdevice --disable-avfilter --disable-swscale \
  --disable-everything \
  --enable-demuxer="$DEMUXERS" --enable-decoder="$DECODERS" --enable-parser="$PARSERS"

# FFmpeg stores the configure command in the library, paths on this computer included. Keep them out.
sed -i.bak 's|^#define FFMPEG_CONFIGURATION .*|#define FFMPEG_CONFIGURATION "see tools/ffmpeg/build.sh"|' config.h
# The old glibc has this function, but Zig's headers are those of a newer one, without it.
[ "$ABI" = linux ] && sed -i.bak 's|^#define HAVE_SYSCTL 1|#define HAVE_SYSCTL 0|' config.h

"$MAKE" -j"$JOBS" libavutil/libavutil.a libswresample/libswresample.a \
  libavcodec/libavcodec.a libavformat/libavformat.a

rm -rf "$OUT"
mkdir -p "$OUT/lib" "$OUT/include"
for lib in avutil swresample avcodec avformat; do
  cp "lib$lib/lib$lib.a" "$OUT/lib/"
done
rm -rf out
"$MAKE" install-headers > /dev/null
cp -r out/include/. "$OUT/include/"
# Zig notes in each Windows object where it was made. Blank that out, keeping its length.
[ "$ABI" = windows ] && perl -0777 -pi -e 's{[A-Za-z]:/[^\0]{1,400}?/tmp/(?=[0-9a-f]+-[\w-]+\.obj\0)}{"." x length($&)}ge' "$OUT"/lib/*.a
if grep -aqF "${HOME##*/}" "$OUT"/lib/*.a; then echo "The libraries contain your user name" >&2; exit 1; fi
# Shared by several ABIs; another build may be writing the same file, which is fine.
cp COPYING.LGPLv2.1 "$SHARED/" 2>/dev/null || [ -f "$SHARED/COPYING.LGPLv2.1" ]
cp RELEASE "$SHARED/VERSION" 2>/dev/null || [ -f "$SHARED/VERSION" ]
echo "Built $ABI: $(du -sh "$OUT/lib" | cut -f1)"
