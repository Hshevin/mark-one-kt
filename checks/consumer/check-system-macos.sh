#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app="$here/build/bin/macosArm64/debugExecutable/Consumer.kexe"
test -x "$app"
name="MarkI System Probe"
id=io.github.hshevin.marki.systemprobe
if [ "${1:-}" = --notify ]; then
    # The notification service refuses apps in temporary folders without asking the user.
    name="MarkI Notification Probe"
    id=io.github.hshevin.marki.notificationprobe
    probe="$here/build/notification-probe"
    rm -rf "$probe"
    mkdir -p "$probe"
else
    probe=$(mktemp -d)
    trap 'rm -rf "$probe"' EXIT
fi
bundle="$probe/$name.app"
mkdir -p "$bundle/Contents/MacOS"
exe="$bundle/Contents/MacOS/SystemProbe"
cp "$app" "$exe"
cat > "$bundle/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>$id</string>
<key>CFBundleName</key><string>$name</string>
<key>CFBundleExecutable</key><string>SystemProbe</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>LSUIElement</key><true/>
</dict></plist>
PLIST
codesign --force --sign - --timestamp=none "$bundle" 2>/dev/null
if [ "${1:-}" = --notify ]; then
    echo "请在弹出的授权窗选“允许”，然后在 90 秒内点击“MarkI 测试通知”。"
    echo "开着专注模式时没有横幅和声音。点菜单栏右上角的时间，在通知中心里找到它再点击。"
    # LaunchServices may not be allowed to write to an external volume holding this checkout.
    log=$(mktemp)
    trap 'rm -f "$log"' EXIT
    # Open it as Finder would. The exit status stays in the log, since open does not return it.
    open -n -W --stdout "$log" --stderr "$log" "$bundle" --args --system-probe --notify || true
    cat "$log"
    grep -q '^Clicked transfer$' "$log"
    exit
fi
python3 - "$exe" <<'PY'
import subprocess, sys, time
with subprocess.Popen([sys.argv[1], "--system-probe"], stdin=subprocess.PIPE,
                      stdout=subprocess.PIPE, text=True) as process:
    def assertion(expected):
        for _ in range(40):
            lines = subprocess.check_output(["pmset", "-g", "assertions"], text=True).splitlines()
            held = any(f"pid {process.pid}(" in line and "PreventUserIdleSystemSleep" in line
                       and "MarkI transfer probe" in line for line in lines)
            if held == expected:
                return
            time.sleep(.05)
        raise RuntimeError(f"Expected idle sleep assertion: {expected}")
    try:
        for line in process.stdout:
            print(line.strip())
            if line.strip() == "Active":
                assertion(True)
                print("close", file=process.stdin, flush=True)
            if line.strip() == "Released":
                assertion(False)
                print("exit", file=process.stdin, flush=True)
                break
        else:
            raise RuntimeError("Missing activity probe")
        code = process.wait(timeout=5)
        if code != 0:
            raise RuntimeError(f"Probe exited with {code}")
    finally:
        if process.poll() is None:
            process.kill()
PY
