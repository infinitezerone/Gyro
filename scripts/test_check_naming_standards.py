#!/usr/bin/env python3
"""Unit tests for scripts/check_naming_standards.py."""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_naming_standards as cns  # noqa: E402


class CheckNamingStandardsTest(unittest.TestCase):
    def _write_kt(self, root: Path, rel: str, lines: int) -> Path:
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text("\n".join(f"// line {i}" for i in range(lines)) + "\n", encoding="utf-8")
        return p

    def test_duplicate_filename_and_batch_filename_fail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._write_kt(root, "core/ui/src/main/kotlin/a/HistoryDateBucket.kt", 10)
            self._write_kt(root, "feature/history/src/main/kotlin/b/HistoryDateBucket.kt", 10)
            self._write_kt(root, "app/src/ai/kotlin/di/EditionModule.kt", 10)
            self._write_kt(root, "app/src/standard/kotlin/di/EditionModule.kt", 10)
            self._write_kt(root, "feature/player/src/main/kotlin/p/Player_polish.kt", 10)
            cns.write_baseline(root)

            errors, _ = cns.check_standards(root)
            self.assertTrue(any("Duplicate Kotlin filename 'HistoryDateBucket.kt'" in e for e in errors))
            self.assertFalse(any("EditionModule.kt" in e for e in errors))
            self.assertTrue(any("Change-batch filename forbidden" in e for e in errors))

    def test_file_size_ratchet_blocks_growth_and_new_giant_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            legacy = self._write_kt(root, "feature/downloads/src/main/kotlin/d/LegacyScreen.kt", 850)
            cns.write_baseline(root)

            errors, _ = cns.check_standards(root)
            self.assertEqual(errors, [])

            # New file over limit fails
            self._write_kt(root, "feature/player/src/main/kotlin/p/NewGiantScreen.kt", 810)
            errors, _ = cns.check_standards(root)
            self.assertTrue(any("New oversized Kotlin file" in e and "NewGiantScreen.kt" in e for e in errors))

            # Growing legacy file fails
            legacy.write_text("\n".join(f"// line {i}" for i in range(860)) + "\n", encoding="utf-8")
            errors, _ = cns.check_standards(root)
            self.assertTrue(any("grew past baseline" in e and "LegacyScreen.kt" in e for e in errors))

            # Updating baseline refuses to raise ceiling or add new giant file
            with self.assertRaises(ValueError):
                cns.write_baseline(root)


if __name__ == "__main__":
    unittest.main()
