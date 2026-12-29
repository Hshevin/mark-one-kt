"""Run only native binaries from a recorded build. Preserve logs even on partial failure."""

import json
import math
import os
import re
import shutil
import sys
import tempfile

from support import BASE, TARGETS, capture, digest, directory, machine, native_target, now, query, read, write

FORMATS = ("BGRX", "BGRA_PREMULTIPLIED")
FRAMES = 96
MIN_SAMPLES = 5
BINS = ("test", "Consumer", "MarkIStarter", "Validation")


def artifact(folder, binaries=True):
    data = read(folder / "artifact.json")
    if data["target"] not in TARGETS or data["legacy_ref"] != BASE or not re.fullmatch("[a-f0-9]{40}", data["ref"]):
        raise ValueError(f"invalid build identity in {folder}")
    if digest(folder / "api.json") != data["api_sha256"]:
        raise ValueError(f"API snapshot changed in {folder}")
    if binaries:
        if not data["ok"] or data["api_only"]:
            raise ValueError(f"incomplete build: {folder}")
        ext = ".exe" if data["target"] == "mingwX64" else ".kexe"
        programs = BINS + ("Assembly",) if data.get("assembly") else BINS
        actual = {name + ext: digest(folder / (name + ext)) for name in programs}
        if data["binaries"] != actual:
            raise ValueError(f"binary manifest mismatch in {folder}")
    return data


def runtime(kind, label, target):
    host = machine()
    if not label.strip():
        raise ValueError("give this test machine a stable, non-sensitive label")
    if kind == "wine":
        wine = query("wine", "--version")
        if target != "mingwX64" or not wine:
            raise ValueError("Wine mode requires a runnable wine and mingwX64")
        host["wine"] = wine
    elif target != native_target():
        raise ValueError(f"cannot claim {target} execution on {native_target()}")
    if kind == "physical" and host["virtualization_hints"]:
        raise ValueError(f"physical run rejected: {host['virtualization_hints']}")
    return {"kind": kind, "machine": label, "host": host}


def parse_tests(text):
    passed = re.search(r"\[\s+PASSED\s+\]\s+(\d+) tests?\.", text)
    total = re.search(r"\[=+\]\s+(\d+) tests? from .*? ran\.", text)
    failed = sorted(set(re.findall(r"\[\s+FAILED\s+\]\s+([a-zA-Z_][\w.]+)", text)))
    return {"passed": int(passed[1]) if passed else 0, "ran": int(total[1]) if total else 0, "failed": failed}


def message(text, marker):
    lines = [s[len(marker):] for s in text.splitlines() if s.startswith(marker)]
    if len(lines) != 1:
        raise ValueError(f"expected one {marker.strip()} result")
    value = json.loads(lines[0])
    if not isinstance(value, dict):
        raise ValueError("malformed result")
    return value


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def positive(value):
    return type(value) in (float, int) and math.isfinite(value) and value > 0


def window_sample(data):
    require(all(data[k] == 1 for k in ("clicks", "keys", "closed", "cancels")) and
            data["commits"] == 0 and data["edits"] >= 1 and
            data["row"] == data["wheels"] == FRAMES + 12, "native interaction did not complete")
    require(all(positive(data[k]) for k in ("width", "height", "scale", "first_ns", "scroll_cpu_ns",
                                             "initial_peak_bytes", "peak_bytes")), "invalid window metrics")
    require(data["peak_bytes"] >= data["initial_peak_bytes"], "inconsistent peak")
    for name in ("latency_ns", "paint_ns", "interval_ns"):
        require(len(data[name]) == FRAMES and all(positive(x) for x in data[name]), f"invalid {name}")
    return data


def tile_cases(tiles):
    return [(path, fmt) for path in (("inputs", "rgba", "native") if tiles else ("inputs",)) for fmt in FORMATS]


def tile_sample(data, path, fmt, retained):
    require((data["path"], data["format"]) == (path, fmt) and data["side"] == 2048 and data["pitch"] == 8256,
            "incorrect tile fixture")
    require(data["caller_conversion_bytes_per_tile"] == (0 if path == "native" else 16777216), "copy accounting")
    require(data["imports"] == data["closed"] == (0 if path == "inputs" else 2), "tile lifetime")
    require(all(positive(data[k]) for k in ("peak_bytes", "end_rss_bytes", "post_gc_rss_bytes")),
            "missing memory reading")
    # The alpha fixture also checks transparent backing and the preserved overlay.
    minimum_checks = 20 if path == "inputs" else (38 if retained else 35)
    if path != "inputs" and fmt == "BGRA_PREMULTIPLIED":
        minimum_checks += 2 if retained else 1
    require(data["checks"] >= minimum_checks, "missing pixel checks")
    expected = {"produce": 1, "generate": 1}
    if path != "native":
        expected["to_rgba"] = 1
    if path == "rgba":
        expected["import_rgba"] = 1
    if path != "inputs":
        expected.update(first_draw=1, pan=24, zoom_out=24, zoom_in=24)
        if retained:
            expected.update(strip=8, full=8)
    compared = 16777216 if retained and path != "inputs" else 0
    require(data["compared_rgba_bytes"] == compared, "missing final RGBA comparison")
    require(set(data["phases"]) == set(expected), "missing or unknown tile phases")
    for key, count in expected.items():
        phase = data["phases"][key]
        require(phase["iterations"] == count and positive(phase["wall_ns"]) and
                type(phase["cpu_ns"]) is int and phase["cpu_ns"] >= 0 and
                positive(phase["rss_bytes"]) and 0 < phase["peak_bytes"] <= data["peak_bytes"], "invalid tile phase " + key)
    return data


class Run:
    def __init__(self, folder, info, output, environment, samples):
        self.build = folder.resolve()
        self.out = directory(output)
        self.ext = ".exe" if info["target"] == "mingwX64" else ".kexe"
        self.prefix = ["wine"] if environment["kind"] == "wine" else []
        self.cases = tile_cases(info["tiles"])
        shutil.copyfile(folder / "api.json", self.out / "api.json")
        self.data = {"invocation": sys.argv, "utc": now(), "build": info, "runtime": environment, "samples": samples,
                     "commands": {}, "errors": [], "window": [], "tiles": {}, "ok": False}

    def command(self, key, program, *args):
        log = self.out / (key + ".log")
        with tempfile.TemporaryDirectory(prefix="work-", dir=self.out) as work:
            env = dict(os.environ, TMPDIR=work, TMP=work, TEMP=work)
            result = capture([*self.prefix, self.build / (program + self.ext), *args], work, log, env)
        self.data["commands"][key] = result
        if result["exit"] != 0:
            self.data["errors"].append(f"{key} exit={result['exit']}")
        return log.read_text(encoding="utf-8", errors="replace")

    def save(self):
        write(self.out / "report.json", self.data)

    def check(self):
        tests = parse_tests(self.command("tests", "test"))
        self.data["tests"] = tests
        if not tests["ran"] or tests["passed"] != tests["ran"] or tests["failed"]:
            self.data["errors"].append("framework tests")
        if self.data["build"].get("assembly"):
            assembly = parse_tests(self.command("assembly", "Assembly"))
            self.data["assembly"] = assembly
            if not assembly["ran"] or assembly["passed"] != assembly["ran"] or assembly["failed"]:
                self.data["errors"].append("distribution tests")
        if "MarkI consumer opened, measured, painted and closed once" not in self.command("consumer", "Consumer"):
            self.data["errors"].append("legacy consumer")
        if "MarkI starter passed" not in self.command("starter", "MarkIStarter", "--smoke"):
            self.data["errors"].append("legacy starter")
        try:
            narrow = window_sample(message(self.command("narrow", "Validation", "--narrow"), "MARKI "))
            require(narrow["width"] <= 400, "narrow window was enlarged")
            self.data["narrow"] = narrow
        except (ValueError, KeyError, TypeError) as exc:
            self.data["errors"].append(f"narrow: {exc}")
        self.save()

    def sample(self, index):
        print(f"  {self.out.name} {index or 'warmup'}", flush=True)
        key = "window-" + str(index)
        try:
            result = window_sample(message(self.command(key, "Validation"), "MARKI "))
            if index:
                self.data["window"].append(result)
        except (ValueError, KeyError, TypeError) as exc:
            self.data["errors"].append(f"{key}: {exc}")
        if index:
            # Alternate import order between samples. Separate processes keep peaks independent.
            for path, fmt in self.cases[::1 if index % 2 else -1]:
                case = f"{path}.{fmt}"
                key = f"{case}-{index}"
                try:
                    result = tile_sample(message(self.command(key, "Validation", path, fmt), "TILE "),
                                         path, fmt, self.data["build"]["retained"])
                    self.data["tiles"].setdefault(case, []).append(result)
                except (ValueError, KeyError, TypeError) as exc:
                    self.data["errors"].append(f"{key}: {exc}")
        self.save()

    def finish(self):
        viewports = {(s["width"], s["height"], s["scale"]) for s in self.data["window"]}
        if len(viewports) != 1:
            self.data["errors"].append("missing or changing viewport")
        self.data["ok"] = not self.data["errors"]
        self.save()


def comparable_builds(a, b):
    for key in ("target", "legacy_ref", "compiler", "gradle", "java", "link",
                "probe_sha256", "consumer_tree", "starter_tree"):
        require(a[key] == b[key], "different " + key)


def measure(args):
    paths = ([args.baseline] if args.baseline else []) + [args.build]
    infos = [artifact(p) for p in paths]
    require(1 <= args.samples <= 100, "samples must be in 1..100")
    if args.baseline:
        comparable_builds(*infos)
        require(args.samples >= MIN_SAMPLES, f"paired comparisons require at least {MIN_SAMPLES} processes per arm")
    env = runtime(args.kind, args.machine, infos[0]["target"])
    out = directory(args.out)
    runs = [Run(p, i, out / name, env, args.samples) for p, i, name in
            zip(paths, infos, ["baseline", "candidate"] if args.baseline else ["candidate"])]
    for run in runs:
        run.check()
    for n in range(args.samples + 1):
        for run in runs[::1 if n % 2 else -1]:
            run.sample(n)
    for run in runs:
        run.finish()
    return runs
