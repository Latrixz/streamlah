#!/bin/bash
# make.sh [address on the last card] : the film (site/public/film.mp4) and the short (dist/film/streamlah-short.mp4), 60 pictures a second.
# ONLY=wide leaves the short as it is. Needs Google Chrome, node, ffmpeg and a python3 with numpy (PY=…).
set -e; cd "$(dirname "$0")"; O=/tmp/streamlah-film; rm -rf $O; mkdir -p $O; PY=${PY:-python3}
python3 film.py $O/film.html "$@"; $PY sound.py $O/wide.wav wide >/dev/null & $PY sound.py $O/tall.wav tall >/dev/null & wait
for k in 0 1 2 3; do node render.mjs $O/film.html $O/wide wide 60 $((k*1005)) $((k*1005+1005)) & done
[ "$ONLY" = wide ] || for k in 0 1; do node render.mjs $O/film.html $O/tall tall 60 $((k*630)) $((k*630+630)) & done; wait
[ "$(ls $O/wide | wc -l | tr -d ' ')" = 4020 ] && { [ "$ONLY" = wide ] || [ "$(ls $O/tall | wc -l | tr -d ' ')" = 1260 ]; } || { echo "pictures missing"; exit 1; }
enc() { ffmpeg -v error -y -framerate 60 -i $O/$1/%05d.jpg -i $O/$1.wav -vf "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p" -c:v libx264 -preset slow -crf $3 -tune animation -colorspace bt709 -color_primaries bt709 -color_trc bt709 -c:a aac -b:a 192k -movflags +faststart -shortest $2; }
enc wide ../public/film.mp4 21 & { [ "$ONLY" = wide ] || enc tall $O/short.mp4 19; } & wait
ffmpeg -v error -y -ss 9 -i ../public/film.mp4 -frames:v 1 -q:v 4 ../public/film.jpg
D=../../dist/film; mkdir -p $D; cp ../public/film.mp4 $D/streamlah-film.mp4; [ "$ONLY" = wide ] || cp $O/short.mp4 $D/streamlah-short.mp4; rm -rf $O; ls -la $D
