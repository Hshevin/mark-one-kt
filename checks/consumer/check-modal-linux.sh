#!/bin/sh
# Real GTK entry, private X display. J, typing, composition, Enter, reopen, Esc. No pointer input.
set -eu
app=${1:-"$(dirname "$0")/build/bin/linuxX64/debugExecutable/Consumer.kexe"}
test -x "$app"
export GDK_BACKEND=x11 NO_AT_BRIDGE=1 GSETTINGS_BACKEND=memory GTK_IM_MODULE=gtk-im-context-simple
timeout 40 xvfb-run -a -s '-screen 0 1800x1400x24 -nolisten tcp' sh -eu -s -- "$app" <<'CHECK'
"$1" --modal-probe --compose </dev/null &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
win=$(timeout 12 xdotool search --sync --onlyvisible --name '^MarkI Modal Probe$' | head -1)
test -n "$win"
xdotool windowfocus --sync "$win"
sleep .25
xdotool key --delay 40 j 7 Tab ctrl+shift+u 6 2 f c Return ctrl+shift+u 5 3 d 6 Escape Return
xdotool key --delay 40 j 2 Escape
wait "$pid"
trap - EXIT
CHECK
