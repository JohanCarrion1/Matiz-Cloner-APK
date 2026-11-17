"""Reproducible fixture that crashes when package/provider constants are not adapted."""
import os
import pathlib
import subprocess
import sys
import zipfile

sdk, source, output = map(pathlib.Path, sys.argv[1:])
output.mkdir(parents=True, exist_ok=True)
classes = output / 'classes'
classes.mkdir(exist_ok=True)
dex = output / 'dex'
dex.mkdir(exist_ok=True)
android = sdk / 'platforms/android-34/android.jar'
build = sdk / 'build-tools/34.0.0'
javac = pathlib.Path(os.environ['JAVA_HOME']) / 'bin/javac'
subprocess.run([str(javac), '--release', '8', '-cp', str(android), '-d', str(classes), str(source / 'MainActivity.java')], check=True)
jar = output / 'classes.jar'
with zipfile.ZipFile(jar, 'w') as archive:
    for file in classes.rglob('*.class'):
        archive.write(file, str(file.relative_to(classes)))
subprocess.run([str(build / 'd8'), '--lib', str(android), '--min-api', '26', '--output', str(dex), str(jar)], check=True)
target = output / 'compat-fixture.apk'
subprocess.run([str(build / 'aapt2'), 'link', '-I', str(android), '--manifest', str(source / 'AndroidManifest.xml'), '-o', str(target)], check=True)
with zipfile.ZipFile(target, 'a') as archive:
    archive.write(dex / 'classes.dex', 'classes.dex')
