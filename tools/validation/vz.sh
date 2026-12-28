#!/bin/sh
# Optional macOS runner for the existing isolated VZ/Rosetta test image. Copy only static files.
set -eu
if [ "$#" -lt 5 ] || [ "$#" -gt 6 ]; then
    echo "usage: $0 TEMPLATE linuxX64|mingwX64 BASE_BUILD NEW_BUILD OUTPUT [SAMPLES]" >&2
    exit 2
fi
template=$1
target=$2
case "$target" in linuxX64|mingwX64) ;; *) exit 2 ;; esac
out=$5
mkdir "$out"
out=$(cd "$out" && pwd)
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
guest=$(mktemp -d "${TMPDIR:-/tmp}/marki-validation-vz.XXXXXXXX")
trap 'rm -rf "$guest"' EXIT
share=$guest/share
mkdir -p "$share/tools" "$share/base" "$share/new"
for file in linux vm initrd.gz; do cp "$template/$file" "$guest/"; done
for file in debian.tar wine-env alias.sh mono-test.ttf boot.sh; do cp "$template/share/$file" "$share/"; done
cp "$here"/*.py "$share/tools/"
cp "$3/$target/"* "$share/base/"
cp "$4/$target/"* "$share/new/"
printf '%s\n' "$target" >"$share/target"
printf '%s\n' "${6:-7}" >"$share/samples"
cat >"$share/run.sh" <<'GUEST'
set -eu
. /host/wine-env
Xvfb "$DISPLAY" -screen 0 1600x1000x24 -nolisten tcp >/host/xvfb.log 2>&1 &
sleep 1
kind=vm
if [ "$(cat /host/target)" = mingwX64 ]; then
    . /host/alias.sh
    wineserver -p
    . /host/boot.sh
    kind=wine
else
    unset WINEPREFIX WINEDEBUG WINEARCH WINEDLLOVERRIDES
fi
python3 -B /host/tools/validate.py run /host/new --baseline /host/base --out /host/results \
    --kind "$kind" --machine VZ-Debian-Rosetta-Xvfb --samples "$(cat /host/samples)"
GUEST
python3 -B - "$out" "$guest" "$@" <<'PYTHON'
import hashlib, json, sys
from pathlib import Path
out, guest = map(Path, sys.argv[1:3])
record = {"arguments": sys.argv[3:], "files": {}}
for name in ("vm", "linux", "initrd.gz", "share/debian.tar", "share/mono-test.ttf", "share/run.sh",
             "share/boot.sh", "share/wine-env", "share/alias.sh"):
    digest = hashlib.sha256()
    with (guest / name).open("rb") as file:
        for chunk in iter(lambda: file.read(2**20), b""):
            digest.update(chunk)
    record["files"][name] = digest.hexdigest()
(out / "launcher.json").write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8")
PYTHON
launcher=0
(cd "$guest" && ./vm "$guest") >"$out/vm.log" 2>&1 || launcher=$?
for log in xvfb.log boot.log result.txt; do
    if [ -f "$share/$log" ]; then cp "$share/$log" "$out/"; fi
done
if [ -d "$share/results" ]; then cp -R "$share/results/." "$out/"; fi
tail -30 "$out/vm.log"
test "$launcher" -eq 0 && test -f "$out/result.json" && test -f "$out/result.txt" || exit 2
exit "$(cat "$out/result.txt")"
