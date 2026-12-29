"""Snapshot and compare public MarkI contracts, including a distribution with several KLIBs."""

import argparse
import json
from pathlib import Path
import subprocess
import sys

from api import compare_api, snapshot


def compiled_snapshot(libraries, include, klib="klib"):
    def dump(command, path, *args):
        result = subprocess.run([str(klib), command, str(path), *args], check=True,
                                text=True, encoding="utf-8", stdout=subprocess.PIPE)
        return result.stdout

    return combine_snapshots(libraries, include, dump)


def combine_snapshots(libraries, include, dump):
    # A bridge may export only extensions. Resolve public owners across the entire
    # distribution, then compare qualified names, not the artifact holding each type.
    abi = []
    metadata = []
    for library in libraries:
        if not library.exists():
            raise ValueError(f"Missing compiled library: {library}")
        data = dump("dump-abi", library, "-signature-version", "2")
        if data is None:
            return None
        abi.append(data[data.index("// Rendering settings:"):])
        data = dump("dump-metadata", library)
        if data is None:
            return None
        metadata.append(data[data.index("library {"):])
    return snapshot("\n".join(abi), "\n".join(metadata), include)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("libraries", type=Path, nargs="+")
    parser.add_argument("--include", type=Path, default=Path("include"))
    parser.add_argument("--klib", default="klib")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--baseline", type=Path)
    args = parser.parse_args()
    api = compiled_snapshot(args.libraries, args.include, args.klib)
    if not api["headers"]:
        raise ValueError("Public GTK headers missing")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    if args.baseline:
        old = json.loads(args.baseline.read_text(encoding="utf-8"))
        report = compare_api(old, api)
        args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for name in api:
            info = report[name]
            print(name, "added", len(info["added"]), "removed/changed", len(info["removed_or_changed"]),
                  "risky", len(info["risky_additions"]))
        return 0 if report["ok"] else 1
    args.out.write_text(json.dumps(api, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print({name: len(entries) for name, entries in api.items()})
    return 0


if __name__ == "__main__":
    sys.exit(main())
