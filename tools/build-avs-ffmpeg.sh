#!/usr/bin/env bash
# Build a minimal static FFmpeg (libavcodec/libavutil/libswscale/libswresample)
# with only two software decoders, for one Android ABI:
#   cavs   -- AVS+ (broadcast profile), via the nilaoda community patches
#   libdra -- DRA audio, from the same 0001 patch
# AVS2/AVS3 software decoding was cancelled by the owner (2026-12-24) after
# repeated cross-compile failures (davs2 missing ARM asm sources, uavs3d
# CMake/pkg-config -lpthread on Android): those kinds are hardware-only now
# and this script must not grow davs2/uavs3d back.
#
# Why not replace Jellyfin's libffmpegJNI.so? That artifact is audio-only:
# its FfmpegVideoRenderer is a stub (supportsFormat=UNSUPPORTED, no video
# JNI entry points), so a fatter .so alone would never be routed a picture.
# Instead this prefix is statically linked into our own libavssoftbridge.so
# (app/src/main/cpp/avssoft_jni.c) behind TvAvsSoftRenderer/TvDraSoftRenderer.
# Jellyfin stays for AC3/DTS audio.
#
# Usage: tools/build-avs-ffmpeg.sh <armeabi-v7a|arm64-v8a> <out-prefix>
# Env:   ANDROID_NDK_HOME (or ANDROID_HOME with ndk/<ver>), API=24
set -euo pipefail

ABI="${1:?abi}"; OUT="$(mkdir -p "$2" && cd "$2" && pwd)"
API="${API:-24}"
FFMPEG_VERSION="9.0.2"
# nilaoda/mpv-iina-avs patch stack (GPL-3.0 repo; decoder source disclaimer
# in its README -- research/educational, not licensed for commercial use).
NILAODA_REF="022d1fa4fb4da9a5a28f8672b64fcdfc435b4436"

NDK="${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:-/nonexistent}"/ndk/* 2>/dev/null | sort -V | tail -1)}"
[ -n "$NDK" ] && [ -d "$NDK" ] || { echo "NDK not found (set ANDROID_NDK_HOME)"; exit 1; }
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -x "$TOOLCHAIN/bin/llvm-nm" ] || { echo "NDK toolchain incomplete: $TOOLCHAIN"; exit 1; }
case "$ABI" in
  armeabi-v7a) TARGET="armv7a-linux-androideabi$API"; ARCH=arm;     CPU=armv7-a ;;
  arm64-v8a)   TARGET="aarch64-linux-android$API";   ARCH=aarch64; CPU=armv8-a ;;
  *) echo "unsupported ABI $ABI"; exit 1 ;;
esac
export CC="$TOOLCHAIN/bin/$TARGET-clang" CXX="$TOOLCHAIN/bin/$TARGET-clang++"
export AR="$TOOLCHAIN/bin/llvm-ar" RANLIB="$TOOLCHAIN/bin/llvm-ranlib" STRIP="$TOOLCHAIN/bin/llvm-strip"
[ -x "$CC" ] || { echo "compiler not found: $CC"; exit 1; }
# -fsigned-char is mandatory on ARM for the AVS+ (libcavs) code: without it
# plain char is unsigned and the decoder can spin forever (forum README).
# Separate statements: in one `export A=... B="$A"`, bash expands $A before
# assigning it, so under `set -u` an unset CFLAGS aborts the whole script.
CFLAGS="-O2 -fPIC -fsigned-char"
CXXFLAGS="$CFLAGS"
export CFLAGS CXXFLAGS
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
mkdir -p "$OUT/lib" "$OUT/include" "$OUT/licenses"
# A cached prefix from an older script may still hold davs2/uavs3d archives;
# drop them so nothing downstream can link AVS2/AVS3 software back in.
rm -f "$OUT/lib/libdavs2.a" "$OUT/lib/libuavs3d.a"

echo "== FFmpeg $FFMPEG_VERSION + AVS+ patches ($ABI, NDK $NDK)"
curl -fsSL --retry 3 "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" -o "$WORK/ffmpeg.tar.xz"
tar -C "$WORK" -xf "$WORK/ffmpeg.tar.xz"
cd "$WORK/ffmpeg-$FFMPEG_VERSION"
# 0001: libcavs AVS/AVS+ (broadcast profile) + DRA base, adapted from
# maliwen2015/ffmpeg_cavs_dra. 0008: interlaced field metadata (1080i CAVS).
# AVS+ in mainline FFmpeg is incomplete/broken (green frames, crashes);
# the community patches are mandatory, not optional. Download each patch
# to a file and apply it with output visible: a half-applied or failed
# patch must fail the build here, never produce a silently unpatched
# (or partially patched) libavcodec. set -e/pipefail already abort on
# curl/patch failure; do not >/dev/null this.
for p in 0001-libcavs-add-avs-avsplus-dra-base 0008-libcavs-propagate-output-picture-field-metadata; do
  curl -fsSL --retry 3 "https://raw.githubusercontent.com/nilaoda/mpv-iina-avs/$NILAODA_REF/tools/patches/ffmpeg/$p.patch" \
    -o "$WORK/$p.patch"
  [ -s "$WORK/$p.patch" ] || { echo "EMPTY patch $p"; exit 1; }
  patch -p1 --forward --batch < "$WORK/$p.patch"
done
# Verify the patches actually landed (key files + 0008 field-metadata
# marker), in case a future FFmpeg bump makes a hunk apply to the wrong
# place or a patch silently becomes a no-op.
for f in libavcodec/libcavs.c libavcodec/libcavs.h libavcodec/libcavsdec.c; do
  [ -s "$f" ] || { echo "MISSING patched file $f (AVS+ patch did not apply)"; exit 1; }
done
grep -q "cavs_decoder_create" libavcodec/libcavsdec.c \
  || { echo "MISSING cavs_decoder_create in libcavsdec.c (0001 patch)"; exit 1; }
grep -q "output_field_info_valid" libavcodec/libcavsdec.c \
  || { echo "MISSING output_field_info_valid in libcavsdec.c (0008 patch)"; exit 1; }
grep -q "libcavsdec.o" libavcodec/Makefile \
  || { echo "cavs decoder not wired in libavcodec/Makefile (0001 patch)"; exit 1; }
# 0001 also carries the DRA audio decoder (libdra): without it an AVS
# channel with DRA sound plays picture-only.
for f in libavcodec/libdradec.c libavcodec/dradec.c; do
  [ -s "$f" ] || { echo "MISSING patched file $f (DRA patch did not apply)"; exit 1; }
done
grep -q "ff_libdra_decoder" libavcodec/allcodecs.c \
  || { echo "MISSING ff_libdra_decoder in allcodecs.c (0001 patch)"; exit 1; }
# Force cavs single-threaded on Android. Upstream libcavs sizes its own
# threadpool from sched_getaffinity (cavs_decoder_thread_param_init) and
# cavs_decoder_param_init then writes i_thread_num=64; on a phone that
# pool is the one part of the soft path that never ran on the desktop
# where this decoder was verified, and the symptom was a picture that
# never starts (spinner, no error, no frame) while the same stream
# decodes on x86. One thread decodes SD/HD AVS+ in software on the
# devices that need the fallback (hardware stays first wherever the
# chip registers a decoder); correctness beats parallelism here.
sed -i \
  -e 's/p->param\.i_thread_num = cavs_cpu_num_processors();/p->param.i_thread_num = 1;/' \
  libavcodec/libcavs.c
sed -i \
  -e 's/param->i_thread_num = 64;.*$/param->i_thread_num = 1; \/* forced single-thread on Android *\//' \
  libavcodec/libcavsdec.c
grep -q "p->param.i_thread_num = 1;" libavcodec/libcavs.c \
  || { echo "cavs thread count not forced in libcavs.c"; exit 1; }
grep -q "param->i_thread_num = 1;" libavcodec/libcavsdec.c \
  || { echo "cavs thread count not forced in libcavsdec.c"; exit 1; }
if grep -q "i_thread_num = 64" libavcodec/libcavsdec.c; then
  echo "cavs still asks for 64 threads"; exit 1
fi
# No external libraries, no pkg-config: cavs/libdra are in-tree after the
# patches. (The cancelled davs2/uavs3d route died exactly here, in
# pkg-config probes for -lpthread that Android does not have.)
# Note: no --disable-postproc. FFmpeg 9.x removed libpostproc, so the
# option is unknown and configure dies immediately; with >/dev/null that
# error was invisible and the log just ended at the FFmpeg header.
./configure --prefix="$OUT" --target-os=android --arch="$ARCH" --cpu="$CPU" \
  --cc="$CC" --cxx="$CXX" --ar="$AR" --ranlib="$RANLIB" --strip="$STRIP" \
  --enable-cross-compile --enable-pic --enable-static --disable-shared \
  --enable-gpl --disable-everything \
  --enable-avcodec --enable-avutil --enable-swscale --enable-swresample \
  --enable-decoder=cavs,libdra \
  --disable-programs --disable-doc --disable-network --disable-avdevice \
  --disable-avformat --disable-avfilter \
  --extra-cflags="-O2 -fPIC -fsigned-char" \
  >"$WORK/ff-configure.log" 2>&1 || {
    echo "FFmpeg configure FAILED:"; cat "$WORK/ff-configure.log"
    echo "--- ffbuild/config.log (tail) ---"; tail -n 60 ffbuild/config.log 2>/dev/null || true
    exit 1; }
tail -n 5 "$WORK/ff-configure.log"
# The enabled-decoder list configure actually settled on must name both
# decoders; --disable-everything plus a renamed decoder would otherwise
# build a prefix that claims nothing.
grep -q "cavs" "$WORK/ff-configure.log" \
  || { echo "cavs decoder not enabled by configure"; cat "$WORK/ff-configure.log"; exit 1; }
grep -q "libdra" "$WORK/ff-configure.log" \
  || { echo "libdra decoder not enabled by configure"; cat "$WORK/ff-configure.log"; exit 1; }
make -j"$(nproc)" >"$WORK/ff-make.log" 2>&1 || {
  echo "FFmpeg make FAILED (tail):"; tail -n 60 "$WORK/ff-make.log"; exit 1; }
make install >"$WORK/ff-install.log" 2>&1 || {
  echo "FFmpeg make install FAILED (tail):"; tail -n 60 "$WORK/ff-install.log"; exit 1; }
cp COPYING.GPLv3 "$OUT/licenses/ffmpeg-COPYING.GPLv3" 2>/dev/null || true
# Fail the build loudly if a decoder did not actually get compiled in.
# Two traps here, both hit on 2026-12-24:
# 1. Decoder structs are const FFCodec globals, reported 'D' (or 'R'),
#    never 'T'; accept defined types T/D/R/B/S, not 'U' undefined
#    (which allcodecs.o alone would produce).
# 2. Do NOT pipe llvm-nm into grep -q under `set -o pipefail`: grep
#    exits on first match, llvm-nm then dies with SIGPIPE writing the
#    rest of the archive listing, and pipefail reports the pipeline
#    as failed -- a good build was rejected with "MISSING
#    ff_cavs_decoder" after configure+make+install had all succeeded.
#    Dump nm to a file first, then grep the file.
"$TOOLCHAIN/bin/llvm-nm" "$OUT/lib/libavcodec.a" > "$WORK/libavcodec-nm.txt"
for sym in ff_cavs_decoder ff_libdra_decoder; do
  if ! grep -qE " [TDRBS] $sym\$" "$WORK/libavcodec-nm.txt"; then
    echo "MISSING $sym in libavcodec.a; nm lines mentioning cavs/dra:"
    grep -iE "cavs|dra" "$WORK/libavcodec-nm.txt" || true
    exit 1
  fi
done
for lib in libavcodec.a libavutil.a libswscale.a libswresample.a; do
  [ -s "$OUT/lib/$lib" ] || { echo "MISSING $OUT/lib/$lib"; exit 1; }
done
echo "OK $ABI -> $OUT"; ls -lh "$OUT/lib"
