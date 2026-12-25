"""Validate AGP standalone APK outputs before publishing them."""
import argparse
import json
from pathlib import Path
import shutil
import zipfile

ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40),
        "x86": (1, 3), "x86_64": (2, 62)}
EXPECTED = {"universal", *ABIS}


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
    outputs = {}
    for element in metadata["elements"]:
        filters = element["filters"]
        if not filters:
            abi = "universal"
        elif len(filters) == 1 and filters[0]["filterType"] == "ABI":
            abi = filters[0]["value"]
        else:
            raise ValueError(f"Unexpected APK filters: {filters}")
        if abi not in EXPECTED or abi in outputs:
            raise ValueError(f"Unexpected or duplicate APK output: {abi}")
        filename = element["outputFile"]
        if Path(filename).name != filename or not filename.endswith(".apk"):
            raise ValueError(f"Invalid APK filename: {filename}")
        outputs[abi] = source / filename
    if set(outputs) != EXPECTED:
        raise ValueError(f"Missing APK outputs: {sorted(EXPECTED - set(outputs))}")
    if len(set(outputs.values())) != len(EXPECTED):
        raise ValueError("Multiple outputs reference the same APK")

    native = {abi: native_libraries(apk) for abi, apk in outputs.items()}
    universal = native["universal"]
    all_libraries = set().union(*universal.values())
    for abi in ABIS:
        missing = all_libraries - universal[abi]
        if missing:
            raise ValueError(f"Native dependencies missing on {abi}: {sorted(missing)}")
        for packaged_abi, libs in native[abi].items():
            expected = universal[abi] if packaged_abi == abi else set()
            if libs != expected:
                raise ValueError(f"{abi} APK: unexpected or missing {packaged_abi} libraries")
    # Pure JVM APKs are also valid: no ABI-specific native libraries are needed.
    for abi in sorted(EXPECTED):
        apk = outputs[abi]
        dest.mkdir(parents=True, exist_ok=True)
        target = dest / f"{prefix}-{abi}.apk"
        shutil.copyfile(apk, target)
        count = sum(map(len, native[abi].values()))
        print(f"Validated {target.name} ({target.stat().st_size:,} bytes, {count} native libraries)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("dest", type=Path)
    parser.add_argument("prefix")
    args = parser.parse_args()
    package(args.source, args.dest, args.prefix)
