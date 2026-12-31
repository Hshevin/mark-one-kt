"""Checks against the public reader recipe, without a native window."""
import unittest

from catalog import ROOT
import native


class ReaderTest(unittest.TestCase):
    def test_scroll_gutters_balance_at_the_divider(self):
        binary = native.gallery(ROOT / "checks/design/src/commonMain/kotlin/preview/Reader.kt")
        for w, h, axis in [(900, 480, 0), (360, 640, 1)]:
            frame = native.render(binary, "Local", width=w, height=h)
            boxes = {item["id"]: item["bounds"] for item in frame["layout"]}
            first = boxes["compare/first/page"]
            second = boxes["compare/second/page"]
            divider = boxes["compare/divider"]
            before = divider[axis] - first[axis] - first[axis + 2]
            after = second[axis] - divider[axis] - divider[axis + 2]
            self.assertAlmostEqual(before, after)
