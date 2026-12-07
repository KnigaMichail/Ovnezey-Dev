"""
Генерирует PNG-заглушки для 13 пропавших локаций демо с названиями.
Автор хочет видеть название на заглушке, чтобы знать, что заменить.

Запуск: python tools/gen_missing_locations.py
Локации: 960x540 px, RGB, по центру название локации.
"""
import os
import struct
import zlib

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), ".."))
LOCATIONS_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "locations")

MISSING = [
    "apartment_wrecked",
    "ark_door_open",
    "crate_inside",
    "eden_real",
    "memory_flat_door_open",
    "plant_hall",
    "plant_lower",
    "plant_scrap",
    "plant_terminal",
    "plant_terminal_error",
    "plant_terminal_fixed",
    "plant_terminal_open",
    "plant_workplace",
]


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(tag + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)


# Упрощённый растровый шрифт 5x7 для заглавных букв + цифр + знаков
_FONT = {
    'A': [0x0E, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11],
    'B': [0x1E, 0x11, 0x11, 0x1E, 0x11, 0x11, 0x1E],
    'C': [0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E],
    'D': [0x1E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x1E],
    'E': [0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F],
    'F': [0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10],
    'G': [0x0E, 0x11, 0x10, 0x17, 0x11, 0x11, 0x0F],
    'H': [0x11, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11],
    'I': [0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x1F],
    'K': [0x11, 0x12, 0x14, 0x18, 0x14, 0x12, 0x11],
    'L': [0x10, 0x10, 0x10, 0x10, 0x10, 0x10, 0x1F],
    'M': [0x11, 0x1B, 0x15, 0x11, 0x11, 0x11, 0x11],
    'N': [0x11, 0x19, 0x15, 0x13, 0x11, 0x11, 0x11],
    'O': [0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E],
    'P': [0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10],
    'R': [0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11],
    'S': [0x0F, 0x10, 0x10, 0x0E, 0x01, 0x01, 0x1E],
    'T': [0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04],
    'U': [0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E],
    'W': [0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11],
    'Y': [0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04],
    '_': [0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x1F],
    ' ': [0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00],
}


def _in_text(x: int, y: int, text: str, cx: int, cy: int, scale: int = 4) -> bool:
    """Проверяет, попадает ли пиксель (x,y) в отрисованный текст."""
    text = text.upper()
    char_w, char_h = 5 * scale, 7 * scale
    spacing = 2 * scale
    total_w = len(text) * (char_w + spacing) - spacing
    start_x = cx - total_w // 2
    start_y = cy - char_h // 2

    for i, ch in enumerate(text):
        glyph = _FONT.get(ch)
        if not glyph:
            continue
        char_x = start_x + i * (char_w + spacing)
        if char_x <= x < char_x + char_w and start_y <= y < start_y + char_h:
            px = (x - char_x) // scale
            py = (y - start_y) // scale
            if 0 <= px < 5 and 0 <= py < 7:
                return bool(glyph[py] & (1 << (4 - px)))
    return False


def _make_location(w: int, h: int, name: str) -> bytes:
    """Создаёт RGB PNG 960x540 с названием локации по центру."""
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)  # RGB
    rows = bytearray()

    bg = (0x1A, 0x1A, 0x22)  # тёмно-синий фон
    text_color = (0xAA, 0xCC, 0xDD)

    for y in range(h):
        rows.append(0)  # фильтр
        for x in range(w):
            if _in_text(x, y, name, w // 2, h // 2):
                rows += bytes(text_color)
            else:
                rows += bytes(bg)

    idat = zlib.compress(bytes(rows), 9)
    png = b"\x89PNG\r\n\x1a\n"
    png += _png_chunk(b"IHDR", ihdr)
    png += _png_chunk(b"IDAT", idat)
    png += _png_chunk(b"IEND", b"")
    return png


def generate():
    os.makedirs(LOCATIONS_DIR, exist_ok=True)
    created = 0
    skipped = 0

    for loc_id in MISSING:
        path = os.path.join(LOCATIONS_DIR, f"{loc_id}.png")
        if os.path.isfile(path):
            skipped += 1
            continue
        data = _make_location(960, 540, loc_id)
        with open(path, "wb") as f:
            f.write(data)
        created += 1
        print(f"  LOC  {loc_id}.png")

    print(f"\nЛокации: создано {created}, пропущено {skipped}")


if __name__ == "__main__":
    generate()
