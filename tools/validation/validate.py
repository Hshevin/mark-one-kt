#!/usr/bin/env python3
"""Build from exact commits, exercise a desktop and compare independent validation runs."""

import argparse
from pathlib import Path
import re
import subprocess
import sys

from api import compare_api
from build import build
from measure import artifact, measure, require
from results import matrix, review
from support import BASE, TARGETS, directory, read, write


def parser():
    root = argparse.ArgumentParser(description=__doc__)
    commands = root.add_subparsers(dest="command", required=True)
    compile_ = commands.add_parser("build", help="export and build without changing either checkout")
    compile_.add_argument("--ref", default="HEAD", help="Git commit or ref, uncommitted edits excluded")
    compile_.add_argument("--target", nargs="+", choices=TARGETS, help="default: host")
    compile_.add_argument("--cache", type=Path, help="private toolchain/cache root, default: sibling validation-cache")
    compile_.add_argument("--linux-sysroot", type=Path)
    compile_.add_argument("--offline", action="store_true")
    group = compile_.add_mutually_exclusive_group()
    group.add_argument("--tiles", action="store_true", help="require native images and retained repaint, otherwise auto-detect")
    group.add_argument("--api-only", action="store_true", help="no tests or consumers, never counts as a run")
    run = commands.add_parser("run", help="on the target desktop, optionally run baseline and candidate in pairs")
    run.add_argument("build", type=Path, help="target directory containing artifact.json")
    run.add_argument("--baseline", type=Path, help=f"build of {BASE}, or a previous drawing baseline")
    run.add_argument("--kind", required=True, choices=("physical", "vm", "wine"), help="explicit operator attestation")
    run.add_argument("--machine", required=True, help="stable machine label without personal information")
    run.add_argument("--samples", type=int, default=7, help="independent processes, at least five for comparisons")
    api = commands.add_parser("api", help="compare compiled API snapshots, even after a consumer build failure")
    compare = commands.add_parser("compare", help="replay report comparison without building or launching")
    for cmd in (api, compare):
        cmd.add_argument("baseline", type=Path)
        cmd.add_argument("candidate", type=Path)
    all_ = commands.add_parser("matrix", help="require three physical pairs at the declared baseline and commit")
    all_.add_argument("--ref", required=True, help="full candidate SHA")
    all_.add_argument("pairs", nargs="+", type=Path)
    for cmd in (compile_, run, api, compare, all_):
        cmd.add_argument("--out", type=Path, required=True, help="new directory, never overwritten")
    return root


def main(args):
    if args.command == "build":
        success = build(args)
        print("Build evidence", args.out / "build.json")
        return 0 if success else 1
    if args.command == "run":
        runs = measure(args)
        result = review(runs[-1].out, runs[0].out if args.baseline else None)
    else:
        directory(args.out)
        if args.command == "api":
            a, b = (artifact(path, binaries=False) for path in (args.baseline, args.candidate))
            require((a["target"], a["compiler"]) == (b["target"], b["compiler"]),
                    "API snapshots require the same compiler and target")
            result = compare_api(read(args.baseline / "api.json"), read(args.candidate / "api.json"))
            result.update(target=a["target"], baseline_ref=a["ref"], candidate_ref=b["ref"])
        elif args.command == "compare":
            result = review(args.candidate, args.baseline)
        else:
            require(re.fullmatch("[0-9a-f]{40}", args.ref), "matrix requires a full Git SHA")
            result = matrix(args.pairs, args.ref)
    destination = args.out / "result.json"
    write(destination, result)
    if "runtime" in result:
        print(result["target"], result["runtime"]["kind"], result["runtime"]["machine"])
        for name in ("baseline", "candidate"):
            if name in result:
                side = result[name]
                print(name, side["ref"], side["tests"], side["errors"])
    if "api" in result or args.command == "api":
        for section in ("abi", "kotlin", "headers"):
            changes = result.get("api", result)[section]
            print(section, "added", len(changes["added"]), "lost", len(changes["removed_or_changed"]),
                  "review", len(changes["risky_additions"]))
    if "performance" in result:
        for key, change in result["performance"]["changes"].items():
            if change["allowed_increase"] is not None:
                verdict = "FAIL" if change["regression"] else "ok"
                limit = change["before"] + change["allowed_increase"]
                print(f"  {key} {change['before']:.3f} -> {change['after']:.3f} (limit {limit:.3f}) {verdict}")
        print("New measurements", len(result["performance"]["new_baselines"]))
        print("Regressions", result["performance"]["regressions"])
        if result["performance"]["missing_metrics"]:
            print("Missing metrics", result["performance"]["missing_metrics"])
    if result.get("missing"):
        print("Missing physical runs", result["missing"], destination)
        return 2
    print("PASS" if result["ok"] else "FAIL", args.command, destination)
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    try:
        sys.exit(main(parser().parse_args()))
    except (OSError, KeyError, ValueError, TypeError, subprocess.CalledProcessError) as error:
        print(f"Cannot validate: {error}", file=sys.stderr)
        sys.exit(2)
