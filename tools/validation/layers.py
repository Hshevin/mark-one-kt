"""Check the compiled MarkI graph, with both positive and rejected native consumers."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

from support import TARGETS


ROOT = Path(__file__).resolve().parents[2]
COORDINATE = "io.github.hshevin:"
MODULES = ("core", "design", "workspace", "documents", "integration")
DEPENDENCIES = {
    "core": (),
    "design": ("core",),
    "workspace": ("core",),
    "documents": ("core",),
    "integration": ("core", "design", "workspace"),
    "distribution": MODULES,
}


def artifact(layer):
    return "mark-one-kt" if layer == "distribution" else "marki-" + layer


def libraries(root, target):
    """Old releases have a single KLIB. A split build must provide all the feature artifacts."""
    def compiled(project, layer):
        return project / "build/classes/kotlin" / target / "main/klib" / artifact(layer)

    result = {"distribution": compiled(root, "distribution")}
    if (root / "modules").is_dir():
        for name in MODULES:
            result[name] = compiled(root / "modules" / name, name)
    return result


def manifest(path):
    text = (path / "default/manifest").read_text(encoding="utf-8").replace(r"\:", ":")
    return dict(line.split("=", 1) for line in text.splitlines() if "=" in line)


def verify_graph(artifacts, target):
    if set(artifacts) != set(DEPENDENCIES):
        raise ValueError("Missing MarkI modules. Compile the distribution first.")
    bridge = "marki-core-cinterop-" + ("macView" if target == "macosArm64" else "kitWindow")
    compiler = None
    for layer, path in artifacts.items():
        data = manifest(path)
        if data["unique_name"] != COORDINATE + artifact(layer) or data["native_targets"] != TARGETS[target]:
            raise ValueError(f"Unexpected KLIB identity for {path}")
        compiler = compiler or data["compiler_version"]
        if compiler != data["compiler_version"]:
            raise ValueError(f"Inconsistent compiler for {path}")
        # Kotlin/Native records transitive libraries, including Core's one native bridge.
        deps = {name for name in data.get("depends", "").split()
                if name != "stdlib" and not name.startswith("org.jetbrains.kotlin.native.platform.")}
        expected = {COORDINATE + artifact(dep) for dep in DEPENDENCIES[layer]} | {COORDINATE + bridge}
        if deps != expected:
            raise ValueError(f"{layer}: expected {sorted(expected)}, found {sorted(deps)}")
        print(f"{layer} -> {', '.join(DEPENDENCIES[layer]) or 'platform'}")
    return compiler, artifacts["core"].parents[1] / "cinterop" / bridge


def verify_publication(repository, version):
    """Check both the multiplatform entry and the resolved platform variants."""
    group = COORDINATE.rstrip(":")
    family = {artifact(layer) for layer in DEPENDENCIES}
    for name in sorted(family):
        for suffix in ("", *("-" + target.lower() for target in TARGETS)):
            module = name + suffix
            folder = repository / group.replace(".", "/") / module / version
            data = json.loads((folder / f"{module}-{version}.module").read_text(encoding="utf-8"))
            variants = [v for v in data["variants"] if v.get("files") and "ApiElements" in v["name"]]
            if not variants:
                raise ValueError(f"No published API for {module}")
            for variant in variants:
                pinned = {c["module"] for c in variant.get("dependencyConstraints", [])
                          if c["group"] == group and c["version"].get("strictly") == version}
                missing = family - {name} - pinned
                if missing:
                    raise ValueError(f"Missing strict MarkI versions in {module}: {sorted(missing)}")
    print(f"{len(family)} MarkI modules aligned at {version} for metadata and all native targets")


def compiler_path(version):
    home = Path(os.environ.get("KONAN_DATA_DIR", Path.home() / ".konan"))
    name = "konanc.bat" if os.name == "nt" else "konanc"
    candidates = list(home.glob(f"kotlin-native-*-{version}/bin/{name}"))
    return str(candidates[0]) if len(candidates) == 1 else name


def verify_compiler(root, target, compiler=None):
    artifacts = libraries(root, target)
    version, bridge = verify_graph(artifacts, target)
    compiler = compiler or compiler_path(version)
    native = TARGETS[target]
    with tempfile.TemporaryDirectory(prefix="verify-layers-", dir=root / "build") as temp:
        folder = Path(temp)

        def compile_case(name, layers, source, failures=(), opt_in=False):
            probe = folder / (name + ".kt")
            probe.write_text("package io.github.hshevin.marki\n" + source + "\n", encoding="utf-8")
            command = [compiler, "-target", native, "-produce", "library", "-o", str(folder / (name + ".klib")),
                       "-library", str(bridge)]
            for layer in layers:
                command += ["-library", str(artifacts[layer])]
            if opt_in:
                command += ["-opt-in=io.github.hshevin.marki.spi.FrameworkApi"]
            run = subprocess.run([*command, str(probe)], cwd=root, stdout=subprocess.PIPE,
                                 stderr=subprocess.STDOUT, encoding="utf-8", timeout=120)
            errors = [line for line in run.stdout.splitlines() if "error:" in line]
            # A missing toolchain, typo or unrelated compiler failure cannot pass a rejection test.
            if (bool(failures) != (run.returncode != 0) or len(errors) != len(failures)
                    or any(not re.search(pattern, line, re.I) for line, pattern in zip(errors, failures))):
                raise RuntimeError(f"{name} failed its compiler contract:\n{run.stdout}")
            print(name, "rejected as expected" if failures else "accepted")

        compile_case("CoreOnly", ["core"], "fun keep(view: Surface) = view.targets.size")
        compile_case("Distribution", artifacts, """
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.integration.workspaceStyle
fun keep(surface: Surface, theme: Theme, panel: Workspace, group: DocumentWindows<Int, Any>) =
    listOf(UiState(surface), theme.workspaceStyle(), panel.isOpen("x"), group.tabs(1))
""")
        compile_case("SamePackage", ["core"], """
fun fromCore(panel: Workspace, model: DocumentWindows<Int, Any>, theme: io.github.hshevin.marki.design.Theme) = Unit
""", [r"unresolved reference .Workspace", r"unresolved reference .DocumentWindows",
      r"unresolved reference .design"])
        compile_case("DesignIsolation", ["core", "design"], "fun invalid(panel: Workspace) = Unit",
                     [r"unresolved reference .Workspace"], opt_in=True)
        compile_case("WorkspaceIsolation", ["core", "workspace"], """
import io.github.hshevin.marki.design.Theme
fun invalid(theme: Theme) = Unit
""", [r"unresolved reference .design", r"unresolved reference .Theme"], opt_in=True)
        compile_case("HiddenInternals", artifacts, """
internal fun registry(surface: Surface) = surface.regions
internal fun borrowed(scene: Scene) = scene.canvas
internal fun node(ui: io.github.hshevin.marki.design.Ui) = ui.registry
""", [r"cannot access .*regions", r"cannot access .*canvas", r"cannot access .*registry"], opt_in=True)
        compile_case("UnmarkedConsumer", artifacts, """
import io.github.hshevin.marki.spi.inputValidity
fun invalid(surface: Surface) = surface.inputValidity.needsLayout
""", [r"internal MarkI module protocol", r"internal MarkI module protocol"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", choices=TARGETS)
    parser.add_argument("--konanc", help="Matching Kotlin/Native compiler")
    parser.add_argument("--repository", type=Path, help="Also check a local Maven publication")
    parser.add_argument("--version", default="0.1.0-SNAPSHOT")
    args = parser.parse_args()
    if args.repository is not None:
        verify_publication(args.repository, args.version)
    verify_compiler(ROOT, args.target, args.konanc)
