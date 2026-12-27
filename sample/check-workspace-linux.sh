#!/bin/sh
# All pointer, keyboard and clipboard activity is confined to a private X server.
set -eu
app=${1:-"$(dirname "$0")/build/bin/linuxX64/workspaceDebugExecutable/MarkIStudio.kexe"}
test -x "$app"
export GDK_BACKEND=x11 GSETTINGS_BACKEND=memory NO_AT_BRIDGE=1 GTK_USE_PORTAL=0
export GDK_SCALE=${GDK_SCALE:-1}
timeout 75 xvfb-run -a -s '-screen 0 3328x1940x24 -nolisten tcp' sh -eu -s -- "$app" <<'CHECK'
start() {
    "$@" </dev/null &
    pid=$!
    trap 'kill "$pid" 2>/dev/null || true' EXIT
    main=$(xdotool search --sync --onlyvisible --name '^MarkI Studio$' | head -1)
    focus "$main"
}
focus() {
    xdotool windowfocus --sync "$1"
    sleep .2
}
move() { xdotool mousemove --window "$1" "$(($2 * GDK_SCALE))" "$(($3 * GDK_SCALE))"; }
click() { move "$1" "$2" "$3"; xdotool click 1; sleep .08; }
drag() {
    move "$1" "$2" "$3"
    xdotool mousedown 1
    sleep .05
    move "$4" "$5" "$6"
    sleep .12
}
drop() { xdotool mouseup 1; sleep .18; }
children() { xdotool search --onlyvisible --name '^MarkI Studio .+' 2>/dev/null || true; }
single() {
    kill -0 "$pid"
    if test -n "$(children)"; then echo "Unexpected child window" >&2; exit 1; fi
}
palette() {
    child=$(xdotool search --sync --onlyvisible --name '^MarkI Studio .+' | head -1)
    test "$(children)" = "$child" && test "$child" != "$main" || exit 1
    focus "$child"
}
expect() {
    printf 'stale' | xclip -selection clipboard
    xdotool key ctrl+a ctrl+c
    for n in $(seq 1 35); do
        if [ "$(xclip -selection clipboard -o 2>/dev/null)" = "$1" ]; then return; fi
        sleep .05
    done
    echo "Missing expected field value: $1" >&2
    exit 1
}
quit() {
    focus "$main"
    xdotool key ctrl+w
    wait "$pid"
    trap - EXIT
}
start "$1"
click "$main" 970 505
xdotool key ctrl+a
xdotool type 'Solar'
expect Solar
xdotool key Escape
# The final position is outside the window. A preview and a cancellation never create a toplevel.
drag "$main" 955 442 "$main" 1340 250
single
xdotool key Escape
drop
single
drag "$main" 955 442 "$main" 1340 250
single
drop
palette
click "$child" 70 82
expect Solar
xdotool type 'Orbit'
expect Orbit
# A captured tab returns across windows to the Layers tab group, retaining the same document field.
drag "$child" 70 16 "$main" 1000 74
drop
single
focus "$main"
click "$main" 970 136
expect Orbit
xdotool key Escape
# Restore the default layout, then save a preset with a real window. Switch away and back.
click "$main" 924 26
drag "$main" 955 442 "$main" 1340 250
drop
palette
focus "$main"
click "$main" 835 26
click "$main" 750 26
sleep .2
single
click "$main" 669 26
palette
click "$child" 70 82
expect Orbit
xdotool key ctrl+w
sleep .2
single
focus "$main"
xdotool key F2 Home Down Down Down Return
sleep .15
click "$main" 970 505
expect Orbit
xdotool key Escape
quit

# A fixed workspace ignores the same drag and F2, without losing ordinary editing.
start "$1" --fixed
drag "$main" 955 442 "$main" 1340 250
drop
single
xdotool key F2
click "$main" 970 505
xdotool key ctrl+a
xdotool type 'Fixed'
expect Fixed
quit
echo "MarkI Studio X11 checks passed at GDK_SCALE=$GDK_SCALE"
CHECK
