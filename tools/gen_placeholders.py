"""
Генерирует PNG-заглушки для недостающих локаций и портретов.

Запуск: python tools/gen_placeholders.py
Нужен Pillow:  pip install pillow

Уже существующие файлы НЕ перезаписываются.
Локации: 960x540 px (3x логическая 320x180, 16:9).
Портреты: 128x180 px, прозрачный фон (пиксель-арт бюст-заглушка).
"""
import os
import struct
import zlib
import sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), ".."))
LOCATIONS_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "locations")
PORTRAITS_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "portraits")

LOCATIONS = [
    "apartment", "ark_chair", "ark_door", "ark_halls", "ark_lab", "ark_stairs",
    "assembly", "aurelium_back", "aurelium_cage", "aurelium_end", "aurelium_hall",
    "bar", "bar_copy", "bar_night", "bridge", "clinic", "clinic_basement",
    "clinic_steps", "control", "eden_night", "eden_street", "eden1_rails",
    "eden1_ruins", "eden2_end", "eden3_flat", "eden3_street", "edward_study",
    "edward_terminal", "flood", "forgetown_depot", "hidden_room", "lift_shaft",
    "memory_flat", "old_systems", "plant", "plant_gate", "sewer_deep", "shop",
    "surface", "workshop",
]

CHARACTERS = [
    "ad", "bartender", "butler", "charlie", "courier", "ded", "droid",
    "edward", "elder", "ellis", "fatum", "goon", "guard", "hacker", "henry",
    "kid", "klin", "roger", "rowen", "sam", "scientist", "sys", "technician",
    "vesper", "worker",
]

# Palette for location backgrounds (cycle through dark muted colours so each is distinct)
LOC_PALETTE = [
    (0x1C, 0x1C, 0x2C), (0x14, 0x1E, 0x1A), (0x1E, 0x14, 0x14),
    (0x14, 0x18, 0x22), (0x1A, 0x1A, 0x14), (0x14, 0x1E, 0x26),
]


# ---------------------------------------------------------------------------
# Minimal PNG writer (no dependency on Pillow, pure stdlib)
# ---------------------------------------------------------------------------

def _png_chunk(tag: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(tag + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)


def _make_png_rgb(w: int, h: int, fill_rgb: tuple) -> bytes:
    """Create a solid-colour RGB PNG from scratch (no Pillow)."""
    r, g, b = fill_rgb
    # IHDR
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
    # Raw scanlines: filter byte 0 + RGB pixels
    row = bytes([0]) + bytes([r, g, b] * w)
    raw = row * h
    idat = zlib.compress(raw, 9)
    png = b"\x89PNG\r\n\x1a\n"
    png += _png_chunk(b"IHDR", ihdr)
    png += _png_chunk(b"IDAT", idat)
    png += _png_chunk(b"IEND", b"")
    return png


def _make_png_rgba(w: int, h: int, fill_rgba: tuple) -> bytes:
    """Create a solid-colour RGBA PNG (for portraits with alpha)."""
    r, g, b, a = fill_rgba
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)  # colour type 6 = RGBA
    row = bytes([0]) + bytes([r, g, b, a] * w)
    raw = row * h
    idat = zlib.compress(raw, 9)
    png = b"\x89PNG\r\n\x1a\n"
    png += _png_chunk(b"IHDR", ihdr)
    png += _png_chunk(b"IDAT", idat)
    png += _png_chunk(b"IEND", b"")
    return png


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def generate():
    os.makedirs(LOCATIONS_DIR, exist_ok=True)
    os.makedirs(PORTRAITS_DIR, exist_ok=True)

    loc_created = 0
    loc_skipped = 0
    for i, loc_id in enumerate(LOCATIONS):
        path = os.path.join(LOCATIONS_DIR, f"{loc_id}.png")
        if os.path.isfile(path):
            loc_skipped += 1
            continue
        fill = LOC_PALETTE[i % len(LOC_PALETTE)]
        data = _make_png_rgb(960, 540, fill)
        with open(path, "wb") as f:
            f.write(data)
        loc_created += 1
        print(f"  LOC  {loc_id}.png")

    char_created = 0
    char_skipped = 0
    # Portraits: 128x180 mostly-transparent with a small dark silhouette area
    # Simple 2-tone: top ~60px opaque dark (head), lower 120px semi-dark (body)
    for char_id in CHARACTERS:
        path = os.path.join(PORTRAITS_DIR, f"{char_id}.png")
        if os.path.isfile(path):
            char_skipped += 1
            continue
        # Build RGBA manually: head region darker, body lighter, background transparent
        w, h = 128, 180
        ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
        rows = bytearray()
        for y in range(h):
            rows.append(0)  # filter
            for x in range(w):
                # Circle head: centre (64, 40), radius 30
                dx, dy = x - 64, y - 40
                in_head = dx * dx + dy * dy < 30 * 30
                # Body: rect (28,70)-(100,170)
                in_body = 28 <= x < 100 and 70 <= y < 170
                if in_head:
                    rows += bytes([0x3A, 0x3A, 0x50, 0xDD])
                elif in_body:
                    rows += bytes([0x2A, 0x2A, 0x3C, 0xCC])
                else:
                    rows += bytes([0, 0, 0, 0])
        idat = zlib.compress(bytes(rows), 9)
        png = b"\x89PNG\r\n\x1a\n"
        png += _png_chunk(b"IHDR", ihdr)
        png += _png_chunk(b"IDAT", idat)
        png += _png_chunk(b"IEND", b"")
        with open(path, "wb") as f:
            f.write(png)
        char_created += 1
        print(f"  CHAR {char_id}.png")

    print(f"\nлокации:  создано {loc_created}, пропущено {loc_skipped}")
    print(f"портреты: создано {char_created}, пропущено {char_skipped}")


if __name__ == "__main__":
    generate()
