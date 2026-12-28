#!/bin/sh
# Exercise only this Gallery child process on its own X server and accessibility bus.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=${1:-"$here/build/bin/linuxX64/debugExecutable/MarkIGallery.kexe"}
test -x "$app"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
"${CC:-cc}" -std=gnu11 -Wall -Wextra -Werror -I"$here/../include" "$here/src/linuxX64Test/data-access.c" \
    -o "$temp/client" $(pkg-config --cflags --libs atspi-2 gobject-2.0)
export GDK_BACKEND=x11 GTK_USE_PORTAL=0 GSETTINGS_BACKEND=memory GDK_SCALE=${GDK_SCALE:-1}
unset NO_AT_BRIDGE AT_SPI_BUS_ADDRESS GTK_MODULES
for page in Table Tree; do
    timeout 75 xvfb-run -a -s '-screen 0 2400x1800x24 -nolisten tcp' dbus-run-session -- \
        sh -eu -s -- "$app" "$temp" "$page" <<'CHECK'
export HOME="$2" XDG_CONFIG_HOME="$2/config" XDG_DATA_HOME="$2/data" XDG_CACHE_HOME="$2/cache"
G_DEBUG=fatal-criticals "$1" preview "$3" --theme dark --width 760 --height 620 </dev/null &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
window=$(xdotool search --sync --onlyvisible --name '^MarkI Gallery$' | head -1)
xdotool windowfocus --sync "$window"
"$2/client" "$pid" "$3"
CHECK
done
