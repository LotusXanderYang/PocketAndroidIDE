"""Package locally verified M15 artifacts. This script never downloads or publishes files."""
import argparse
import hashlib
import io
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
IDE = "pocket-android-ide-0.17.0-m15-debug.apk"
PACK = "arduino-esp32s3-0.7.0-m10-debug.apk"
BUNDLE = "PocketIDE-ESP32S3-M15.zip"
README = "ESP32-S3-M15-TEST-2026-12-26.md"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def sums(items):
    return "".join(f"{digest(data)}  {name}\n" for name, data in sorted(items.items())).encode()


def archive(items, compress=True):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as output:
        for name, data in sorted(items.items()):
            info = zipfile.ZipInfo(name, (2026, 12, 26, 0, 0, 0))
            if compress and not name.endswith((".apk", ".zip")):
                info.compress_type = zipfile.ZIP_DEFLATED
            output.writestr(info, data)
    result = buffer.getvalue()
    verify(result, items)
    return result


def verify(data, items):
    with zipfile.ZipFile(io.BytesIO(data)) as source:
        if sorted(source.namelist()) != sorted(items):
            raise ValueError("unexpected archive entries")
        for name, original in items.items():
            if source.read(name) != original:
                raise ValueError("read-back mismatch: " + name)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("a", type=Path, help="BootCounter-A merged BIN")
    parser.add_argument("b", type=Path, help="BootCounter-B merged BIN")
    parser.add_argument("--output", type=Path, default=ROOT / "artifacts/esp32-m15-dependencies")
    args = parser.parse_args()
    ide = (ROOT / "ide/build/outputs/apk/debug/ide-debug.apk").read_bytes()
    pack = (ROOT / "artifacts/esp32-m13-firmware" / PACK).read_bytes()
    if digest(pack) != "e36bf83053e34828ac30c9f51cba064500ead074cb40cb1a6ecab32153c693df":
        raise ValueError("unexpected compiler pack")
    files = {IDE: ide, PACK: pack, "README.md": (ROOT / "docs" / README).read_bytes()}
    for phase in range(9, 14):
        doc, = (ROOT / "docs").glob(f"ESP32-S3-M{phase}-*-2026-12-26.md")
        files["docs/" + doc.name] = doc.read_bytes()
    samples = ROOT / "examples/esp32s3"
    for name in ("LibraryRgb", "PocketColors", "PocketColors-2.0.0", "BoardReport", "LibraryCheck", "DependencyRgb"):
        inputs = {p.relative_to(samples).as_posix(): p.read_bytes() for p in (samples / name).rglob("*")
                  if p.is_file() and (p.suffix in {".cpp", ".h", ".ino"} or p.name == "library.properties")}
        if not inputs:
            raise ValueError("missing sample " + name)
        files["samples/" + name + ".zip"] = archive(inputs)
    code = (ROOT / "ide/src/main/assets/arduino/counter/main.cpp").read_bytes()
    files["samples/BootCounter.zip"] = archive({"BootCounter/main.cpp": code})
    files["samples/BootCounterB.zip"] = archive({"BootCounter/main.cpp": code.replace(b'version = "A"', b'version = "B"')})
    huge = ROOT / "artifacts/esp32-m10-boards/BoardReport-huge_app.merged.bin"
    for name, path, expected in (
        ("BootCounter-A", args.a, "e5122638d19d8684d654383e500efc5cbf69d8204e0086e21279e08b5430a9c5"),
        ("BootCounter-B", args.b, "7ac764b2d2e60887078ac26776cbc1e90a65095c99d73855a92710cda66ccfd7"),
        ("BoardReport-huge_app", huge, "1961bd4419e856fa372908af377aa5efe77808222230acb9b9c22999a8ada8e6"),
    ):
        image = path.read_bytes()
        if len(image) != 4194304 or digest(image) != expected:
            raise ValueError("unverified fixture " + name)
        files["firmware/" + name + ".bin"] = image
    files["SHA256SUMS.txt"] = sums(files)
    bundle = archive(files)
    products = {IDE: ide, PACK: pack, BUNDLE: bundle}
    products["SHA256SUMS.txt"] = sums(products)
    args.output.mkdir(parents=True, exist_ok=True)
    for name, data in products.items():
        path = args.output / name
        if path.exists() and path.read_bytes() != data:
            raise FileExistsError(f"{path} differs, use --output with a new directory")
    for name, data in products.items():
        path = args.output / name
        if not path.exists():
            with path.open("xb") as stream:
                stream.write(data)
        if path.read_bytes() != data:
            raise ValueError("disk read-back mismatch: " + name)
    verify((args.output / BUNDLE).read_bytes(), files)
    print(f"Verified {len(files)} entries and {len(products)} output files")
    print(products["SHA256SUMS.txt"].decode())


if __name__ == "__main__":
    main()
