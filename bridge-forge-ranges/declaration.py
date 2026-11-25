"""Manual-loader bounds for reviewed Forge families; not installer selectors."""
import re


HISTORICAL = '0.1.20'
CURRENT = '0.1.21'


def forge_range(mc, low, high, version):
    if version not in (CURRENT, HISTORICAL):
        raise ValueError(f'No loader policy for bridge {version}')
    # 49.0.3 already targets a different game from 49.0.2.
    if version == HISTORICAL or mc == '1.20.3':
        return f'[{low},{high}]'
    major, minor, _ = map(int, high.split('.'))
    return f'[{low},{major}.{minor + 1}.0)'


def admits_forge(declared, loader):
    """Probe preflight only: accept the exact and bounded numeric forms we package."""
    coordinate = r'[0-9]+\.[0-9]+\.[0-9]+'
    if not re.fullmatch(coordinate, loader):
        return False
    if declared == f'[{loader}]':
        return True
    span = re.fullmatch(rf'\[({coordinate}),({coordinate})(\]|\))', declared)
    if not span:
        return False
    def parts(v):
        return tuple(map(int, v.split('.')))
    low, high, bound = span.groups()
    value = parts(loader)
    return parts(low) <= value and (value < parts(high) or (bound == ']' and value == parts(high)))
