#!/bin/sh
# Private X server, settings and home. Never type in the caller's display.
set -eu
if [ "${1:-}" != --inside ]; then
    app=${1:-sample/build/bin/linuxX64/debugExecutable/MarkISample.kexe}
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    HOME="$work" XDG_CONFIG_HOME="$work/config" XDG_DATA_HOME="$work/data" XDG_CACHE_HOME="$work/cache" \
        GSETTINGS_BACKEND=memory NO_AT_BRIDGE=1 GDK_BACKEND=x11 GTK_USE_PORTAL=0 \
        xvfb-run -a sh "$0" --inside "$app" "$work"
    exit
fi
app=$2
work=$3
open_panel() {
    timeout 25 "$app" --save-probe >"$work/log" 2>&1 &
    pid=$!
    panel=$(timeout 12 xdotool search --sync --onlyvisible --name '^MarkI Save$' | head -1)
    test -n "$panel"
    xdotool windowfocus --sync "$panel"
    sleep .6
}
finish() {
    wait "$pid" || { cat "$work/log"; exit 1; }
    grep -Fx "MARKI_SAVE=$1" "$work/log"
}
name() {
    xdotool key ctrl+l
    sleep .25
    xdotool key ctrl+a
    xdotool type --delay 10 "$work/result"
    xdotool key Return
}
open_panel
xdotool key Escape
finish '<cancel>'
open_panel
name
finish "$work/result.txt"
test ! -e "$work/result.txt"
printf 'unchanged' >"$work/result.txt"
open_panel
name
sleep .7
confirm=$(xdotool search --onlyvisible --class 'MarkISample' 2>/dev/null | tail -1 || true)
test -n "$confirm" && test "$confirm" != "$panel"
xdotool windowfocus --sync "$confirm" key Escape
sleep .2
xdotool windowfocus --sync "$panel" key Escape
finish '<cancel>'
test "$(cat "$work/result.txt")" = unchanged
