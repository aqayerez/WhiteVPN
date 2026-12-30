#!/usr/bin/env python3
"""Fail-closed checks for the pinned WhiteAestherMobile Android JNI library.

This validates the actual JNI exports used by RezVpN's intentionally narrow
NativeAetherBridge (version + local config validation) and ELF dependency
closure. It does not run the tunnel or alter protocol/cryptographic code.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys

UPSTREAM_REV = "092d568cd866f4225b6970e315bfbbe58b193bec"
JNI_CLASS = "Java_com_whitedns_whiteaesther_core_NativeAetherBridge_"
REQUIRED_EXPORTS = (JNI_CLASS + "nativeVersion", JNI_CLASS + "validateConfig")
ABI_MACHINES = {
    "armeabi-v7a": (40, 1),  # EM_ARM, ELFCLASS32
    "arm64-v8a": (183, 2),   # EM_AARCH64, ELFCLASS64
    "x86_64": (62, 2),       # EM_X86_64, ELFCLASS64
}
# Android's public platform libraries commonly needed by Rust cdylibs. Any
# other DT_NEEDED library must be shipped beside Aether's JNI library.
ANDROID_SYSTEM_LIBS = frozenset({
    "libandroid.so", "libc.so", "libdl.so", "liblog.so", "libm.so",
    "libz.so", "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so",
    "libOpenSLES.so", "libvulkan.so", "libmediandk.so", "libjnigraphics.so",
    "libnativewindow.so", "libaaudio.so", "libcamera2ndk.so", "libsync.so",
    "libatomic.so", "libgcc.so", "libunwind.so",
})
NEEDED_RE = re.compile(r"Shared library: \[(.+?)\]")


class VerificationError(RuntimeError):
    """A required Aether native artifact or invariant is missing."""


def verify_elf_header(path: Path, abi: str) -> str:
    data = path.read_bytes()
    if len(data) < 20 or data[:4] != b"\x7fELF":
        raise VerificationError(f"{path}: not a complete ELF binary")
    if data[5] != 1:
        raise VerificationError(f"{path}: ELF must be little-endian")
    try:
        expected_machine, expected_class = ABI_MACHINES[abi]
    except KeyError as exc:
        raise VerificationError(f"unsupported Android ABI: {abi}") from exc
    if data[4] != expected_class:
        raise VerificationError(f"{path}: ELF class does not match {abi}")
    if struct.unpack_from("<H", data, 18)[0] != expected_machine:
        raise VerificationError(f"{path}: ELF machine does not match {abi}")
    if struct.unpack_from("<H", data, 16)[0] != 3:  # ET_DYN
        raise VerificationError(f"{path}: expected an ET_DYN shared library")
    return hashlib.sha256(data).hexdigest()


def resolve_readelf() -> str:
    explicit = os.environ.get("READELF")
    if explicit:
        return explicit
    roots = []
    for env_name in ("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT", "ANDROID_NDK"):
        value = os.environ.get(env_name)
        if value:
            roots.append(Path(value))
    sdk_value = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk_value:
        roots.extend(sorted((Path(sdk_value) / "ndk").glob("*")))
    candidates = []
    for root in roots:
        candidates.extend(root.glob("toolchains/llvm/prebuilt/*/bin/llvm-readelf"))
        candidates.extend(root.glob("toolchains/llvm/prebuilt/*/bin/llvm-readelf-*"))
    if candidates:
        return str(sorted(candidates)[-1])
    host = shutil.which("readelf")
    if host:
        return host
    raise VerificationError("llvm-readelf/readelf not found; set READELF or ANDROID_NDK_HOME")


def inspect_library(base: Path, abi: str, tool: str) -> dict[str, str]:
    path = base / abi / "libwhiteaesther_core.so"
    if not path.is_file() or path.stat().st_size == 0:
        raise VerificationError(f"missing Aether JNI library: {path}")
    digest = verify_elf_header(path, abi)
    dynamic = subprocess.check_output([tool, "-d", str(path)], text=True, stderr=subprocess.STDOUT)
    dependencies = NEEDED_RE.findall(dynamic)
    if not dependencies:
        raise VerificationError(f"{path}: no DT_NEEDED dependencies reported")
    for name in dependencies:
        if Path(name).name != name:
            raise VerificationError(f"{path}: invalid DT_NEEDED name {name!r}")
        if name not in ANDROID_SYSTEM_LIBS:
            dependency_path = base / abi / name
            if not dependency_path.is_file():
                raise VerificationError(f"{path}: unresolved dependency {name}; package it under {abi}/ or verify it is an Android system library")
            verify_elf_header(dependency_path, abi)

    symbols = subprocess.check_output([tool, "--dyn-syms", "-W", str(path)], text=True, stderr=subprocess.STDOUT)
    missing = [symbol for symbol in REQUIRED_EXPORTS if symbol not in symbols]
    if missing:
        raise VerificationError(f"{path}: missing JNI export(s): {', '.join(missing)}")
    return {"sha256": digest, "dependencies": ",".join(dependencies), "exports": ",".join(REQUIRED_EXPORTS)}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", type=Path, default=Path(__file__).resolve().parents[1] / "app/build/generated/aether/jniLibs", help="cargo-ndk output root")
    parser.add_argument("--abi", choices=tuple(ABI_MACHINES), action="append", help="ABI to check (repeatable; default: all supported Aether ABIs)")
    parser.add_argument("--readelf", help="readelf/llvm-readelf executable; overrides READELF")
    args = parser.parse_args(argv)
    abis = args.abi or list(ABI_MACHINES)
    try:
        tool = args.readelf or resolve_readelf()
        result = {abi: inspect_library(args.base, abi, tool) for abi in abis}
    except (OSError, subprocess.CalledProcessError, VerificationError) as exc:
        print(f"Aether native verification failed: {exc}", file=sys.stderr)
        return 1
    print(json.dumps({"upstream_revision": UPSTREAM_REV, "verified": result}, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
