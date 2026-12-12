#!/usr/bin/env python3
"""Тесты декодера OZF2 на синтетическом файле (не на карте!)."""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ozf2lib import Ozf2File, OzfError      # noqa: E402
import make_test_ozf2                        # noqa: E402


class Ozf2Test(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="ozf2test_")
        self.path = os.path.join(self.dir, "synthetic.ozf2")
        make_test_ozf2.build(self.path, width=128, height=128, levels=2)

    def broken(self, kind):
        path = os.path.join(self.dir, f"broken_{kind}.ozf2")
        make_test_ozf2.build(path, width=128, height=128, levels=2, corrupt=kind)
        return path

    def test_header_and_levels(self):
        with Ozf2File(self.path) as ozf:
            info = ozf.info()
            self.assertEqual(info["width"], 128)
            self.assertEqual(info["height"], 128)
            self.assertEqual(info["zoom_levels"], 2)
            self.assertEqual(len(info["levels"]), 2)
            self.assertEqual(info["levels"][0]["cols"], 2)
            self.assertEqual(info["levels"][0]["rows"], 2)
            self.assertEqual(info["levels"][1]["width"], 64)

    def test_tile_decodes_to_64x64(self):
        with Ozf2File(self.path) as ozf:
            w, h, rgb = ozf.tile_rgb(0, 0, 0)
            self.assertEqual((w, h), (64, 64))
            self.assertEqual(len(rgb), 64 * 64 * 3)
            self.assertGreater(len(set(rgb[i:i+3] for i in range(0, len(rgb), 3))), 20,
                               "тайл не должен быть одноцветным")

    def test_tile_row_order(self):
        with Ozf2File(self.path) as ozf:
            _, _, rgb = ozf.tile_rgb(0, 0, 0)
            first = rgb[0:3]
            rest = set(rgb[3:64*3])
            self.assertNotIn(first, rest, "верхняя строка-маркер должна отличаться от остальных")

    def test_tile_out_of_range(self):
        with Ozf2File(self.path) as ozf:
            with self.assertRaises(OzfError) as ctx:
                ozf.tile_rgb(0, 5, 0)
            self.assertEqual(ctx.exception.code, "TILE_OUT_OF_RANGE")

    def test_bad_signature(self):
        with self.assertRaises(OzfError) as ctx:
            Ozf2File(self.broken("magic"))
        self.assertEqual(ctx.exception.code, "BAD_SIGNATURE")

    def test_bad_header(self):
        with self.assertRaises(OzfError) as ctx:
            Ozf2File(self.broken("header"))
        self.assertEqual(ctx.exception.code, "BAD_HEADER")

    def test_bad_tile_offset(self):
        with Ozf2File(self.broken("offset")) as ozf:
            with self.assertRaises(OzfError) as ctx:
                ozf.tile_rgb(0, 0, 0)
            self.assertEqual(ctx.exception.code, "BAD_TILE_OFFSET")

    def test_corrupt_zlib(self):
        with Ozf2File(self.broken("zlib")) as ozf:
            with self.assertRaises(OzfError) as ctx:
                ozf.tile_rgb(0, 0, 0)
            self.assertEqual(ctx.exception.code, "DECOMPRESS")

    def test_truncated_file(self):
        with self.assertRaises(OzfError) as ctx:
            Ozf2File(self.broken("truncate"))
        self.assertIn(ctx.exception.code, ("TRUNCATED", "BAD_INDEX", "BAD_HEADER", "BAD_SIGNATURE"))

    def test_not_keeping_whole_file(self):
        with Ozf2File(self.path) as ozf:
            self.assertFalse(hasattr(ozf, "bytes"), "декодер не должен держать файл в памяти")
            self.assertFalse(hasattr(ozf, "data"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
