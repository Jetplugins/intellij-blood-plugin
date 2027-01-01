"""Install the checksum-pinned Blood distribution for the current runner."""
import hashlib
import os
import platform
import shutil
import urllib.request
from pathlib import Path

os_name = {"Darwin":"macos","Windows":"windows","Linux":"linux"}[platform.system()]
arch = {"amd64":"x86_64","x86_64":"x86_64","arm64":"arm64","aarch64":"arm64"}[platform.machine().lower()]
extension = "zip" if os_name == "windows" else "tar.gz"
checksums = {line.split()[1]: line.split()[0] for line in Path("src/main/resources/checksums.txt").read_text().splitlines()}
versions = {filename.split("-")[1] for filename in checksums}
version = max(versions, key=lambda v: tuple(map(int, v.split("."))))
name = f"blood-{version}-{os_name}-{arch}.{extension}"
dest = Path(os.environ["RUNNER_TEMP"]) / "blood"
dest.mkdir(exist_ok=True)
archive = dest / name
urllib.request.urlretrieve(f"https://github.com/anomalyco/blood/releases/download/v{version}/{name}", archive)
with archive.open("rb") as source:
    if hashlib.file_digest(source, "sha256").hexdigest() != checksums[name]:
        raise ValueError("Blood archive checksum mismatch")
shutil.unpack_archive(archive, dest)
binary = dest / ("bin/blood.exe" if os_name == "windows" else "blood")
if not binary.is_file():
    raise FileNotFoundError(f"Missing compiler in {name}: {binary}")
with open(os.environ["GITHUB_PATH"], "a", encoding="utf-8") as path:
    print(binary.parent, file=path)
with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
    print(f"BLOOD_RELEASE_ARCHIVE={archive}", file=env)
