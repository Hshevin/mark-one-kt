#!/bin/sh
# Requires the same external AT-SPI client packages as check-access-linux.sh.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=${1:-"$here/build/bin/linuxX64/workspaceDebugExecutable/MarkIStudio.kexe"}
test -x "$app"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
if [ "$#" -gt 1 ]; then
    client=$2
else
    client="$temp/workspace-atspi"
    "${CC:-cc}" -std=gnu11 -Wall -Wextra -I"$here/../include" "$here/tests/workspace-atspi.c" \
        -o "$client" $(pkg-config --cflags --libs atspi-2 gobject-2.0)
fi
export GDK_BACKEND=x11 GTK_USE_PORTAL=0 GSETTINGS_BACKEND=memory GDK_SCALE=${GDK_SCALE:-1}
export XDG_RUNTIME_DIR="$temp"
unset NO_AT_BRIDGE AT_SPI_BUS_ADDRESS GTK_MODULES
timeout 60 xvfb-run -a -s '-screen 0 3000x1900x24 -nolisten tcp' dbus-run-session -- sh -eu -s -- \
    "$app" "$client" <<'CHECK'
server= driver= pid=
cleanup() {
    for child in "$driver" "$pid" "$server"; do
        if [ -n "$child" ]; then kill "$child" 2>/dev/null || true; fi
    done
}
trap cleanup EXIT
if [ "${MARKI_TEST_WESTON:-0}" = 1 ]; then
    # The compositor runs on the test X server. GTK is a native Wayland client, without Xwayland.
    command -v weston >/dev/null
    export WAYLAND_DISPLAY=marki-test
    weston --no-config --backend=x11-backend.so --socket="$WAYLAND_DISPLAY" --use-pixman \
        --width=1500 --height=920 --scale="$GDK_SCALE" --idle-time=0 </dev/null &
    server=$!
    main=$(timeout 10 xdotool search --sync --onlyvisible --class 'Weston Compositor' | head -1)
    sleep .5
    xdotool windowfocus --sync "$main" mousemove --window "$main" 900 600
    export GDK_BACKEND=wayland
fi
for mode in dock fixed; do
    G_DEBUG=fatal-criticals "$1" "--$mode" </dev/null &
    pid=$!
    if [ -z "$server" ]; then
        main=$(timeout 10 xdotool search --sync --onlyvisible --name '^MarkI Studio$' | head -1)
        xdotool windowfocus --sync "$main"
    fi
    if [ -z "$server" ] && [ "$mode" = dock ]; then
        (
            child=$(timeout 10 xdotool search --sync --onlyvisible --name '^MarkI Studio .+' | head -1)
            xdotool windowfocus --sync "$child"
        ) &
        driver=$!
    fi
    "$2" "$pid" "$mode"
    if [ -n "$driver" ]; then wait "$driver"; driver=; fi
    if [ -z "$server" ] && [ "$mode" = fixed ]; then
        # At 108% zoom, move 19 by 3. Snap the right edge to the bars and leave 22 document
        # units both below the title and above the wave. The two axes use different constraints.
        # Read the application's accessible X/Y fields during preview, after Escape and at rest.
        move() { xdotool mousemove --window "$main" "$(($1 * GDK_SCALE))" "$(($2 * GDK_SCALE))"; }
        drag() { move 349 404; xdotool mousedown 1; move 368 407; }
        "$2" "$pid" position 44 156
        drag
        "$2" "$pid" position 66 158
        xdotool key Escape mouseup 1
        "$2" "$pid" position 44 156
        drag
        xdotool mouseup 1
        "$2" "$pid" position 66 158
        move 373 404
        xdotool mousedown 1 keydown space
        move 377 407
        xdotool mouseup 1 keyup space
        "$2" "$pid" position 70 161
    fi
    xdotool windowfocus --sync "$main" key --delay 160 ctrl+w
    if [ -n "$server" ]; then
        # Weston may still be animating the previous surface after the AT-SPI focus change.
        sleep .5
        if kill -0 "$pid" 2>/dev/null; then xdotool key --delay 160 ctrl+w; fi
    fi
    wait "$pid"
    pid=
done
CHECK
