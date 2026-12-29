"""Synthetic unit controls. Desktop acceptance always uses the compiled artifacts."""

import copy
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from api import abi_lines, compare_api, public_types, source_lines
from contracts import combine_snapshots
from layers import DEPENDENCIES, libraries, artifact as coordinate, verify_graph, verify_publication
from measure import artifact, message, parse_tests, runtime, tile_sample, window_sample
from results import compare_metrics, difference, matrix, metrics, p95, review, strip_vs_full, summarize
from support import BASE, TARGETS, digest, read, write

ABI = """// - Signature version: 2
abstract interface sample/Host { // sample/Host|null[0]
    abstract fun launch(kotlin/String = ...) // sample/Host.launch|launch(kotlin.String){}[0]
}
"""
METADATA = """library {
  library fragment {
    // package name: sample
    public abstract interface sample/Host : kotlin/Any {
      public abstract fun launch(title: kotlin/String /* = ... */): kotlin/Unit
      protected final fun custom(): kotlin/Unit
      private final fun hidden(): kotlin/Unit
    }
    internal final class sample/Hidden : kotlin/Any {
      public final fun hidden(): kotlin/Unit
    }
    public final class sample/Hidden.Child : kotlin/Any {
      public final fun hidden(): kotlin/Unit
    }
    package {
      public typealias Title = kotlin/String
    }
  }
}
"""


def example_api(abi=ABI, meta=METADATA):
    lines = abi_lines(abi)
    return {"abi": sorted(lines), "kotlin": sorted(source_lines(meta, public_types(lines))),
            "headers": ["host.h static inline void show(void)"]}


class ApiTest(unittest.TestCase):
    def test_metadata_is_qualified_and_reachable(self):
        api = example_api()
        self.assertTrue(compare_api(api, api)["ok"])
        self.assertFalse(any("hidden" in s.lower() for s in api["kotlin"]))
        self.assertTrue(any("Host protected" in s for s in api["kotlin"]))
        self.assertTrue(any("sample public typealias" in s for s in api["kotlin"]))

    def test_new_concrete_member_vs_new_abstract_contract(self):
        for modifier in ("abstract", "open"):
            new = example_api(ABI.replace("\n}", f"\n    {modifier} fun use() // sample/Host.use|use()[0]\n}}"),
                              METADATA.replace("      protected", f"      public {modifier} fun use(): kotlin/Unit\n      protected"))
            diff = compare_api(example_api(), new)
            self.assertEqual(modifier == "open", diff["ok"])
            self.assertEqual(1, len(diff["abi"]["added"]))

    def test_named_arguments_defaults_protected_and_aliases_are_not_abi_only(self):
        for changed in (METADATA.replace("title:", "caption:"), METADATA.replace(" /* = ... */", ""),
                        METADATA.replace("protected", "private"), METADATA.replace("typealias Title", "typealias Text")):
            diff = compare_api(example_api(), example_api(meta=changed))
            self.assertFalse(diff["ok"])
            self.assertTrue(diff["kotlin"]["removed_or_changed"])
            self.assertFalse(diff["abi"]["removed_or_changed"])

    def test_abstract_members_with_modifiers_are_still_required(self):
        for decl in ("public abstract operator fun get(index: kotlin/Int): kotlin/String",
                     "public abstract suspend fun fetch(): kotlin/Unit", "protected abstract val state: kotlin/Int"):
            new = example_api(meta=METADATA.replace("      protected", f"      {decl}\n      protected"))
            actual = compare_api(example_api(), new)["kotlin"]["risky_additions"]
            self.assertEqual(["sample/Host " + decl], actual)

    def test_public_setter_becoming_private_is_a_source_change(self):
        prop = ("      public open var title: kotlin/String\n"
                "        public get\n"
                "        public set(value: kotlin/String)\n")
        before = METADATA.replace("      protected", prop + "      protected")
        after = before.replace("public set(", "private set(")
        change = compare_api(example_api(meta=before), example_api(meta=after))
        self.assertFalse(change["ok"])
        self.assertEqual(["sample/Host public open var title: kotlin/String public set"],
                         change["kotlin"]["removed_or_changed"])

    def test_exhaustive_when_and_header_removals(self):
        for insert in ("// sealed subclass: sample/NewCase", "NEW_CASE,"):
            new = example_api(meta=METADATA.replace("      protected", f"      {insert}\n      protected"))
            self.assertFalse(compare_api(example_api(), new)["ok"])
        old = example_api()
        old["headers"].append("api.h static inline int count(void)")
        self.assertFalse(compare_api(old, example_api())["ok"])

    def test_reject_empty_or_unrecognized_dumps(self):
        for abi, meta in (("", METADATA), (ABI, ""), (ABI + "\nunsupported", METADATA)):
            with self.assertRaises(ValueError):
                example_api(abi, meta)


def window():
    return dict(width=768, height=512, scale=2, clicks=1, keys=1, edits=1, closed=1, cancels=1, commits=0,
                wheels=108, row=108, first_ns=100_000_000, initial_peak_bytes=1_000_000, peak_bytes=2_000_000,
                scroll_cpu_ns=10_000_000, latency_ns=[8_000_000] * 96, interval_ns=[9_000_000] * 96,
                paint_ns=[1_000_000] * 96)


def tile(path="inputs", retained=False):
    phases = dict(produce=1, generate=1)
    if path != "native":
        phases["to_rgba"] = 1
    if path == "rgba":
        phases["import_rgba"] = 1
    if path != "inputs":
        phases.update(first_draw=1, pan=24, zoom_out=24, zoom_in=24)
        if retained:
            phases.update(strip=8, full=8)
    count = 0 if path == "inputs" else 2
    return dict(path=path, format="BGRX", side=2048, pitch=8256, imports=count, closed=count,
                checks=20 if path == "inputs" else 40, compared_rgba_bytes=16777216 if retained else 0,
                caller_conversion_bytes_per_tile=0 if path == "native" else 16777216,
                peak_bytes=1_000_000, end_rss_bytes=900_000, post_gc_rss_bytes=800_000,
                phases={k: dict(wall_ns=100, cpu_ns=70, peak_bytes=1_000_000, rss_bytes=900_000, iterations=n)
                        for k, n in phases.items()})


def fixture():
    data = {"samples": 5, "window": [window() for _ in range(5)], "build": {"tiles": False, "retained": False},
            "tiles": {}, "narrow": dict(window(), width=360), "tests": dict(ran=1, passed=1, failed=[]),
            "ok": True, "errors": [], "commands": {}}
    keys = ["consumer", "starter", "tests", "narrow", "window-0"]
    for fmt in ("BGRX", "BGRA_PREMULTIPLIED"):
        data["tiles"]["inputs." + fmt] = [dict(tile(), format=fmt) for _ in range(5)]
    for i in range(1, 6):
        keys.extend((f"window-{i}", f"inputs.BGRX-{i}", f"inputs.BGRA_PREMULTIPLIED-{i}"))
    data["commands"] = {key: {"exit": 0} for key in keys}
    return data


class LayerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_old_and_split_builds_check_targets_and_reject_unexpected_dependencies(self):
        self.assertEqual(["distribution"], list(libraries(self.root, "macosArm64")))
        (self.root / "modules").mkdir()
        libs = libraries(self.root, "macosArm64")
        self.assertEqual(6, len(libs))
        for layer, path in libs.items():
            base = path / "default"
            base.mkdir(parents=True)
            names = ["marki-core-cinterop-macView", *(coordinate(dep) for dep in DEPENDENCIES[layer])]
            deps = " ".join("io.github.hshevin:" + n for n in names)
            (base / "manifest").write_text(
                f"unique_name=io.github.hshevin:{coordinate(layer)}\nnative_targets=macos_arm64\n"
                f"compiler_version=2.2.21\ndepends=stdlib {deps}\n")
        with patch("builtins.print"):
            self.assertEqual("2.2.21", verify_graph(libs, "macosArm64")[0])
            with self.assertRaises(ValueError):
                verify_graph(libs, "linuxX64")
            source = libs["design"] / "default/manifest"
            source.write_text(source.read_text().rstrip() + " io.github.hshevin:marki-workspace")
            with self.assertRaisesRegex(ValueError, "design: expected"):
                verify_graph(libs, "macosArm64")

    def test_publication_requires_strict_constraints_on_each_native_variant(self):
        family = [coordinate(dep) for dep in DEPENDENCIES]
        for name in family:
            pins = [{"group": "io.github.hshevin", "module": other, "version": {"strictly": "1"}}
                    for other in family if other != name]
            api = {"name": "releaseApiElements", "files": [{}], "dependencyConstraints": pins}
            for suffix in ("", *("-" + target.lower() for target in TARGETS)):
                module = name + suffix
                path = self.root / "io/github/hshevin" / module / "1" / f"{module}-1.module"
                path.parent.mkdir(parents=True)
                write(path, {"variants": [api]})
        with patch("builtins.print"):
            verify_publication(self.root, "1")
        module = "marki-design-linuxx64"
        path = self.root / "io/github/hshevin" / module / "1" / f"{module}-1.module"
        data = read(path)
        for pin in data["variants"][0]["dependencyConstraints"]:
            if pin["module"] == "marki-core":
                pin["version"] = {"requires": "1"}
        write(path, data)
        with self.assertRaisesRegex(ValueError, f"{module}.*marki-core"):
            verify_publication(self.root, "1")

    def test_api_is_combined_even_when_only_a_feature_owns_public_types(self):
        root, core = self.root / "umbrella", self.root / "core"
        root.mkdir()
        core.mkdir()

        def dump(command, path, *flags):
            if command == "dump-abi":
                return "// Rendering settings:\n" + ("// - Signature version: 2\n" if path == root else ABI)
            return "library {\n}" if path == root else METADATA

        self.assertEqual(combine_snapshots([core], self.root, dump),
                         combine_snapshots([root, core], self.root, dump))
        self.assertIsNone(combine_snapshots([root, core], self.root, lambda *args: None))
        with self.assertRaises(ValueError):
            combine_snapshots([root, self.root / "missing"], self.root, dump)

    def test_a_split_report_requires_a_complete_distribution_run(self):
        report = fixture()
        report["build"].update(ref="2" * 40, assembly=True)
        self.assertIn("distribution tests", summarize(report)["errors"])
        report["commands"]["assembly"] = {"exit": 0}
        report["assembly"] = dict(ran=2, passed=2, failed=[])
        self.assertTrue(summarize(report)["ok"])
        report["assembly"]["passed"] = 1
        self.assertFalse(summarize(report)["ok"])


class RegressionTest(unittest.TestCase):
    def test_gtest_requires_summary_and_names_failures_once(self):
        summary = parse_tests("[  FAILED  ] a.b (1 ms)\n[==========] 2 tests from 1 test case ran.\n"
                              "[  PASSED  ] 1 test.\n[  FAILED  ] 1 test, listed below:\n[  FAILED  ] a.b\n")
        self.assertEqual({"passed": 1, "ran": 2, "failed": ["a.b"]}, summary)
        self.assertEqual(0, parse_tests("[  PASSED  ] 1 test.")["ran"])

    def test_incomplete_measurements_and_bad_interaction_fail(self):
        for value in (dict(window(), first_ns=float("nan")), dict(window(), row=107),
                      dict(window(), cancels=0), dict(window(), commits=1), dict(window(), latency_ns=[1])):
            with self.assertRaises(ValueError):
                window_sample(value)
        for text in ("no samples", "MARKI {}\nMARKI {}"):
            with self.assertRaises(ValueError):
                message(text, "MARKI ")

    def test_no_readback_or_unclosed_tile_fails(self):
        data = tile("native", True)
        tile_sample(data, "native", "BGRX", True)
        for value in (dict(data, closed=1), dict(data, compared_rgba_bytes=0), dict(data, pitch=8192), dict(data, checks=37),
                      dict(data, caller_conversion_bytes_per_tile=16777216)):
            with self.assertRaises(ValueError):
                tile_sample(value, "native", "BGRX", True)
        alpha = dict(data, format="BGRA_PREMULTIPLIED", checks=39)
        with self.assertRaisesRegex(ValueError, "pixel checks"):
            tile_sample(alpha, "native", "BGRA_PREMULTIPLIED", True)

    def test_percentile_floor_and_repeatability(self):
        self.assertEqual(92, p95(list(range(1, 97))))
        self.assertFalse(difference("wheel_p95_ms", 1, 2.99)["regression"])
        self.assertFalse(difference("first_ms", 200, 250)["regression"])
        self.assertTrue(difference("first_ms", 200, 250.01)["regression"])
        self.assertTrue(difference("native.BGRX.pan.wall_ms", 1, 3)["regression"])
        base = fixture()
        current = copy.deepcopy(base)
        current["window"][0]["first_ns"] *= 4
        self.assertFalse(compare_metrics(metrics(base), metrics(current))["regressions"])
        for row in current["window"]:
            row["first_ns"] *= 2
        self.assertEqual(["first_ms"], compare_metrics(metrics(base), metrics(current))["regressions"])

    def test_new_rendering_uses_a_new_baseline_then_detects_a_peak_growth(self):
        original = metrics(fixture())
        report = fixture()
        report["build"].update(tiles=True, retained=True)
        for fmt in ("BGRX", "BGRA_PREMULTIPLIED"):
            for path in ("native", "rgba"):
                report["tiles"][f"{path}.{fmt}"] = [dict(tile(path, True), format=fmt) for _ in range(5)]
        first = metrics(report)
        comparison = compare_metrics(original, first)
        self.assertIn("native.BGRX.pan.wall_ms", comparison["new_baselines"])
        self.assertFalse(comparison["regressions"])
        self.assertEqual(0, strip_vs_full(first["metrics"])["native.BGRX.wall_ms"]["delta"])
        for s in report["tiles"]["native.BGRX"]:
            s["phases"]["full"]["peak_bytes"] = s["peak_bytes"] = 20 * 2**20
        self.assertEqual(["native.BGRX.repaint_peak_mib"], compare_metrics(first, metrics(report))["regressions"])

    def test_changed_scale_or_missing_input_is_not_comparable(self):
        before, after = fixture(), fixture()
        for row in after["window"]:
            row["scale"] = 1
        with self.assertRaises(ValueError):
            compare_metrics(metrics(before), metrics(after))
        before["tiles"]["inputs.BGRX"].pop()
        with self.assertRaises(ValueError):
            metrics(before)


class EvidenceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.ref = "c" * 40

    def pair(self, target, kind="physical", fail=False):
        root = self.root / (target + "-" + kind)
        system, arch = {"macosArm64": ("Darwin", "arm64"), "linuxX64": ("Linux", "x86_64"),
                        "mingwX64": ("Windows", "AMD64")}[target]
        for name in ("baseline", "candidate"):
            out = root / name
            out.mkdir(parents=True)
            write(out / "api.json", example_api())
            run = fixture()
            run["build"].update(legacy_ref=BASE, ref=BASE if name == "baseline" else self.ref,
                                target=target, compiler="2.2.21", probe_sha256="probe", consumer_tree="c", starter_tree="s",
                                ok=True, api_only=False, api_sha256=digest(out / "api.json"), java="21", gradle="8.13",
                                link="native")
            run["runtime"] = {"kind": kind, "machine": "fixture",
                              "host": dict(system=system, arch=arch, virtualization_hints=[])}
            if fail and name == "candidate":
                run["commands"]["consumer"]["exit"] = 1
            write(out / "report.json", run)
        return root

    def test_matrix_requires_three_matching_physical_pairs(self):
        mac = self.pair("macosArm64")
        other = (self.pair("mingwX64", "wine"), self.pair("linuxX64", "vm"))
        incomplete = matrix([mac, *other], self.ref)
        self.assertEqual(["linuxX64", "mingwX64"], incomplete["missing"])
        self.assertFalse(incomplete["ok"])
        self.assertTrue(matrix([mac, self.pair("linuxX64"), self.pair("mingwX64"), *other], self.ref)["ok"])
        with self.assertRaises(ValueError):
            matrix([mac], "a" * 40)

    def test_exit_codes_environment_and_integrity(self):
        pair = self.pair("macosArm64", fail=True)
        before, after = pair / "baseline", pair / "candidate"
        self.assertFalse(review(after, before)["ok"])
        run = read(after / "report.json")
        run["runtime"]["machine"] = "second"
        write(after / "report.json", run)
        with self.assertRaisesRegex(ValueError, "machine"):
            review(after, before)
        write(after / "artifact.json", run["build"])
        write(after / "api.json", {})
        with self.assertRaisesRegex(ValueError, "changed"):
            artifact(after, binaries=False)

    def test_old_failures_are_visible_and_never_waived(self):
        pair = self.pair("mingwX64", "wine")
        for name in ("baseline", "candidate"):
            path = pair / name / "report.json"
            run = read(path)
            run["tests"] = dict(ran=2, passed=1, failed=["uia.failure"])
            run["commands"]["tests"]["exit"] = 1
            write(path, run)
        result = review(pair / "candidate", pair / "baseline")
        self.assertEqual(["uia.failure"], result["tests"]["persisting"])
        self.assertFalse(result["tests"]["new_failures"])
        self.assertFalse(result["ok"])

    def test_missing_command_different_probe_and_missing_physical_evidence(self):
        pair = self.pair("linuxX64")
        path = pair / "candidate/report.json"
        report = read(path)
        report["commands"].pop("starter")
        write(path, report)
        self.assertFalse(review(pair / "candidate", pair / "baseline")["ok"])
        report["build"]["probe_sha256"] = "changed"
        write(path, report)
        with self.assertRaisesRegex(ValueError, "probe_sha256"):
            matrix([pair], self.ref)

    @patch("measure.native_target", return_value="linuxX64")
    @patch("measure.machine", return_value={"virtualization_hints": ["Rosetta"]})
    def test_no_physical_attestation_for_cross_or_vm(self, *_):
        for target in TARGETS:
            with self.assertRaises(ValueError):
                runtime("physical", "test", target)
