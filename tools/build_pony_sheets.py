#!/usr/bin/env python3
"""Build optimized frame strips from app/src/main/assets/ponies/*.gif.

Requires Pillow:
    py -m pip install Pillow
    py tools/build_pony_sheets.py

Each GIF becomes one horizontal RGBA PNG strip plus timing metadata. The Android
renderer can then draw a frame with one source-rectangle bitmap operation instead
of compositing the GIF on every screen refresh.
"""
from __future__ import annotations

import json
from pathlib import Path
from PIL import Image


ROOT = Path(__file__).resolve().parents[1]
GIF_DIR = ROOT / "app" / "src" / "main" / "assets" / "ponies"
OUT_DIR = ROOT / "app" / "src" / "main" / "assets" / "ponies_cache"


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    animations: dict[str, dict[str, object]] = {}

    gif_files = sorted(
        GIF_DIR.glob("*.gif"),
        key=lambda path: (
            int("".join(ch for ch in path.stem if ch.isdigit()) or "1"),
            path.name.lower(),
        ),
    )
    if not gif_files:
        raise SystemExit(f"No GIF files found in {GIF_DIR}")

    for gif_path in gif_files:
        with Image.open(gif_path) as source:
            width, height = source.size
            frames: list[Image.Image] = []
            durations: list[int] = []

            for frame_index in range(getattr(source, "n_frames", 1)):
                source.seek(frame_index)
                frame = source.convert("RGBA")
                frames.append(frame.copy())
                durations.append(max(10, int(source.info.get("duration", 40) or 40)))

        strip = Image.new("RGBA", (width * len(frames), height), (0, 0, 0, 0))
        for index, frame in enumerate(frames):
            strip.alpha_composite(frame, (index * width, 0))

        output_path = OUT_DIR / f"{gif_path.stem}.png"
        strip.save(output_path, format="PNG", optimize=True)

        animations[gif_path.name] = {
            "width": width,
            "height": height,
            "durationsMs": durations,
        }
        total_duration = sum(durations)
        print(
            f"{gif_path.name}: {len(frames)} frames, "
            f"{width}x{height}, {total_duration} ms"
        )

    manifest_path = OUT_DIR / "animations.json"
    manifest_path.write_text(
        json.dumps(animations, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    print(f"\nWrote {len(animations)} animations to {manifest_path}")


if __name__ == "__main__":
    main()
