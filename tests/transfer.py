"""Generate reproducible SFTP fixtures and verify complete directory trees."""
import argparse
import hashlib
from pathlib import Path
import random
import sys
import zipfile


def generate(root):
    root.mkdir(parents=True)
    rng = random.Random(20261217)
    for folder in ("small", "文件 夹/子目录/空目录", "empty", "data"):
        (root / folder).mkdir(parents=True)
    for i in range(50):
        (root / "small" / f"item-{i:03}.bin").write_bytes(rng.randbytes(i * 67))
    for n in (1, 255, 256, 4095, 4096, 4097, 32767, 32768, 32769, 65535, 65536, 65537,
              8388607, 8388608, 8388609, 16777217):
        (root / "data" / f"{n}.bin").write_bytes(rng.randbytes(n))
    (root / "文件 夹" / "子目录" / "中文 名称🌙.txt").write_bytes("第一行\r\n第二行\n".encode())
    (root / "文件 夹" / "二进制 #100%.dat").write_bytes(bytes(range(256)) * 4097)
    (root / ".hidden").write_bytes(b"\x00hidden\xff")
    (root / "empty.txt").touch()
    (root / "spaces in name.txt").write_bytes(b"\r\n\0\n")
    with zipfile.ZipFile(root / "archive.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(zipfile.ZipInfo("文档/readme.txt"), "PocketSFTP\n")
        archive.writestr(zipfile.ZipInfo("binary.dat"), rng.randbytes(100003))


def manifest(root):
    if not root.is_dir():
        raise ValueError(f"Not a directory: {root}")
    result = {}
    for p in sorted(root.rglob("*")):
        name = p.relative_to(root).as_posix()
        if p.is_symlink():
            raise ValueError(f"Unexpected symlink: {p}")
        if p.is_dir():
            result[name] = None
        else:
            with p.open("rb") as f:
                result[name] = (p.stat().st_size, hashlib.file_digest(f, "sha256").hexdigest())
    return result


def compare(source, destination):
    expected = manifest(source)
    actual = manifest(destination)
    if not expected:
        raise ValueError("Source is empty")
    differences = 0
    for name in sorted(expected.keys() | actual.keys()):
        if name not in actual:
            print("missing", name)
        elif name not in expected:
            print("extra", name)
        elif expected[name] != actual[name]:
            print("mismatch", name, expected[name], actual[name])
        else:
            continue
        differences += 1
    files = [entry for entry in expected.values() if entry is not None]
    print(f"{len(files)} files, {len(expected)-len(files)} directories, "
          f"{sum(entry[0] for entry in files)} bytes, {differences} differences")
    return differences == 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("generate").add_argument("target", type=Path)
    check = commands.add_parser("compare")
    check.add_argument("source", type=Path)
    check.add_argument("destination", type=Path)
    args = parser.parse_args()
    if args.action == "generate":
        generate(args.target)
    else:
        sys.exit(0 if compare(args.source, args.destination) else 1)
