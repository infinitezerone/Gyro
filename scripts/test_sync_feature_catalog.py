#!/usr/bin/env python3
"""Unit tests for scripts/sync_feature_catalog.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sync_feature_catalog as sfc  # noqa: E402


class SyncFeatureCatalogTest(unittest.TestCase):
    def _create_fixture_repo(self, root: Path) -> None:
        (root / "settings.gradle.kts").write_text(
            'include(":app")\ninclude(":core:model")\ninclude(":feature:alpha")\ninclude(":feature:beta")\n',
            encoding="utf-8",
        )
        screen_file = root / "core/navigation/src/main/kotlin/dev/gyro/core/navigation/Screen.kt"
        screen_file.parent.mkdir(parents=True, exist_ok=True)
        screen_file.write_text(
            """
            sealed interface Screen : NavKey {
                data object Alpha : Screen
                data class Beta(
                    val id: String,
                ) : Screen
            }
            """,
            encoding="utf-8",
        )
        settings_file = root / "core/model/src/main/kotlin/dev/gyro/core/model/UserSettings.kt"
        settings_file.parent.mkdir(parents=True, exist_ok=True)
        settings_file.write_text(
            """
            data class UserSettings(
                val dialogueBoost: Boolean = false,
                val audioChannelMode: String = "stereo",
            )
            """,
            encoding="utf-8",
        )
        controller_file = root / "feature/alpha/src/main/kotlin/dev/gyro/feature/alpha/AbLoopController.kt"
        controller_file.parent.mkdir(parents=True, exist_ok=True)
        controller_file.write_text("class AbLoopController\n", encoding="utf-8")

        values_dir = root / "core/designsystem/src/main/res/values"
        values_dir.mkdir(parents=True, exist_ok=True)
        (values_dir / "strings_ab_loop.xml").write_text("<resources/>\n", encoding="utf-8")

    def test_extract_and_detect_uncovered_module_and_screen(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_fixture_repo(root)
            catalog = {
                "features": [
                    {
                        "id": "alpha",
                        "ownerModules": [":feature:alpha"],
                        "screens": ["Alpha"],
                    }
                ]
            }
            catalog_path = root / sfc.CATALOG_PATH
            catalog_path.parent.mkdir(parents=True, exist_ok=True)
            catalog_path.write_text(json.dumps(catalog), encoding="utf-8")
            sfc.write_generated_index(root)

            errors = sfc.validate_catalog(root)
            self.assertIn("Uncovered :feature:* module not mapped in catalog.json: :feature:beta", errors)
            self.assertIn("Uncovered Screen route not mapped in catalog.json: Beta", errors)
            self.assertIn(
                "Fragment strings file forbidden (merge into values*/strings.xml): "
                "core/designsystem/src/main/res/values/strings_ab_loop.xml",
                errors,
            )

            generated = sfc.build_generated_index(root)
            self.assertEqual(generated["screens"], ["Alpha", "Beta"])
            self.assertEqual(
                [f["name"] for f in generated["userSettingsFields"]],
                ["dialogueBoost", "audioChannelMode"],
            )
            self.assertEqual(generated["fragmentStringFiles"], ["core/designsystem/src/main/res/values/strings_ab_loop.xml"])

    def test_clean_catalog_passes_and_stale_generated_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._create_fixture_repo(root)
            (root / "core/designsystem/src/main/res/values/strings_ab_loop.xml").unlink()
            catalog = {
                "features": [
                    {
                        "id": "alpha-beta",
                        "ownerModules": [":feature:alpha", ":feature:beta"],
                        "screens": ["Alpha", "Beta"],
                    }
                ]
            }
            catalog_path = root / sfc.CATALOG_PATH
            catalog_path.parent.mkdir(parents=True, exist_ok=True)
            catalog_path.write_text(json.dumps(catalog), encoding="utf-8")
            sfc.write_generated_index(root)

            self.assertEqual(sfc.validate_catalog(root), [])

            (root / sfc.GENERATED_PATH).write_text("{}\n", encoding="utf-8")
            errors = sfc.validate_catalog(root)
            self.assertTrue(any("Stale" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
