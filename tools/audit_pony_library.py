#!/usr/bin/env python3
"""Verify the 165-item Android pony source and the Windows portable mirror."""
from __future__ import annotations

import hashlib
import json
from collections import defaultdict
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "app" / "src" / "main" / "assets" / "ponies"
WINDOWS = ROOT / "desktop" / "windows" / "assets" / "pony-library"
LEGACY_DEFAULTS = ROOT / "desktop" / "windows" / "assets" / "ponies"


def digest(path: Path) -> str:
    hasher = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            hasher.update(chunk)
    return hasher.hexdigest()


def first_frame_signature(path: Path) -> str:
    # Normalize transparent padding and integer-resize only for a conservative
    # duplicate-candidate report. This never changes the shipped files.
    with Image.open(path) as image:
        image.seek(0)
        frame = image.convert("RGBA")
        bbox = frame.getchannel("A").getbbox()
        if bbox:
            frame = frame.crop(bbox)
        frame.thumbnail((96, 96), Image.Resampling.NEAREST)
        canvas = Image.new("RGBA", (96, 96), (0, 0, 0, 0))
        canvas.alpha_composite(
            frame, ((96 - frame.width) // 2, (96 - frame.height) // 2)
        )
        return hashlib.sha256(canvas.tobytes()).hexdigest()


def main() -> None:
    android_files = {p.name: p for p in ANDROID.glob("*.gif")}
    windows_files = {p.name: p for p in WINDOWS.glob("*.gif")}
    assert len(android_files) == 165, f"Android source has {len(android_files)} GIFs, expected 165"
    assert len(windows_files) == 165, f"Windows library has {len(windows_files)} GIFs, expected 165"
    assert set(android_files) == set(windows_files), "Android and Windows filenames differ"

    for name in sorted(android_files):
        assert digest(android_files[name]) == digest(windows_files[name]), (
            f"Windows copy differs from Android source: {name}"
        )

    exact_groups: dict[str, list[str]] = defaultdict(list)
    visual_groups: dict[str, list[str]] = defaultdict(list)
    total_frames = 0
    for name, path in sorted(windows_files.items()):
        exact_groups[digest(path)].append(name)
        visual_groups[first_frame_signature(path)].append(name)
        with Image.open(path) as image:
            assert image.format == "GIF", f"Not a GIF: {name}"
            total_frames += image.n_frames
            for index in range(image.n_frames):
                image.seek(index)
                image.convert("RGBA").load()

    exact_duplicates = [names for names in exact_groups.values() if len(names) > 1]
    visual_first_frame_candidates = [names for names in visual_groups.values() if len(names) > 1]
    assert not exact_duplicates, f"Exact duplicate files found in Windows library: {exact_duplicates}"
    assert not LEGACY_DEFAULTS.exists(), (
        "Legacy desktop/windows/assets/ponies folder still exists; it duplicated entries "
        "102.gif through 108.gif from the canonical library."
    )

    report = {
        "android_count": len(android_files),
        "windows_count": len(windows_files),
        "android_windows_sha256_matches": len(android_files),
        "exact_duplicate_groups": exact_duplicates,
        "normalized_first_frame_candidates_for_manual_review": visual_first_frame_candidates,
        "decoded_gif_frames": total_frames,
        "legacy_seven_default_copies_removed": True,
    }
    output = ROOT / "pony-library-audit.json"
    output.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    print("Pony library audit passed.")


if __name__ == "__main__":
    main()
