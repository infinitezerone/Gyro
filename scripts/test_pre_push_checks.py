#!/usr/bin/env python3
"""Tests for shared pre-push path classification and deletion handling.

Run: python3 scripts/test_pre_push_checks.py
"""

from __future__ import annotations

import io
import os
import sys
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import pre_push_checks as ppc  # noqa: E402


class ClassificationTest(unittest.TestCase):
    def test_android_paths(self) -> None:
        self.assertTrue(ppc.touches_android_sources(["app/src/main/kotlin/Foo.kt"]))
        self.assertTrue(ppc.touches_android_sources(["core/ui/src/main/res/values/strings.xml"]))
        self.assertFalse(ppc.touches_android_sources(["crates/gyro-engine/src/lib.rs"]))
        self.assertFalse(ppc.touches_android_sources(["scripts/jj_guard.py"]))

    def test_rust_paths(self) -> None:
        self.assertTrue(ppc.touches_rust_sources(["crates/gyro-engine/src/frame_extract.rs"]))
        self.assertTrue(ppc.touches_rust_sources(["Cargo.toml"]))
        self.assertTrue(ppc.touches_rust_sources(["foo/Cargo.toml"]))
        self.assertFalse(ppc.touches_rust_sources(["app/src/main/kotlin/Foo.kt"]))


class PrePushStdinTest(unittest.TestCase):
    def test_parse_and_detect_deletion_only(self) -> None:
        stdin = (
            "refs/heads/topic 0000000000000000000000000000000000000000 "
            "refs/heads/topic 0123456789abcdef0123456789abcdef01234567\n"
        )
        updates = ppc.parse_pre_push_updates(stdin)
        self.assertEqual(len(updates), 1)
        self.assertTrue(ppc.is_deletion_only(updates))

    def test_mixed_update_is_not_deletion_only(self) -> None:
        stdin = (
            "refs/heads/topic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa "
            "refs/heads/topic bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\n"
            "refs/heads/old 0000000000000000000000000000000000000000 "
            "refs/heads/old cccccccccccccccccccccccccccccccccccccccc\n"
        )
        updates = ppc.parse_pre_push_updates(stdin)
        self.assertFalse(ppc.is_deletion_only(updates))

    def test_empty_stdin_is_not_deletion_only(self) -> None:
        self.assertFalse(ppc.is_deletion_only([]))


class HookGateDispatchTest(unittest.TestCase):
    def test_deletion_only_skips_gates(self) -> None:
        stdin = (
            "(delete) 0000000000000000000000000000000000000000 "
            "refs/heads/topic 0123456789abcdef0123456789abcdef01234567\n"
        )
        with mock.patch.object(ppc, "run_rust_fmt") as fmt:
            self.assertEqual(ppc.run_hook_gates(stdin), 0)
            fmt.assert_not_called()

    def test_skip_env_skips_gates(self) -> None:
        stdin = (
            "refs/heads/topic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa "
            "refs/heads/topic bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\n"
        )
        with mock.patch.dict(os.environ, {ppc.SKIP_GATES_ENV: "1"}):
            with mock.patch.object(ppc, "run_rust_fmt") as fmt:
                self.assertEqual(ppc.run_hook_gates(stdin), 0)
                fmt.assert_not_called()

    def test_docs_only_push_still_runs_fmt(self) -> None:
        stdin = (
            "refs/heads/topic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa "
            "refs/heads/topic bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\n"
        )
        env = os.environ.copy()
        env.pop(ppc.SKIP_GATES_ENV, None)
        with mock.patch.dict(os.environ, env, clear=True):
            with mock.patch.object(ppc, "changed_files_for_updates", return_value=["README.md"]):
                with mock.patch.object(ppc, "run_rust_fmt") as fmt:
                    with mock.patch.object(ppc, "run_rust_lint_and_tests") as rust:
                        with mock.patch.object(ppc, "run_android_pre_push_checks") as android:
                            self.assertEqual(ppc.run_hook_gates(stdin), 0)
                            fmt.assert_called_once()
                            rust.assert_not_called()
                            android.assert_not_called()

    def test_android_push_runs_detekt_and_lint(self) -> None:
        stdin = (
            "refs/heads/topic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa "
            "refs/heads/topic bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\n"
        )
        env = os.environ.copy()
        env.pop(ppc.SKIP_GATES_ENV, None)
        with mock.patch.dict(os.environ, env, clear=True):
            with mock.patch.object(
                ppc, "changed_files_for_updates", return_value=["app/src/main/kotlin/Foo.kt"]
            ):
                with mock.patch.object(ppc, "run_rust_fmt"):
                    with mock.patch.object(ppc, "run_rust_lint_and_tests") as rust:
                        with mock.patch.object(ppc, "run_android_pre_push_checks") as android:
                            self.assertEqual(ppc.run_hook_gates(stdin), 0)
                            rust.assert_not_called()
                            android.assert_called_once()

    def test_android_pre_push_checks_compiles_all_unit_tests(self) -> None:
        with mock.patch.object(ppc, "run_streaming") as streaming:
            ppc.run_android_pre_push_checks()
            streaming.assert_called_once()
            cmd = streaming.call_args[0][0]
            self.assertIn("detekt", cmd)
            self.assertIn("compileDebugUnitTestKotlin", cmd)
            self.assertIn(":core:model:compileTestKotlin", cmd)
            self.assertIn(":app:compileStandardDebugUnitTestKotlin", cmd)
            self.assertIn(":app:lintStandardDebug", cmd)
            self.assertIn(":app:lintAiDebug", cmd)

    def test_fmt_failure_blocks_hook(self) -> None:
        stdin = (
            "refs/heads/topic aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa "
            "refs/heads/topic bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\n"
        )
        env = os.environ.copy()
        env.pop(ppc.SKIP_GATES_ENV, None)
        with mock.patch.dict(os.environ, env, clear=True):
            with mock.patch.object(ppc, "changed_files_for_updates", return_value=["README.md"]):
                with mock.patch.object(ppc, "run_rust_fmt", side_effect=SystemExit(1)):
                    self.assertEqual(ppc.run_hook_gates(stdin), 1)


class HookCliTest(unittest.TestCase):
    def test_cli_requires_hook_flag(self) -> None:
        with mock.patch.object(sys, "argv", ["pre_push_checks.py"]):
            with mock.patch.object(sys, "stderr", io.StringIO()):
                with self.assertRaises(SystemExit):
                    ppc.main()

    def test_cli_reads_stdin(self) -> None:
        stdin = (
            "refs/heads/topic 0000000000000000000000000000000000000000 "
            "refs/heads/topic 0123456789abcdef0123456789abcdef01234567\n"
        )
        with mock.patch.object(sys, "argv", ["pre_push_checks.py", "--hook"]):
            with mock.patch.object(sys, "stdin", io.StringIO(stdin)):
                self.assertEqual(ppc.main(), 0)


if __name__ == "__main__":
    unittest.main()
