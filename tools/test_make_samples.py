"""Tests for make_samples.py: the committed sample files are what it writes, and they hold together.

    python3 -m unittest tools/test_make_samples.py
"""
import json
import os
import struct
import sys
import unittest
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_samples as ms  # noqa: E402


class MakeSamplesTest(unittest.TestCase):
    def test_the_committed_files_are_what_the_script_writes(self):
        self.assertEqual(ms.main(["--check"]), 0, "run python3 tools/make_samples.py and commit the result")

    def test_every_watch_file_ends_with_the_crc_of_the_rest(self):
        for name, b in ms.watch_files().items():
            self.assertEqual(struct.unpack("<I", b[-4:])[0], zlib.crc32(b[:-4]) & 0xFFFFFFFF, name)

    def test_every_scale_frame_ends_with_its_sum_and_the_address_is_made_up(self):
        lines = [json.loads(line) for line in ms.capture().splitlines()]
        frames = [bytes.fromhex(line["hex"].replace(" ", "")) for line in lines if line["kind"] in ("frame", "sent")]
        for f in frames:
            if f[0] != 0x02:  # the time write has no sum
                self.assertEqual(sum(f[:-1]) % 256, f[-1], f.hex(" "))
        self.assertTrue(lines[0]["address"].startswith("00:00:5E:00:53:"))  # RFC 7042

    def test_the_scales_body_fat_is_what_the_formula_gives(self):
        # Body.kt's own goldens from renpho-escs20m, so the copy here can't drift from it.
        self.assertEqual(ms.scale_fat(74.95, 505.0, False, 43, 170), 21.0)
        self.assertEqual(ms.scale_fat(75.25, 500.0, True, 38, 155), 38.4)
        self.assertEqual(ms.FAT, 20.8)


if __name__ == "__main__":
    unittest.main()
