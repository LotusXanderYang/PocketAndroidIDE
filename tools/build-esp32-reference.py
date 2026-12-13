"""Build a desktop reference fixture; this is NOT the Android compiler backend.

Consumes an already installed Arduino CLI and core. Never uploads to any device.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
FQBN = ("esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashMode=qio,"
        "FlashSize=4M,PartitionScheme=default,PSRAM=disabled")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cli", required=True, type=Path)
    parser.add_argument("--config", type=Path, help="Optional existing Arduino CLI config")
    args = parser.parse_args()
    cli = [str(args.cli.resolve())]
    if args.config:
        cli += ["--config-file", str(args.config.resolve())]
    version = subprocess.check_output(cli + ["version"], text=True).strip()
    platforms = json.loads(subprocess.check_output(cli + ["core", "list", "--format", "json"], text=True))
    if isinstance(platforms, dict):
        platforms = platforms.get("platforms", [])
    if not any(p.get("id") == "esp32:esp32" and p.get("installed_version") == "3.0.7" for p in platforms):
        raise SystemExit("Install reference core first: arduino-cli core install esp32:esp32@3.0.7 "
                         "--additional-urls https://espressif.github.io/arduino-esp32/package_esp32_index.json")
    output = ROOT / ".toolchain/esp32-m0/reference-build"
    output.mkdir(parents=True, exist_ok=True)
    subprocess.run(cli + ["compile", "--fqbn", FQBN, "--build-path", str(output),
                         str(ROOT / "esp32-probe/examples/UsbHello")], check=True)
    merged = output / "UsbHello.ino.merged.bin"
    if not merged.is_file():
        raise SystemExit("Official merged image missing; do not substitute app.bin")
    result = ROOT / "artifacts/esp32-m0/reference"
    result.mkdir(parents=True, exist_ok=True)
    destination = result / "UsbHello.ino.merged.bin"
    shutil.copyfile(merged, destination)
    metadata = {"purpose": "desktop-reference-only", "desktopCompilationVerified": True,
                "androidCompilationVerified": False, "hardwareFlashingVerified": False,
                "chip": "esp32s3", "core": "3.0.7", "cli": version, "fqbn": FQBN,
                "offset": 0, "bytes": destination.stat().st_size,
                "sha256": hashlib.sha256(destination.read_bytes()).hexdigest(),
                "sketchSha256": hashlib.sha256((ROOT / "esp32-probe/examples/UsbHello/UsbHello.ino").read_bytes()).hexdigest()}
    (result / "reference-build.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(metadata, indent=2))


if __name__ == "__main__":
    main()
