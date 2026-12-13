"""Android speech runtime packaging gates: exact DSO pair, source identity, STL policy, 16 KiB ELF."""

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import struct
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location(
    "android_speech", ROOT / "scripts/verify_speech_android_package.py"
)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
BUILD = ROOT / "scripts/build_android_speech.sh"


def elf(names=(), alignment=16384):
    strings = b"\0" + b"".join(n.encode() + b"\0" for n in names)
    dynamic = [(1, 1 + sum(len(n) + 1 for n in names[:i])) for i in range(len(names))]
    dynamic += [(5, 0x300), (10, len(strings)), (0, 0)]
    result = bytearray(0x300 + len(strings))
    result[:16] = b"\x7fELF\x02\x01\x01" + bytes(9)
    struct.pack_into("<HHIQQQIHHHHHH", result, 16, 3, 183, 1, 0, 64, 0, 0, 64, 56, 2, 0, 0, 0)
    struct.pack_into("<IIQQQQQQ", result, 64, 1, 5, 0, 0, 0, len(result), len(result), alignment)
    struct.pack_into(
        "<IIQQQQQQ", result, 120, 2, 6, 0x200, 0x200, 0, len(dynamic) * 16, len(dynamic) * 16, 8
    )
    for index, entry in enumerate(dynamic):
        struct.pack_into("<qQ", result, 0x200 + index * 16, *entry)
    result[0x300:] = strings
    return bytes(result)


def scratch():
    value = (
        os.environ.get("QUENDERIN_DIFFUSION_TEST_SCRATCH")
        or os.environ.get("RUNNER_TEMP")
        or tempfile.gettempdir()
    )
    return value


class AndroidSpeechPackageTests(unittest.TestCase):
    def with_package(
        self, mutate=lambda _: None, core=None, bundle=False, stamp_update=None, package=True
    ):
        with tempfile.TemporaryDirectory(dir=scratch(), prefix="android-speech-fixture-") as temp:
            root = Path(temp)
            libs = root / "jniLibs"
            (libs / "arm64-v8a").mkdir(parents=True)
            files = {
                "libquenderin_speech.so": core or elf(("libc.so", "libm.so", "libdl.so")),
                "libquenderin_speech_jni.so": elf(("libquenderin_speech.so", "libc.so")),
            }
            lock = json.loads((ROOT / "shared/speech-runtime.json").read_text())
            stamp = {
                "version": 1,
                "revision": lock["revision"],
                "abiVersion": lock["abiVersion"],
                "hexRevision": lock["hex"]["revision"],
                "androidStl": "c++_static",
                "files": {n: hashlib.sha256(b).hexdigest() for n, b in files.items()},
            }
            if stamp_update:
                stamp_update(stamp)
            for name, data in files.items():
                (libs / "arm64-v8a" / name).write_bytes(data)
            (libs / "quenderin-speech-runtime.json").write_text(json.dumps(stamp))
            if not package:
                return module.verify(libs)
            packaged = dict(files)
            mutate(packaged)
            apk = root / ("app.aab" if bundle else "app.apk")
            with zipfile.ZipFile(apk, "w") as output:
                for name, data in packaged.items():
                    output.writestr(
                        ("base/lib/arm64-v8a/" if bundle else "lib/arm64-v8a/") + name, data
                    )
            return module.verify(libs, apk)

    def test_library_directory_alone_verifies(self):
        self.assertEqual(len(self.with_package(package=False)["verified"]), 2)

    def test_apk_and_aab_contain_exact_speech_pair(self):
        self.assertEqual(len(self.with_package()["verified"]), 2)
        self.assertEqual(len(self.with_package(bundle=True)["verified"]), 2)

    def test_missing_packaged_speech_library_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.with_package(lambda files: files.pop("libquenderin_speech.so"), bundle=True)

    def test_stale_packaged_speech_library_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "differs"):
            self.with_package(
                lambda files: files.update({"libquenderin_speech.so": elf(("libc.so",))})
            )

    def test_wrong_source_revision_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "source identity"):
            self.with_package(stamp_update=lambda s: s.update(revision="0" * 40), package=False)

    def test_wrong_abi_hex_or_stamp_version_is_rejected(self):
        for change in ({"abiVersion": 2}, {"hexRevision": "0" * 40}, {"version": 2}):
            with self.assertRaisesRegex(ValueError, "source identity"):
                self.with_package(stamp_update=lambda s, c=change: s.update(c), package=False)

    def test_tampered_library_bytes_fail_checksum(self):
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.with_package(
                stamp_update=lambda s: s["files"].update({"libquenderin_speech_jni.so": "0" * 64}),
                package=False,
            )

    def test_missing_or_stale_jni_bridge_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.with_package(lambda files: files.pop("libquenderin_speech_jni.so"))
        with self.assertRaisesRegex(ValueError, "differs"):
            self.with_package(
                lambda files: files.update({"libquenderin_speech_jni.so": elf(("libc.so",))}),
                bundle=True,
            )

    def test_nested_packaged_library_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "nested"):
            self.with_package(lambda files: files.update({"extra/libquenderin_speech.so": elf()}))

    def test_shared_stl_policy_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "dependency policy"):
            self.with_package(
                stamp_update=lambda s: s.update(androidStl="c++_shared"), package=False
            )
        with self.assertRaisesRegex(ValueError, "shared STL"):
            self.with_package(core=elf(("libc++_shared.so",)))

    def test_openmp_or_other_unpackaged_dependency_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.with_package(core=elf(("libomp.so",)))

    def test_4k_alignment_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "16 KiB"):
            self.with_package(core=elf(alignment=4096))


class AndroidSpeechBuildScriptTests(unittest.TestCase):
    def test_build_flags_keep_runtime_isolated_and_system_only(self):
        text = BUILD.read_text()
        for flag in (
            "-DANDROID_ABI=arm64-v8a",
            "-DANDROID_PLATFORM=android-28",
            "-DANDROID_STL=c++_static",
            "-DGGML_OPENMP=OFF",
            "-DGGML_BACKEND_DL=OFF",
            "-DGGML_NATIVE=OFF",
            "-DQUENDERIN_SPEECH_BUILD_CLI=OFF",
            'prepare_speech_runtime.py" fetch',
            "verify-library",
            "verify_speech_android_package.py",
            "--strip-unneeded",
        ):
            self.assertIn(flag, text)
        self.assertNotIn("verify-model", text)  # never fetches model weights

    def test_release_gradle_requires_speech_runtime(self):
        gradle = (ROOT / "android/app/build.gradle.kts").read_text()
        self.assertIn('runtimeName == "prism" && speechLibDir == null', gradle)
        self.assertIn("scripts/build_android_speech.sh", gradle)

    def test_speech_cmake_keeps_symbols_private_and_16k_aligned(self):
        cmake = (ROOT / "native/speech/CMakeLists.txt").read_text()
        for flag in (
            "--version-script",
            "--exclude-libs,ALL",
            "-Bsymbolic",
            "max-page-size=16384",
            "common-page-size=16384",
            "quenderin_speech_jni",
        ):
            self.assertIn(flag, cmake)

    def run_build(self, *args, env=None):
        merged = {k: v for k, v in os.environ.items() if k != "ANDROID_NDK_HOME"}
        merged.update(env or {})
        return subprocess.run(
            ["bash", str(BUILD), *args], capture_output=True, text=True, env=merged, timeout=30
        )

    def test_existing_relative_and_missing_inputs_are_refused_without_building(self):
        with tempfile.TemporaryDirectory(dir=scratch(), prefix="android-speech-build-") as temp:
            ndk = {"ANDROID_NDK_HOME": temp}
            existing = self.run_build(temp, env=ndk)
            self.assertNotEqual(existing.returncode, 0)
            self.assertIn("preserved", existing.stderr)
            relative = self.run_build("relative/work", env=ndk)
            self.assertNotEqual(relative.returncode, 0)
            self.assertIn("Absolute", relative.stderr)
            jobs = self.run_build(temp + "/new", env={**ndk, "QUENDERIN_SPEECH_BUILD_JOBS": "x"})
            self.assertNotEqual(jobs.returncode, 0)
            self.assertIn("positive integer", jobs.stderr)
            self.assertNotEqual(self.run_build(temp + "/new").returncode, 0)  # no NDK
            self.assertFalse(Path(temp, "new").exists())


if __name__ == "__main__":
    unittest.main()
