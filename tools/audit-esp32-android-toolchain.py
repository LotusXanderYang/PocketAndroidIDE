"""Read-only preflight for Android-hosted ESP32-S3 compiler candidates.

Never executes a downloaded binary. A static pass does not prove compilation works.
"""
import argparse
import json
from pathlib import Path
import struct

ROOT = Path(__file__).resolve().parents[1]
REQUIRED = ("xtensa-esp32s3-elf-gcc", "xtensa-esp32s3-elf-g++", "xtensa-esp32s3-elf-as",
            "xtensa-esp32s3-elf-ld", "xtensa-esp32s3-elf-objcopy", "cc1", "cc1plus")


def elf_host(path):
    with path.open("rb") as stream:
        header = stream.read(64)
        if len(header) != 64 or header[:6] != b"\x7fELF\x02\x01":
            return {"error": "not ELF64 little-endian"}
        machine = struct.unpack_from("<H", header, 18)[0]
        offset = struct.unpack_from("<Q", header, 32)[0]
        entry_size, count = struct.unpack_from("<HH", header, 54)
        if entry_size < 56 or count > 1024 or offset + entry_size * count > path.stat().st_size:
            return {"error": "invalid program headers"}
        interpreter = None
        for i in range(count):
            stream.seek(offset + i * entry_size)
            program = stream.read(56)
            if struct.unpack_from("<I", program)[0] == 3:
                position, length = struct.unpack_from("<Q", program, 8)[0], struct.unpack_from("<Q", program, 32)[0]
                if length > 4096 or position + length > path.stat().st_size:
                    return {"error": "invalid interpreter"}
                stream.seek(position)
                interpreter = stream.read(length).rstrip(b"\0").decode("ascii", errors="replace")
        error = None
        if machine != 183:
            error = "host is not AArch64"
        elif interpreter not in (None, "/system/bin/linker64"):
            error = "host loader is not Android linker64; Linux ARM64 is not an Android toolchain"
        return {"machine": machine, "interpreter": interpreter, "error": error}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT / ".toolchain/esp32-android")
    parser.add_argument("--report", type=Path, default=ROOT / ".toolchain/esp32-m0/android-toolchain-report.json")
    args = parser.parse_args()
    items = {}
    if args.root.is_dir():
        for name in REQUIRED:
            paths = sorted(p for p in args.root.rglob(name) if p.is_file())
            items[name] = [{"path": str(p), **elf_host(p)} for p in paths]
    else:
        items = {name: [] for name in REQUIRED}
    missing = [name for name in REQUIRED if not items.get(name)]
    failed = any(item["error"] for values in items.values() for item in values)
    report = {"chip": "esp32s3", "missing": missing, "binaries": items,
              "staticPrerequisitesPassed": not missing and not failed,
              "androidCompilationVerified": False,
              "remainingChecks": ["ELF dependency closure and Android API symbols", "16 KB PT_LOAD alignment",
                                  "installed nativeLibraryDir execution and GCC helper resolution",
                                  "Arduino preprocessing and ELF/BIN generation on a physical Android device"]}
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0 if report["staticPrerequisitesPassed"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
