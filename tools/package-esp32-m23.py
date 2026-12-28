"""Assemble the verified cumulative local preview. No signing or publishing."""
import argparse
from pathlib import Path
import io
import runpy
import zipfile

base = runpy.run_path(str(Path(__file__).with_name("package-esp32-m15.py")))
ROOT, archive, sums, digest = (base[k] for k in ("ROOT", "archive", "sums", "digest"))
TC = ROOT / ".toolchain"
IDE = "pocket-android-ide-0.25.6-m23-debug.apk"
PACK = "arduino-esp32s3-0.9.1-m23-debug.apk"
BUNDLE = "PocketIDE-ESP32S3-M23-0.25.6.zip"
ASSETS = ROOT / "packaging/esp32-android/standard-assets/esp32-libraries"


def verified_payload():
    ide = (ROOT / "ide/build/outputs/apk/debug/ide-debug.apk").read_bytes()
    if digest(ide) != "d0fd386e2d157a93b558750ca84bea30180cbec727882a1d4889cd1814a36d78":
        raise ValueError("IDE differs from verified 0.25.6. Recheck version, signing certificate and smoke tests.")
    pack = (ROOT / "artifacts/esp32-m23-cache-fix" / PACK).read_bytes()
    if digest(pack) != "14bf6fb404b5f14a344fc55a88fd4ba103ad872b87fd6868dcf3ba2e2cc5d055":
        raise ValueError("Recheck the new pack with apksigner and verify-apk.py before packaging")
    with zipfile.ZipFile(io.BytesIO(pack)) as apk:
        libs = list(ASSETS.glob("*.zip"))
        if len(libs) != 14:
            raise ValueError("Board assets missing")
        for path in libs:
            if apk.read("assets/esp32-libraries/" + path.name) != path.read_bytes():
                raise ValueError("Library source mismatch: " + path.name)
        with zipfile.ZipFile(io.BytesIO(apk.read("assets/esp32-compiler.zip"))) as profile:
            if b"-std=gnu17" not in profile.read("sdk/flags/c_flags").split():
                raise ValueError("C recipe missing")
    return {IDE: ide, PACK: pack}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=ROOT / "artifacts/esp32-m23-reset")
    dest = parser.parse_args().output
    previous = (ROOT / "artifacts/esp32-m15-dependencies" / base["BUNDLE"]).read_bytes()
    if digest(previous) != "54177d7b99d719123485f1c77679a1e0e1b96b0670180df56f1e68e035b7b8b7":
        raise ValueError("Unexpected M15 archive")
    with zipfile.ZipFile(io.BytesIO(previous)) as old:
        files = {name: old.read(name) for name in old.namelist() if name.startswith(("samples/", "firmware/", "docs/"))}
        files["docs/" + base["README"]] = old.read("README.md")
    for phase, projects in (
        ("esp32-m17-c", ["InoWave", "PocketWave", "MixedWave"]),
        ("esp32-m19-hardware", ["MemoryRgb", "BusCheck", "CardInfo", "SignalMeter"]),
        ("esp32-m23-bench", ["OfflineWave", "StandardCheck"]),
        ("esp32-m23-batch-f", ["S3Bench"]),
    ):
        for name in projects:
            folder = TC / phase
            files["samples/" + name + ".zip"] = (folder / (name + ".zip")).read_bytes()
            if name == "PocketWave":
                continue
            image = (folder / (name + ".bin")).read_bytes()
            if len(image) != 4194304 or digest(image) not in (folder / (name + ".log")).read_text(encoding="utf8", errors="replace"):
                raise ValueError("Unverified cross build: " + name)
            if name == "S3Bench" and (b"1020304050\0" not in image or
                    digest(image) != "84c5d13abb5461bc057614c33aff1adbca16b0fcdfb5b9af7b62d85b5acb805b"):
                raise ValueError("Expected the corrected batch F S3Bench firmware")
            if name in ("MixedWave", "MemoryRgb", "S3Bench"):
                files["firmware/" + name + ".bin"] = image
    files.update(verified_payload())
    files["README.md"] = (ROOT / "docs/ESP32-S3-M23-TEST-2026-12-27.md").read_bytes()
    files["S3Bench-Check.html"] = (ROOT / "tools/esp32-android/S3Bench-Check.html").read_bytes()
    files["实机验收记录.md"] = (ROOT / "docs/ESP32-S3-M23-CHECKLIST.md").read_bytes()
    files["ESP32-S3-M23-RESET.md"] = (ROOT / "docs/ESP32-S3-M23-RESET.md").read_bytes()
    files["RELEASE.md"] = (ROOT / "docs/RELEASE-0.25.6-esp32-m23.md").read_bytes()
    for notice in ("LICENSE", "THIRD_PARTY_NOTICES.md"):
        files[notice] = (ROOT / notice).read_bytes()
    products = {name: data for name, data in files.items() if not name.startswith("docs/")}
    files["SHA256SUMS.txt"] = sums(files)
    products[BUNDLE] = archive(files)
    products["SHA256SUMS.txt"] = sums(products)
    for name, data in products.items():
        out = dest / name
        if out.exists() and out.read_bytes() != data:
            raise FileExistsError(f"{out} differs, use --output with a new directory")
    for name, data in products.items():
        out = dest / name
        out.parent.mkdir(parents=True, exist_ok=True)
        if not out.exists():
            with out.open("xb") as stream:
                stream.write(data)
        if out.read_bytes() != data:
            raise ValueError("Read-back mismatch: " + name)
    base["verify"]((dest / BUNDLE).read_bytes(), files)
    print("Verified", len(files), "archive entries and", len(products), "output files")
    print(digest(products[BUNDLE]), BUNDLE)


if __name__ == "__main__":
    main()
