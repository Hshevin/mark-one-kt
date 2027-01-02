"""Checks over observed native frames, plus narrow source rules for design declarations."""
from functools import lru_cache
from itertools import combinations
import math
import re

from catalog import GALLERY, STARTER, closing, code_only, location, relative


RECIPES = tuple(sorted(GALLERY.glob("*Recipe*.kt")))
CHECK_SOURCES = (GALLERY / "Gallery.kt", GALLERY / "Pages.kt", *RECIPES, STARTER)
FIXTURES = ("Broken", "Intentional", "Subpixel")
ACTIONABLE = {"BUTTON", "FIELD", "ITEM", "MENU_ITEM", "CHECK_BOX", "SCROLL_BAR", "SPLITTER"}
NAMED = ACTIONABLE | {"LIST", "MENU", "DRAG_HANDLE"}
INTERACTIVE = {"Button", "IconButton", "MenuButton", "SearchField", "TextField", "TextArea", "List", "Switch", "Table", "Tree"}
EPS = 0.001


def style_issues(path):
    """Inspect application declarations only. Custom Scene code has its own coordinate and color model."""
    text = path.read_text(encoding="utf-8")
    mask = code_only(text)
    allowed = []
    for item in re.finditer(r"\bcustom\s*\(", mask):
        try:
            end = closing(mask, item.end() - 1) + 1
            brace = re.match(r"\s*\{", mask[end:])
            if brace:
                start = end + brace.end() - 1
                allowed.append((start, closing(mask, start, "{", "}")))
        except ValueError:
            # A compiler error must not silently exempt the rest of the file.
            continue
    pattern = re.compile(
        r"\b(?:Rgba(?:\.from(?:Hex|Argb|List))?|TextStyle|IconStyle|Shape|Spacing|Sizes|Motion)"
        r"\s*\(\s*(?=(?:\w+\s*=\s*)?[+-]?(?:\d|\.\d))"
        r"|\bRgba\.fromHex\s*\("
        r"|\b(?:fontSize|lineHeight|corner|radius|stroke|border|hoverMs|toggleMs|padding|gap|size)\s*=\s*[\d.]"
        r"|\b(?:color|background|foreground|accent|ink)\s*=\s*0x[0-9a-fA-F]+"
        r"|\b(?:label|fixed)\s*\([^()\n]*?,\s*[^,\n]+,\s*(?:size\s*=\s*)?[\d.]"
    )
    reported = set()
    for match in pattern.finditer(mask):
        if any(a < match.start() < b for a, b in allowed):
            continue
        if "fromHex" in match[0] and not re.match(r'\s*["\x27]', text[match.end():]):
            continue
        line = text.count("\n", 0, match.start()) + 1
        if line in reported:
            continue
        reported.add(line)
        yield {"code": "style.literal", "id": "source", "location": f"{relative(path)}:{line}",
               "message": "将硬编码颜色、排版或尺寸移到主题，声明里使用 theme 的语义值"}


def source_issues(paths):
    for path in paths:
        if not path.exists() or (path.is_file() and path.suffix != ".kt"):
            raise ValueError(f"需要 Kotlin 文件或目录，无法读取 {path}")
        files = [path] if path.is_file() else sorted(path.rglob("*.kt"))
        for source in files:
            if not any(part in {"build", ".gradle", ".git", ".kotlin"} for part in source.relative_to(path.parent).parts):
                yield from style_issues(source)


@lru_cache(maxsize=None)
def source_at(key, page):
    stories = (*RECIPES, GALLERY / "Pages.kt")
    for path in (GALLERY / "Snapshot.kt", *stories, GALLERY / "Gallery.kt", GALLERY / "Model.kt"):
        source = path.read_text(encoding="utf-8")
        # Prefer the story itself when short ids such as 'save' are reused between examples.
        start = source.find("fun Ui.example" + page + "(")
        token = '"' + key + '"'
        offset = source.find(token, max(0, start))
        if offset == -1:
            offset = source.find(token)
        if offset >= 0:
            return location(path, source, offset)
    for path in stories:
        source = path.read_text(encoding="utf-8")
        offset = source.find("fun Ui.example" + page + "(")
        if offset >= 0:
            return location(path, source, offset)
    return relative(GALLERY / "Snapshot.kt")


def within(box, outer):
    x, y, w, h = box
    a, b, c, d = outer
    return x >= a - EPS and y >= b - EPS and x + w <= a + c + EPS and y + h <= b + d + EPS


def intersects(one, other):
    x, y, w, h = one
    a, b, c, d = other
    return min(x + w, a + c) - max(x, a) > EPS and min(y + h, b + d) - max(y, b) > EPS


def check_frame(frame, recipe=None):
    page, scale = frame["page"], frame["scale"]
    viewport = [0, 0, frame["width"], frame["height"]]
    issues = []
    seen = set()
    boxes = {}
    siblings = {}
    overlay = set()

    def report(code, key, message):
        if (code, key) not in seen:
            seen.add((code, key))
            if recipe:
                source = recipe.read_text(encoding="utf-8")
                at = location(recipe, source, max(0, source.find('"' + key + '"')))
            else:
                at = source_at(key, page)
            issues.append({"code": code, "id": key, "page": page, "location": at,
                           "message": message, "width": frame["width"], "height": frame["height"],
                           "scale": scale, "theme": frame["theme"], "density": frame["density"],
                           "state": frame["state"]})

    data = frame.get("data")
    if data:
        key = "archive" if page == "Tree" else "documents"
        if data["cellReads"] != data["layoutCells"] or data["labels"] != data["layoutCells"]:
            report("data.cells", key, "可见单元格的取值、布局和标签数不一致，检查重复取值或漏绘")
        if data["neighbors"] > 2 or data["rowReads"] > data["layoutRows"] + 2:
            report("data.rows", key, "单帧取行超过可见行与首尾两条读屏邻行，检查额外遍历")

    for node in frame["layout"]:
        key, parent, box = node["id"], node["parent"], node["bounds"]
        if node["layer"] == "OVERLAY":
            # Menu identities are scoped by Core and may be reused underneath the modal.
            if key in overlay:
                report("id.duplicate", key, "同一弹层的 ID 必须唯一")
            overlay.add(key)
            if not within(box, viewport):
                report("layout.bounds", key, "弹层超出可见区域，检查锚点与可用空间")
            continue
        if key in boxes:
            report("id.duplicate", key, "同一帧的 ID 必须唯一")
        boxes[key] = node
        if any(not math.isfinite(v) for v in box) or min(box[2:]) < 0:
            report("layout.invalid", key, "修复无效的坐标或尺寸")
            continue
        if node["component"] == "Spacer":
            continue
        if node["layer"] != "SCROLL":
            limit = boxes[parent]["bounds"] if parent in boxes else viewport
            if not within(box, limit):
                report("layout.bounds", key, f"内容越出 {parent or '窗口'}，检查内边距、固定高度和最小宽度")
        siblings.setdefault(parent, []).append(node)
        if node["component"] in INTERACTIVE and min(box[2:]) <= 0:
            report("layout.empty", key, "控件没有可用区域，检查尺寸约束。隐藏控件时不声明它")
        if any(v + EPS < low for v, low in zip(box[2:], node["minimum"])):
            report("layout.minimum", key, "空间小于组件的最小尺寸，允许换行或增加空间")

    for peers in siblings.values():
        for a, b in combinations(peers, 2):
            if intersects(a["bounds"], b["bounds"]):
                report("layout.overlap", b["id"], f'与同级 {a["id"]} 重叠，检查约束与留白')

    for text in frame["labels"]:
        key, box = text["id"], text["bounds"]
        if text["advance"] is None:
            report("text.measure", key, "当前画布没有提供真实文字测量")
        elif text["overflow"] != "ELLIPSIS" and text["advance"] > box[2] + EPS:
            report("text.truncated", key, f'文字需要 {text["advance"]:.1f}，可用 {box[2]:.1f}。放宽约束或明确允许省略')
        if box[3] + EPS < text["lineHeight"] or (key in boxes and not within(box, boxes[key]["bounds"])):
            report("text.bounds", key, "文字超出组件或行高不足，检查固定高度和字体样式")
        large = text["size"] >= 24 or (text["weight"] == "BOLD" and text["size"] >= 18.667)
        minimum = 3.0 if large else 4.5
        if text["enabled"] and text["contrast"] < minimum:
            report("text.contrast", key, f'对比度 {text["contrast"]:.2f} 低于 {minimum:.1f}，调整前景色或背景色')

    actions = []
    ids = set()
    for node in frame["accessibility"]:
        key = node["id"]
        ids.add(key)
        if node["role"] in NAMED and not node["name"].strip():
            report("access.name", key, "缺少无障碍名称，提供可读的 name 或 label")
        if node["offscreen"]:
            continue
        if not within(node["bounds"], viewport):
            report("access.bounds", key, "控件命中区域超出窗口，检查局部坐标和裁剪")
        if node["role"] in ACTIONABLE and node["enabled"]:
            x, y, w, h = node["bounds"]
            if min(round((x + w) * scale) - round(x * scale),
                   round((y + h) * scale) - round(y * scale)) < 1:
                report("scale.empty", key, "控件在此缩放下不足一个物理像素，检查最小尺寸和滚动边界")
            if "PRESS" in node["actions"]:
                actions.append(node)
    # A modal Scene has already removed its underlying targets. Compare peers within that layer only.
    for a, b in combinations(actions, 2):
        if a["parent"] == b["parent"] and intersects(a["bounds"], b["bounds"]):
            report("access.overlap", b["id"], f'与可操作控件 {a["id"]} 重叠，检查命中区域和弹层')
    if not any(n["role"] == "MENU" for n in frame["accessibility"]):
        # Scene.modal retires the previous layer. Require the live dialog and
        # its controls, including when the page behind it has other actions.
        dialog = any(n["component"] == "Dialog" and n["layer"] == "OVERLAY" for n in frame["layout"])
        visible = (n for n in frame["layout"] if (n["layer"] == "OVERLAY") == dialog)
        for item in visible:
            key = item["id"]
            if item["component"] in INTERACTIVE or item["component"] == "Dialog":
                # Nested scroll areas publish full layout geometry but only the
                # portion intersecting their effective viewport can accept input.
                if (intersects(item["bounds"], viewport) and
                        intersects(item["bounds"], item.get("viewport", viewport)) and key not in ids):
                    report("access.missing", key, "可见组件缺少语义节点，检查 ID、父项与裁剪")
    return issues
