#!/bin/sh
# Use a private display and clipboard. The script never sends input to the user's session.
set -eu
app=${1:-"$(dirname "$0")/build/bin/linuxX64/debugExecutable/MarkISample.kexe"}
test -x "$app"
export GDK_BACKEND=x11 GTK_USE_PORTAL=0 GSETTINGS_BACKEND=memory NO_AT_BRIDGE=1
export GTK_IM_MODULE=gtk-im-context-simple
export GDK_SCALE=${GDK_SCALE:-1}
timeout 60 xvfb-run -a -s '-screen 0 2048x1400x24 -nolisten tcp' sh -eu -s -- "$app" <<'CHECK'
start() {
    "$1" </dev/null &
    pid=$!
    trap 'kill "$pid" 2>/dev/null || true' EXIT
    window=$(xdotool search --sync --onlyvisible --name '^MarkI Notes$' | head -1)
    xdotool windowfocus --sync "$window"
    sleep .3
}
move() { xdotool mousemove --window "$window" "$(($1 * GDK_SCALE))" "$(($2 * GDK_SCALE))"; }
click() { move "$1" "$2"; xdotool click 1; }
expect_first_line() {
    for tick in $(seq 1 40); do
        if [ "$(xclip -selection clipboard -o 2>/dev/null | head -1)" = "$1" ]; then return; fi
        sleep .05
    done
    echo "Unexpected first line on the clipboard, expected $1" >&2
    exit 1
}
copy() {
    printf '等待复制' | xclip -selection clipboard
    click 290 30
    expect_first_line "$1"
}
compose() {
    # Confirm U+62FC, cancel U+53D6, then type into the same editor.
    xdotool key ctrl+shift+u 6 2 f c Return
    xdotool key ctrl+shift+u 5 3 d 6 Escape
    xdotool type 'X'
}
close() {
    xdotool key ctrl+w
    wait "$pid"
    trap - EXIT
}

start "$1"
copy '带上相机、胶卷和笔记本。'
xdotool mousemove --window "$window" "$((65 * GDK_SCALE))" "$((110 * GDK_SCALE))" click --repeat 5 5
sleep .15
click 65 90
copy '去旧书店，再沿着河堤走一圈。'
click 176 30
click 360 90
xdotool type 'Title'
compose
xdotool key ctrl+a ctrl+c
expect_first_line 'Title拼X'
xdotool key Tab
xdotool type 'Body'
compose
xdotool key Return
printf '中文输入' | xclip -selection clipboard
xdotool key ctrl+v
sleep .2
xdotool key ctrl+Return
copy 'Body拼X'
test "$(xclip -selection clipboard -o)" = "$(printf 'Body拼X\n中文输入')"
click 780 30
xdotool key Home Down Down Return
xdotool key ctrl+w
sleep .4
xdotool key Escape
sleep .2
kill -0 "$pid"
printf '继续编辑' | xclip -selection clipboard
click 365 30
copy 'Body拼X'
test "$(xclip -selection clipboard -o | tail -1)" = '继续编辑'
click 710 526
close

start "$1"
click 360 145
xdotool key F1 Tab Escape
copy '带上相机、胶卷和笔记本。'
click 360 145
xdotool key F1
click 700 234
xdotool key shift+Tab Return
xdotool key Down Tab ctrl+a
xdotool type 'discard'
xdotool key ctrl+a ctrl+c
expect_first_line '第 3 行'
xdotool key Escape End Tab ctrl+a ctrl+c
expect_first_line '第 10000 行'
xdotool key Tab
xdotool type 'demo-only'
xdotool key ctrl+a ctrl+c ctrl+x
sleep .15
test "$(xclip -selection clipboard -o)" = '第 10000 行'
xdotool key Escape Escape
copy '带上相机、胶卷和笔记本。'
close

start "$1"
move 218 100
xdotool mousedown 1
move 218 220
xdotool key Escape mouseup 1
click 65 90
copy '带上相机、胶卷和笔记本。'
move 218 100
xdotool mousedown 1
move 218 220
xdotool mouseup 1
click 65 90
copy '去旧书店，再沿着河堤走一圈。'
close

# Tab can arrive before the first frame for the newly created note.
start "$1"
xdotool key --delay 0 ctrl+n Tab x
xdotool key ctrl+a ctrl+c
expect_first_line 'x'
xdotool key Escape
click 65 145
click 360 90
xdotool key ctrl+a ctrl+c
expect_first_line '旅途清单'
click 710 526
close

# Cancelling a drag leaves a pristine note, so closing must not open a dialog.
start "$1"
xdotool mousemove --window "$window" "$((395 * GDK_SCALE))" "$((455 * GDK_SCALE))" mousedown 1 \
    mousemove_relative 100 10 key Escape mouseup 1
close
CHECK
