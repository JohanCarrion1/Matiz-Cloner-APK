"""Create deterministic test APKs with the installed Android SDK; no prebuilt binaries."""
import pathlib
import subprocess
import sys
import zipfile

sdk, source, output = map(pathlib.Path, sys.argv[1:])
output.mkdir(parents=True, exist_ok=True)
aapt = sdk / "build-tools/34.0.0/aapt2"
android = sdk / "platforms/android-34/android.jar"
for name in ("base", "split"):
    target = output / (name + ".apk")
    subprocess.run([str(aapt), "link", "-I", str(android), "--manifest",
                    str(source / (name + ".xml")), "-o", str(target)], check=True)
    if name == "base":
        with zipfile.ZipFile(target, "a") as apk:
            apk.writestr("lib/arm64-v8a/libfixture.so", b"fixture" * 32,
                         compress_type=zipfile.ZIP_STORED)
