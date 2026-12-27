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


class NativeCliTest(CommandTest):
    @classmethod
    def setUpClass(cls):
        cls.binary = native.gallery()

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

    def test_guide_snippets_still_compile_with_the_public_artifact(self):
        def blocks(page):
            source = (catalog.ROOT / "docs/design" / page).read_text(encoding="utf-8")
            return re.findall(r"```kotlin\n(.*?)```", source, re.S)

        quick, = blocks("README.md")
        settings, theme = blocks("recipes.md")
        with TemporaryDirectory(dir=catalog.ROOT / "tmp") as tmp:
            # Supply the window and two state variables described immediately above the fragment.
            source = Path(tmp) / "Guide.kt"
            source.write_text("package preview\n" + quick + "\n" + theme +
                              "\nfun Ui.settings(window: Window) {\nvar sync = true\nvar alerts = false\n" +
                              settings + "\n}\nfun preview(): Ui.() -> Unit = { title(\"doc\", \"OK\") }\n",
                              encoding="utf-8")
            self.assertTrue(native.gallery(source).is_file())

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
