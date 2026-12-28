#!/bin/sh
# Run against this app's window on an isolated X display only.
set -eu
app=${1:-"$(dirname "$0")/build/bin/linuxX64/debugExecutable/MarkIStarter.kexe"}
test -x "$app"
export GDK_BACKEND=x11 GSETTINGS_BACKEND=memory NO_AT_BRIDGE=1 GTK_IM_MODULE=gtk-im-context-simple
timeout 30 xvfb-run -a -s '-screen 0 1800x1400x24 -nolisten tcp' sh -eu -s -- "$app" <<'TEST'
"$1" --native --keys </dev/null &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
win=$(timeout 10 xdotool search --sync --onlyvisible --name '^MarkI Native$' | head -1)
test -n "$win"
xdotool windowfocus --sync "$win"
sleep 1
xdotool type --delay 55 note
xdotool key --delay 55 ctrl+shift+u 6 2 f c Return ctrl+shift+u 5 3 d 6 Escape
wait "$pid"
trap - EXIT
TEST
