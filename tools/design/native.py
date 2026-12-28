"""Build the independent native Gallery and run only the selected, owned scene."""
from pathlib import Path
import json
import os
import platform
import shutil
import subprocess
import sys

from catalog import ROOT, examples


def target():
    pair = (platform.system(), platform.machine().lower())
    if pair == ("Darwin", "arm64"):
        return "MacosArm64", "macosArm64", "kexe"
    if pair[0] == "Linux" and pair[1] in {"amd64", "x86_64"}:
        return "LinuxX64", "linuxX64", "kexe"
    if pair[0] == "Windows" and pair[1] in {"amd64", "x86_64"}:
        return "MingwX64", "mingwX64", "exe"
    raise ValueError(f"此平台没有 MarkI 桌面目标 {pair}")


def execute(args, *, capture=True, env=None, cwd=None):
    result = subprocess.run([str(a) for a in args], capture_output=capture, cwd=cwd, env=env,
                            encoding="utf-8", errors="replace")
    if result.returncode:
        output = (result.stdout or "") + (result.stderr or "")
        raise RuntimeError(f"{Path(args[0]).name} 退出码 {result.returncode}\n" + output[-5000:].strip())
    return result.stdout


def gradle(project, cache, task, recipe=None):
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    env = dict(os.environ)
    if sys.platform == "darwin" and not env.get("JAVA_HOME") and shutil.which("brew"):
        prefix = subprocess.run(["brew", "--prefix", "openjdk@21"], text=True, capture_output=True)
        if not prefix.returncode and (Path(prefix.stdout.strip()) / "bin/java").is_file():
            env["JAVA_HOME"] = prefix.stdout.strip()
    temp = ROOT / "tmp/native"
    temp.mkdir(parents=True, exist_ok=True)
    env.update({"TMPDIR": str(temp), "TEMP": str(temp), "TMP": str(temp)})
    flags = [f"-PmarkiRecipe={recipe.resolve()}"] if recipe else []
    execute([wrapper, "-p", project, "--project-cache-dir", ROOT / "tmp" / cache, "--console=plain",
             *flags, task], env=env, cwd=ROOT)


def gallery(recipe=None):
    task, directory, extension = target()
    gradle("gallery", "gradle-gallery", "linkDebugExecutable" + task, recipe)
    return ROOT / "gallery/build/bin" / directory / "debugExecutable" / ("MarkIGallery." + extension)


def check_examples(binary):
    gradle("checks/design", "gradle-starter", "compileKotlin" + target()[0])
    if execute([binary, "catalog"]).splitlines() != list(examples()):
        raise ValueError("编译后的 Gallery 与源码组件目录不一致，检查 Example 声明")


def native_args(options):
    args = []
    for key in ("theme", "density", "width", "height", "scale", "state", "target", "accent", "output", "row"):
        if options.get(key) is not None:
            args.extend(["--" + key, str(options[key])])
    if options.get("reduced_motion"):
        args.append("--reduced-motion")
    if options.get("smoke"):
        args.append("--smoke")
    return args


def render(binary, page, **options):
    if options.get("theme") == "system":
        raise ValueError("离屏绘制需指定 light 或 dark。跟随系统请使用 preview")
    output = options.get("output")
    if output:
        path = Path(output).resolve()
        if path.suffix.lower() != ".png":
            raise ValueError("截图目标需要 .png 后缀")
        path.parent.mkdir(parents=True, exist_ok=True)
        options["output"] = path
    frame = json.loads(execute([binary, "render", page, *native_args(options)]))
    if output:
        with path.open("rb") as image:
            if image.read(8) != b"\x89PNG\r\n\x1a\n":
                raise RuntimeError(f"无效 PNG {path}")
    return frame
