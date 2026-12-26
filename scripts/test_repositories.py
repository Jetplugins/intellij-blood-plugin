"""Check trusted, pinned Blood fixtures before and after IntelliJ refactoring.

Run after the BLOOD_CORPUS suite. See docs/comparison.md for the exact inputs.
All compiler operations use fresh temporary packages, without dependency fetching.
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1] / "build"
REVIEW = ROOT / "review"
EDITS = ROOT / "reports/blood-corpus/refactored"
ENV = dict(os.environ, BLOOD_OFFLINE="1", BLOOD_TOOLCHAIN_AUTO="0", BLOOD_NO_VERDICT_CACHE="1")


def run(directory, *args):
    return subprocess.run(
        ["blood", *args], cwd=directory, env=ENV, check=True, timeout=180,
        stdout=subprocess.PIPE, text=True,
    ).stdout


def copy_sources(source, dest):
    dest.mkdir(parents=True, exist_ok=True)
    paths = {p.name for p in source.glob("*.blood")}
    if not paths:
        raise ValueError(f"Missing Blood sources in {source}")
    for name in paths:
        shutil.copyfile(source / name, dest / name)
    return paths


def validate(package, count, *args):
    source = REVIEW / package
    edits = EDITS / source.name
    results = []
    for origin in [source, edits]:
        with tempfile.TemporaryDirectory() as work:
            paths = copy_sources(origin, Path(work))
            if paths != {p.name for p in source.glob("*.blood")}:
                raise ValueError(f"Source set mismatch in {origin}")
            run(work, "check")
            report = json.loads(run(work, "--json", "test", *args))
            names = sorted(t["name"] for t in report["choices"])
            if not report["ok"] or report["executed"] != count or report["passed"] != count:
                raise AssertionError(f"{package} expected {count} passes, got {report['passed']}")
            results.append(names)
    if results[0] != results[1] or len(results[0]) != count:
        raise AssertionError(f"Test selection changed in {package}")
    print(f"{package} passed check and the same {count} tests before and after rename")


def check_thorn():
    # Use only the packages referenced by the checkout, without its installer scripts.
    for origin in [REVIEW / "thorn/src", EDITS / "src"]:
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            shutil.copyfile(REVIEW / "thorn/workspace.blood", work / "workspace.blood")
            copy_sources(origin, work / "src")
            copy_sources(REVIEW / "thorn/cli", work / "cli")
            for name in ["psychoscript", "pkg/casket", "pkg/verify", "pkg/regex"]:
                src = ROOT / "validation/thorn" / name
                for path in src.rglob("*.blood"):
                    dest = work / name / path.relative_to(src)
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copyfile(path, dest)
            run(work, "check")
    print("Thorn passed check before and after rename")


if __name__ == "__main__":
    validate("blood-0.0.23/pkg/csv", 45)
    validate("bpack/lib/oci", 3)
    validate("bloodshot-corpus/tools/farm", 4, "-k", "frame specs", "-k", "worker specs")
    check_thorn()
