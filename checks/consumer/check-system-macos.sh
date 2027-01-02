#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app="$here/build/bin/macosArm64/debugExecutable/Consumer.kexe"
test -x "$app"
probe=$(mktemp -d)
trap 'rm -rf "$probe"' EXIT
bundle="$probe/System Probe.app"
mkdir -p "$bundle/Contents/MacOS"
exe="$bundle/Contents/MacOS/SystemProbe"
cp "$app" "$exe"
cat > "$bundle/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>io.github.hshevin.marki.systemprobe</string>
<key>CFBundleName</key><string>MarkI System Probe</string>
<key>CFBundleExecutable</key><string>SystemProbe</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>LSUIElement</key><true/>
</dict></plist>
PLIST
codesign --force --sign - --timestamp=none "$bundle"
if [ "${1:-}" = --notify ]; then
    "$exe" --system-probe --notify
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
