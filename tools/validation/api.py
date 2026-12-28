"""Read the Kotlin/Native compiler's two complementary views of a compiled public API."""

import re


TYPE = re.compile(r"\b(?:class|interface|object) ([^ <:]+)")
VISIBLE = ("public ", "protected ")
ABSTRACT_MEMBER = re.compile(r"(?:public|protected) (?:\w+ )*abstract (?:\w+ )*(?:fun|val|var) ")


def abi_lines(dump):
    if "// - Signature version: 2" not in dump:
        raise ValueError("expected Kotlin/Native dump-abi signature version 2")
    result = set()
    for line in dump.splitlines():
        line = line.strip()
        if not line or line == "}" or line.startswith("//"):
            continue
        declaration, _, signature = line.partition(" // ")
        if "|" not in signature:
            raise ValueError("unknown KLIB ABI line: " + line)
        # Keep the fully qualified symbol and its mangling. The opening brace depends
        # on whether a previously empty type now has a public member.
        result.add(signature + " " + declaration.removesuffix(" {"))
    if not result:
        raise ValueError("empty ABI")
    return result


def public_types(abi):
    # dump-metadata emits nested types separately, even public children of internal classes.
    # Only owners exported by dump-abi are reachable from a separate consumer.
    result = set()
    for line in abi:
        name, declaration = line.split(" ", 1)
        if TYPE.search(declaration):
            package, _, owner = name.partition("|")[0].partition("/")
            result.add(package.replace(".", "/") + "/" + owner)
    return result


def source_lines(dump, owners):
    """Keep named arguments, defaults, type aliases, visibility, and exhaustive when edges."""
    package = owner = prop = None
    types = set()
    result = set()
    for line in dump.splitlines():
        text = line.strip()
        if not text:
            continue
        depth = len(line) - len(line.lstrip())
        if text.startswith("// package name: "):
            package = text.split(": ", 1)[1].replace(".", "/")
        elif depth == 4:
            owner = prop = None
            if text == "package {":
                owner = package
            elif text.startswith(VISIBLE) and (match := TYPE.search(text)):
                if match[1] in owners:
                    owner = match[1]
                    types.add(owner)
                    ordinal = 0
                    result.add(owner + " " + text.removesuffix(" {"))
        elif owner and depth == 6:
            prop = None
            if text.startswith(VISIBLE):
                result.add(owner + " " + text)
                if " var " in text or " val " in text:
                    prop = text
            elif text.startswith("// sealed subclass: "):
                result.add(owner + " " + text[3:])
            elif text.endswith(",") and not text.startswith(("//", "@")):
                result.add(f"{owner} enum entry {ordinal} {text[:-1]}")
                ordinal += 1
        elif prop and depth == 8 and text.startswith(VISIBLE):
            # Ignore accessor implementation details but retain reduced setter visibility.
            kind = "set" if re.search(r"\bset(?:\(|$)", text) else "get"
            result.add(f"{owner} {prop} {text.split()[0]} {kind}")
    if not owners or types != owners or not any(" fun " in line for line in result):
        raise ValueError(f"incomplete Kotlin metadata, missing types: {sorted(owners - types)}")
    return result


def header_lines(include):
    """Public header-only C helpers. Also compile the frozen C consumers with -Werror."""
    result = set()
    for path in sorted(include.rglob("*.h")):
        source = re.sub(r"//[^\n]*|/\*.*?\*/", "", path.read_text(encoding="utf-8"), flags=re.S)
        for decl in re.findall(r"^static\s+inline\s+[^{}]+?(?=\{)|^typedef\s+struct\s*\{[^{}]*\}\s*\w+\s*;",
                               source, re.M | re.S):
            result.add(path.relative_to(include).as_posix() + " " + " ".join(decl.split()))
    return result


def snapshot(abi_dump, metadata_dump, include):
    abi = abi_lines(abi_dump)
    return {"abi": sorted(abi), "kotlin": sorted(source_lines(metadata_dump, public_types(abi))),
            "headers": sorted(header_lines(include))}


def compare_api(before, after):
    result = {}
    owners = public_types(before["abi"])
    for section in ("abi", "kotlin", "headers"):
        old = set(before[section])
        new = set(after[section])
        if not old or not new:
            raise ValueError("missing API section " + section)
        added = sorted(new - old)
        lost = sorted(old - new)
        # Additions to an existing contract can break implementations or exhaustive when.
        risky = []
        if section == "kotlin":
            for line in added:
                owner, decl = line.split(" ", 1)
                if owner in owners and (decl.startswith(("enum entry ", "sealed subclass: ")) or
                                        ABSTRACT_MEMBER.match(decl)):
                    risky.append(line)
        result[section] = {"baseline": len(old), "candidate": len(new), "added": added,
                           "removed_or_changed": lost, "risky_additions": risky}
    result["ok"] = all(not s["removed_or_changed"] and not s["risky_additions"] for s in result.values())
    return result
