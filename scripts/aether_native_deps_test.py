"""Unit tests for aether_native_deps.py; no Android SDK or Aether build needed."""
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import aether_native_deps as verifier


class AetherNativeDepsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.abi = "x86_64"
        self.library = self.base / self.abi / "libwhiteaesther_core.so"
        self.library.parent.mkdir(parents=True)
        self.library.write_bytes(self.elf("x86_64"))

    @staticmethod
    def elf(abi):
        machine, elf_class = verifier.ABI_MACHINES[abi]
        # Minimal valid ET_DYN ELF identification/header fields consumed by
        # the verifier. readelf's dynamic/symbol output is mocked below.
        data = bytearray(64)
        data[:4] = b"\x7fELF"
        data[4:7] = bytes((elf_class, 1, 1))
        struct.pack_into("<H", data, 16, 3)  # ET_DYN
        struct.pack_into("<H", data, 18, machine)
        return bytes(data)

    @staticmethod
    def fake_readelf(argv, text=True, stderr=None):
        if argv[1] == "-d":
            return " 0x1 (NEEDED) Shared library: [liblog.so]\n"
        if argv[1] == "--dyn-syms":
            return " " + "\n ".join(verifier.REQUIRED_EXPORTS) + "\n"
        raise AssertionError(f"unexpected readelf invocation: {argv}")

    @patch.object(verifier.subprocess, "check_output", side_effect=fake_readelf)
    def test_accepts_pinned_bridge_exports_and_android_system_dependency(self, _readelf):
        result = verifier.inspect_library(self.base, self.abi, "readelf")
        self.assertEqual(result["sha256"], verifier.verify_elf_header(self.library, self.abi))
        self.assertIn("liblog.so", result["dependencies"])
        self.assertEqual(result["exports"].split(","), list(verifier.REQUIRED_EXPORTS))

    @patch.object(verifier.subprocess, "check_output", side_effect=fake_readelf)
    def test_rejects_wrong_abi_even_if_readelf_would_succeed(self, _readelf):
        self.library.write_bytes(self.elf("armeabi-v7a"))
        with self.assertRaisesRegex(verifier.VerificationError, "ELF class does not match"):
            verifier.inspect_library(self.base, self.abi, "readelf")

    @patch.object(verifier.subprocess, "check_output", side_effect=lambda argv, **_: "Shared library: [libmissing-aether.so]" if argv[1] == "-d" else " ".join(verifier.REQUIRED_EXPORTS))
    def test_rejects_unresolved_nonplatform_dependency(self, _readelf):
        with self.assertRaisesRegex(verifier.VerificationError, "unresolved dependency libmissing-aether.so"):
            verifier.inspect_library(self.base, self.abi, "readelf")

    @patch.object(verifier.subprocess, "check_output", side_effect=lambda argv, **_: "Shared library: [liblog.so]" if argv[1] == "-d" else verifier.REQUIRED_EXPORTS[0])
    def test_rejects_missing_required_jni_export(self, _readelf):
        with self.assertRaisesRegex(verifier.VerificationError, "validateConfig"):
            verifier.inspect_library(self.base, self.abi, "readelf")

    def test_rejects_missing_library(self):
        self.library.unlink()
        with self.assertRaisesRegex(verifier.VerificationError, "missing Aether JNI library"):
            verifier.inspect_library(self.base, self.abi, "readelf")

    def test_accepts_packaged_private_dependency_with_matching_abi(self):
        (self.library.parent / "libaether_support.so").write_bytes(self.elf(self.abi))
        fake = lambda argv, **_: "Shared library: [libaether_support.so]" if argv[1] == "-d" else " ".join(verifier.REQUIRED_EXPORTS)
        with patch.object(verifier.subprocess, "check_output", side_effect=fake):
            result = verifier.inspect_library(self.base, self.abi, "readelf")
        self.assertIn("libaether_support.so", result["dependencies"])

    def test_rejects_packaged_private_dependency_with_wrong_abi(self):
        (self.library.parent / "libaether_support.so").write_bytes(self.elf("armeabi-v7a"))
        fake = lambda argv, **_: "Shared library: [libaether_support.so]" if argv[1] == "-d" else " ".join(verifier.REQUIRED_EXPORTS)
        with patch.object(verifier.subprocess, "check_output", side_effect=fake):
            with self.assertRaisesRegex(verifier.VerificationError, "ELF class does not match"):
                verifier.inspect_library(self.base, self.abi, "readelf")


if __name__ == "__main__":
    unittest.main()
