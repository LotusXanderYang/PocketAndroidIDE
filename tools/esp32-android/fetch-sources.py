"""Fetch pinned source archives only; execute no downloaded programs."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import urllib.request

ROOT = Path(__file__).resolve().parents[2]


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--cache', type=Path, default=ROOT / '.toolchain/esp32-android-port/sources')
    args = parser.parse_args()
    lock = json.loads((ROOT / 'packaging/esp32-android/source-lock.json').read_text())
    args.cache.mkdir(parents=True, exist_ok=True)

    def fetch(item):
        target = args.cache / item['archive']
        if target.exists():
            if digest(target) != item['sha256']:
                raise RuntimeError('Cached archive changed: ' + str(target))
            print('Verified cache: ' + item['name'], flush=True)
            return
        partial = target.with_name(target.name + '.part')
        with urllib.request.urlopen(item['url'], timeout=60) as response, partial.open('wb') as out:
            while chunk := response.read(1024 * 1024):
                out.write(chunk)
        if digest(partial) != item['sha256']:
            raise RuntimeError('Downloaded archive digest mismatch: ' + item['name'])
        partial.replace(target)
        print('Verified download: ' + item['name'], flush=True)

    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(fetch, lock['sources']))


if __name__ == '__main__':
    main()
