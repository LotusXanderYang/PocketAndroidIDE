"""Optional host check. Does not load the Android .so files or the library APKs."""
import importlib.util
import os
from pathlib import Path
from tempfile import TemporaryDirectory

root = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('python_pack_bridge', root/'packs/python/python_pack_bridge.py')
bridge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bridge)

with TemporaryDirectory(dir=root/'.toolchain') as temporary:
    workspace = Path(temporary)
    os.environ['MPLCONFIGDIR'] = str(workspace/'mpl')
    (workspace/'main.py').write_text("""import numpy as np
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt
x = np.arange(256) / 256
y = np.sin(2 * np.pi * 8 * x)
assert np.argmax(np.abs(np.fft.rfft(y))) == 8
plt.plot(x, y)
plt.savefig('wave.png')
plt.close()
print(np.__version__, matplotlib.__version__)
""", encoding='utf-8')
    result = bridge.run({'workspace':temporary, 'entry':'main.py'})
    if result['status'] != 'ok':
        raise RuntimeError(result)
    data = (workspace/'wave.png').read_bytes()
    if not data.startswith(b'\x89PNG\r\n\x1a\n') or len(data) < 1024:
        raise ValueError('Missing PNG output')
    print('Host Python bridge FFT and PNG passed, NumPy/Matplotlib',result['stdout'].strip(),len(data),'bytes')
