#!/usr/bin/env bash
# Renders entwurf/logo-*.svg to ../logo-X-512.png, ../logo-X-48.png and ../varianten.png.
# Needs rsvg-convert and magick. Run from anywhere: rendern.sh
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$(dirname "$here")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
font=DejaVu-Sans
ink=1C1B1F

# cell NAME SIZE BG INK SHAPE OUT: adaptive-icon preview, canvas 108 shows the central 72 under the mask
cell() {
  local v=$1 s=$2 bg=$3 fg=$4 shape=$5 o=$6 px=$(( $2 * 3 / 2 ))
  sed "s/#1C1B1F/#$fg/g; s/fill=\"#000\"/fill=\"#000\"/" "$here/logo-$v.svg" > "$tmp/c.svg"
  rsvg-convert -w "$px" -h "$px" "$tmp/c.svg" -o "$tmp/c.png"
  if [ "$shape" = circle ]; then
    magick -size ${s}x${s} xc:black -fill white -draw "circle $((s/2)),$((s/2)) $((s/2)),0" "$tmp/m.png"
  else
    magick -size ${s}x${s} xc:black -fill white -draw "roundrectangle 0,0 $((s-1)),$((s-1)) $((s*30/100)),$((s*30/100))" "$tmp/m.png"
  fi
  magick -size ${px}x${px} "xc:#$bg" "$tmp/c.png" -composite -gravity center -crop ${s}x${s}+0+0 +repage \
    "$tmp/m.png" -alpha off -compose CopyOpacity -composite "$o"
}

rows=()
for f in "$here"/logo-?.svg; do
  v=$(basename "$f" .svg); v=${v#logo-}; L=$(echo "$v" | tr a-e A-E)
  rsvg-convert -w 512 -h 512 "$f" -o "$out/logo-$v-512.png"
  # 48 px mark as a launcher shows it: central 72 of 108 at 48 px, transparent
  rsvg-convert -w 72 -h 72 "$f" -o "$tmp/s.png"
  magick "$tmp/s.png" -gravity center -crop 48x48+0+0 +repage "$out/logo-$v-48.png"
  # guide cell: 512 on light with 66 safe circle (solid) and 72 visible circle (dashed)
  rsvg-convert -w 256 -h 256 "$f" -o "$tmp/g.png"
  magick -size 256x256 xc:'#F3EFE6' "$tmp/g.png" -composite -fill none -stroke '#C0392B' -strokewidth 1 \
    -draw "circle 128,128 128,$((128-78))" -stroke '#999999' -strokewidth 1 -draw "circle 128,128 128,$((128-85))" "$tmp/$v-guide.png"
  cell "$v" 144 F3EFE6 $ink circle "$tmp/$v-cl.png"
  cell "$v" 144 2B2A2F F2EFEA squircle "$tmp/$v-sd.png"
  cell "$v" 144 DCE2F9 1B2B50 circle "$tmp/$v-th.png"
  cell "$v" 144 3A4466 DCE2F9 circle "$tmp/$v-tdk.png"
  cell "$v" 48 F3EFE6 $ink circle "$tmp/$v-48l.png"
  cell "$v" 48 2B2A2F F2EFEA squircle "$tmp/$v-48d.png"
  magick -size 70x256 xc:'#FAFAFA' -font $font -pointsize 44 -fill '#222' -gravity center -annotate +0+0 "$L" "$tmp/$v-lab.png"
  # build row from fixed-size tiles on a white strip
  magick -size 1000x304 xc:'#FAFAFA' \
    "$tmp/$v-lab.png" -geometry +0+8 -composite \
    "$tmp/$v-guide.png" -geometry +76+8 -composite \
    "$tmp/$v-cl.png" -geometry +344+8 -composite \
    "$tmp/$v-sd.png" -geometry +496+8 -composite \
    "$tmp/$v-th.png" -geometry +344+160 -composite \
    "$tmp/$v-tdk.png" -geometry +496+160 -composite \
    "$tmp/$v-48l.png" -geometry +660+8 -composite \
    "$tmp/$v-48d.png" -geometry +720+8 -composite \
    "$tmp/$v-row.png"
  rows+=("$tmp/$v-row.png")
done
magick -size 1000x56 xc:'#FAFAFA' -font $font -pointsize 14 -fill '#444' -gravity northwest \
  -annotate +76+8 'Red: 66 dp safe zone' \
  -annotate +76+28 'Grey: 72 dp visible area' \
  -annotate +344+8 'Circle light | squircle dark' \
  -annotate +344+28 'Themed (alpha only): light | dark' \
  -annotate +660+8 '48 px as shown' "$tmp/head.png"
magick "$tmp/head.png" "${rows[@]}" -append "$out/varianten.png"
