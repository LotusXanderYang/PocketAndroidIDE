#!/usr/bin/env python3
"""Create a deterministic source SDK ZIP without Gradle's optional AAR lint dependency."""
from __future__ import annotations

import hashlib
import argparse
import pathlib
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
SOURCES = [
    "pack-sdk/build.gradle",
    "pack-sdk/README.md",
    "pack-sdk/src/main/AndroidManifest.xml",
    "pack-sdk/src/main/aidl/org/pocketide/pack/v1/ILanguagePack.aidl",
    "pack-sdk/src/main/aidl/org/pocketide/pack/v1/ITaskCallback.aidl",
    "pack-sdk/src/main/java/org/pocketide/pack/v1/PackContract.java",
    "LICENSE",
]
OUTPUT = ROOT / "pack-sdk/dist/pack-sdk-v1-source.zip"


def main() -> None:
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--embedded',action='store_true',help='Include the optional embedded-build-v1 extension')
    parser.add_argument('--output',type=pathlib.Path)
    args=parser.parse_args()
    output=args.output or (ROOT/'artifacts/esp32-m2/pack-sdk-embedded-v1-source.zip' if args.embedded else OUTPUT)
    sources=list(SOURCES)
    if args.embedded:
        sources += [
            'pack-sdk/src/main/aidl/org/pocketide/pack/embedded/v1/IEmbeddedBuild.aidl',
            'pack-sdk/src/main/aidl/org/pocketide/pack/embedded/v1/IEmbeddedCallback.aidl',
            'pack-sdk/src/main/java/org/pocketide/pack/embedded/v1/EmbeddedContract.java',
            'docs/language-pack-api/embedded-v1/README.md',
        ]
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise SystemExit(f"Refusing to overwrite existing SDK archive: {output}")
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED,
                         compresslevel=9) as archive:
        for name in sources:
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            archive.writestr(info, (ROOT / name).read_bytes(), compress_type=zipfile.ZIP_DEFLATED,
                             compresslevel=9)
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    print(f"{output} ({output.stat().st_size} bytes) SHA-256 {digest}")


if __name__ == "__main__":
    main()
