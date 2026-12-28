"""Check a local M23 delivery without Gradle or the Android SDK."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import zipfile


def sha(data):
    return hashlib.sha256(data).hexdigest()


def check(ok, what):
    if not ok:
        raise ValueError(what)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--sha256", default="7323f4cffb18bd7f500973d9f1e207f58c947048f6bc01a801a759a6bfb8020d")
    path = parser.parse_args()
    data = path.archive.read_bytes()
    check(sha(data) == path.sha256.lower(), "Whole ZIP checksum differs")
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        check(z.testzip() is None and len(z.namelist()) == len(set(z.namelist())), "ZIP structure")
        checks = {line[66:]: line[:64] for line in z.read("SHA256SUMS.txt").decode().splitlines()}
        check(set(z.namelist()) == set(checks) | {"SHA256SUMS.txt"}, "ZIP manifest coverage")
        for name, expected in checks.items():
            check(sha(z.read(name)) == expected, name)
        print("Verified outer hash, ZIP CRCs and", len(checks), "inner checksums")
        samples = [name for name in checks if name.startswith("samples/")]
        firmware = [name for name in checks if name.startswith("firmware/")]
        check(len(samples) == 18 and len(firmware) == 6, "Samples and images")
        for name in firmware:
            image = z.read(name)
            check(len(image) == 4194304 and image[0] == image[65536] == 0xe9, name)
        for name in samples:
            with zipfile.ZipFile(io.BytesIO(z.read(name))) as sample:
                check(sample.testzip() is None, name)
        ide_name, = [name for name in checks if name.startswith("pocket-android-ide-")]
        pack_name, = [name for name in checks if name.startswith("arduino-esp32s3-")]
        with zipfile.ZipFile(io.BytesIO(z.read(ide_name))) as ide, zipfile.ZipFile(io.BytesIO(z.read(pack_name))) as pack:
            manifest = json.loads(pack.read("assets/compiler-manifest.json"))
            check(sha(pack.read("assets/esp32-compiler.zip")) == manifest["sha256"], "Compiler resources")
            check(len(manifest["programs"]) == 11, "Number of compiler programs")
            for program, expected in manifest["programs"].items():
                check(sha(pack.read("lib/arm64-v8a/" + program)) == expected["sha256"], program)
            libs = {}
            for name in pack.namelist():
                if not name.startswith("assets/esp32-libraries/") or not name.endswith(".zip"):
                    continue
                with zipfile.ZipFile(io.BytesIO(pack.read(name))) as lib:
                    libs[Path(name).stem] = {key: lib.read(key) for key in lib.namelist()}
            check(len(libs) == 14, "Board libraries")
            templates = {"S3Bench": "bench", "MixedWave": "mixed", "MemoryRgb": "memoryrgb",
                         "BusCheck": "i2c", "CardInfo": "sdinfo", "SignalMeter": "radio"}
            for name, folder in templates.items():
                with zipfile.ZipFile(io.BytesIO(z.read("samples/" + name + ".zip"))) as sample:
                    for key in sample.namelist():
                        root, rel = key.split("/", 1)
                        check(root == name, key)
                        if rel.startswith("libraries/"):
                            path = rel.split("/", 1)[1]
                            original = libs[path.split("/", 1)[0]][path]
                        else:
                            source = "mixed" if folder == "bench" and rel != "main.cpp" else folder
                            original = ide.read("assets/arduino/" + source + "/" + rel)
                        check(sample.read(key) == original, key)
            print("Verified 11 compiler tools, 14 libraries, 6 templates, 18 nested ZIPs and 6 image headers")
            print("Payload integrity only. Device execution and APK signatures require separate checks.")


if __name__ == "__main__":
    main()
