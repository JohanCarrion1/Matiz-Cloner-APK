"""Keep Android versionCode ordered with semantic x.y.z personal releases."""
import json
import re
import sys


def parse(value):
    if not re.fullmatch(r'[1-9][0-9]*\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)', value):
        raise ValueError('Usa una versión como 1.1.1, sin ceros iniciales')
    major, minor, patch = map(int, value.split('.'))
    if not (1 <= major <= 2100 and 0 <= minor <= 999 and 0 <= patch <= 999):
        raise ValueError('Versión fuera del rango permitido de Android')
    return major * 1_000_000 + minor * 1000 + patch


if __name__ == '__main__':
    code = parse(sys.argv[1])
    if len(sys.argv) > 2:
        for release in json.load(open(sys.argv[2])):
            tag = release['tagName'].removeprefix('v')
            try:
                previous = parse(tag)
            except ValueError:
                continue
            if code <= previous:
                raise SystemExit(f'La versión debe ser posterior a {tag}')
    print(f'versionName={sys.argv[1]} versionCode={code}')
