"""Export immutable inputs, then compile each consumer in a separate Gradle build."""

import hashlib
import io
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

from contracts import combine_snapshots
from layers import libraries, manifest, verify_graph
from support import BASE, TARGETS, capture, digest, directory, machine, native_target, now, write

ROOT = Path(__file__).resolve().parents[2]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def commit(ref):
    return git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode().strip()


def export(ref, where, *paths):
    archive = git("archive", "--format=zip", ref, "--", *paths)
    with zipfile.ZipFile(io.BytesIO(archive)) as z:
        z.extractall(where)
        if os.name != "nt":
            for member in z.infolist():
                if member.external_attr >> 16 & 0o111:
                    (where / member.filename).chmod(0o755)


def copy_probe(destination):
    probe = ROOT / "checks" / "validation"
    files = [*probe.glob("*.gradle.kts"),
             *(p for p in (probe / "src").rglob("*") if p.suffix in {".kt", ".h", ".c", ".m", ".def"})]
    signature = hashlib.sha256()
    for source in sorted(files, key=lambda file: file.relative_to(probe).as_posix()):
        relative = source.relative_to(probe)
        path = destination / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        # The same probe can be checked out as CRLF on Windows.
        path.write_bytes(source.read_bytes().replace(b"\r\n", b"\n"))
        signature.update(relative.as_posix().encode() + b"\0" + digest(path).encode())
    return signature.hexdigest()


def build(args):
    revision = commit(args.ref)
    legacy = commit(BASE)
    targets = args.target or [native_target()]
    if not all(t in TARGETS for t in targets) or len(targets) != len(set(targets)):
        raise ValueError("select each supported target once")
    cache = (args.cache or args.out.parent / "validation-cache").resolve()
    temp = cache / "tmp"
    temp.mkdir(parents=True, exist_ok=True)
    out = directory(args.out)
    logs = directory(out / "logs")
    env = dict(os.environ, GRADLE_USER_HOME=str(cache / "gradle"), KONAN_DATA_DIR=str(cache / "konan"),
               TMPDIR=str(temp), TMP=str(temp), TEMP=str(temp))
    env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "") + f' "-Djava.io.tmpdir={temp}"'
                                f' "-Dkonan.data.dir={cache / "konan"}"')
    summary = {"invocation": sys.argv, "ref": revision, "utc": now(), "host": machine(), "targets": targets, "legacy_ref": legacy,
               "consumer_tree": git("rev-parse", legacy + ":checks/consumer").decode().strip(),
               "starter_tree": git("rev-parse", legacy + ":checks/design").decode().strip(),
               "commands": [], "ok": False}
    write(out / "build.json", summary)
    with tempfile.TemporaryDirectory(prefix="marki-", dir=temp) as work:
        work = Path(work)
        src = work / "mark-one-kt"
        split = bool(git("ls-tree", "-d", "--name-only", revision, "--", "modules").strip())
        export(revision, src, "src", "include", "sample", "gradle", "gradlew", "gradlew.bat", "build.gradle.kts",
               "settings.gradle.kts", "gradle.properties", *(["modules"] if split else []))
        export(legacy, src, "checks/consumer", "checks/design")
        summary["probe_sha256"] = copy_probe(src / "checks/validation")

        def run(label, *command):
            print(f"  {label}", flush=True)
            result = capture(command, src, logs / (label + ".log"), env, timeout=1800)
            summary["commands"].append(result)
            write(out / "build.json", summary)
            if result["exit"] != 0:
                print(f"  FAILED {logs / result['log']}", flush=True)
            return result["exit"] == 0

        exe = "java.exe" if os.name == "nt" else "java"
        java = Path(env["JAVA_HOME"]) / "bin" / exe if env.get("JAVA_HOME") else exe
        if not run("jdk", java, "-version"):
            raise ValueError("JDK 21 required")
        java_log = (logs / "jdk.log").read_text(encoding="utf-8", errors="replace")
        version = re.search(r'version "(21(?:[.\-+][^"]+)?)"', java_log)
        if not version:
            raise ValueError("select JDK 21 via JAVA_HOME")
        summary["java"] = version[1]
        props = (src / "gradle/wrapper/gradle-wrapper.properties").read_text()
        wrapper_version = re.search(r"gradle-([\d.]+)-(?:bin|all)", props)
        if not wrapper_version:
            raise ValueError("cannot identify Gradle Wrapper version")
        summary["gradle"] = wrapper_version[1]
        wrapper = src / ("gradlew.bat" if os.name == "nt" else "gradlew")
        gradle = [wrapper, "--no-build-cache", "--no-daemon", "--max-workers=2", "--console=plain", "--continue",
                  "-Dorg.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8", "-Pkotlin.native.data.dir=" + env["KONAN_DATA_DIR"]]
        if args.offline:
            gradle.append("--offline")
        sysroot = args.linux_sysroot.resolve() if args.linux_sysroot else None
        if sysroot:
            gradle.append("-PlinuxSysroot=" + str(sysroot))

        def compile_project(name, tasks, *extra):
            project = [] if name == "framework" else ["-p", "checks/" + name]
            return run(name, *gradle, "--project-cache-dir", work / ("cache-" + name), *project, *extra,
                       *[task + target[0].upper() + target[1:] for target in targets for task in tasks])

        compile_project("framework", [":compileKotlin"] if args.api_only else [":compileKotlin", ":linkDebugTest"],
                        ":checkMarkIBoundary")
        compiler = "klib.bat" if os.name == "nt" else "klib"
        builds = {}
        capabilities = set()
        for target in targets:
            artifacts = libraries(src, target)
            if not all((path / "default/manifest").exists() for path in artifacts.values()):
                continue
            if split:
                verify_graph(artifacts, target)
            props = manifest(artifacts["distribution"])
            if props["native_targets"] != TARGETS[target]:
                raise ValueError(f"unexpected KLIB target for {target}")
            distribution = "kotlin-native-*-" + props["compiler_version"] + "/bin/" + compiler
            tools = list((cache / "konan").glob(distribution))
            if len(tools) != 1:
                raise ValueError(f"expected one matching KLIB tool under {cache / 'konan'}, found {tools}")
            dest = directory(out / target)
            names = {path: name for name, path in artifacts.items()}

            def dump(command, library, *options):
                layer = names[library]
                suffix = "" if layer == "distribution" else "-" + layer
                label = target + suffix + "-" + command.removeprefix("dump-")
                if not run(label, tools[0], command, library, *options):
                    return None
                return (logs / (label + ".log")).read_text(encoding="utf-8")

            api = combine_snapshots(artifacts.values(), src / "include", dump)
            if api is None:
                continue
            tiles = args.tiles or any("/RasterImage.Companion.fromNative(" in s for s in api["kotlin"])
            retained = args.tiles or (tiles and any(
                "class io/github/hshevin/marki/OffscreenBuffer " in s for s in api["kotlin"]))
            capabilities.add((tiles, retained))
            write(dest / "api.json", api)
            builds[target] = {k: summary[k] for k in ("ref", "legacy_ref", "consumer_tree", "starter_tree",
                                                       "probe_sha256", "host", "java", "gradle")}
            builds[target].update(target=target, link="native" if target == native_target() else "cross",
                                  compiler=props["compiler_version"], tiles=tiles, retained=retained, api_only=args.api_only,
                                  api_sha256=digest(dest / "api.json"), assembly=split, binaries={}, ok=False)
            write(dest / "artifact.json", builds[target])
        gtk = True
        if not args.api_only:
            if "linuxX64" in targets:
                gtk = run("gtk-headers", "sh", "checks/consumer/check-gtk.sh", *([sysroot] if sysroot else []))
            for name in ("consumer", "design"):
                compile_project(name, ["linkDebugExecutable"])
            if len(capabilities) != 1:
                raise ValueError("inconsistent or missing public image APIs across target builds")
            tiles, retained = capabilities.pop()
            compile_project("validation", ["linkReleaseExecutable"], "-PmarkiTiles=" + str(tiles).lower(),
                            "-PmarkiRetained=" + str(retained).lower())

        summary["ok"] = len(builds) == len(targets) and all(c["exit"] == 0 for c in summary["commands"])
        for target, info in builds.items():
            dest = out / target
            ext = ".exe" if target == "mingwX64" else ".kexe"
            executables = {
                "test": ("", "debugTest", "test"),
                "Consumer": ("checks/consumer", "debugExecutable", "Consumer"),
                "MarkIStarter": ("checks/design", "debugExecutable", "MarkIStarter"),
                "Validation": ("checks/validation", "releaseExecutable", "Validation"),
            }
            if split:
                executables["Assembly"] = ("", "assemblyTest", "test")
            if not args.api_only:
                for export_name, (project, mode, name) in executables.items():
                    binary = src / project / "build/bin" / target / mode / (name + ext)
                    if binary.is_file():
                        output = dest / (export_name + ext)
                        shutil.copy2(binary, output)
                        info["binaries"][output.name] = digest(output)
            # --continue can finish another target when one toolchain fails. Only a
            # complete set of fresh outputs can be run, regardless of the aggregate exit.
            info["ok"] = args.api_only or (len(info["binaries"]) == len(executables) and (target != "linuxX64" or gtk))
            summary["ok"] &= info["ok"]
            write(dest / "artifact.json", info)
    write(out / "build.json", summary)
    return summary["ok"]
