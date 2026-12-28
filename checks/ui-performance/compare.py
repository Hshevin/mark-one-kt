"""Compare JSON lines from two builds of the same UiPerformance client on one host."""

import argparse
import json
from pathlib import Path

COMMON = "first repeat narrow dark compact large bold scaled restore"
SCROLL = "middle wheel end home tall"
STEPS = {(page, step) for page in ("FORM", "ROWS", "TEXT")
         for step in (COMMON + " " + ("edited undo" if page == "TEXT" else SCROLL)).split()}
METHODS = ("text", "fill", "circle", "labelWidth")


def read(path):
    frames = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        frame = json.loads(line)
        key = frame["page"], frame["step"]
        if key in frames:
            raise ValueError(f"{path}: duplicate {key}")
        frames[key] = frame
    if frames.keys() != STEPS:
        raise ValueError(f"{path}: missing or unexpected frames {frames.keys() ^ STEPS}")
    return frames


def compare(before, after, require_culling):
    failures = []
    reduced = dict.fromkeys(METHODS, 0)
    for key, base in before.items():
        current = after[key]
        name = "/".join(key)
        for field in base.keys() | current.keys():
            if field not in ("calls", "observerCalls") and base[field] != current[field]:
                failures.append(f"{name} {field}: {base[field]} -> {current[field]}")
        for method in METHODS:
            old, new = base["calls"][method], current["calls"][method]
            if new < old:
                reduced[method] += 1
            if new > old:
                failures.append(f"{name} {method} increased: {old} -> {new}")
            if require_culling and method == "text" and new >= min(old, current["observerCalls"]["text"]):
                failures.append(f"{name} no reduction in Canvas.text")
    return {"ok": not failures, "frames": len(before), "fewerCallsInFrames": reduced, "failures": failures}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--require-culling", action="store_true")
    args = parser.parse_args()
    try:
        report = compare(read(args.baseline), read(args.candidate), args.require_culling)
    except (KeyError, OSError, ValueError, TypeError) as exc:
        parser.error(str(exc))
    print(json.dumps(report, ensure_ascii=False))
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
