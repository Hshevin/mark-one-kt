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


def optional_components():
    """The separate webview build has its own compilable window, outside the core Gallery."""
    base = ROOT / "webview"
    if not base.is_dir():
        return {}
    package = base / "src/commonMain/kotlin/io/github/hshevin/marki/webview"
    path = package / "WebView.kt"
    src = path.read_text(encoding="utf-8")
    mask = code_only(src)
    start = mask.index("fun Ui.webView(")
    brace = mask.index("(", start)
    end = closing(mask, brace)
    before = src[:start].rstrip()
    if not before.endswith("*/"):
        raise ValueError("WebView 缺少组件 KDoc")
    sample = base / "checks/src/commonMain/kotlin/checks/Main.kt"
    example = sample.read_text(encoding="utf-8")
    code = code_only(example)
    here = code.index("fun Ui.exampleWebView(")
    last = closing(code, code.index("{", here), "{", "}")
    if not re.search(r"\bwebView\s*\(", code[here:last]):
        raise ValueError("WebView 的独立用例未调用 webView")
    phase = mask.index("enum class WebPhase ")
    types = {"WebPhase": src[phase:closing(mask, mask.index("{", phase), "{", "}") + 1]}
    for filename in ("WebView.kt", "Messages.kt"):
        text = (package / filename).read_text(encoding="utf-8")
        masked = code_only(text)
        for match in re.finditer(r"^(?:data )?class (\w+)\(", masked, re.M):
            close = closing(masked, match.end() - 1)
            types[match[1]] = text[match.start():close + 1]
    functions = {}
    for match in re.finditer(r"^fun (runWebWindow)\(|^expect fun <T> (withWebViewSupport)\(", mask, re.M):
        end_call = closing(mask, match.end() - 1)
        end_call = src.index("\n", end_call) if match[2] else end_call + 1
        functions[match[1] or match[2]] = src[match.start():end_call]
    return {"WebView": {
        "id": "WebView", "function": "webView", "title": "网页视图（可选）",
        "module": "marki-webview", "types": types, "entryPoints": functions,
        "summary": before[before.rindex("/**") + 3:-2].strip(),
        "signature": src[start:end + 1], "parameters": parameters(src[brace + 1:end]),
        "source": location(path, src, start), "exampleSource": location(sample, example, here),
        "example": example[here:last + 1],
        "tip": "用 runWebWindow 在创建窗口前准备 Windows 线程。保留同一份 WebViewState，关闭窗口时调用 close()。脚本只接受来自应用的可信源码。",
    }}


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
    optional = entry.get("module") == "marki-webview"
    if optional:
        rows += ["", "## 独立模块", "", "[接入、运行库和安全边界](../../../webview/README.md)", "",
                 f"{fence}kotlin", "\n\n".join([*entry["entryPoints"].values(), *entry["types"].values()]), fence]
    imports = ["import io.github.hshevin.marki.*", "import io.github.hshevin.marki.design.*"]
    if optional:
        imports.append("import io.github.hshevin.marki.webview.*")
    commands = (["./gradlew -p webview/checks linkDebugExecutableMacosArm64",
                 "webview/checks/build/bin/macosArm64/debugExecutable/WebConsumer.kexe --smoke"]
                if optional else [f'./marki preview {entry["id"]}', f'./marki inspect {entry["id"]} --tree'])
    rows += ["", "## 可编译用例", "", f"{fence}kotlin", *imports, "",
             entry["example"], fence, "", entry["tip"], "",
             f'{fence}sh', *commands, fence, "",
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
    for key, entry in optional_components().items():
        index += ["", f'[{key} · {entry["title"]}]({key}.md) 使用独立构建和消费程序。']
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
