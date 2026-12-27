#!/bin/sh
# Requires the same external AT-SPI client packages as check-access-linux.sh.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=${1:-"$here/build/bin/linuxX64/workspaceDebugExecutable/MarkIStudio.kexe"}
test -x "$app"
if [ "$#" -gt 1 ]; then
    client=$2
else
    temp=$(mktemp -d)
    trap 'rm -rf "$temp"' EXIT
    client="$temp/workspace-atspi"
    "${CC:-cc}" -std=gnu11 -Wall -Wextra -I"$here/../include" "$here/tests/workspace-atspi.c" \
        -o "$client" $(pkg-config --cflags --libs atspi-2 gobject-2.0)
fi
export GDK_BACKEND=x11 GTK_USE_PORTAL=0 GSETTINGS_BACKEND=memory GDK_SCALE=${GDK_SCALE:-1}
unset NO_AT_BRIDGE AT_SPI_BUS_ADDRESS GTK_MODULES
timeout 60 xvfb-run -a -s '-screen 0 3000x1900x24 -nolisten tcp' dbus-run-session -- sh -eu -s -- \
    "$app" "$client" <<'CHECK'
for mode in dock fixed; do
    G_DEBUG=fatal-criticals "$1" "--$mode" </dev/null &
    pid=$!
    driver=
    trap 'kill "$pid" ${driver:+"$driver"} 2>/dev/null || true' EXIT
    main=$(xdotool search --sync --onlyvisible --name '^MarkI Studio$' | head -1)
    xdotool windowfocus --sync "$main"
    if [ "$mode" = dock ]; then
        (
            child=$(xdotool search --sync --onlyvisible --name '^MarkI Studio .+' | head -1)
            xdotool windowfocus --sync "$child"
        ) &
        driver=$!
    fi
    "$2" "$pid" "$mode"
    if [ -n "$driver" ]; then wait "$driver"; driver=; fi
    xdotool windowfocus --sync "$main" key ctrl+w
    wait "$pid"
    trap - EXIT
done
CHECK
