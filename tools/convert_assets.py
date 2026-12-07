#!/usr/bin/env python3
"""Конвертация пакета изображений автора в ассеты приложения.

Использование: python3 tools/convert_assets.py <папка_с_пакетом> [папка_assets]
Папка с пакетом это каталог, внутри которого лежит «Изображения/». Скрипт нужен как запись о том, откуда взята
каждая картинка и как обрезана; исходники в репозиторий не входят. Нужны Pillow, numpy, scipy.

Фоны: 16:9, 960x540 (в 3 раза больше логического 320x180). Портреты: бюст из полноростового спрайта.
"""
import os
import sys
import unicodedata

import numpy as np
from PIL import Image
from scipy import ndimage as ndi

PACK = sys.argv[1] if len(sys.argv) > 1 else "."
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets")
ROOT = "Изображения/"


def nfc(s):
    return unicodedata.normalize("NFC", s)


_INDEX = {}
for dp, _, fs in os.walk(PACK):
    for f in fs:
        _INDEX[nfc(os.path.relpath(os.path.join(dp, f), PACK))] = os.path.join(dp, f)


def src(rel):
    key = nfc(ROOT + rel)
    if key not in _INDEX:
        raise SystemExit(f"нет файла в пакете: {rel}")
    return _INDEX[key]


def out(*parts):
    p = os.path.join(OUT, *parts)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    return p


def fit169(im):
    w, h = im.size
    tw = round(h * 16 / 9)
    if tw <= w:
        x = (w - tw) // 2
        return im.crop((x, 0, x + tw, h))
    th = round(w * 9 / 16)
    y = (h - th) // 2
    return im.crop((0, y, w, y + th))


def location(name, rel, crop=None):
    im = Image.open(src(rel)).convert("RGB")
    if crop:
        im = im.crop(crop)
    im = fit169(im).resize((960, 540), Image.LANCZOS)
    im.save(out("locations", name + ".png"), optimize=True)


def solid_bbox(im, thr=200):
    a = np.asarray(im.convert("RGBA"))[:, :, 3]
    ys, xs = np.where(a > thr)
    return xs.min(), ys.min(), xs.max() + 1, ys.max() + 1


def save_scaled(im, path, height=None, width=None, max_native=True):
    w, h = im.size
    if height:
        k = height / h
    else:
        k = width / w
    if max_native:
        k = min(k, 1.0)
    im.resize((max(1, round(w * k)), max(1, round(h * k))), Image.LANCZOS).save(path, optimize=True)


# ---------------------------------------------------------------- фоны
S7 = "сцена7_Завод/"
location("ark_lab", "Лаборатория Ковчега/ark_lab.jpg")
location("ark_stairs", "1Лестница_Начало_и_Конец/фон/фон_лестница.jpg")
location("memory_flat", "сцена3_Флешбэки/дом воспоминания/memory_flat.jpg")
location("memory_flat_door_open", "сцена3_Флешбэки/дом воспоминания/memory_flat_door_open.jpg")
location("bar", "сцена3_Флешбэки/бар/бар.jpg")
location("apartment", "сцена5_Квартира_Чарли/Основной фон комнаты/комната_Чарли.jpg")
location("apartment_wrecked", "сцена8_Дорога_Домой/та же квартира Чарли с выбитой дверью/разром/apartment_wrecked.jpg")
location("eden_street", "сцена6_Подземный_Мегаполис/общий панарамный фон/ГородV1.jpg")
location("eden_real", "сцена6_Подземный_Мегаполис/общий панарамный фон/ГородV2.jpg")
location("plant_gate", S7 + "внешний вид завода/внешний_вид_завода.jpg")
location("plant_lower", S7 + "внешний вид завода/нижние_упровни_завода.jpg")
location("plant_hall", S7 + "внешний вид завода/помещение_завода.jpg")
location("plant_scrap", S7 + "внутреннее помещение/внутри.jpg")
location("plant", S7 + "внутреннее помещение/плавильня.jpg")
location("plant_workplace", S7 + "внутреннее помещение/рабочее_место.jpg")
location("plant_terminal_error", S7 + "терминал оборудования состояния/неисправный терминал с закрытой крышкой.jpg")
location("plant_terminal_open", S7 + "терминал оборудования состояния/неисправный терминал с открытой крышкой.jpg")
location("plant_terminal_fixed", S7 + "терминал оборудования состояния/открытый терминал.jpg")
location("plant_terminal", S7 + "терминал оборудования состояния/терминал.jpg")
location("crate_inside", S7 + "ящик 513/общий фон/чтовнутриящика.jpg")

# коридор: фон без двери (3:2) + спрайт двери в проёме, затем обрезка до 16:9
corr = Image.open(src("2Встреча_с_Ученым_Начало_Финал/основной коридор/фон_без_двери.jpg")).convert("RGBA")
cw, ch = corr.size
frame = (round(0.535 * cw), round(0.12 * ch), round(0.82 * cw), round(0.70 * ch))  # проём двери в долях картинки
for name, rel in (("ark_door", "закрытая.png"), ("ark_door_open", "открытая.png")):
    door = Image.open(src("2Встреча_с_Ученым_Начало_Финал/гермодверь/" + rel)).convert("RGBA")
    x0, y0, x1, y1 = solid_bbox(door)
    sx, sy = (frame[2] - frame[0]) / (x1 - x0), (frame[3] - frame[1]) / (y1 - y0)
    scaled = door.resize((round(door.width * sx), round(door.height * sy)), Image.LANCZOS)
    layer = Image.new("RGBA", corr.size, (0, 0, 0, 0))
    layer.paste(scaled, (frame[0] - round(x0 * sx), frame[1] - round(y0 * sy)), scaled)
    img = Image.alpha_composite(corr, layer).convert("RGB")
    top = 100
    img = img.crop((0, top, cw, top + round(cw * 9 / 16))).resize((960, 540), Image.LANCZOS)
    img.save(out("locations", name + ".png"), optimize=True)

# ---------------------------------------------------------------- спрайты эффектов
Image.open(src("1Лестница_Начало_и_Конец/вентилятор/вентилятор.png")).convert("RGBA").resize((256, 256), Image.LANCZOS).save(out("sprites", "fan_blades.png"), optimize=True)
Image.open(src("1Лестница_Начало_и_Конец/вентилятор/крышка.png")).convert("RGBA").resize((256, 256), Image.LANCZOS).save(out("sprites", "fan_cover.png"), optimize=True)

# пропуск и терминал пропуска
P7 = S7 + "терминал пропуска/"
for name, rel in (("badge_idle", "состояние0"), ("badge_ok", "состояние1"), ("badge_denied", "состояние2")):
    im = Image.open(src(f"{P7}{rel}/Designer (3).png")).convert("RGBA")
    save_scaled(im.crop(solid_bbox(im, 40)), out("sprites", name + ".png"), height=620)
card = Image.open(src(P7 + "пропуск/состояние1/Designer (3).png")).convert("RGBA")
save_scaled(card.crop(solid_bbox(card, 40)), out("sprites", "badge_card.png"), height=420)

# ящик: закрытый и открытый в одном кадре
cr = [Image.open(src(S7 + f"ящик 513/состояние{i}/Designer (1).png")).convert("RGBA") for i in (1, 2)]
boxes = [solid_bbox(i, 40) for i in cr]
u = (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes), max(b[3] for b in boxes))
for name, im in (("crate_closed", cr[0]), ("crate_open", cr[1])):
    save_scaled(im.crop(u), out("sprites", name + ".png"), height=640)

# дверь квартиры: целая и выбитая в одном кадре
dd = [Image.open(src(f"сцена8_Дорога_Домой/та же квартира Чарли с выбитой дверью/разром/дверь/состояние{i}/Designer (1).png")).convert("RGBA") for i in (1, 2)]
boxes = [solid_bbox(i, 40) for i in dd]
u = (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes), max(b[3] for b in boxes))
for name, im in (("door_intact", dd[0]), ("door_broken", dd[1])):
    save_scaled(im.crop(u), out("sprites", name + ".png"), height=760)

# ---------------------------------------------------------------- вывески и баннеры города
SIGN_SHEETS = {
    215: "сцена6_Подземный_Мегаполис/вывески/Designer (3).png",
    220: "сцена6_Подземный_Мегаполис/рекламные баннеры/вывески1/Designer (4).png",
    221: "сцена6_Подземный_Мегаполис/рекламные баннеры/вывески2/Designer (5).png",
    222: "сцена6_Подземный_Мегаполис/рекламные баннеры/вывески3/Designer (5).png",
}
# (лист, порядковый номер вывески на листе по порядку выделения) -> имя
SIGNS = {
    "repair": (215, 0), "medical": (215, 1), "noodle_bar": (215, 2), "transit7": (215, 3), "hab_unit": (215, 5),
    "cyber_repair": (215, 9), "omega_dwell": (215, 12), "noodle_banner": (220, 2), "metro": (220, 4),
    "clinic": (220, 6), "transit3": (221, 3), "synth_noodles": (222, 0), "repair4": (222, 1),
    "neuro_cafe": (222, 4), "cyber_optics": (222, 5), "water": (222, 6), "omega_power": (222, 8),
}


def split_sheet(rel):
    im = Image.open(src(rel)).convert("RGBA")
    a = np.asarray(im)[:, :, 3] > 25
    lab, _ = ndi.label(ndi.binary_dilation(a, iterations=18))
    result = []
    for i, sl in enumerate(ndi.find_objects(lab), 1):
        ys, xs = sl
        mask = lab[sl] == i
        area = (mask & a[sl]).sum()
        if area < 6000 or (xs.stop - xs.start) < 90 or (ys.stop - ys.start) < 50:
            continue
        crop = im.crop((xs.start, ys.start, xs.stop, ys.stop))
        alpha = np.minimum(np.asarray(crop)[:, :, 3], (mask & ndi.binary_dilation(a[sl], iterations=2)).astype(np.uint8) * 255)
        crop.putalpha(Image.fromarray(alpha))
        result.append(crop)
    return result


sheets = {n: split_sheet(rel) for n, rel in SIGN_SHEETS.items()}
for name, (sheet, idx) in SIGNS.items():
    save_scaled(sheets[sheet][idx], out("sprites", "signs", name + ".png"), width=256)

# ---------------------------------------------------------------- персонажи
CH = "Персонажи/"
NPC = [f"{CH}Люди_Неписи/NPC({i}).png" for i in range(1, 10)]
for i, rel in enumerate(NPC, 1):
    im = Image.open(src(rel)).convert("RGBA")
    save_scaled(im.crop(solid_bbox(im, 40)), out("sprites", "chars", f"npc{i}.png"), height=420)
# персонажи в полный рост для сцен (`@cast`): идентификатор -> файл; thug2 это второй подручный
FULL = {
    "charlie": CH + "Чарли/524.png",
    "sam": CH + "Сэм/Designer (13).png",
    "ellis": CH + "Эллис/жлис2.png",
    "scientist": CH + "Ученый/Designer (1).png",
    "courier": CH + "Курьер/КурьерЭ1.png",
    "creditor1": CH + "Сын Кредитора/Сын_Кредитора(1).png",
    "thug": CH + "Подручный/Подручный1.png",
    "thug2": CH + "Подручный/Подручный2.png",
    "worker": CH + "Рабочий/рабочий1/рабочий1(1).png",
    "technician": CH + "Техник/Техник1.png",
}
for cid, rel in FULL.items():
    im = Image.open(src(rel)).convert("RGBA")
    save_scaled(im.crop(solid_bbox(im, 40)), out("sprites", "chars", cid + ".png"), height=640)

# бюсты для диалогов: идентификатор персонажа -> (файл, доля высоты фигуры сверху)
BUSTS = {
    "charlie": (CH + "Чарли/524.png", 0.46),
    "sam": (CH + "Сэм/Designer (13).png", 0.46),
    "ellis": (CH + "Эллис/жлис2.png", 0.62),
    "scientist": (CH + "Ученый/Designer (1).png", 0.46),
    "courier": (CH + "Курьер/КурьерЭ1.png", 0.46),
    "creditor1": (CH + "Сын Кредитора/Сын_Кредитора(1).png", 0.46),
    "thug": (CH + "Подручный/Подручный1.png", 0.46),
    "worker": (CH + "Рабочий/рабочий1/рабочий1(1).png", 0.46),
    "technician": (CH + "Техник/Техник1.png", 0.46),
    "guard": (CH + "Охранник/Охранник1.png", 0.46),
}
for cid, (rel, frac) in BUSTS.items():
    im = Image.open(src(rel)).convert("RGBA")
    x0, y0, x1, y1 = solid_bbox(im, 40)
    h = round((y1 - y0) * frac)
    band = im.crop((x0, y0, x1, y0 + h))
    bx0, by0, bx1, by1 = solid_bbox(band, 40)
    pad = round(0.04 * (bx1 - bx0))
    bust = im.crop((max(0, x0 + bx0 - pad), y0, min(im.width, x0 + bx1 + pad), y0 + h))
    save_scaled(bust, out("portraits", cid + ".png"), height=560)
print("готово:", os.path.abspath(OUT))
