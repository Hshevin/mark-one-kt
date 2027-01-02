"""Run with python3 -B -m unittest discover -s tools/design from the repository root."""
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
import json
import re
import subprocess
import sys
import unittest

import audit
import catalog
import native


class CommandTest(unittest.TestCase):
    def setUp(self):
        (catalog.ROOT / "tmp").mkdir(exist_ok=True)

    def run_command(self, *args, code=0):
        result = subprocess.run([sys.executable, str(catalog.ROOT / "marki"), *args, "--json"],
                                capture_output=True, encoding="utf-8")
        self.assertEqual(code, result.returncode, result.stderr + result.stdout[:500])
        return json.loads(result.stdout)


class ToolsTest(CommandTest):
    def test_document_links_point_to_real_sources(self):
        guide = catalog.ROOT / "docs/design"
        for path in [catalog.ROOT / "AGENTS.md", *guide.rglob("*.md")]:
            for link in re.findall(r"\]\(([^)]+)\)", path.read_text(encoding="utf-8")):
                target = link.split("#", 1)[0]
                if target and "://" not in target:
                    self.assertTrue((path.parent / target).exists(), f"{path} -> {link}")

    def test_parameters_come_from_the_public_signature(self):
        entries = self.run_command("components")
        self.assertEqual(set(catalog.examples()) - {"Gallery", "ThemeEditor"}, {e["id"] for e in entries})
        button = self.run_command("docs", "button")
        params = {p["name"]: p for p in button["parameters"]}
        self.assertEqual("ButtonStyle.SECONDARY", params["style"]["default"])
        self.assertIsNone(params["action"]["default"])
        self.assertEqual("() -> Unit", params["action"]["type"])
        self.assertIn("button(", button["example"])
        self.assertFalse(self.run_command("docs", "Unknown", code=2)["ok"])
        self.assertFalse(self.run_command("inspect", "--scale", "large", code=2)["ok"])

    def test_data_signatures_and_row_arguments(self):
        for key in ("Table", "Tree"):
            item = self.run_command("docs", key)
            self.assertIn("fun <T : Any> Ui." + key.lower(), item["signature"])
            types = {p["name"]: p["type"] for p in item["parameters"]}
            self.assertEqual("DataModel<T>", types["model"])
            self.assertEqual("((T) -> Unit)?", types["onActivate"])
        for page, row in (("Table", "0"), ("Tree", "-3"), ("List", "2")):
            self.assertIn("--row", self.run_command("inspect", page, "--row", row, code=2)["error"])

    def test_broken_or_missing_docs_fail_before_rebuilding(self):
        entries = catalog.components()
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp, patch.object(catalog, "DOCS", Path(tmp)):
            catalog.generate(entries)
            self.assertFalse(list(catalog.stale(entries)))
            catalog.DOCS.joinpath("Button.md").write_text("old", encoding="utf-8")
            catalog.DOCS.joinpath("Switch.md").unlink()
            catalog.DOCS.joinpath("Gone.md").touch()
            errors = list(catalog.stale(entries))
            self.assertEqual({"Button", "Switch", "Gone"}, {e["id"] for e in errors})

    def test_optional_webview_uses_its_own_build_and_compiled_example(self):
        entries = self.run_command("components", "--optional")
        entry = self.run_command("docs", "webView")
        self.assertIn(entry, entries)
        self.assertEqual("marki-webview", entry["module"])
        self.assertEqual({"runWebWindow", "withWebViewSupport"}, set(entry["entryPoints"]))
        self.assertEqual("WebViewState", entry["parameters"][1]["type"])
        self.assertIn("allowedHosts", entry["types"]["WebViewState"])
        self.assertIn("incomingTypes", entry["types"]["TrustedScript"])
        self.assertTrue(entry["exampleSource"].startswith("webview/checks/"))
        self.assertNotIn("preview WebView", catalog.reference(entry))

    def test_style_check_distinguishes_source_from_strings_comments_and_custom_ink(self):
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            source = Path(tmp) / "Screen.kt"
            source.write_text('''// Rgba(0,0,0)
/* Outer /* TextStyle(10,12) */ */
val text = "Rgba(0, 1, 2)"
custom("plot", Size(height = theme.sizes.row)) { at ->
    fill(at, Rgba(20, 50, 80))
}
val color = Rgba(200, 0, 0)
val title = TextStyle(17.0, 24.0)
val brand = Rgba.fromHex("#abcdef")
val token = theme.palette.text
val named = Rgba(r = 1, g = 2, b = 3)
val customType = theme.type.label.copy(size = 11.0, lineHeight = 15.0)
''', encoding="utf-8")
            result = self.run_command("check", "--source-only", "--source", str(source), code=1)
            self.assertEqual(["7", "8", "9", "11", "12"],
                             [e["location"].rsplit(":", 1)[1] for e in result["issues"]])
            source.write_text("val color = theme.palette.text", encoding="utf-8")
            self.assertTrue(self.run_command("check", "--source-only", "--source", str(source))["ok"])


class JavaTest(unittest.TestCase):
    def choose(self, versions, current, found=""):
        search = subprocess.CompletedProcess([], 0 if found else 1, found + "\n", "")
        with patch.object(native, "java_version", versions.get), patch.object(native.sys, "platform", "darwin"), \
                patch.object(native.shutil, "which", lambda name: name), \
                patch.object(native.subprocess, "run", return_value=search):
            return native.java_home(current)

    def test_a_usable_jdk_is_kept(self):
        self.assertEqual("/jdk17", self.choose({"/jdk17": 17}, "/jdk17", "/jdk21"))
        self.assertIsNone(self.choose({None: 21}, None, "/jdk21"))

    def test_an_unsupported_or_missing_jdk_falls_back_to_21(self):
        self.assertEqual("/jdk21", self.choose({"/jdk25": 25, "/jdk21": 21}, "/jdk25", "/jdk21"))
        self.assertEqual("/jdk21", self.choose({"/jdk21": 21}, None, "/jdk21"))

    def test_the_error_names_the_version_and_the_remedy(self):
        with self.assertRaisesRegex(ValueError, "JDK 21，当前是 Java 25.*JAVA_HOME"):
            self.choose({"/jdk25": 25}, "/jdk25")


class NativeCliTest(CommandTest):
    @classmethod
    def setUpClass(cls):
        cls.binary = native.gallery()

    def test_scroll_area_only_excludes_fully_clipped_actions(self):
        frame = native.render(self.binary, "ScrollArea", width=720, height=620)
        self.assertFalse(audit.check_frame(frame))
        visible = {item["id"] for item in frame["accessibility"]}
        entries = [item for item in frame["layout"] if item["id"].startswith("group-")]
        self.assertTrue(any(item["id"] not in visible for item in entries))
        last = [item for item in entries if item["id"] in visible][-1]
        frame["accessibility"] = [item for item in frame["accessibility"] if item["id"] != last["id"]]
        self.assertEqual([("access.missing", last["id"])],
                         [(p["code"], p["id"]) for p in audit.check_frame(frame)])

    def test_regressions_are_real_native_frames_with_repair_locations(self):
        bad = native.render(self.binary, "Broken", theme="dark", width=360)
        problems = audit.check_frame(bad)
        self.assertTrue({"text.truncated", "layout.bounds", "access.overlap", "access.name", "text.contrast"}
                        <= {issue["code"] for issue in problems})
        for issue in problems:
            self.assertRegex(issue["location"], r"Snapshot\.kt:\d+$")
            self.assertTrue(issue["id"] and issue["message"])
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            path = Path(tmp) / "broken.json"
            path.write_text(json.dumps(bad), encoding="utf-8")
            result = self.run_command("check", "--snapshot", str(path), code=1)
            self.assertEqual(problems, result["issues"])

    def test_real_scale_sensitive_target_and_allowed_overlays(self):
        for scale, expected in ((1, ["scale.empty"]), (2, [])):
            issues = audit.check_frame(native.render(self.binary, "Subpixel", scale=scale))
            self.assertEqual(expected, [issue["code"] for issue in issues])
        for page, state in (("Intentional", "normal"), ("MenuButton", "menu"), ("Toolbar", "long")):
            frame = native.render(self.binary, page, width=360, height=480, state=state)
            self.assertFalse(audit.check_frame(frame), page)

    def test_active_dialog_retires_background_but_preserves_input_checks(self):
        frame = native.render(self.binary, "Dialog", width=360, height=480)
        self.assertFalse(audit.check_frame(frame))
        nodes = frame["accessibility"]
        self.assertTrue(any(n["role"] == "GROUP" and "DISMISS" in n["actions"] for n in nodes))
        self.assertFalse(any(n["id"] == "open" for n in nodes))
        entry = next(n for n in nodes if n["role"] == "FIELD")
        nodes.remove(entry)
        self.assertIn(("access.missing", entry["id"]), [(i["code"], i["id"]) for i in audit.check_frame(frame)])

    def test_the_end_of_each_large_example_is_real_and_counted(self):
        for page, count in (("Table", 100_000), ("Tree", 101_100)):
            with self.assertRaisesRegex(RuntimeError, "--row must be in"):
                native.render(self.binary, page, row=count + 1)
            frame = self.run_command("inspect", page, "--width", "340", "--height", "440",
                                     "--theme", "dark", "--scale", "1.25", "--row", str(count))
            self.assertFalse(audit.check_frame(frame))
            totals = frame["data"]
            self.assertEqual(count, totals["lastRow"])
            self.assertEqual(count, totals["totalRows"])
            self.assertLessEqual(totals["layoutRows"], 6)
            self.assertEqual(totals["rowReads"], totals["layoutRows"] + totals["neighbors"])
            self.assertEqual(totals["layoutCells"], totals["cellReads"])
            self.assertEqual(totals["layoutCells"], totals["labels"])
            totals["cellReads"] += 1
            totals["rowReads"] = count
            self.assertEqual({"data.cells", "data.rows"}, {e["code"] for e in audit.check_frame(frame)})

    def test_repeatable_pixels_and_effective_pressed_state(self):
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            def image(state):
                path = Path(tmp) / "file with spaces.png"
                frame = native.render(self.binary, "Button", state=state, theme="dark", width=640, height=480,
                                      scale=1.25, output=path)
                self.assertFalse(audit.check_frame(frame))
                png = path.read_bytes()
                self.assertEqual(800, int.from_bytes(png[16:20], "big"))
                self.assertEqual(600, int.from_bytes(png[20:24], "big"))
                return png
            normal = image("normal")
            self.assertEqual(normal, image("normal"))
            self.assertNotEqual(normal, image("pressed"))

    def guide_sections(self, page, *expected):
        """Group every Kotlin fence under its heading, independent of guide order."""
        source = (catalog.ROOT / "docs/design" / page).read_text(encoding="utf-8")
        sections = {}
        heading = None
        for match in re.finditer(r"^## ([^\n]+)$|^```kotlin[ \t]*\n(.*?)^```[ \t]*$", source, re.M | re.S):
            if match[1]:
                heading = match[1].strip()
            else:
                self.assertIsNotNone(heading, f"{page} 中的 Kotlin 示例需要章节标题")
                sections.setdefault(heading, []).append(match[2])
        self.assertEqual(len(re.findall(r"^```kotlin\b", source, re.M)), sum(map(len, sections.values())), page)
        self.assertEqual(set(expected), set(sections), f"{page} 的每个 Kotlin 示例章节都需要编译用例")
        return {title: "\n".join(parts) for title, parts in sections.items()}

    def test_guide_snippets_still_compile_with_the_public_artifact(self):
        quick = self.guide_sections("README.md", "在自己的窗口中使用")["在自己的窗口中使用"]
        recipes = self.guide_sections("recipes.md", "查找与重复全选", "设置页", "应用品牌和局部覆盖",
                                      "嵌入、自绘和键盘")
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            # Supply the enclosing state and application callbacks named by each section.
            source = Path(tmp) / "Guide.kt"
            source.write_text("package preview\n" + quick + "\n" + recipes["应用品牌和局部覆盖"] +
                              "\nfun Ui.settings(window: Window) {\nvar sync = true\nvar alerts = false\n" +
                              recipes["设置页"] + "\n}\n" +
                              "class Search(val window: Window, val ui: UiState, val query: TextField): SurfaceContent {\n"
                              "fun find(text: String, backwards: Boolean) {}\nfun cancelFind() {}\n" +
                              recipes["查找与重复全选"] +
                              "\n}\nfun embed(sidebar: Surface, isCurrentPage: () -> Boolean, "
                              "sidebarHasNativeFocus: () -> Boolean, focusDocument: () -> Unit) {\n" +
                              recipes["嵌入、自绘和键盘"] +
                              "\n}\nfun preview(): Ui.() -> Unit = { title(\"doc\", \"OK\") }\n",
                              encoding="utf-8")
            self.assertTrue(native.gallery(source).is_file())

    def test_data_guide_is_a_standalone_recipe(self):
        code = self.guide_sections("data.md", "从一个可运行的配方开始")["从一个可运行的配方开始"]
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            source = Path(tmp) / "Library.kt"
            source.write_text(code, encoding="utf-8")
            self.assertTrue(self.run_command("check", "--recipe", str(source))["ok"])

    def test_recipe_builds_only_the_named_file_and_points_back_to_it(self):
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            source = Path(tmp) / "My screen.kt"
            source.write_text("""package preview
import io.github.hshevin.marki.design.*
fun preview(): Ui.() -> Unit = {
    button("example.save", "Save changes", size = Size(width = 52.0)) {}
}
""", encoding="utf-8")
            (Path(tmp) / "Sibling.kt").write_text("invalid Kotlin", encoding="utf-8")
            result = self.run_command("check", "--recipe", str(source), "--width", "360", code=1)
            truncated = next(i for i in result["issues"] if i["code"] == "text.truncated")
            self.assertEqual("example.save", truncated["id"])
            self.assertTrue(truncated["location"].endswith("My screen.kt:4"))
            source.write_text(source.read_text(encoding="utf-8").replace(", size = Size(width = 52.0)", ""),
                              encoding="utf-8")
            self.assertTrue(self.run_command("check", "--recipe", str(source))["ok"])


if __name__ == "__main__":
    unittest.main()
