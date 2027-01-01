"""Run inside the existing ARM64 replay container after test-esp32-m0.ps1.
Use only the project's own trusted compiler APK and S3Bench ZIP.
"""
import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parents[2]
classes = root / ".toolchain/esp32-m0-tests"
release = root / "artifacts/esp32-m23-reset"
args = [a for a in sys.argv[1:] if a != "--stress"]
apk = Path(args[0]) if args else root / "packs/arduino-esp32/build/outputs/apk/debug/arduino-esp32-debug.apk"
with tempfile.TemporaryDirectory(dir="/build/esp32s3") as folder:
    work = Path(folder)
    native = work / "native"
    native.mkdir()
    with zipfile.ZipFile(apk) as pack:
        manifest = pack.read("assets/compiler-manifest.json")
        (work / "compiler.hash").write_text(hashlib.sha256(manifest).hexdigest())
        for name, props in json.loads(manifest)["programs"].items():
            data = pack.read("lib/arm64-v8a/" + name)
            if hashlib.sha256(data).hexdigest() != props["sha256"]:
                raise ValueError(name)
            tool = native / name
            tool.write_bytes(data)
            tool.chmod(0o755)
        with zipfile.ZipFile(io.BytesIO(pack.read("assets/esp32-compiler.zip"))) as profile:
            recipe = json.loads(profile.read("profile.json"))
            profile.extractall(work / "profile")
    for phase in ("compile", "link"):
        (work / (phase + ".args")).write_text("\n".join(recipe[phase + "Args"]) + "\n")
    with zipfile.ZipFile(release / "samples/S3Bench.zip") as sample:
        sample.extractall(work)
    # Build fresh copies of the production recipe and cache, independent of earlier replay runs.
    core = root / "esp32-core/src/main/java/org/pocketide/esp32"
    subprocess.run(["javac", "-d", work, "-cp", classes, core / "ProjectRecipe.java",
                    core / "ObjectCache.java", root / "esp32-probe/tests/IncrementalBuildTest.java"], check=True)
    extra = ["--stress"] if "--stress" in sys.argv else []
    subprocess.run(["java", "-cp", f"{work}:{classes}", "org.pocketide.esp32.IncrementalBuildTest", work, *extra], check=True)
