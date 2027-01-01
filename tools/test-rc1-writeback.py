"""Exercise the shipped Python bridge and IDE fixture on the host. No Binder or Android JNI here."""
import ast
import hashlib
import io
import json
from pathlib import Path
import re
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
validator = (root/'ide/src/main/java/com/example/pocketpythonide/PackValidator.java').read_text('utf-8')
fixture = validator.split('static void testWriteback(', 1)[1].split('String script = ', 1)[1].split('Files.write(entry', 1)[0]
script = ''.join(ast.literal_eval(token) for token in re.findall(r'"(?:\\.|[^"\\])*"', fixture))
with zipfile.ZipFile(root/'packs/python/build/outputs/apk/release/python-release-unsigned.apk') as apk:
    lock = json.loads(apk.read('assets/runtime.json'))
    with zipfile.ZipFile(io.BytesIO(apk.read('assets/runtime.zip'))) as payload:
        bridge = payload.read('usr/lib/python3.14/site-packages/python_pack_bridge.py')
if (hashlib.sha256(bridge).hexdigest() != lock['bridge_sha256'] or
        bridge != (root/'packs/python/python_pack_bridge.py').read_bytes()):
    raise ValueError('Unexpected Python bridge')
scope = {'__name__': 'python_pack_bridge'}
exec(compile(bridge, 'python_pack_bridge.py', 'exec'), scope)
with tempfile.TemporaryDirectory(dir=root/'.toolchain') as temporary:
    work = Path(temporary)
    (work/'existing.txt').write_text('before', encoding='ascii')
    (work/'fixture.py').write_text(script, encoding='utf-8')
    result = scope['run']({'workspace': temporary, 'entry': 'fixture.py'})
    if (result['status'] != 'ok' or (work/'existing.txt').read_bytes() != b'before-after'
            or (work/'created.txt').read_bytes() != b'ok'):
        raise ValueError(result)
    print('Host bridge passed: existing file modified and new file created')
