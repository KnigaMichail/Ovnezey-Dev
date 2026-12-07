"""
Генерирует PNG-заглушки для недостающих спрайтов персонажей (в полный рост).

Запуск: python tools/gen_char_sprites.py
Уже существующие файлы НЕ перезаписываются.
Спрайты: 200x400 px, RGBA, прозрачный фон, по центру силуэт + имя персонажа.
"""
import os
import struct
import zlib

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), ".."))
SPRITES_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "sprites", "chars")

MISSING_CHARS = [
    "guard", "bartender", "henry", "klin", "goon", "vesper", "roger",
    "edward", "hacker", "rowen", "ded", "elder", "kid", "butler", "droid",
    "ad", "sys", "fatum",
]


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    crc = zlib.crc32(tag + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)


def _make_char_sprite(w: int, h: int, name: str) -> bytes:
    """
    Создаёт RGBA PNG 200x400: прозрачный фон, по центру силуэт человека,
    внизу имя персонажа большими буквами.
    """
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    rows = bytearray()

    # Силуэт: голова (круг), тело (прямоугольник)
    head_cx, head_cy, head_r = 100, 80, 35
    body_x1, body_y1, body_x2, body_y2 = 55, 110, 145, 320

    # Имя: отрисуем упрощённые заглавные буквы (растровые 5x7 пикселей на букву)
    # Позиция текста: центр по X, Y=350
    name_y = 350

    for y in range(h):
        rows.append(0)  # фильтр
        for x in range(w):
            # Голова
            dx, dy = x - head_cx, y - head_cy
            in_head = dx * dx + dy * dy < head_r * head_r
            # Тело
            in_body = body_x1 <= x < body_x2 and body_y1 <= y < body_y2
            # Имя (упрощённая отрисовка: растровый шрифт 5x7, масштаб 2x)
            in_text = _in_text(x, y, name, w // 2, name_y)

            if in_head:
                rows += bytes([0x44, 0x44, 0x66, 0xEE])
            elif in_body:
                rows += bytes([0x33, 0x33, 0x55, 0xDD])
            elif in_text:
                rows += bytes([0xAA, 0xAA, 0xCC, 0xFF])
            else:
                rows += bytes([0, 0, 0, 0])

    idat = zlib.compress(bytes(rows), 9)
    png = b"\x89PNG\r\n\x1a\n"
    png += _png_chunk(b"IHDR", ihdr)
    png += _png_chunk(b"IDAT", idat)
    png += _png_chunk(b"IEND", b"")
    return png


# Упрощённый растровый шрифт 5x7 для заглавных букв (только ASCII)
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
    'V': [0x11, 0x11, 0x11, 0x11, 0x11, 0x0A, 0x04],
    'W': [0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11],
    'Y': [0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04],
}


def _in_text(x: int, y: int, text: str, cx: int, cy: int) -> bool:
    """Проверяет, попадает ли пиксель (x,y) в отрисованный текст (масштаб 3x)."""
    text = text.upper()
    scale = 3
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


def generate():
    os.makedirs(SPRITES_DIR, exist_ok=True)
    created = 0
    skipped = 0

    for char_id in MISSING_CHARS:
        path = os.path.join(SPRITES_DIR, f"{char_id}.png")
        if os.path.isfile(path):
            skipped += 1
            continue
        data = _make_char_sprite(200, 400, char_id)
        with open(path, "wb") as f:
            f.write(data)
        created += 1
        print(f"  SPRITE {char_id}.png")

    print(f"\nСпрайты: создано {created}, пропущено {skipped}")


if __name__ == "__main__":
    generate()
