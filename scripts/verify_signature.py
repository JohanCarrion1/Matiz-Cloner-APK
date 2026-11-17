"""Reject downloadable APKs that change the permanent certificate or requested version."""
import re
import subprocess
import sys
from pathlib import Path

signer, aapt, apk, version = sys.argv[1:]
pinned = dict(line.split('=', 1) for line in Path('signing.properties').read_text().splitlines() if '=' in line)['certificateSha256']
output = subprocess.check_output([signer, 'verify', '--print-certs', apk], text=True)
certificates = re.findall(r'Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)', output)
if certificates != [pinned]:
    raise SystemExit('Firma distinta a la identidad permanente: no se entrega este APK')
badging = subprocess.check_output([aapt, 'dump', 'badging', apk], text=True)
if "name='com.apkcloner.app'" not in badging or f"versionName='{version}'" not in badging:
    raise SystemExit('El paquete o la versión no coinciden con la descarga solicitada')
print(f'Firma permanente verificada · com.apkcloner.app · {version} · SHA-256 {pinned}')
