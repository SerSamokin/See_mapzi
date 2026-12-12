#!/usr/bin/env python3
"""
CLI декодера OZF2: сведения о файле, декодирование одного тайла в PNG.

Примеры:
  python3 tools/ozf2_decode.py info map.ozf2
  python3 tools/ozf2_decode.py tile map.ozf2 --level 0 --x 3 --y 5 --out tile.png
"""
import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ozf2lib import Ozf2File, OzfError          # noqa: E402
import pngwrite                                  # noqa: E402


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="cmd", required=True)

    info = sub.add_parser("info")
    info.add_argument("file")

    tile = sub.add_parser("tile")
    tile.add_argument("file")
    tile.add_argument("--level", type=int, default=0)
    tile.add_argument("--x", type=int, default=0)
    tile.add_argument("--y", type=int, default=0)
    tile.add_argument("--out", default="tile.png")

    args = parser.parse_args()

    try:
        with Ozf2File(args.file) as ozf:
            if args.cmd == "info":
                print(json.dumps(ozf.info(), ensure_ascii=False, indent=2))
            else:
                w, h, rgb = ozf.tile_rgb(args.level, args.x, args.y)
                pngwrite.write_png(args.out, w, h, rgb)
                print(json.dumps({
                    "level": args.level,
                    "tile": [args.x, args.y],
                    "png": os.path.abspath(args.out),
                    "size": [w, h],
                    "bytes": os.path.getsize(args.out),
                }, ensure_ascii=False, indent=2))
    except OzfError as exc:
        print(json.dumps({"error": exc.code, "message": exc.message}, ensure_ascii=False))
        sys.exit(2)


if __name__ == "__main__":
    main()
