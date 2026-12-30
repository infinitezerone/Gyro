#!/usr/bin/env python3
"""Unit tests for scripts/add_material_icon.py."""

import sys
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import add_material_icon as gen  # noqa: E402


SAMPLE_GYRO_ICONS = """package dev.gyro.core.designsystem.icon

object GyroIcons {
    object Res {
        @DrawableRes val Play: Int = R.drawable.ic_play
        // endregion
    }

    val Play: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Play)

    // endregion

    internal val allDrawableNames: List<String> = listOf(
        "ic_play",
    )

    internal val allDrawableIds: List<Int> = listOf(
        Res.Play,
    )
}
"""

SAMPLE_GYRO_ICONS_TEST = """class GyroIconsTest {
    private val expectedDirectionalIcons = setOf(
        "ic_back",
    )

    private fun resolveDrawableDir(): File = File(".")

    @Test
    fun iconSetMatchesDrawableXmlFiles() {
        assertEquals(1, GyroIcons.allDrawableNames.size)
        assertEquals(1, GyroIcons.allDrawableIds.size)
    }

    @Test
    fun allXmlDrawablesFollowMaterialSymbolsContract() {
        val files = listOf<File>()
        assertEquals(1, files.size)
    }
}
"""


class AddMaterialIconTest(unittest.TestCase):
    def test_build_material_symbol_url(self) -> None:
        self.assertEqual(
            "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/comment/wght500fill1/24px.svg",
            gen.build_material_symbol_url("comment", wght=500, fill=1),
        )
        self.assertEqual(
            "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/subtitles/wght500/24px.svg",
            gen.build_material_symbol_url("subtitles", wght=500, fill=0),
        )

    def test_shift_svg_path_y_handles_absolute_and_relative_commands(self) -> None:
        raw = "M280-400h400T720-440V-300M100-200 200-100Z"
        shifted = gen.shift_svg_path_y(raw, 960.0)
        self.assertEqual("M280,560h400T720,520V660M100,760L200,860Z", shifted)

    def test_shift_svg_path_y_handles_compressed_arc_flags(self) -> None:
        raw = "M100-860A50,50 0 01200-760a10,10 0 1020,20Z"
        shifted = gen.shift_svg_path_y(raw, 960.0)
        self.assertEqual("M100,100A50,50 0 0 1 200,200a10,10 0 1 0 20,20Z", shifted)

    def test_shift_svg_path_y_handles_leading_lowercase_moveto(self) -> None:
        raw = "m759.93-82.33-134.5-132.74Z"
        shifted = gen.shift_svg_path_y(raw, 960.0)
        self.assertEqual("M759.93,877.67l-134.5,-132.74Z", shifted)

    def test_svg_to_vector_drawable_produces_contract_xml(self) -> None:
        svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 -960 960 960"><path d="M100-860h760v760H100Z"/></svg>'
        xml = gen.svg_to_vector_drawable(svg, auto_mirrored=True)
        self.assertIn('android:viewportWidth="960"', xml)
        self.assertIn('android:viewportHeight="960"', xml)
        self.assertIn('android:autoMirrored="true"', xml)
        self.assertIn('android:fillColor="#FFFFFFFF"', xml)
        self.assertIn('android:pathData="M100,100h760v760H100Z"', xml)

    def test_register_in_gyro_icons_and_test_updates_all_sections(self) -> None:
        updated_icons = gen.register_in_gyro_icons(
            icons_source=SAMPLE_GYRO_ICONS,
            symbol="comment",
            kotlin_name="Danmaku",
            drawable_name="ic_danmaku",
            wght=500,
            fill=1,
            auto_mirrored=True,
        )
        self.assertIn("@DrawableRes val Danmaku: Int = R.drawable.ic_danmaku", updated_icons)
        self.assertIn("val Danmaku: ImageVector", updated_icons)
        self.assertIn('"ic_danmaku",', updated_icons)
        self.assertIn("Res.Danmaku,", updated_icons)
        self.assertTrue(updated_icons.rstrip().endswith("    )\n}"))

        # Regression guard: consecutive icon registrations must preserve closing newline.
        second_icons = gen.register_in_gyro_icons(
            icons_source=updated_icons,
            symbol="radar",
            kotlin_name="Radar",
            drawable_name="ic_radar",
            wght=500,
            fill=1,
            auto_mirrored=False,
        )
        self.assertIn("Res.Radar,", second_icons)
        self.assertTrue(second_icons.rstrip().endswith("    )\n}"))

        updated_test = gen.update_gyro_icons_test(
            test_source=SAMPLE_GYRO_ICONS_TEST,
            new_count=2,
            drawable_name="ic_danmaku",
            auto_mirrored=True,
        )
        self.assertEqual(3, updated_test.count("assertEquals(2, "))
        self.assertIn('"ic_danmaku",', updated_test)

    def test_parse_metadata_payload_strips_prefix_and_filters_rounded(self) -> None:
        raw = """ )]}'
        {
          "icons": [
            {
              "name": "comment",
              "popularity": 7472,
              "unsupported_families": ["Material Icons"],
              "categories": ["Communicate"],
              "tags": ["chat", "danmaku"]
            },
            {
              "name": "legacy_only",
              "popularity": 9999,
              "unsupported_families": ["Material Symbols Rounded"],
              "categories": ["Legacy"],
              "tags": ["old"]
            }
          ]
        }
        """
        parsed = gen.parse_metadata_payload(raw)
        self.assertEqual(1, len(parsed))
        self.assertEqual("comment", parsed[0]["name"])
        self.assertEqual(["chat", "danmaku"], parsed[0]["tags"])

    def test_search_material_symbols_ranks_exact_and_tags(self) -> None:
        symbols = [
            {
                "name": "subtitles",
                "popularity": 500,
                "categories": ["Audio&Video"],
                "tags": ["caption", "cc"],
            },
            {
                "name": "closed_caption",
                "popularity": 400,
                "categories": ["Audio&Video"],
                "tags": ["subtitles", "cc"],
            },
            {
                "name": "comment",
                "popularity": 7000,
                "categories": ["Communicate"],
                "tags": ["bubble", "chat"],
            },
        ]
        results = gen.search_material_symbols(symbols, "subtitles", limit=5)
        self.assertEqual(["subtitles", "closed_caption"], [r["name"] for r in results])

    def test_parse_and_search_existing_gyro_icons(self) -> None:
        sample = """object GyroIcons {
    object Res {
        /** Material Symbols `comment` · fill=1 · wght=500 */
        @DrawableRes val Danmaku: Int = R.drawable.ic_danmaku

        /** Material Symbols `play_arrow` · fill=1 · wght=500 */
        @DrawableRes val Play: Int = R.drawable.ic_play
        // endregion
    }
}
"""
        existing = gen.parse_existing_gyro_icons(sample)
        self.assertEqual(2, len(existing))
        self.assertEqual("comment", existing[0]["symbol"])
        self.assertEqual("1", existing[0]["fill"])
        self.assertEqual("500", existing[0]["wght"])

        matches = gen.search_existing_gyro_icons(existing, "comment")
        self.assertEqual(["Danmaku"], [m["kotlin_name"] for m in matches])

        # Stopwords like "in" should not produce noisy substring hits in unrelated icons.
        noisy = """object GyroIcons {
    object Res {
        /** Material Symbols `fast_rewind` · fill=1 · wght=500 */
        @DrawableRes val FastRewind: Int = R.drawable.ic_fast_rewind
        /** Material Symbols `info` · fill=1 · wght=500 */
        @DrawableRes val Info: Int = R.drawable.ic_info
        // endregion
    }
}
"""
        self.assertEqual([], gen.search_existing_gyro_icons(gen.parse_existing_gyro_icons(noisy), "picture in picture"))


if __name__ == "__main__":
    unittest.main()
