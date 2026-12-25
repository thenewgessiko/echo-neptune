"""Validate a single universal APK before publishing it."""
import argparse
import json
from pathlib import Path
import shutil
import zipfile

ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40),
        "x86": (1, 3), "x86_64": (2, 62)}


def native_libraries(apk):
    """Check that the native ELF ABI matches its packaging directory."""
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if "AndroidManifest.xml" not in names or "classes.dex" not in names:
            raise ValueError(f"{apk.name}: not a complete standalone APK")
        libs = {abi: set() for abi in ABIS}
        for name in names:
            parts = name.split("/")
            if len(parts) != 3 or parts[0] != "lib" or not name.endswith(".so"):
                continue
            _, abi, lib = parts
            if abi not in ABIS:
                raise ValueError(f"{apk.name}: unexpected native ABI {abi}")
            with archive.open(name) as stream:
                header = stream.read(20)
            if (len(header) != 20 or header[:4] != b"\x7fELF" or
                    header[5] != 1 or
                    (header[4], int.from_bytes(header[18:20], "little")) != ABIS[abi]):
                raise ValueError(f"{apk.name}: ELF mismatch in {name}")
            if lib in libs[abi]:
                raise ValueError(f"{apk.name}: duplicate native library {name}")
            libs[abi].add(lib)
        return libs


def package(source, dest, prefix):
    metadata = json.loads((source / "output-metadata.json").read_text())
    elements = metadata["elements"]
    if len(elements) != 1 or elements[0]["filters"]:
        raise ValueError("Expected exactly one universal APK with no ABI filters")
    filename = elements[0]["outputFile"]
    if Path(filename).name != filename or not filename.endswith(".apk"):
        raise ValueError(f"Invalid APK filename: {filename}")
    apk = source / filename
    if set(source.glob("*.apk")) != {apk}:
        raise ValueError("Unexpected additional APKs in the build output")
    universal = native_libraries(apk)
    all_libraries = set().union(*universal.values())
    if not all_libraries:
        # A JVM-only APK requires no architecture-specific native code.
        print("No native .so libraries found; APK has no native ABI restriction.")
    else:
        for abi in ABIS:
            missing = all_libraries - universal[abi]
            if missing:
                raise ValueError(f"Native dependencies missing on {abi}: {sorted(missing)}")
            print(f"{abi}: {len(universal[abi])} validated native libraries")
    dest.mkdir(parents=True, exist_ok=True)
    target = dest / f"{prefix}-universal.apk"
    shutil.copyfile(apk, target)
    print(f"Validated {target.name} ({target.stat().st_size:,} bytes)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("dest", type=Path)
    parser.add_argument("prefix")
    args = parser.parse_args()
    package(args.source, args.dest, args.prefix)
