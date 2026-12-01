#!/usr/bin/env bash
# Renders logo-b2.svg to ../logo-b2-512.png, ../logo-b2-48.png and the comparison sheet ../b2.png.
# Needs rsvg-convert and magick. Run construction-b2.py first to rebuild the SVGs.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$(dirname "$here")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
font=DejaVu-Sans
ink=1C1B1F

cell() {   # cell SVG SIZE BG INK SHAPE OUT: adaptive-icon preview, the central 72 of 108 under the mask
  local svg=$1 s=$2 bg=$3 fg=$4 shape=$5 o=$6 px=$(( $2 * 3 / 2 ))
  sed "s/#1C1B1F/#$fg/g" "$svg" > "$tmp/c.svg"
  rsvg-convert -w "$px" -h "$px" "$tmp/c.svg" -o "$tmp/c.png"
  if [ "$shape" = circle ]; then
    magick -size ${s}x${s} xc:black -fill white -draw "circle $((s/2)),$((s/2)) $((s/2)),0" "$tmp/m.png"
  else
    magick -size ${s}x${s} xc:black -fill white -draw "roundrectangle 0,0 $((s-1)),$((s-1)) $((s*30/100)),$((s*30/100))" "$tmp/m.png"
  fi
  magick -size ${px}x${px} "xc:#$bg" "$tmp/c.png" -composite -gravity center -crop ${s}x${s}+0+0 +repage \
    "$tmp/m.png" -alpha off -compose CopyOpacity -composite "$o"
}
tiles() {  # tiles SVG OUT: one strip of six tiles
  cell "$1" 144 F3EFE6 $ink circle "$tmp/t1.png"
  cell "$1" 144 2B2A2F F2EFEA squircle "$tmp/t2.png"
  cell "$1" 144 DCE2F9 1B2B50 circle "$tmp/t3.png"
  cell "$1" 144 3A4466 DCE2F9 circle "$tmp/t4.png"
  cell "$1" 48 F3EFE6 $ink circle "$tmp/t5.png"
  cell "$1" 48 2B2A2F F2EFEA squircle "$tmp/t6.png"
  magick -size 1000x152 xc:'#FAFAFA' "$tmp/t1.png" -geometry +0+4 -composite "$tmp/t2.png" -geometry +152+4 -composite \
    "$tmp/t3.png" -geometry +304+4 -composite "$tmp/t4.png" -geometry +456+4 -composite \
    "$tmp/t5.png" -geometry +620+4 -composite "$tmp/t6.png" -geometry +684+4 -composite "$2"
}
big() {    # big SVG OVERLAY(or -) OUT: 512 px on light with the safe circle
  rsvg-convert -w 512 -h 512 "$1" -o "$tmp/g.png"
  magick -size 512x512 xc:'#F3EFE6' "$tmp/g.png" -composite "$tmp/bg.png"
  if [ "$2" = - ]; then
    magick "$tmp/bg.png" -fill none -stroke '#C0392B' -strokewidth 1 -draw "circle 256,256 256,$((256-156))" \
      -stroke '#2E86C1' -strokewidth 1 -draw "line 256,0 256,511" -draw "line 0,256 511,256" "$3"
  else
    rsvg-convert -w 512 -h 512 "$2" -o "$tmp/k.png"
    magick "$tmp/bg.png" "$tmp/k.png" -composite "$3"
  fi
}

rsvg-convert -w 512 -h 512 "$here/logo-b2.svg" -o "$out/logo-b2-512.png"
rsvg-convert -w 72 -h 72 "$here/logo-b2.svg" -o "$tmp/s.png"
magick "$tmp/s.png" -gravity center -crop 48x48+0+0 +repage "$out/logo-b2-48.png"

big "$here/logo-b.svg" - "$tmp/bigB.png"
big "$here/logo-b2.svg" "$here/construction-b2.svg" "$tmp/bigB2.png"
tiles "$here/logo-b.svg" "$tmp/tB.png"
tiles "$here/logo-b2.svg" "$tmp/tB2.png"
lab() { magick -size 90x"$2" xc:'#FAFAFA' -font $font -pointsize 30 -fill '#222' -gravity center -annotate +0+0 "$1" "$3"; }
lab B 152 "$tmp/l3.png"; lab B2 152 "$tmp/l4.png"
big "$here/logo-b2.svg" - "$tmp/cleanB2.png"
magick -size 1556x30 xc:'#FAFAFA' -font $font -pointsize 14 -fill '#444' -gravity northwest \
  -annotate +10+6 'B (owner pick), red = 66 dp safe zone' \
  -annotate +532+6 'B2 mark, same guides as B' \
  -annotate +1054+6 'B2 construction: golden lines green, apple box orange, 45 deg purple' "$tmp/h1.png"
magick -size 1556x30 xc:'#FAFAFA' -font $font -pointsize 14 -fill '#444' -gravity northwest \
  -annotate +100+6 'Masks: circle light | squircle dark | themed light | themed dark | 48 px' "$tmp/h2.png"
magick -background '#FAFAFA' \( "$tmp/h1.png" \( "$tmp/bigB.png" -size 10x512 xc:'#FAFAFA' "$tmp/cleanB2.png" -size 10x512 xc:'#FAFAFA' "$tmp/bigB2.png" +append \) -append \) \
  \( "$tmp/h2.png" \( "$tmp/l3.png" "$tmp/tB.png" +append \) \( "$tmp/l4.png" "$tmp/tB2.png" +append \) -append \) \
  -gravity west -append "$out/b2.png"
