#!/bin/sh
# The sound effects of Music on a Mac and an iPhone: the audio filters of FFmpeg that MPVKit's build leaves out (echo, wobble, going
# round, noise, evening out…), built from FFmpeg's own source and put into a copy of MPVKit's libavfilter. Nothing else of it changes:
# only the list of filters (allfilters.o) and the file its equaliser shares with the others (af_biquads.o) are made again.
# tools/apple-avfilter.sh mac|ios [folder of FFmpeg's source] → .deps/avfilter/<slice>/libavfilter.a
set -e
cd "$(dirname "$0")/.."
ROOT=$(pwd); WHICH=$1; VERSION=8.1.2; COMMIT=38b88335f99e76ed89ff3c93f877fdefce736c13
# LGPL, all of them (no --enable-gpl).
FILTERS="aeval aecho apulsator vibrato asplit acompressor alimiter highpass lowpass lowshelf highshelf equalizer extrastereo anoisesrc dynaudnorm silencedetect"
D=$ROOT/.deps/avfilter; mkdir -p "$D"
SRC=${2:-$D/ffmpeg}
[ -d "$SRC" ] || git clone -q --depth 1 -b "n$VERSION" https://github.com/FFmpeg/FFmpeg.git "$SRC"
[ "$(git -C "$SRC" rev-parse HEAD)" = "$COMMIT" ] || { echo "FFmpeg: not the source expected" >&2; exit 1; }
STAMP="FFmpeg $VERSION $FILTERS"

# one <slice> <arch> <sdk> <target> <MPVKit's libavfilter> <what is made>
one() {
  B=$(mktemp -d); IN=$5
  SYS=$(xcrun --sdk "$3" --show-sdk-path)
  (
    cd "$B"
    EN=$(for f in $FILTERS; do printf -- '--enable-filter=%s ' "$f"; done)
    # No assembler: what is added is plain C, the same on each.
    "$SRC/configure" --disable-everything --disable-autodetect --disable-programs --disable-doc --disable-asm --disable-debug --enable-pic --enable-version3 \
      --enable-cross-compile --target-os=darwin --arch="$2" --cc="xcrun --sdk $3 clang -target $4" --sysroot="$SYS" --extra-cflags="-O2 -fvisibility=hidden" $EN >configure.txt 2>&1 || { tail -5 configure.txt >&2; exit 1; }
    make -j3 libavfilter/libavfilter.a >make.txt 2>&1 || { tail -15 make.txt >&2; exit 1; }
    mkdir was new
    lipo -thin "$2" "$IN" -output was.a 2>/dev/null || cp "$IN" was.a
    cp was.a out.a
    # The list of all the filters: MPVKit's, and these.
    xcrun nm was.a 2>/dev/null | sed -nE 's/.* [DSd] _(ff_(af|vf|avf|asrc|vsrc|asink|vsink)_[a-z0-9_]*)$/\1/p' >had.txt
    xcrun nm libavfilter/libavfilter.a 2>/dev/null | sed -nE 's/.* [DSd] _(ff_(af|vf|avf|asrc|vsrc|asink|vsink)_[a-z0-9_]*)$/\1/p' >made.txt
    [ "$(wc -l <had.txt)" -gt 20 ] || { echo "MPVKit's filters weren't read" >&2; exit 1; }
    { echo 'static const FFFilter * const filter_list[] = {'; sort -u had.txt made.txt | grep -Ev '^ff_(asrc_abuffer|vsrc_buffer|asink_abuffer|vsink_buffer)$' | sed 's/.*/    \&&,/'
      printf '    &ff_asrc_abuffer,\n    &ff_vsrc_buffer,\n    &ff_asink_abuffer,\n    &ff_vsink_buffer,\n    NULL };\n'; } >libavfilter/filter_list.c
    rm libavfilter/allfilters.o; make libavfilter/allfilters.o >>make.txt 2>&1
    # Only what MPVKit's hasn't: what these are made of.
    xcrun ar t was.a | sort -u >had-files.txt
    ADD="allfilters.o af_biquads.o"
    for o in libavfilter/*.o; do n=$(basename "$o"); grep -qx "$n" had-files.txt || ADD="$ADD $n"; done
    for n in $ADD; do cp "libavfilter/$n" new/; done
    (cd new && xcrun ar r ../out.a $ADD 2>/dev/null); xcrun ranlib out.a 2>/dev/null
    echo "$1 $2: $(wc -l <had.txt | tr -d ' ') filters, now $(grep -c '^    &ff' libavfilter/filter_list.c); added $ADD"
  )
  cp "$B/out.a" "$6"; rm -rf "$B"
}

made() { [ -f "$D/$1/libavfilter.a" ] && [ "$(cat "$D/$1/made.txt" 2>/dev/null)" = "$STAMP" ]; }
if [ "$WHICH" = mac ]; then
  made macos && exit 0
  mkdir -p "$D/macos"; IN=$ROOT/.deps/mpvkit-mac/1.0.0/Libavfilter/Libavfilter.framework/Libavfilter
  one macos arm64 macosx arm64-apple-macos12.0 "$IN" "$D/macos/arm64.a" & A=$!
  one macos x86_64 macosx x86_64-apple-macos12.0 "$IN" "$D/macos/x86_64.a" & C=$!
  wait $A; wait $C
  lipo -create "$D/macos/arm64.a" "$D/macos/x86_64.a" -output "$D/macos/libavfilter.a"; rm "$D/macos/arm64.a" "$D/macos/x86_64.a"
  echo "$STAMP" >"$D/macos/made.txt"
else
  for S in ios-arm64 ios-arm64_x86_64-simulator; do
    made $S && continue
    IN=$ROOT/iosApp/native/mpv/Libavfilter.xcframework/$S/Libavfilter.framework/Libavfilter; [ -f "$IN" ] || continue
    mkdir -p "$D/$S"; T=arm64-apple-ios16.0; SDK=iphoneos
    case $S in *simulator) T=$T-simulator; SDK=iphonesimulator ;; esac
    (one $S arm64 $SDK $T "$IN" "$D/$S/libavfilter.a" && echo "$STAMP" >"$D/$S/made.txt") &
  done
  wait
  for S in ios-arm64 ios-arm64_x86_64-simulator; do [ ! -d "$D/$S" ] || made $S || { echo "$S: not made" >&2; exit 1; }; done
fi
