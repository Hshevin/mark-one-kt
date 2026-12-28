"""Run one frozen public client twice on each of two local MarkI commits."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

from compare import compare, read

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BASE = "a8fea75240312c905a5bcfe8ebabf3a8742eb34c"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def measure(out, source, revision, target, offline):
    out.mkdir()
    with tempfile.TemporaryDirectory(dir=out) as directory:
        work = Path(directory)
        core = work / "core"
        archive = git("archive", "--format=zip", revision)
        with zipfile.ZipFile(io.BytesIO(archive)) as files:
            files.extractall(core)
        client = work / "client"
        shutil.copytree(source, client)
        env = dict(os.environ, TMPDIR=directory, TEMP=directory, TMP=directory)
        wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        task = "linkDebugExecutable" + target[0].upper() + target[1:]
        command = [wrapper, "-p", client, f"-PmarkiSource={core}", "--project-cache-dir", work / "cache",
                   "--no-daemon", "--no-build-cache", "--max-workers=1", "--console=plain", task]
        if offline:
            command.append("--offline")
        with (out / "build.log").open("wb") as log:
            subprocess.run(command, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT, check=True)
        executable = "UiPerformance.exe" if os.name == "nt" else "UiPerformance.kexe"
        binary = client / "build/bin" / target / "debugExecutable" / executable
        for name in ("frames", "repeat"):
            with (out / f"{name}.jsonl").open("wb") as result, (out / f"{name}.log").open("wb") as log:
                subprocess.run([binary], cwd=work, env=env, stdout=result, stderr=log, check=True)
        if (out / "frames.jsonl").read_bytes() != (out / "repeat.jsonl").read_bytes():
            raise ValueError(f"Non-reproducible result at {out}")
        return read(out / "frames.jsonl")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", nargs="?", default="HEAD")
    parser.add_argument("--baseline", default=BASE)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--require-culling", action="store_true")
    args = parser.parse_args()
    target = {("Darwin", "arm64"): "macosArm64", ("Linux", "x86_64"): "linuxX64",
              ("Windows", "amd64"): "mingwX64"}.get((platform.system(), platform.machine().lower()))
    if target is None:
        parser.error("Unsupported host")
    exe = "java.exe" if os.name == "nt" else "java"
    java = Path(os.environ["JAVA_HOME"]) / "bin" / exe if os.environ.get("JAVA_HOME") else exe
    version = subprocess.check_output([java, "-version"], stderr=subprocess.STDOUT, text=True)
    jdk = re.search(r'version "(21(?:[.\-+][^"]+)?)"', version)
    if not jdk:
        parser.error("Select JDK 21 using JAVA_HOME")
    refs = {role: git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode().strip()
            for role, ref in (("baseline", args.baseline), ("candidate", args.candidate))}
    (ROOT / "tmp").mkdir(exist_ok=True)
    out = Path(tempfile.mkdtemp(prefix="ui-performance.", dir=ROOT / "tmp"))
    print(out, file=sys.stderr, flush=True)
    source = out / "probe"
    shutil.copytree(HERE / "src", source / "src")
    for script in HERE.glob("*.gradle.kts"):
        shutil.copy2(script, source)
    signature = hashlib.sha256()
    for path in sorted(p for p in source.rglob("*") if p.is_file()):
        signature.update(path.relative_to(source).as_posix().encode() + b"\0" + hashlib.sha256(path.read_bytes()).digest())
    report = dict(refs, target=target, system=platform.platform(), java=jdk[1], probe_sha256=signature.hexdigest(),
                  require_culling=args.require_culling, ok=False)
    try:
        frames = {role: measure(out / role, source, ref, target, args.offline) for role, ref in refs.items()}
        report.update(compare(frames["baseline"], frames["candidate"], args.require_culling))
    except (subprocess.CalledProcessError, ValueError, OSError, KeyError, TypeError) as exc:
        report["error"] = str(exc)
    text = json.dumps(report, ensure_ascii=False, indent=2)
    (out / "result.json").write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
