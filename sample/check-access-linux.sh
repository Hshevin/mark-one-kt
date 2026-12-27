#!/bin/sh
# Run the real GTK widget tests and a separate AT-SPI client on a private X server and bus.
# Requires libgtk-3-dev libatspi2.0-dev at-spi2-core dbus-x11 xvfb xauth xdotool.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=${1:-"$here/build/bin/linuxX64/debugExecutable/MarkISample.kexe"}
test -x "$app"
if [ "$#" -ge 3 ]; then
    local_test=$2
    client=$3
else
    temp=$(mktemp -d)
    trap 'rm -rf "$temp"' EXIT
    local_test="$temp/access"
    client="$temp/atspi"
    src="$here/../src/linuxX64Test"
    "${CC:-cc}" -std=gnu11 -Wall -Wextra "$src/access.c" -o "$local_test" $(pkg-config --cflags --libs gtk+-3.0) -lm
    "${CC:-cc}" -std=gnu11 -Wall -Wextra "$src/atspi.c" -o "$client" $(pkg-config --cflags --libs atspi-2 gobject-2.0)
fi
export GDK_BACKEND=x11 GTK_USE_PORTAL=0 GSETTINGS_BACKEND=memory GDK_SCALE=${GDK_SCALE:-1}
unset NO_AT_BRIDGE AT_SPI_BUS_ADDRESS GTK_MODULES
timeout 75 xvfb-run -a -s '-screen 0 2048x1400x24 -nolisten tcp' dbus-run-session -- sh -eu -s -- \
    "$app" "$local_test" "$client" <<'CHECK'
NO_AT_BRIDGE=1 G_DEBUG=fatal-criticals "$2"
folder=$(mktemp -d)
export HOME="$folder" XDG_CONFIG_HOME="$folder/config" XDG_DATA_HOME="$folder/data" XDG_CACHE_HOME="$folder/cache"
chosen="$folder/示例 目录"
mkdir "$chosen"
app=$(realpath "$1")
(cd "$chosen" && HOME="$chosen" G_DEBUG=fatal-criticals exec "$app" </dev/null) &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; rm -rf "$folder"' EXIT
window=$(xdotool search --sync --onlyvisible --name '^MarkI Notes$' | head -1)
xdotool windowfocus --sync "$window"
# The accessibility client invokes the button inside GTK's modal event loop.
# Answer the two dialogs on this X server, using the test home as the selected folder.
(
    for answer in open cancel; do
        dialog=$(xdotool search --sync --onlyvisible --name '^选择示例文件夹$' | head -1)
        xdotool windowfocus --sync "$dialog"
        sleep .5
        if [ "$answer" = open ]; then
            xdotool key alt+Home
            sleep .4
            xdotool key alt+o
        else
            xdotool key Escape
        fi
        while xdotool getwindowname "$dialog" >/dev/null 2>&1; do sleep .04; done
        xdotool windowfocus --sync "$window"
    done
) &
driver=$!
"$3" "$pid" "$chosen"
wait "$driver"
CHECK
