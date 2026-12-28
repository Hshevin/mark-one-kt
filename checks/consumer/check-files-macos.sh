#!/bin/sh
# A temporary, non-default Viewer receives two explicit Launch Services requests.
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
app=${1:-"$here/build/bin/macosArm64/debugExecutable/Consumer.kexe"}
test -x "$app"
probe=$(mktemp -d)
trap 'rm -rf "$probe"' EXIT
bundle="$probe/File Probe.app"
mkdir -p "$bundle/Contents/MacOS"
cp "$app" "$bundle/Contents/MacOS/FileProbe"
cat > "$bundle/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>io.github.hshevin.marki.fileprobe</string>
<key>CFBundleName</key><string>MarkI File Probe</string>
<key>CFBundleExecutable</key><string>FileProbe</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>CFBundleDocumentTypes</key><array><dict>
<key>CFBundleTypeName</key><string>MarkI Internal Test File</string>
<key>CFBundleTypeRole</key><string>Viewer</string>
<key>CFBundleTypeExtensions</key><array><string>mkprobe</string></array>
<key>LSHandlerRank</key><string>None</string>
</dict></array>
</dict></plist>
PLIST
plutil -lint "$bundle/Contents/Info.plist"
codesign --force --sign - --timestamp=none "$bundle"
cd "$probe"
touch '首次 空格#1.mkprobe' 'second 🌊.mkprobe' '再次打开.mkprobe' stdout.log stderr.log
/usr/bin/open -g -n -a "$bundle" --stdout "$probe/stdout.log" --stderr "$probe/stderr.log" '首次 空格#1.mkprobe' 'second 🌊.mkprobe' --args --file-probe
python3 - <<'PY'
import time
from pathlib import Path
until=time.monotonic()+10
while time.monotonic()<until and 'FILES 1' not in Path("stdout.log").read_text():
    time.sleep(.05)
assert 'FILES 1' in Path('stdout.log').read_text(), 'No launch batch received'
PY
/usr/bin/open -g -W -a "$bundle" '再次打开.mkprobe'
cat stdout.log
tail -12 stderr.log
python3 - <<'PY'
from pathlib import Path
from unicodedata import normalize
lines=[normalize("NFC", line) for line in Path('stdout.log').read_text().splitlines() if line.startswith('FILES')]
assert len(lines)==2, lines
assert lines[0].startswith('FILES 1 ') and set(lines[0][8:].split(' | '))=={'首次 空格#1.mkprobe','second 🌊.mkprobe'},lines
assert lines[1]=='FILES 2 再次打开.mkprobe',lines
PY
echo 'Cold and warm document events OK'
