"""Build complete hardware template projects with the local ESP32-S3 compiler."""
from pathlib import Path
import argparse
import runpy
import zipfile

mixed = runpy.run_path(str(Path(__file__).with_name("test-esp32-mixed.py")))
ROOT = mixed["ROOT"]
ASSETS = ROOT / "packaging/esp32-android/standard-assets/esp32-libraries"
TEMPLATES = ROOT / "ide/src/main/assets/arduino"
PROJECTS = {
    "S3Bench": ("bench", ["Ticker"]),
    "MemoryRgb": ("memoryrgb", ["Preferences"]),
    "BusCheck": ("i2c", ["Wire"]),
    "CardInfo": ("sdinfo", ["FS", "SPI", "SD"]),
    "SignalMeter": ("radio", ["Network", "WiFi"]),
}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=mixed["TC"] / "esp32-m19-hardware")
    parser.add_argument("--only", choices=PROJECTS)
    parser.add_argument("--dependencies", action="store_true", help="Also rebuild the missing-dependency fixtures")
    args = parser.parse_args()
    output = args.output.resolve()
    mixed["setup"](output)
    for name, (folder, libraries) in PROJECTS.items():
        if args.only and args.only != name:
            continue
        files = {"main.cpp": (TEMPLATES / folder / "main.cpp").read_bytes()}
        if folder == "bench":
            for path in ("include/waves.h", "src/waves.c"):
                files[path] = (TEMPLATES / "mixed" / path).read_bytes()
        for library in libraries:
            with zipfile.ZipFile(ASSETS / (library + ".zip")) as z:
                for path in z.namelist():
                    files["libraries/" + path] = z.read(path)
        mixed["build"](output, mixed["archive"](output, name, files))
        if name == "S3Bench" and b"1020304050\0" not in (output / "S3Bench.bin").read_bytes():
            raise RuntimeError("S3Bench is missing its string build ID. Check compiler argument quoting.")
    if args.dependencies:
        for name in ("OfflineWave", "StandardCheck"):
            root = ROOT / "examples/esp32s3" / name
            files = {p.relative_to(root).as_posix(): p.read_bytes() for p in root.rglob("*") if p.is_file()}
            libs = sorted(ASSETS.glob("*.zip")) if name == "StandardCheck" else [
                mixed["TC"] / "esp32-m17-c/PocketWave.zip", ASSETS / "SD.zip", ASSETS / "SPI.zip", ASSETS / "FS.zip"]
            mixed["build"](output, mixed["archive"](output, name, files), libs)


if __name__ == "__main__":
    main()
