"""Run IDE Starter on the requested desktops sequentially, keeping independent reports."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / "build" / "desktop-checks"
PRODUCTS = {"IU": "IntelliJ IDEA Ultimate", "CL": "CLion", "PY": "PyCharm",
            "GO": "GoLand", "RM": "RubyMine"}


def run_desktop(code):
    output = RESULTS / code
    output.mkdir(exist_ok=True, parents=True)
    print(f"Testing {PRODUCTS[code]} 2025.2", flush=True)
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    with (output / "build.log").open("w") as log:
        result = subprocess.run([str(wrapper), "integrationTest", f"-Pblood.ui.product={code}",
                                 "--console=plain"], cwd=ROOT,
                                env={**os.environ, "BLOOD_DEBUG_TEST": "true"},
                                stdout=log, stderr=subprocess.STDOUT)
    for path in ("reports/tests/integrationTest", "test-results/integrationTest"):
        source = ROOT / "build" / path
        if source.is_dir():
            shutil.copytree(source, output / path, dirs_exist_ok=True)
    print(f"{code} {'passed' if not result.returncode else 'failed'} · {output}", flush=True)
    return result.returncode == 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--products", choices=PRODUCTS, nargs="+", default=list(PRODUCTS))
    codes = parser.parse_args().products
    failures = [code for code in codes if not run_desktop(code)]
    sys.exit(1 if failures else 0)
