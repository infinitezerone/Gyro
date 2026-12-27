#!/usr/bin/env python3
"""Tests for sync_architecture_diagrams.py parsing and coverage validation.

Run: python3 -m unittest scripts.test_sync_architecture_diagrams
or:  python3 scripts/test_sync_architecture_diagrams.py
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import sync_architecture_diagrams as sad  # noqa: E402


class LayerCoverageTest(unittest.TestCase):
    def test_real_repo_modules_all_covered(self) -> None:
        modules = sad.parse_modules()
        self.assertEqual(sad.validate_layer_coverage(modules), [])

    def test_new_module_missing_from_layers_fails(self) -> None:
        modules = sad.parse_modules()
        modules[":core:brand-new"] = sad.ModuleInfo(path=":core:brand-new")
        errors = sad.validate_layer_coverage(modules)
        self.assertEqual(len(errors), 1)
        self.assertIn(":core:brand-new", errors[0])

    def test_removed_module_still_listed_fails(self) -> None:
        modules = sad.parse_modules()
        modules.pop(":core:common")
        errors = sad.validate_layer_coverage(modules)
        self.assertEqual(len(errors), 1)
        self.assertIn(":core:common", errors[0])


class ParsingTest(unittest.TestCase):
    def test_settings_modules_parsed(self) -> None:
        mods = sad.parse_settings_modules()
        self.assertIn(":app", mods)
        self.assertIn(":feature:player", mods)
        self.assertEqual(len(mods), len(set(mods)))

    def test_overview_includes_every_module(self) -> None:
        modules = sad.parse_modules()
        overview = sad.render_project_overview(modules)
        for mod in modules:
            if mod in sad.NON_LAYERED_MODULES:
                continue
            self.assertIn(f"`{mod}`", overview)


if __name__ == "__main__":
    unittest.main()
