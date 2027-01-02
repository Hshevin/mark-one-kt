"""MarkI's agent entry point. Python is required only by the development commands."""
import argparse
import json
import sys
from pathlib import Path

import audit
import catalog
import native


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise ValueError(message)


def parse(argv):
    parser = Parser(prog="marki", description="MarkI 组件、原生预览与检查。命令均可加 --json。")
    commands = parser.add_subparsers(required=True, dest="command")

    def sub(name, help_text):
        return commands.add_parser(name, help=help_text, description=help_text)

    sub("components", "列出公开的 Ui 组件与默认参数").add_argument(
        "--optional", action="store_true", help="同时列出独立模块中的组件")
    docs = sub("docs", "查看源码生成的组件参考")
    docs.add_argument("name", help="例如 Button、NativeView 或可选的 WebView")
    sub("generate", "更新 docs/design/components 下的组件索引和参考")
    for name, help_text in (("preview", "打开真实 Gallery 窗口。指定 --output 时仅绘制 PNG"),
                            ("screenshot", "将指定示例离屏绘制到 PNG"),
                            ("inspect", "输出布局、文字测量和无障碍信息"),
                            ("check", "检查文档、消费端、原生场景与硬编码样式")):
        cmd = sub(name, help_text)
        cmd.add_argument("page", nargs="?", help="组件名、Gallery 或 ThemeEditor。check 默认遍历全部")
        cmd.add_argument("--recipe", type=Path, help="编译并运行一份自有 Kotlin 文件，入口为 preview.preview()")
        cmd.add_argument("--theme", choices=["light", "dark", "system"] if name == "preview" else ["light", "dark"])
        cmd.add_argument("--density", choices=["compact", "comfortable"])
        cmd.add_argument("--width", type=int, help="逻辑宽度")
        cmd.add_argument("--height", type=int, help="逻辑高度")
        cmd.add_argument("--row", type=int, help="Table 或 Tree 首次选中的行号，从 1 开始")
        cmd.add_argument("--scale", type=float, help="离屏像素倍率，交互窗口使用系统缩放")
        cmd.add_argument("--accent", help="不透明品牌色，例 '#187B68'")
        cmd.add_argument("--reduced-motion", action="store_true")
        cmd.add_argument("--state", choices=["normal", "long", "hover", "pressed", "focus", "menu", "receiving", "received"])
        cmd.add_argument("--target", help="交互快照使用的稳定组件 ID")
        if name in {"preview", "screenshot"}:
            cmd.add_argument("--output", "-o", type=Path)
        if name == "preview":
            cmd.add_argument("--smoke", action="store_true", help="绘制后自动关闭测试窗口")
        if name == "inspect":
            cmd.add_argument("--tree", action="store_true", help="缩进显示布局树与语义树")
        if name == "check":
            cmd.add_argument("--source", action="append", type=Path, help="额外检查调用方的 .kt 或目录，可重复")
            quick = cmd.add_mutually_exclusive_group()
            quick.add_argument("--docs-only", action="store_true", help="仅检查文档是否过期")
            quick.add_argument("--source-only", action="store_true", help="只运行源码规则，无需编译")
            quick.add_argument("--snapshot", type=Path, help="复查 inspect --json 导出的完整帧")
    args = parser.parse_args([arg for arg in argv if arg != "--json"])
    args.json = "--json" in argv
    if getattr(args, "row", None) is not None and (args.row < 1 or (args.page or "").lower() not in {"table", "tree"}):
        raise ValueError("--row 需要提供 Table 或 Tree，行号从 1 开始")
    if getattr(args, "target", None) and args.state not in {"hover", "pressed", "focus", "menu"}:
        raise ValueError("--target 需要 --state hover、pressed、focus 或 menu")
    if getattr(args, "smoke", False) and args.output:
        raise ValueError("--smoke 检查交互窗口，不能与 --output 同时使用")
    if getattr(args, "recipe", None):
        if args.page or any(getattr(args, k, None) for k in ("docs_only", "source_only", "snapshot")):
            raise ValueError("--recipe 已指定运行场景，不能与页面名或只读检查同时使用")
        if not args.recipe.is_file() or args.recipe.suffix != ".kt":
            raise ValueError(f"找不到单文件 Kotlin 示例 {args.recipe}")
    return args


def resolve(key, choices):
    for name in choices:
        if name.lower() == key.lower():
            return name
    raise ValueError(f"未知名称 {key}，可选值为 " + ", ".join(choices))


def emit(payload, lines, machine):
    if machine:
        print(json.dumps(payload, ensure_ascii=False, separators=(",", ":"), allow_nan=False))
    else:
        print("\n".join(lines))


def rect(box):
    return "[" + ", ".join(f"{v:g}" for v in box) + "]"


def describe(frame, tree):
    yield (f'{frame["page"]}  {frame["width"]}×{frame["height"]}  @{frame["scale"]:g}  '
           f'{frame["theme"]}  {frame["density"]}  {frame["state"]}')
    if frame.get("data"):
        data = frame["data"]
        yield (f'数据  第 {data["firstRow"]}–{data["lastRow"]} 行 / {data["projectedRows"]} 行  '
               f'布局 {data["layoutRows"]} 行、{data["layoutCells"]} 格  '
               f'单元格取值 {data["cellReads"]} 次  绘制标签 {data["labels"]} 个  读屏邻行 {data["neighbors"]} 条')
    for title, group in (("布局", "layout"), ("无障碍", "accessibility")):
        yield title
        depths = {}
        for item in frame[group]:
            key, parent = item["id"], item["parent"]
            depth = depths.get(parent, -1) + 1
            depths[key] = depth
            lead = "  " * (depth + 1) if tree else "  "
            if group == "layout":
                detail = f'{item["component"]}  {item["layer"]}'
            else:
                flags = [k for k in ("selected", "focused", "offscreen", "readOnly") if item[k]]
                if not item["enabled"]:
                    flags.append("disabled")
                detail = f'{item["role"]} {item["name"]!r} ' + " ".join(flags + item["actions"])
            yield f'{lead}{key}  {rect(item["bounds"])}  {detail}'.rstrip()


def selected(args):
    return {k: v for k, v in vars(args).items()
            if v is not None and k in {"width", "height", "theme", "density", "scale",
                                      "state", "target", "accent", "reduced_motion", "smoke", "output", "row"}}


def matrix(args):
    override = selected(args)
    pages = [resolve(args.page, [*catalog.examples(), *audit.FIXTURES])] if args.page else list(catalog.examples())
    if args.recipe:
        pages = ["Local"]
    if (args.state or args.target) and not (args.page or args.recipe):
        raise ValueError("指定状态时也请提供示例名称")
    if args.page or override.get("width") or override.get("height"):
        base = [(1080, 760, "light", "comfortable", 1.0)]
    else:
        base = [(1080, 760, "light", "comfortable", 1.0), (360, 640, "dark", "comfortable", 1.25),
                (720, 560, "light", "compact", 2.0)]
    for page in pages:
        for width, height, theme, density, scale in base:
            yield page, {"width": width, "height": height, "theme": theme,
                         "density": density, "scale": scale, **override}
    if not args.page and not args.recipe:
        for page, state in (("Gallery", "menu"), ("Toolbar", "long"), ("Button", "hover"),
                            ("Button", "pressed"), ("Button", "focus"), ("Table", "long"),
                            ("Tree", "long"), ("Intentional", "normal")):
            yield page, {"theme": "dark", "state": state, **override}
        for page, row in (("Table", 100_000), ("Tree", 101_100)):
            yield page, {"width": 340, "height": 440, "scale": 1.25, "theme": "dark", "row": row, **override}


def check(args, entries):
    errors, count = [], 0
    if args.snapshot:
        doc = json.loads(args.snapshot.read_text(encoding="utf-8"))
        if not isinstance(doc, dict) or not {"layout", "accessibility", "labels"} <= set(doc):
            raise ValueError("需要 inspect --json 导出的完整帧")
        errors.extend(audit.check_frame(doc))
        count += 1
    else:
        if not args.source_only:
            errors.extend(catalog.stale(entries))
        if not args.docs_only:
            paths = args.source if args.source_only and args.source else [*audit.CHECK_SOURCES, *(args.source or [])]
            if args.recipe:
                paths.append(args.recipe)
            errors.extend(audit.source_issues(paths))
        if not args.source_only and not args.docs_only:
            runs = list(matrix(args))
            binary = native.gallery(args.recipe)
            native.check_examples(binary)
            for page, options in runs:
                frame = native.render(binary, page, **options)
                errors.extend(audit.check_frame(frame, args.recipe))
                count += 1
    lines = []
    for problem in errors:
        where = ""
        if "page" in problem:
            where = (f' {problem["page"]} {problem["width"]}×{problem["height"]} @{problem["scale"]:g}'
                     f' {problem["theme"]} {problem["density"]} {problem["state"]}')
        lines.append(f'{problem["location"]} [{problem["code"]}]{where} #{problem["id"]}  {problem["message"]}')
    lines.append(f'{"未通过" if errors else "通过"} · {count} 个渲染场景 · {len(errors)} 个问题')
    emit({"ok": not errors, "frames": count, "issues": errors}, lines, args.json)
    return int(bool(errors))


def dispatch(args):
    entries = catalog.components()
    if args.command == "components":
        if args.optional:
            entries.update(catalog.optional_components())
        lines = [f'{key:<16} {item["title"]}  {item["function"]}()' for key, item in entries.items()]
        emit(list(entries.values()), lines, args.json)
    elif args.command == "docs":
        if args.name.lower() == "webview":
            entries.update(catalog.optional_components())
        item = entries[resolve(args.name, entries)]
        emit(item, [catalog.reference(item).rstrip()], args.json)
    elif args.command == "generate":
        catalog.generate(entries)
        emit({"components": len(entries)}, [f"已生成 {len(entries)} 个组件的参考与索引"], args.json)
    elif args.command == "check":
        return check(args, entries)
    else:
        page = "Local" if args.recipe else resolve(args.page or "Gallery", [*catalog.examples(), *audit.FIXTURES])
        options = selected(args)
        if args.command == "preview" and args.output is None:
            if args.scale is not None or args.target or args.state not in {None, "normal", "long"}:
                raise ValueError("锁定缩放或交互状态请加 --output 输出离屏预览")
            if page in audit.FIXTURES:
                raise ValueError("故意错误场景只允许离屏绘制")
            binary = native.gallery(args.recipe)
            native.execute([binary, "preview", page, *native.native_args(options)])
            emit({"page": page, "closed": True}, [f"{page} 预览已关闭"], args.json)
        else:
            options.setdefault("theme", "light")
            if args.command != "inspect":
                options.setdefault("output", catalog.ROOT / "build/marki" / (page + ".png"))
            frame = native.render(native.gallery(args.recipe), page, **options)
            if args.command == "inspect":
                emit(frame, describe(frame, args.tree), args.json)
            else:
                output = str(options["output"].resolve())
                emit({"page": page, "output": output, "scale": frame["scale"]}, [output], args.json)
    return 0


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    try:
        args = parse(sys.argv[1:])
        return dispatch(args)
    except (OSError, RuntimeError, ValueError, KeyError, TypeError, IndexError) as error:
        if "--json" in sys.argv:
            emit({"ok": False, "error": str(error)}, [], True)
        else:
            print(f"marki  {error}", file=sys.stderr)
        return 2
