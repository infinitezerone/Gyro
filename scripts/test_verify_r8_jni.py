#!/usr/bin/env python3
"""Unit tests for scripts/verify_r8_jni.py."""

from __future__ import annotations

import io
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_r8_jni


def _make_classes_jar(class_names: list[str]) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as jar:
        for name in class_names:
            jar.writestr(name, b"")
    return buf.getvalue()


def _write_native_aar(path: Path, class_names: list[str], proguard: str | None) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("jni/arm64-v8a/libfoo.so", b"so")
        zf.writestr("classes.jar", _make_classes_jar(class_names))
        if proguard is not None:
            zf.writestr("proguard.txt", proguard)


class VerifyR8JniTest(unittest.TestCase):
    def test_native_aar_with_empty_proguard_fails_without_keep_rule(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_native_aar(
                root / "third-party" / "foo-1.0.aar",
                ["com/example/foo/Bar.class"],
                proguard="",
            )
            (root / "core").mkdir()
            (root / "core" / "consumer-rules.pro").write_text("# empty\n", encoding="utf-8")
            violations = verify_r8_jni.check_native_aars(root)
            self.assertEqual(len(violations), 1)
            self.assertIn("com.example.foo", violations[0])

    def test_native_aar_with_empty_proguard_passes_with_keep_rule(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_native_aar(
                root / "third-party" / "foo-1.0.aar",
                ["com/example/foo/Bar.class", "com/example/foo/sub/Baz.class"],
                proguard="# only comments\n",
            )
            (root / "core").mkdir()
            (root / "core" / "consumer-rules.pro").write_text(
                "-keep class com.example.foo.** { *; }\n",
                encoding="utf-8",
            )
            self.assertEqual(verify_r8_jni.check_native_aars(root), [])

    def test_native_aar_with_nonempty_proguard_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_native_aar(
                root / "third-party" / "foo-1.0.aar",
                ["com/example/foo/Bar.class"],
                proguard="-keep class com.example.foo.Bar { *; }\n",
            )
            self.assertEqual(verify_r8_jni.check_native_aars(root), [])

    def test_check_seeds_detects_missing_sherpa_field(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            seeds = Path(tmp) / "seeds.txt"
            seeds.write_text(
                "\n".join(
                    [
                        "dev.gyro.engine.GyroNative",
                        "dev.gyro.engine.GyroNative: void onEvent(int)",
                        "dev.gyro.engine.GyroNative: void onEndFile(int)",
                        "dev.gyro.core.data.repository.ModelArchiveNative",
                        "dev.gyro.core.data.repository.ModelArchiveNative: boolean extract(java.lang.String,java.lang.String,dev.gyro.core.data.repository.ModelArchiveProgress)",
                        "dev.gyro.core.data.repository.ModelArchiveProgress",
                        "dev.gyro.core.data.repository.ModelArchiveProgress: boolean onProgress(long,long)",
                        "dev.gyro.engine.GyroLlamaNative",
                        "dev.gyro.engine.SherpaOnnxSpeechRuntime",
                        "dev.gyro.engine.SherpaOnnxSpeechRuntime: SherpaOnnxSpeechRuntime()",
                        "dev.gyro.engine.LlamaHyMt3Runtime",
                        "dev.gyro.engine.LlamaHyMt3Runtime: LlamaHyMt3Runtime()",
                        "com.k2fsa.sherpa.onnx.VadModelConfig: int sampleRate",
                    ]
                ),
                encoding="utf-8",
            )
            violations = verify_r8_jni.check_seeds("ai", seeds)
            self.assertTrue(any("sileroVadModelConfig" in v for v in violations))
            self.assertTrue(any("OfflineModelConfig" in v for v in violations))

    def test_check_mapping_detects_renamed_class(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            mapping = Path(tmp) / "mapping.txt"
            mapping.write_text(
                "\n".join(
                    [
                        "dev.gyro.engine.GyroNative -> dev.gyro.engine.GyroNative:",
                        "dev.gyro.core.data.repository.ModelArchiveNative -> dev.gyro.core.data.repository.ModelArchiveNative:",
                        "dev.gyro.core.data.repository.ModelArchiveProgress -> a.b:",
                    ]
                ),
                encoding="utf-8",
            )
            violations = verify_r8_jni.check_mapping_no_rename("standard", mapping)
            self.assertEqual(len(violations), 1)
            self.assertIn("ModelArchiveProgress -> a.b", violations[0])


if __name__ == "__main__":
    unittest.main()
