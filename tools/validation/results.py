"""Recompute gates from process samples. Cross-linking alone never counts as a run."""

from math import ceil
from statistics import median

from api import compare_api
from measure import FRAMES, MIN_SAMPLES, comparable_builds, require, tile_cases, tile_sample, window_sample
from support import BASE, TARGETS, digest, read

# Allowed increase is max(fraction * baseline, absolute noise floor). Units match the names.
LIMITS = {"first_ms": (.25, 20), "wheel_p95_ms": (.20, 2), "interval_p95_ms": (.20, 2),
          "paint_p95_ms": (.30, .5), "scroll_cpu_ms_per_frame": (.25, .25), "peak_mib": (.15, 8)}
TILE_LIMITS = {"generate": (.25, 4), "pan": (.25, .5), "zoom_out": (.25, .5), "zoom_in": (.25, .5),
               "strip": (.25, .5), "full": (.25, 1)}


def p95(values):
    return sorted(values)[ceil(len(values) * .95) - 1]


def aggregate(values):
    mid = median(values)
    return {"median": mid, "mad": median(abs(x - mid) for x in values), "values": values}


def metrics(report):
    count = report["samples"]
    rows = [window_sample(s) for s in report["window"]]
    require(count == len(rows) and count > 0, "incomplete window samples")
    viewports = {(r["width"], r["height"], r["scale"]) for r in rows}
    require(len(viewports) == 1, "changing viewport")
    measures = {
        "first_ms": [s["first_ns"] / 1e6 for s in rows],
        "wheel_p50_ms": [median(s["latency_ns"]) / 1e6 for s in rows],
        "wheel_p95_ms": [p95(s["latency_ns"]) / 1e6 for s in rows],
        "interval_p95_ms": [p95(s["interval_ns"]) / 1e6 for s in rows],
        "paint_p95_ms": [p95(s["paint_ns"]) / 1e6 for s in rows],
        "scroll_cpu_ms_per_frame": [s["scroll_cpu_ns"] / (1e6 * FRAMES) for s in rows],
        "paint_callbacks_per_second": [FRAMES * 1e9 / sum(s["interval_ns"]) for s in rows],
        "initial_peak_mib": [s["initial_peak_bytes"] / 2**20 for s in rows],
        "peak_mib": [s["peak_bytes"] / 2**20 for s in rows],
    }
    for path, fmt in tile_cases(report["build"]["tiles"]):
        case = f"{path}.{fmt}"
        tiles = [tile_sample(s, path, fmt, report["build"]["retained"]) for s in report["tiles"].get(case, [])]
        require(len(tiles) == count, "incomplete tile samples: " + case)
        for label in ("peak", "end_rss", "post_gc_rss"):
            measures[f"{case}.{label}_mib"] = [s[label + "_bytes"] / 2**20 for s in tiles]
        if path != "inputs":
            measures[case + ".display_peak_mib"] = [s["phases"]["zoom_in"]["peak_bytes"] / 2**20 for s in tiles]
            if report["build"]["retained"]:
                measures[case + ".repaint_peak_mib"] = [s["phases"]["full"]["peak_bytes"] / 2**20 for s in tiles]
        for key in tiles[0]["phases"]:
            phases = [s["phases"][key] for s in tiles]
            measures[f"{case}.{key}.rss_mib"] = [s["rss_bytes"] / 2**20 for s in phases]
            for clock in ("wall", "cpu"):
                measures[f"{case}.{key}.{clock}_ms"] = [
                    s[clock + "_ns"] / (1e6 * s["iterations"]) for s in phases]
    return {"viewport": list(viewports.pop()), "metrics": {k: aggregate(v) for k, v in measures.items()}}


def limit_for(key):
    if "." not in key:
        return LIMITS.get(key)
    if key.startswith("inputs."):
        return None  # producer-only controls, not MarkI rendering
    if key.endswith((".display_peak_mib", ".repaint_peak_mib")):
        return LIMITS["peak_mib"]
    if key.endswith(".wall_ms"):
        return TILE_LIMITS.get(key.split(".")[2])
    return None


def difference(key, old, new):
    limit = limit_for(key)
    allowed = max(old * limit[0], limit[1]) if limit else None
    return {"before": old, "after": new, "delta": new - old, "percent": (new / old - 1) * 100 if old else None,
            "allowed_increase": allowed, "regression": allowed is not None and new > old + allowed}


def compare_metrics(old, new):
    require(old["viewport"] == new["viewport"], "different window size or scale")
    a, b = old["metrics"], new["metrics"]
    changes = {k: difference(k, v["median"], b[k]["median"]) for k, v in a.items() if k in b}
    return {"changes": changes, "missing_metrics": sorted(set(a) - set(b)), "new_baselines": {k: b[k]["median"] for k in sorted(set(b) - set(a))},
            "regressions": [k for k, v in changes.items() if v["regression"]]}


def relative_paths(values):
    """A same-revision comparison between two import paths, not a regression verdict."""
    result = {}
    for key in sorted(values):
        if key.startswith("native."):
            old = values[key.replace("native.", "rgba.", 1)]["median"]
            new = values[key]["median"]
            result[key[7:]] = {"rgba": old, "native": new, "delta": new - old,
                               "percent": (new / old - 1) * 100 if old else None}
    return result


def strip_vs_full(values):
    result = {}
    for key in sorted(values):
        if key.endswith((".strip.wall_ms", ".strip.cpu_ms")):
            full = values[key.replace(".strip.", ".full.")]["median"]
            strip = values[key]["median"]
            result[key.replace(".strip.", ".")] = {"full": full, "strip": strip, "delta": strip - full,
                                                    "percent": (strip / full - 1) * 100 if full else None}
    return result


def load_run(folder):
    run = read(folder / "report.json")
    info = run["build"]
    require(info["legacy_ref"] == BASE and info["ok"] and not info["api_only"], "invalid build")
    require(digest(folder / "api.json") == info["api_sha256"], "modified API snapshot")
    return run


def summarize(report):
    tests = report["tests"]
    errors = list(report["errors"])
    commands = report["commands"]
    required = {"consumer", "starter", "tests", "window-0", "narrow"}
    if report["build"].get("assembly"):
        required.add("assembly")
        assembly = report.get("assembly", {})
        if not assembly.get("ran") or assembly.get("passed") != assembly["ran"] or assembly.get("failed"):
            errors.append("distribution tests")
    for index in range(1, report["samples"] + 1):
        required.add(f"window-{index}")
        required.update(f"{path}.{fmt}-{index}" for path, fmt in tile_cases(report["build"]["tiles"]))
    if set(commands) != required:
        errors.append("incomplete commands")
    for command, record in commands.items():
        if record["exit"] != 0:
            errors.append(f"{command} exit={record['exit']}")
    if not tests["ran"] or tests["passed"] != tests["ran"] or tests["failed"]:
        errors.append("framework tests")
    errors = list(dict.fromkeys(errors))
    result = {"ref": report["build"]["ref"], "samples": report["samples"], "tests": tests, "errors": errors}
    if report["build"].get("assembly"):
        result["assembly"] = assembly
    try:
        narrow = window_sample(report["narrow"])
        require(narrow["width"] <= 400, "narrow viewport missing")
        result["narrow"] = [narrow["width"], narrow["height"], narrow["scale"]]
        result.update(metrics(report))
        result["native_vs_rgba"] = relative_paths(result["metrics"])
        result["strip_vs_full"] = strip_vs_full(result["metrics"])
        result["fixture"] = {case: {k: samples[0][k] for k in (
            "side", "pitch", "caller_conversion_bytes_per_tile", "compared_rgba_bytes", "checks", "imports", "closed"
        )} for case, samples in report["tiles"].items()}
    except (KeyError, TypeError, ValueError) as exc:
        errors.append(f"invalid samples: {exc}")
    result["ok"] = report["ok"] and not errors
    return result


def review(candidate, baseline=None):
    new = load_run(candidate)
    info = new["build"]
    result = {"target": info["target"], "runtime": new["runtime"], "candidate": summarize(new),
              "link": info["link"], "probe_sha256": info["probe_sha256"],
              "policy": {"minimum_samples": MIN_SAMPLES, "window": LIMITS, "tiles": TILE_LIMITS,
                         "rule": "candidate median > baseline median + max(baseline median * fraction, floor)"}}
    result["ok"] = result["candidate"]["ok"]
    if baseline:
        old = load_run(baseline)
        comparable_builds(old["build"], info)
        require(old["runtime"] == new["runtime"], "different machine, OS, display or environment")
        require(old["samples"] == new["samples"] and old["samples"] >= MIN_SAMPLES, "sample count mismatch")
        result["baseline"] = summarize(old)
        result["api"] = compare_api(read(baseline / "api.json"), read(candidate / "api.json"))
        before = set(old["tests"]["failed"])
        after = set(new["tests"]["failed"])
        result["tests"] = {"new_failures": sorted(after - before), "persisting": sorted(after & before),
                           "resolved": sorted(before - after)}
        result["ok"] &= result["baseline"]["ok"] and result["api"]["ok"]
        if "metrics" in result["baseline"] and "metrics" in result["candidate"]:
            result["performance"] = compare_metrics(result["baseline"], result["candidate"])
            result["ok"] &= not (result["performance"]["regressions"] or result["performance"]["missing_metrics"])
    return result


def matrix(pairs, ref):
    hardware = {}
    other = []
    probes = set()
    for folder in pairs:
        result = review(folder / "candidate", folder / "baseline")
        require(result["baseline"]["ref"] == BASE and result["candidate"]["ref"] == ref,
                f"wrong baseline or revision in {folder}")
        target, runtime = result["target"], result["runtime"]
        entry = {"target": target, "runtime": runtime, "link": result["link"], "folder": str(folder),
                 "ok": result["ok"], "samples": result["candidate"]["samples"],
                 "probe_sha256": result["probe_sha256"], "tests": result["tests"]}
        for name in ("baseline", "candidate"):
            side = result[name]
            entry[name] = {k: side[k] for k in ("tests", "errors")}
            entry[name]["window"] = {k: v["median"] for k, v in side.get("metrics", {}).items() if "." not in k}
        entry["api"] = {k: {f: len(result["api"][k][f]) for f in ("added", "removed_or_changed", "risky_additions")}
                        for k in ("abi", "kotlin", "headers")}
        if "performance" in result:
            entry["regressions"] = result["performance"]["regressions"]
            entry["missing_metrics"] = result["performance"]["missing_metrics"]
        if runtime["kind"] != "physical":
            other.append(entry)
            continue
        host = runtime["host"]
        expected = {"linuxX64": ("Linux", "x86_64"), "macosArm64": ("Darwin", "arm64"),
                    "mingwX64": ("Windows", "amd64")}[target]
        arch = host["arch"].lower()
        if target == "mingwX64" and arch == "x86_64":
            arch = "amd64"
        require(not host["virtualization_hints"] and (host["system"], arch) == expected,
                f"invalid physical evidence in {folder}")
        require(target not in hardware, "duplicate physical target " + target)
        probes.add(result["probe_sha256"])
        hardware[target] = entry
    require(len(probes) <= 1, "different probe sources")
    missing = sorted(set(TARGETS) - set(hardware))
    return {"baseline": BASE, "candidate": ref, "physical": hardware, "other": other, "missing": missing,
            "ok": not missing and all(entry["ok"] for entry in hardware.values())}
