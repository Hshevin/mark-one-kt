"""Read the narrow Kotlin declaration conventions used by the design DSL and its compiled examples."""
import re
import textwrap
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
DESIGN = ROOT / "src/commonMain/kotlin/io/github/hshevin/marki/design"
GALLERY = ROOT / "gallery/src/commonMain/kotlin/gallery"
STARTER = ROOT / "checks/design/src/commonMain/kotlin/starter"
DOCS = ROOT / "docs/design/components"
RECIPES = STARTER / "Examples.kt"


def relative(path):
    try:
        return path.relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


def location(path, source, offset):
    return f"{relative(path)}:{source.count(chr(10), 0, offset) + 1}"


def closing(text, start, left="(", right=")"):
    """Match one balanced group, ignoring Kotlin strings and comments."""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == left:
            depth += 1
        elif text[i] == right:
            depth -= 1
            if depth == 0:
                return i
    raise ValueError(f"Unclosed {left} at {start}")


def code_only(text):
    """Keep offsets and line numbers while blanking comments, strings and character literals."""
    result = list(text)
    i = 0
    while i < len(text):
        start = i
        if text.startswith("//", i):
            i = text.find("\n", i)
            if i < 0:
                i = len(text)
        elif text.startswith("/*", i):
            depth = 1
            i += 2
            while i < len(text) and depth:
                if text.startswith("/*", i):
                    depth += 1
                    i += 2
                elif text.startswith("*/", i):
                    depth -= 1
                    i += 2
                else:
                    i += 1
        elif text.startswith('"""', i):
            end = text.find('"""', i + 3)
            i = len(text) if end < 0 else end + 3
        elif text[i] in ("'", '"'):
            quote = text[i]
            i += 1
            while i < len(text):
                if text[i] == quote:
                    i += 1
                    break
                i += 2 if text[i] == "\\" else 1
        else:
            i += 1
            continue
        for k in range(start, min(i, len(text))):
            if text[k] != "\n":
                result[k] = " "
    return "".join(result)


def parameters(source):
    """Split at top-level commas only, including function types and constructor defaults."""
    parts = []
    start = depth = 0
    masked = code_only(source) + ","
    for i, ch in enumerate(masked):
        if ch in "([{<":
            depth += 1
        elif ch in ")]}" or (ch == ">" and masked[i - 1] != "-"):
            depth -= 1
        elif ch == "," and depth == 0:
            field = source[start:i].strip()
            start = i + 1
            if field:
                name, annotation = field.split(":", 1)
                kind, _, default = annotation.partition("=")
                parts.append({"name": name.strip(), "type": kind.strip(), "default": default.strip() or None})
    if depth:
        raise ValueError(f"Unsupported Kotlin signature {source}")
    return parts


def examples():
    src = (GALLERY / "Gallery.kt").read_text(encoding="utf-8")
    rows = re.findall(r'^\s*Example\("(\w+)", "([^"]+)", "([^"]+)", Ui::example(\w+)\),', src, re.M)
    if not rows or any(key != recipe for key, _, _, recipe in rows) or len(set(r[0] for r in rows)) != len(rows):
        raise ValueError("Gallery.kt 的 Example ID、函数或唯一性不一致")
    return {key: {"title": title, "description": description} for key, title, description, _ in rows}


def read_recipes():
    src = RECIPES.read_text(encoding="utf-8")
    mask = code_only(src)
    found = {}
    for match in re.finditer(r"^fun Ui\.example(\w+)\(", mask, re.M):
        key = match[1]
        tip = src[:match.start()].splitlines()[-1].strip()
        if not tip.startswith("// ") or key in found:
            raise ValueError(f"{key} 缺少误用说明或存在重复用例")
        body = mask.index("{", closing(mask, match.end() - 1))
        end = closing(mask, body, "{", "}")
        found[key] = {"example": src[match.start():end + 1], "tip": tip[3:],
                      "exampleSource": location(RECIPES, src, match.start())}
    return found


def components():
    stories = examples()
    recipes = read_recipes()
    found = {}
    for path in sorted(DESIGN.glob("*.kt")):
        src = path.read_text(encoding="utf-8")
        mask = code_only(src)
        pattern = r"^    fun (\w+)\(" if path.name == "Ui.kt" else r"^fun (?:<[^>\n]+> )?Ui\.(\w+)\("
        for match in re.finditer(pattern, mask, re.M):
            name = match[1]
            key = name[0].upper() + name[1:]
            before = src[:match.start()].rstrip()
            if not before.endswith("*/") or key in found:
                raise ValueError(f"{key} 缺少组件 KDoc 或 ID 重复")
            summary = before[before.rindex("/**") + 3:-2].strip()
            end = closing(mask, match.end() - 1)
            if key not in stories or key not in recipes:
                raise ValueError(f"{key} 需要在 Gallery 和独立消费端各有可编译的用例")
            recipe = recipes[key]
            if not re.search(r"\b" + re.escape(name) + r"\s*(?:\(|\{)", code_only(recipe["example"])):
                raise ValueError(f"{key} 的独立用例未调用 {name}")
            found[key] = {
                "id": key, "function": name, "summary": summary,
                "source": location(path, src, match.start()),
                "signature": textwrap.dedent(src[match.start():end + 1]).strip(),
                "parameters": parameters(src[match.end():end]),
                **stories[key], **recipe,
            }
    if set(found) != set(recipes) or set(found) != set(stories) - {"Gallery", "ThemeEditor"}:
        raise ValueError("Ui 的公开声明、Gallery 目录与消费端 Examples.kt 的 ID 不一致")
    return {key: found[key] for key in stories if key in found}


def link(at, title):
    source, line = at.rsplit(":", 1)
    return f"[{title}](../../../{source}#L{line})"


def reference(entry):
    quote = chr(96)
    fence = quote * 3
    rows = ["<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->",
            f'# {entry["id"]} · {entry["title"]}', "", entry["summary"], "",
            f'{fence}kotlin', entry["signature"], fence, "",
            "| 参数 | 类型 | 默认值 |", "| --- | --- | --- |"]
    for p in entry["parameters"]:
        default = quote + p["default"] + quote if p["default"] is not None else "必填"
        rows.append(f'| {quote}{p["name"]}{quote} | {quote}{p["type"]}{quote} | {default} |')
    if entry["id"] in {"Table", "Tree"}:
        rows += ["", "[数据模型、原生编辑与大数据示例](../data.md)"]
    rows += ["", "## 可编译用例", "", f"{fence}kotlin",
             "import io.github.hshevin.marki.*", "import io.github.hshevin.marki.design.*", "",
             entry["example"], fence, "", entry["tip"], "",
             f'{fence}sh', f'./marki preview {entry["id"]}', f'./marki inspect {entry["id"]} --tree', fence, "",
             " · ".join([link(entry["source"], "实现"), link(entry["exampleSource"], "消费端用例"),
                         "[组件索引](README.md)", "[接入指南](../README.md)"])]
    return "\n".join(rows) + "\n"


def pages(catalog):
    index = ["<!-- 由 ./marki generate 生成 -->", "# 组件索引", "",
             "参数和默认值取自 Kotlin 签名。所有用例均在独立消费工程内编译。", "",
             "| 组件 | 用途 |", "| --- | --- |"]
    result = {}
    for key, entry in catalog.items():
        index.append(f'| [{key} · {entry["title"]}]({key}.md) | {entry["summary"]} |')
        result[DOCS / (key + ".md")] = reference(entry)
    result[DOCS / "README.md"] = "\n".join(index) + "\n"
    return result


def stale(catalog):
    expected = pages(catalog)
    for path, content in expected.items():
        if not path.exists() or path.read_text(encoding="utf-8") != content:
            yield {"code": "docs.stale", "id": path.stem, "location": relative(path),
                   "message": "组件文档与源码或示例不同，运行 ./marki generate"}
    for path in sorted(set(DOCS.glob("*.md")) - set(expected)):
        yield {"code": "docs.orphan", "id": path.stem, "location": relative(path),
               "message": "组件已不存在，检查并移除遗留文档"}


def generate(catalog):
    DOCS.mkdir(parents=True, exist_ok=True)
    for path, content in pages(catalog).items():
        path.write_bytes(content.encode("utf-8"))
