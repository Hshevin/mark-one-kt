#!/bin/sh
# Exercise the complete GTK drag protocol between two processes, never on the user's display.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=$(realpath "${1:-$here/build/bin/linuxX64/debugExecutable/Consumer.kexe}")
test -x "$app"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
"${CC:-cc}" -std=gnu11 -Wall -Wextra -Werror "$here/gtk/file-source.c" -o "$tmp/source" \
    $(pkg-config --cflags --libs gtk+-3.0)
export NO_AT_BRIDGE=1 GDK_BACKEND=x11 GSETTINGS_BACKEND=memory G_DEBUG=fatal-criticals
timeout 40 xvfb-run -a -s '-screen 0 2200x1400x24 -nolisten tcp' sh -eu -s -- "$app" "$tmp" <<'CHECK'
cd "$2"
touch '首次 空格#1.mkprobe' 'second 🌊.mkprobe' '再次打开.mkprobe'
"$1" --file-probe >received.log </dev/null &
target=$!
./source "$PWD/首次 空格#1.mkprobe" "$PWD/second 🌊.mkprobe" "$PWD/再次打开.mkprobe" </dev/null &
source=$!
trap 'kill "$source" ${target:+"$target"} 2>/dev/null || true' EXIT
a=$(xdotool search --sync --onlyvisible --name '^MarkI Drag Source$' | head -1)
b=$(xdotool search --sync --onlyvisible --name '^MarkI File Probe$' | head -1)
xdotool windowmove "$a" 40 100
xdotool windowmove "$b" 620 100
xdotool windowfocus --sync "$b"
for n in 1 2; do
    xdotool mousemove --window "$a" 28 40
    xdotool mousedown 1
    sleep .07
    for x in 128 280 510 645 730; do
        xdotool mousemove "$x" 150
        sleep .07
    done
    xdotool mouseup 1
    sleep .3
done
wait "$target"
target=
cat received.log
printf '%s\n' 'FILES 1 首次 空格#1.mkprobe | second 🌊.mkprobe' 'FILES 2 再次打开.mkprobe' >expected.log
cmp expected.log received.log
CHECK
