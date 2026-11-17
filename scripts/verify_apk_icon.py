"""Check the installable artifact has a real PNG icon and application label."""
import re
import subprocess
import sys
import zipfile

badging = subprocess.check_output([sys.argv[1], 'dump', 'badging', sys.argv[2]], text=True)
if "application-label:'APK Cloner'" not in badging:
    raise SystemExit('Falta el nombre de la aplicación en el APK')
icons = re.findall(r"application-icon-\d+:'([^']+)'", badging)
if not icons:
    raise SystemExit('Falta el icono de instalación en el APK')
with zipfile.ZipFile(sys.argv[2]) as apk:
    for icon in icons:
        if not icon.endswith('.png') or not apk.read(icon).startswith(b'\x89PNG\r\n\x1a\n'):
            raise SystemExit(f'El icono de instalación debe ser PNG: {icon}')
print('Nombre e iconos PNG del APK verificados')
