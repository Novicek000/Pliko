#!/usr/bin/env bash
# Builds the small FFmpeg command-line tool that "Konwertuj" uses for video formats
# Android cannot write itself (WEBM, WMV, MPG, OGV, GIF, AVI, FLV, ...).
#
# 2.4: built-in players use it for what Android cannot decode (WMV, WMA, APE, AC3/DTS on some phones,
# RealMedia, TIFF/PSD/TGA images...): transcoded to MPEG-TS (MPEG-4 + AAC) or BMP on the fly.
# LGPL build: no --enable-gpl, no x264/x265 (H.264/H.265 come from the phone's own
# encoder through Media3). External libraries: LAME (MP3), libvpx (VP8/VP9),
# libogg + libvorbis (Vorbis), libtheora (Theora). All are LGPL or BSD.
#
# Output: app/ffmpeg-bin/<abi>/libffmpeg.so (an executable named like a library so that
# Android unpacks it into nativeLibraryDir, the only place an app may run binaries from).
#
# Usage: ci/build-ffmpeg.sh [abi ...]   (default: arm64-v8a armeabi-v7a x86_64)
#        ABI "host" builds for this machine with the system clang (for local tests).
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
API=26
NDK_VERSION=27.3.13750724
FFMPEG_VERSION=${FFMPEG_VERSION:-7.1.1}
VPX_VERSION=${VPX_VERSION:-1.15.0}
OGG_VERSION=1.3.5
VORBIS_VERSION=1.3.7
THEORA_VERSION=1.1.1
WORK=${FFMPEG_WORK:-$ROOT/build/ffmpeg}
OUT=$ROOT/app/ffmpeg-bin
JOBS=$(nproc 2>/dev/null || echo 4)
ABIS=("$@")
[ ${#ABIS[@]} -eq 0 ] && ABIS=(arm64-v8a armeabi-v7a x86_64)

mkdir -p "$WORK/dl" "$OUT"

fetch() { # url file
  [ -s "$WORK/dl/$2" ] || curl -fL --retry 4 -o "$WORK/dl/$2" "$1"
}
fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" "ffmpeg-$FFMPEG_VERSION.tar.xz"
fetch "https://github.com/webmproject/libvpx/archive/refs/tags/v$VPX_VERSION.tar.gz" "libvpx-$VPX_VERSION.tar.gz"
fetch "https://downloads.xiph.org/releases/ogg/libogg-$OGG_VERSION.tar.gz" "libogg-$OGG_VERSION.tar.gz"
fetch "https://downloads.xiph.org/releases/vorbis/libvorbis-$VORBIS_VERSION.tar.gz" "libvorbis-$VORBIS_VERSION.tar.gz"
fetch "https://downloads.xiph.org/releases/theora/libtheora-$THEORA_VERSION.tar.bz2" "libtheora-$THEORA_VERSION.tar.bz2"

NDK=""
if [[ " ${ABIS[*]} " != " host " ]]; then
  SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
  NDK=$SDK/ndk/$NDK_VERSION
  if [ ! -d "$NDK" ]; then
    yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --install "ndk;$NDK_VERSION" >/dev/null
  fi
fi

unpack() { # archive dir -> fresh source dir
  rm -rf "$2"; mkdir -p "$2"
  tar xf "$WORK/dl/$1" -C "$2" --strip-components=1
}

for ABI in "${ABIS[@]}"; do
  echo "::group::FFmpeg for $ABI"
  B=$WORK/$ABI
  P=$B/prefix
  rm -rf "$B"; mkdir -p "$B" "$P/lib" "$P/include"

  EXTRA_CFLAGS="-O2 -fPIC"
  if [ "$ABI" = host ]; then
    export CC=clang CXX=clang++ AR=ar RANLIB=ranlib STRIP=strip NM=nm LD=clang AS=clang
    HOST="" ; FF_CROSS=() ; VPX_TARGET=generic-gnu
  else
    TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64
    case $ABI in
      arm64-v8a)   TRIPLE=aarch64-linux-android;     FF_ARCH=aarch64; FF_CPU=armv8-a; VPX_TARGET=arm64-android-gcc ;;
      armeabi-v7a) TRIPLE=armv7a-linux-androideabi;  FF_ARCH=arm;     FF_CPU=armv7-a; VPX_TARGET=armv7-android-gcc
                   EXTRA_CFLAGS="$EXTRA_CFLAGS -mfpu=neon -mfloat-abi=softfp" ;;
      x86_64)      TRIPLE=x86_64-linux-android;      FF_ARCH=x86_64;  FF_CPU=x86-64;  VPX_TARGET=x86_64-android-gcc ;;
      *) echo "Unknown ABI $ABI"; exit 1 ;;
    esac
    export CC=$TC/bin/$TRIPLE$API-clang CXX=$TC/bin/$TRIPLE$API-clang++
    export AR=$TC/bin/llvm-ar RANLIB=$TC/bin/llvm-ranlib STRIP=$TC/bin/llvm-strip NM=$TC/bin/llvm-nm
    export LD=$CC AS=$CC
    # autotools wants the plain triple (armv7a-linux-androideabi -> arm-linux-androideabi)
    HOST=${TRIPLE/armv7a/arm}
    FF_CROSS=(--enable-cross-compile --target-os=android --arch=$FF_ARCH --cpu=$FF_CPU
              --cc="$CC" --cxx="$CXX" --ar="$AR" --ranlib="$RANLIB" --strip="$STRIP" --nm="$NM"
              --pkg-config=pkg-config)
  fi
  export CFLAGS="$EXTRA_CFLAGS" PKG_CONFIG_LIBDIR=$P/lib/pkgconfig PKG_CONFIG_PATH=$P/lib/pkgconfig
  AUTO_HOST=(); [ -n "$HOST" ] && AUTO_HOST=(--host="$HOST")

  # LAME: the same sources the app's JNI encoder uses.
  L=$ROOT/app/src/main/cpp/lame
  mkdir -p "$B/lame" "$P/include/lame"
  for f in "$L"/libmp3lame/*.c; do
    $CC $EXTRA_CFLAGS -w -fno-strict-aliasing -DSTDC_HEADERS -DHAVE_STDINT_H -DHAVE_LIMITS_H -DHAVE_ERRNO_H \
      -DHAVE_FCNTL_H -Dieee754_float32_t=float -I"$L/include" -I"$L/libmp3lame" -c "$f" -o "$B/lame/$(basename "$f" .c).o"
  done
  $AR rcs "$P/lib/libmp3lame.a" "$B"/lame/*.o
  cp "$L/include/lame.h" "$P/include/lame/lame.h"

  # libogg, libvorbis, libtheora
  unpack "libogg-$OGG_VERSION.tar.gz" "$B/ogg"
  (cd "$B/ogg" && ./configure "${AUTO_HOST[@]}" --prefix="$P" --disable-shared --enable-static --with-pic >/dev/null \
    && make -j"$JOBS" >/dev/null && make install >/dev/null)
  unpack "libvorbis-$VORBIS_VERSION.tar.gz" "$B/vorbis"
  (cd "$B/vorbis" && ./configure "${AUTO_HOST[@]}" --prefix="$P" --disable-shared --enable-static --with-pic \
    --with-ogg="$P" --disable-oggtest --disable-docs --disable-examples >/dev/null \
    && make -j"$JOBS" >/dev/null && make install >/dev/null)
  unpack "libtheora-$THEORA_VERSION.tar.bz2" "$B/theora"
  # libtheora 1.1.1 is from 2009: its config.sub does not know Android
  for f in config.sub config.guess; do [ -f /usr/share/misc/$f ] && cp /usr/share/misc/$f "$B/theora/$f"; done
  sed -i 's/-fforce-addr//g' "$B/theora/configure"
  (cd "$B/theora" && ./configure "${AUTO_HOST[@]}" --prefix="$P" --disable-shared --enable-static --with-pic \
    --with-ogg="$P" --with-vorbis="$P" --disable-oggtest --disable-vorbistest --disable-sdltest \
    --disable-examples --disable-spec --disable-doc --disable-asm >/dev/null \
    && make -C lib -j"$JOBS" >/dev/null && make -C lib install >/dev/null && make -C include install >/dev/null)

  # libvpx (VP8/VP9 encoders only; FFmpeg decodes VP8/VP9 itself)
  unpack "libvpx-$VPX_VERSION.tar.gz" "$B/vpx"
  # x86 assembly is NASM syntax, not something clang can assemble.
  VPX_AS=$AS; [[ $ABI == x86_64 || $ABI == host ]] && VPX_AS=nasm
  (cd "$B/vpx" && AS=$VPX_AS ./configure --target=$VPX_TARGET --prefix="$P" --disable-shared --enable-static --enable-pic \
    --disable-examples --disable-tools --disable-docs --disable-unit-tests --disable-decode-perf-tests \
    --disable-encode-perf-tests --disable-vp8-decoder --disable-vp9-decoder --enable-vp8-encoder \
    --enable-vp9-encoder --enable-realtime-only --disable-webm-io --disable-libyuv --enable-multithread \
    --extra-cflags="$EXTRA_CFLAGS" >/dev/null \
    && make -j"$JOBS" >/dev/null && make install >/dev/null)

  # FFmpeg
  unpack "ffmpeg-$FFMPEG_VERSION.tar.xz" "$B/ffmpeg"
  (cd "$B/ffmpeg" && ./configure "${FF_CROSS[@]}" --prefix="$P" \
    --disable-everything --disable-autodetect --disable-network --disable-doc --disable-debug \
    --disable-ffplay --disable-ffprobe --enable-ffmpeg --disable-shared --enable-static --enable-pic \
    --enable-small --enable-pthreads --pkg-config-flags=--static \
    --enable-libmp3lame --enable-libvpx --enable-libvorbis --enable-libtheora \
    --enable-protocol=file,pipe \
    --enable-demuxer=mov,matroska,avi,flv,asf,mpegps,mpegts,mpegvideo,ogg,mp3,aac,wav,flac,h264,hevc,m4v,mjpeg,gif,amr,ac3,eac3,w64,aiff \
    --enable-muxer=mp4,mov,ipod,tgp,matroska,webm,avi,flv,asf,mpeg,vob,mpeg1system,mpeg2dvd,ogg,ogv,gif,wav,null \
    --enable-decoder=h264,hevc,mpeg4,h263,h263p,vp8,vp9,av1,mpeg1video,mpeg2video,wmv1,wmv2,wmv3,vc1,flv,theora,mjpeg,msmpeg4v1,msmpeg4v2,msmpeg4v3,rawvideo,gif,dvvideo,prores,svq3,indeo5,cinepak \
    --enable-decoder=aac,aac_latm,mp3,mp3float,mp2,mp2float,mp1,ac3,eac3,opus,vorbis,flac,alac,wmav1,wmav2,wmapro,amrnb,amrwb,dca,truehd,adpcm_ima_wav,adpcm_ms,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s32le,pcm_f32le,pcm_u8,pcm_mulaw,pcm_alaw \
    --enable-encoder=mpeg4,wmv2,flv,mpeg2video,mpeg1video,libtheora,libvpx_vp8,libvpx_vp9,gif \
    --enable-encoder=aac,mp2,wmav2,libmp3lame,libvorbis,pcm_s16le \
    --enable-parser=h264,hevc,mpeg4video,mpegvideo,vp8,vp9,av1,vc1,aac,aac_latm,mpegaudio,ac3,opus,vorbis,flac,dca,h263,mjpeg,gif \
    --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,vp9_superframe,extract_extradata,null \
    --enable-filter=buffer,buffersink,abuffer,abuffersink,scale,fps,split,palettegen,paletteuse,format,aformat,aresample,null,anull,transpose,hflip,vflip,setpts,asetpts,trim,atrim,pad,setsar,setdar,copy,acopy \
    --enable-swscale --enable-swresample \
    --enable-zlib \
    --enable-demuxer=ape,wv,mpc,mpc8,tta,rm,au,caf,dsf,iff,voc,nut,dv,mxf,ivf,xwma,shn,tak,truehd,mlp,dts,dtshd,wtv,vc1,h261,image2,mmf,gsm,amrnb,amrwb \
    --enable-muxer=mpegts,image2,image2pipe \
    --enable-decoder=ape,wavpack,mpc7,mpc8,tta,cook,ra_144,ra_288,atrac3,atrac3p,sipr,gsm,gsm_ms,qdm2,shorten,tak,mlp,dsd_lsbf,dsd_lsbf_planar,dsd_msbf,dsd_msbf_planar,wmavoice,wmalossless,als,nellymoser,ralf,pcm_s24be,pcm_s8,pcm_f64le,pcm_dvd,pcm_bluray,adpcm_ima_qt \
    --enable-decoder=rv10,rv20,rv30,rv40,vp6,vp6f,vp6a,h261,huffyuv,ffvhuff,ffv1,dnxhd,msvideo1,indeo3,indeo4,qtrle,vp3,mjpegb \
    --enable-decoder=tiff,targa,psd,pcx,sgi,sunrast,qoi,dds,jpeg2000,xwd,xbm,pbm,pgm,ppm,pam,hdr,png,bmp,webp,exr \
    --enable-encoder=bmp \
    --enable-decoder=subrip,srt,ass,ssa,mov_text,webvtt,text --enable-encoder=subrip,srt --enable-muxer=srt \
    --enable-parser=png,bmp,gsm,mlp,tak,rv34,vp3,cook,dvaudio \
    --extra-cflags="$EXTRA_CFLAGS -I$P/include" \
    --extra-ldflags="-L$P/lib $([ "$ABI" = host ] || echo -Wl,-z,max-page-size=16384)" \
    --extra-libs="-lm" >"$B/ffmpeg-configure.log" || { tail -40 "$B/ffmpeg-configure.log"; tail -60 ffbuild/config.log; exit 1; }
    make -j"$JOBS" >/dev/null)
  mkdir -p "$OUT/$ABI"
  $STRIP -o "$OUT/$ABI/libffmpeg.so" "$B/ffmpeg/ffmpeg"
  ls -la "$OUT/$ABI/libffmpeg.so"
  echo "::endgroup::"
done
