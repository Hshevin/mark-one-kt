"""Checks against the public reader recipe, without a native window."""
import re
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from catalog import ROOT
import audit
import native


class ReaderTest(unittest.TestCase):
    def test_migration_examples_compile(self):
        guide = (ROOT / "docs/design/migration.md").read_text(encoding="utf-8")
        examples = re.findall(r"^```kotlin\n(.*?)^```", guide, re.M | re.S)
        self.assertGreaterEqual(len(examples), 2)
        imports = {}
        body = []
        for example in examples:
            for line in example.splitlines():
                if line.startswith("import "):
                    imports[line] = None
                else:
                    body.append(line)
        with TemporaryDirectory(dir=ROOT / "tmp") as tmp:
            source = Path(tmp) / "Migration.kt"
            lines = ["package preview", *imports, *body, 'fun preview(): Ui.() -> Unit = { title("ok", "OK") }']
            source.write_text("\n".join(lines), encoding="utf-8")
            self.assertTrue(native.gallery(source).is_file())

    def test_scroll_gutters_balance_at_the_divider(self):
        binary = native.gallery(ROOT / "checks/design/src/commonMain/kotlin/preview/Reader.kt")
        for w, h, axis in [(900, 480, 0), (360, 640, 1)]:
            frame = native.render(binary, "Local", width=w, height=h)
            self.assertFalse(audit.check_frame(frame))
            boxes = {item["id"]: item["bounds"] for item in frame["layout"]}
            first = boxes["compare/first/page"]
            second = boxes["compare/second/page"]
            divider = boxes["compare/divider"]
            before = divider[axis] - first[axis] - first[axis + 2]
            after = second[axis] - divider[axis] - divider[axis + 2]
            self.assertAlmostEqual(before, after)
