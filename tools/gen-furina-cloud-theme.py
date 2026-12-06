"""生成「芙宁娜 · 枫丹云阁」主题包（id: furina-cloud）。

完全还原 `Furina Cloud Panel.svg` 与 `底部 Tap.svg` 的视觉设计：
- 整屏云海城堡水花背景 + 底部水波倒影
- 服务器状态卡：皇家蓝城堡渐变卡底 (`heroCard`, scale=cover) + 芙宁娜透明溢出立绘 (`hero`, scale=overflow)
- 玻璃卡片：冷白微透渐变 + 1dp 高光描边 + 右上角九宫格安全区内的四芒星与小皇冠水印
- 启动条：水花波纹蓝渐变胶囊 (`startButton` / `accent`)
- 底部导航：白色微透导航栏 + 7 枚来自 `底部 Tap.svg` 的彩色手绘风定制图标

用法：
    python tools/gen-furina-cloud-theme.py
产物：
    ../_theme_kit/furina-cloud.mctheme
    docs/furina-cloud.mctheme
"""
import json
import os
import shutil
import subprocess
import sys

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
PROJ = os.path.dirname(HERE)
WORK_ROOT = os.path.join(os.path.dirname(PROJ), "_theme_kit")
SRC = os.path.join(WORK_ROOT, "furina-cloud-src")
BUILD = os.path.join(WORK_ROOT, "furina-cloud")
KIT = os.path.join(WORK_ROOT, "kit", "theme-kit")
TOOL = os.path.join(KIT, "tools", "themetool.py")
OUT_KIT = os.path.join(WORK_ROOT, "furina-cloud.mctheme")
OUT_DOC = os.path.join(PROJ, "docs", "furina-cloud.mctheme")
OUT_BUILTIN = os.path.join(PROJ, "app", "src", "main", "assets", "themes", "furina-cloud.mctheme")

SCALE = 3

ID = "furina-cloud"
NAME = "芙宁娜 · 枫丹云阁"
VERSION = "1.0.0"
AUTHOR = "Minexa Theme Kit"
DESC = "还原 Furina Cloud Panel 设计稿：云海城堡背景、芙宁娜溢出立绘状态卡、水花启动条、星冠玻璃卡与定制底栏图标。"

# ── 配色令牌（基于 SVG 实色采样，均通过 WCAG AA ≥ 4.5:1 校验） ──
LIGHT = {
    "primary": "#2447B3",
    "onPrimary": "#FFFFFF",
    "primaryContainer": "#E8EFFD",
    "onPrimaryContainer": "#2447B3",
    "secondary": "#0E7D94",
    "onSecondary": "#FFFFFF",
    "secondaryContainer": "#E0F5FA",
    "onSecondaryContainer": "#0C5F70",
    "tertiary": "#D4364E",
    "onTertiary": "#FFFFFF",
    "tertiaryContainer": "#FDECEF",
    "onTertiaryContainer": "#B8253C",
    "background": "#E8F0FE",
    "onBackground": "#171E47",
    "surface": "#F8FAFF",
    "onSurface": "#171E47",
    "surfaceVariant": "#F5F8FE",
    "onSurfaceVariant": "#5E6782",
    "outline": "#DCE5F7",
    "outlineVariant": "#E4ECFA",
    "surfaceTint": "#2447B3",
    "surfaceContainerLowest": "#FFFFFF",
    "surfaceContainerLow": "#F9FBFF",
    "surfaceContainer": "#F5F8FE",
    "surfaceContainerHigh": "#EFF4FD",
    "surfaceContainerHighest": "#E8EFFD",
    "surfaceDim": "#DCE6FA",
    "surfaceBright": "#FFFFFF",
    "inverseSurface": "#171E47",
    "inverseOnSurface": "#EEF3FC",
    "inversePrimary": "#9FBCFF",
    "scrim": "#000000",
}

LIGHT_EXT = {
    "glassTop": "#FFFFFF",
    "glassMid": "#F9FBFF",
    "glassBottom": "#F4F8FF",
    "glassRim": "#FFFFFF",
    "cardRim": "#FFFFFF",
    "pillStart": "#3862D0",
    "pillEnd": "#2447B3",
    "navActiveStart": "#D0D9FE",
    "navActiveEnd": "#E3ECFC",
    "heroTrack": "#38FFFFFF",
    "heroBarStart": "#A8FFF9",
    "heroBarEnd": "#3CBBD8",
    "heroOnDim": "#E0ECFF",
    "heroOnSoft": "#FFFFFF",
    "inkTitle": "#171E47",
    "inkBody": "#4B5675",
    "inkHint": "#5E6782",
    "night": "#1B2E6E",
    "deep": "#0E1A3D",
    "hydro": "#66EAE4",
    "gold": "#C9A65A",
    "goldInk": "#8A6A21",
    "topGlow": "#241B2E6E",
    "navSurface": "#F5F6F9FF",
}

DARK = {
    "primary": "#8FB2FF",
    "onPrimary": "#0D1E4D",
    "primaryContainer": "#1F336B",
    "onPrimaryContainer": "#DCE7FF",
    "secondary": "#5CE1DC",
    "onSecondary": "#04262A",
    "secondaryContainer": "#123D47",
    "onSecondaryContainer": "#BEF7F4",
    "tertiary": "#F78191",
    "onTertiary": "#420B15",
    "tertiaryContainer": "#4C1D27",
    "onTertiaryContainer": "#FFD9DF",
    "background": "#0B1328",
    "onBackground": "#E8EFFF",
    "surface": "#131E3A",
    "onSurface": "#E8EFFF",
    "surfaceVariant": "#1A274A",
    "onSurfaceVariant": "#B4C2E2",
    "outline": "#344A7D",
    "outlineVariant": "#263864",
    "surfaceTint": "#8FB2FF",
    "surfaceContainerLowest": "#080E1E",
    "surfaceContainerLow": "#0F1830",
    "surfaceContainer": "#131E3A",
    "surfaceContainerHigh": "#182546",
    "surfaceContainerHighest": "#203057",
    "surfaceDim": "#0B1328",
    "surfaceBright": "#2B3E6E",
    "inverseSurface": "#E8EFFF",
    "inverseOnSurface": "#131E3A",
    "inversePrimary": "#2447B3",
    "scrim": "#000000",
}

DARK_EXT = {
    "glassTop": "#1B284B",
    "glassMid": "#162140",
    "glassBottom": "#121B36",
    "glassRim": "#3E5896",
    "cardRim": "#334A80",
    "pillStart": "#3A64D4",
    "pillEnd": "#2447B3",
    "navActiveStart": "#22366E",
    "navActiveEnd": "#2B4284",
    "heroTrack": "#38FFFFFF",
    "heroBarStart": "#A8FFF9",
    "heroBarEnd": "#3CBBD8",
    "heroOnDim": "#CEDCF8",
    "heroOnSoft": "#FFFFFF",
    "inkTitle": "#EEF4FF",
    "inkBody": "#C3D0EC",
    "inkHint": "#9AAAD0",
    "night": "#0A1229",
    "deep": "#070D1F",
    "hydro": "#5CE1DC",
    "gold": "#E0C17D",
    "goldInk": "#F0DCB0",
    "topGlow": "#33070D1F",
    "navSurface": "#F2131E3A",
}

SHAPE = {
    "cardRadius": 19,
    "controlRadius": 20,
    "dialogRadius": 24,
    "heroRadius": 19,
    "navRadius": 18,
}

METRICS = {
    "glassAlpha": 0.92,
    "backdropScrimDark": 0.58,
    "backdropTopGlowAlpha": 0.12,
    "heroCardOffsetRatio": 0.0407,
    "accentArtAlpha": 0.95,
    "navSurfaceAlpha": 0.96,
    "heroScrim": 0.0,
}

TYPO = {
    "titleLetterSpacing": 0.2,
    "heroTitleSize": 20.0,
    "useSerifTitle": False,
}


def _vgrad(w, h, top, bottom, alpha=255):
    yy = np.linspace(0, 1, max(1, h), dtype=np.float32)[:, None, None]
    c0 = np.array(top, dtype=np.float32)[None, None, :]
    c1 = np.array(bottom, dtype=np.float32)[None, None, :]
    rgb = np.clip(c0 * (1 - yy) + c1 * yy, 0, 255).astype(np.uint8)
    rgb = np.broadcast_to(rgb, (h, w, 3)).copy()
    if isinstance(alpha, tuple):
        aa = np.linspace(alpha[0], alpha[1], max(1, h), dtype=np.float32)[:, None]
        aa = np.broadcast_to(aa, (h, w)).astype(np.uint8)
    else:
        aa = np.full((h, w), int(alpha), dtype=np.uint8)
    rgba = np.dstack([rgb, aa])
    return Image.fromarray(rgba, "RGBA")


def _rounded_mask(w, h, r):
    if r <= 0:
        return Image.new("L", (w, h), 255)
    m = Image.new("L", (w * 4, h * 4), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, w * 4 - 1, h * 4 - 1], radius=r * 4, fill=255)
    return m.resize((w, h), Image.LANCZOS)


def _draw_crown_star_corner(canvas, w, h, color, alpha_val):
    """在右上角九宫格安全区 (48x22dp 内) 画一枚四芒星 + 小皇冠水印，拉伸不变形。"""
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    col = tuple(color) + (int(alpha_val),)
    # 四芒星中心 (w - 36*SCALE, 11*SCALE), 半径 5.5*SCALE
    sx = w - int(36 * SCALE)
    sy = int(11 * SCALE)
    sr = int(5.5 * SCALE)
    star_pts = [
        (sx, sy - sr),
        (sx + sr * 0.28, sy - sr * 0.28),
        (sx + sr, sy),
        (sx + sr * 0.28, sy + sr * 0.28),
        (sx, sy + sr),
        (sx - sr * 0.28, sy + sr * 0.28),
        (sx - sr, sy),
        (sx - sr * 0.28, sy - sr * 0.28),
    ]
    d.polygon(star_pts, fill=col)

    # 小皇冠 (落在 w - 28*SCALE .. w - 6*SCALE, 5*SCALE .. 18*SCALE)
    cx0 = w - int(27 * SCALE)
    cx1 = w - int(7 * SCALE)
    cy_top = int(5 * SCALE)
    cy_bot = int(16 * SCALE)
    mid = (cx0 + cx1) / 2.0
    cw = cx1 - cx0
    crown_pts = [
        (cx0 + cw * 0.08, cy_bot),
        (cx0, cy_top + (cy_bot - cy_top) * 0.25),
        (cx0 + cw * 0.26, cy_top + (cy_bot - cy_top) * 0.52),
        (mid, cy_top),
        (cx1 - cw * 0.26, cy_top + (cy_bot - cy_top) * 0.52),
        (cx1, cy_top + (cy_bot - cy_top) * 0.25),
        (cx1 - cw * 0.08, cy_bot),
    ]
    d.polygon(crown_pts, fill=col)
    d.rounded_rectangle(
        [cx0 + cw * 0.08, cy_bot + int(1.5 * SCALE), cx1 - cw * 0.08, cy_bot + int(3.2 * SCALE)],
        radius=max(1, int(0.8 * SCALE)),
        fill=col,
    )
    canvas.alpha_composite(layer)


def _render_panel(w_dp, h_dp, r_dp, top, bottom, rim, alpha=255, rim_w=1.4, watermark=None):
    w, h, r = w_dp * SCALE, h_dp * SCALE, r_dp * SCALE
    img = _vgrad(w, h, top, bottom, alpha=alpha)
    mask = _rounded_mask(w, h, r)
    img.putalpha(ImageChops.multiply(img.getchannel("A"), mask))
    if watermark:
        wm_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        _draw_crown_star_corner(wm_layer, w, h, watermark[0], watermark[1])
        wm_layer.putalpha(ImageChops.multiply(wm_layer.getchannel("A"), mask))
        img = Image.alpha_composite(img, wm_layer)
    if rim:
        rim_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(rim_layer)
        rim_col = rim if len(rim) == 4 else tuple(rim) + (255,)
        if r > 0:
            d.rounded_rectangle([1, 1, w - 2, h - 2], radius=max(1, r - 1), outline=rim_col, width=max(1, int(round(rim_w * SCALE))))
        else:
            d.line([(0, 1), (w, 1)], fill=rim_col, width=max(1, int(round(rim_w * SCALE))))
        img = Image.alpha_composite(img, rim_layer)
    return img


def _render_hero_card(dark=False):
    hc_w, hc_h = 1080, 490
    yy, xx = np.mgrid[0:hc_h, 0:hc_w].astype(np.float32)
    ny, nx = yy / (hc_h - 1), xx / (hc_w - 1)
    if not dark:
        c_top = np.array([96, 128, 214], dtype=np.float32)
        c_mid = np.array([58, 88, 188], dtype=np.float32)
        c_bot = np.array([40, 68, 172], dtype=np.float32)
        glow_boost = np.array([54, 58, 42], dtype=np.float32)
        castle_col = (34, 58, 148)
        castle_alpha = 90.0
    else:
        c_top = np.array([34, 54, 112], dtype=np.float32)
        c_mid = np.array([22, 36, 82], dtype=np.float32)
        c_bot = np.array([15, 25, 62], dtype=np.float32)
        glow_boost = np.array([24, 30, 40], dtype=np.float32)
        castle_col = (12, 20, 52)
        castle_alpha = 110.0

    vert = np.where(
        ny[..., None] < 0.5,
        c_top * (1 - ny[..., None] * 2) + c_mid * (ny[..., None] * 2),
        c_mid * (1 - (ny[..., None] - 0.5) * 2) + c_bot * ((ny[..., None] - 0.5) * 2),
    )
    glow_d = np.exp(-(((nx - 0.36) / 0.28) ** 2 + ((ny - 0.16) / 0.36) ** 2))
    vert = np.clip(vert + glow_d[..., None] * glow_boost, 0, 255)
    hc_img = Image.fromarray(vert.astype(np.uint8)).convert("RGBA")

    cmask = Image.open(os.path.join(SRC, "castle_mask.png")).convert("L")
    c_arr = np.array(cmask, dtype=np.float32) / 255.0
    c_rgba = np.zeros((c_arr.shape[0], c_arr.shape[1], 4), dtype=np.uint8)
    c_rgba[:, :, 0], c_rgba[:, :, 1], c_rgba[:, :, 2] = castle_col
    c_rgba[:, :, 3] = np.clip(c_arr * castle_alpha, 0, 255).astype(np.uint8)
    c_im = Image.fromarray(c_rgba, "RGBA").resize((int(hc_w * 0.52), int(hc_h * 0.88)), Image.LANCZOS)
    hc_img.alpha_composite(c_im, (int(hc_w * 0.08), int(hc_h * 0.12)))
    return hc_img


def _render_start_btn(dark=False):
    w, h, r = 328 * SCALE, 46 * SCALE, 20 * SCALE
    btn = Image.open(os.path.join(SRC, "start_btn_clean.png")).convert("RGBA").resize((w, h), Image.LANCZOS)
    if dark:
        arr = np.array(btn, dtype=np.float32)
        arr[:, :, :3] *= np.array([0.78, 0.82, 0.90])[None, None, :]
        btn = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGBA")
    mask = _rounded_mask(w, h, r)
    btn.putalpha(mask)
    rim_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    rim_col = (126, 182, 255, 165) if dark else (168, 212, 255, 170)
    ImageDraw.Draw(rim_layer).rounded_rectangle([1, 1, w - 2, h - 2], radius=r - 1, outline=rim_col, width=max(1, int(1.3 * SCALE)))
    return Image.alpha_composite(btn, rim_layer)


def _render_preview(tiles_dir, bg_path, hero_path):
    """生成 405x900 真实效果缩略图。"""
    w, h = 405, 900
    bg = Image.open(bg_path).convert("RGBA").resize((w, h), Image.LANCZOS)

    # Top pill button
    pill = Image.open(os.path.join(tiles_dir, "pillButton.webp")).convert("RGBA").resize((116, 36), Image.LANCZOS)
    bg.alpha_composite(pill, (w - 16 - 116, 38))

    # Hero card + overflowing Furina
    hc = Image.open(os.path.join(tiles_dir, "heroCard.webp")).convert("RGBA").resize((w - 32, 182), Image.LANCZOS)
    hmask = _rounded_mask(w - 32, 182, 19)
    hc.putalpha(hmask)
    bg.alpha_composite(hc, (16, 90))
    hero = Image.open(hero_path).convert("RGBA")
    hh = int(182 * 1.13)
    hw = int(hh * hero.width / hero.height)
    hero_s = hero.resize((hw, hh), Image.LANCZOS)
    bg.alpha_composite(hero_s, (16 + (w - 32) - hw + 14, 90 - (hh - 182)))

    # Card 2
    card = Image.open(os.path.join(tiles_dir, "card.webp")).convert("RGBA").resize((w - 32, 118), Image.LANCZOS)
    bg.alpha_composite(card, (16, 286))

    # Card 3 + Start Button
    card3 = Image.open(os.path.join(tiles_dir, "card.webp")).convert("RGBA").resize((w - 32, 198), Image.LANCZOS)
    bg.alpha_composite(card3, (16, 418))
    start = Image.open(os.path.join(tiles_dir, "startButton.webp")).convert("RGBA").resize((w - 60, 44), Image.LANCZOS)
    bg.alpha_composite(start, (30, 554))

    # Card 4 & 5
    cc = Image.open(os.path.join(tiles_dir, "cardCompact.webp")).convert("RGBA").resize((w - 32, 52), Image.LANCZOS)
    bg.alpha_composite(cc, (16, 630))
    bg.alpha_composite(cc, (16, 692))

    # Navbar + 7 custom icons
    nav = Image.open(os.path.join(tiles_dir, "navbar.webp")).convert("RGBA").resize((w, 80), Image.LANCZOS)
    bg.alpha_composite(nav, (0, h - 80))
    nav_names = ["navDashboard", "navDownload", "navServer", "navFiles", "navTerminal", "navSettings", "navMore"]
    slot_w = w / 7.0
    for i, nm in enumerate(nav_names):
        ic = Image.open(os.path.join(SRC, f"{nm}.png")).convert("RGBA").resize((28, 28), Image.LANCZOS)
        if i == 0:
            pill_d = Image.new("RGBA", (44, 30), (0, 0, 0, 0))
            ImageDraw.Draw(pill_d).rounded_rectangle([0, 0, 43, 29], radius=15, fill=(208, 217, 254, 255))
            bg.alpha_composite(pill_d, (int(slot_w * 0.5 - 22), h - 68))
        bg.alpha_composite(ic, (int(slot_w * (i + 0.5) - 14), h - 67))

    bg.convert("RGB").save(os.path.join(BUILD, "preview.webp"), "WEBP", quality=88, method=6)


def main():
    if not os.path.isdir(SRC):
        raise SystemExit(f"缺少源素材目录: {SRC}")
    if os.path.isdir(BUILD):
        shutil.rmtree(BUILD)
    tiles_dir = os.path.join(BUILD, "assets", "tiles")
    tiles_dark_dir = os.path.join(BUILD, "assets", "tiles-dark")
    nav_dir = os.path.join(BUILD, "assets", "nav")
    os.makedirs(tiles_dir, exist_ok=True)
    os.makedirs(tiles_dark_dir, exist_ok=True)
    os.makedirs(nav_dir, exist_ok=True)

    # 1. 整屏背景 / Hero 溢出立绘 / 启动条插画
    bg_path = os.path.join(BUILD, "assets", "background.webp")
    Image.open(os.path.join(SRC, "background_clean.png")).convert("RGB").save(bg_path, "WEBP", quality=86, method=6)

    hero_path = os.path.join(BUILD, "assets", "hero.webp")
    hero_src = Image.open(os.path.join(SRC, "hero_clean.png")).convert("RGBA")
    hero_src.save(hero_path, "WEBP", quality=90, method=6)

    accent_path = os.path.join(BUILD, "assets", "accent.webp")
    Image.open(os.path.join(SRC, "start_btn_clean.png")).convert("RGBA").resize((1188, 159), Image.LANCZOS).save(
        accent_path, "WEBP", quality=90, method=6
    )

    # 2. 组件贴图（浅色 + 深色两套）
    tiles_spec = {
        "card": (328, 96, 19, [20, 22, 48, 20], lambda d: _render_panel(
            328, 96, 19,
            (27, 40, 75) if d else (255, 255, 255),
            (19, 29, 56) if d else (245, 248, 255),
            (62, 88, 150, 235) if d else (255, 255, 255, 255),
            alpha=(180, 162) if d else (162, 146),
            watermark=((78, 110, 190), 115) if d else ((172, 198, 248), 145),
        )),
        "cardCompact": (328, 56, 19, [20, 18, 20, 18], lambda d: _render_panel(
            328, 56, 19,
            (27, 40, 75) if d else (255, 255, 255),
            (19, 29, 56) if d else (245, 248, 255),
            (62, 88, 150, 235) if d else (255, 255, 255, 255),
            alpha=(180, 162) if d else (162, 146),
        )),
        "startButton": (328, 46, 20, [22, 20, 22, 20], lambda d: _render_start_btn(d)),
        "stopButton": (164, 46, 20, [20, 20, 20, 20], lambda d: _render_panel(
            164, 46, 20,
            (238, 96, 88) if d else (246, 111, 102),
            (198, 60, 54) if d else (218, 72, 63),
            (255, 190, 185, 180),
            rim_w=1.2,
        )),
        "pillButton": (116, 36, 18, [18, 18, 18, 18], lambda d: _render_panel(
            116, 36, 18,
            (62, 106, 220) if d else (56, 98, 208),
            (38, 74, 186) if d else (36, 71, 179),
            (139, 176, 250, 230),
            rim_w=1.3,
        )),
        "primaryButton": (328, 44, 20, [20, 20, 20, 20], lambda d: _render_panel(
            328, 44, 20,
            (62, 106, 220) if d else (56, 98, 208),
            (38, 74, 186) if d else (36, 71, 179),
            (139, 176, 250, 200),
            rim_w=1.2,
        )),
        "rowButton": (328, 40, 18, [18, 18, 18, 18], lambda d: _render_panel(
            328, 40, 18,
            (30, 44, 82) if d else (245, 248, 254),
            (24, 36, 68) if d else (232, 239, 253),
            (54, 78, 134, 220) if d else (220, 230, 250, 255),
            rim_w=1.1,
        )),
        "inputField": (328, 56, 18, [18, 18, 18, 18], lambda d: _render_panel(
            328, 56, 18,
            (25, 36, 66) if d else (245, 248, 254),
            (21, 31, 58) if d else (240, 245, 254),
            (56, 80, 136, 220) if d else (220, 229, 247, 255),
            rim_w=1.1,
        )),
        "banner": (328, 48, 18, [18, 18, 18, 18], lambda d: _render_panel(
            328, 48, 18,
            (27, 40, 75) if d else (238, 243, 252),
            (23, 35, 66) if d else (232, 239, 252),
            (54, 78, 134, 220) if d else (220, 229, 247, 255),
            rim_w=1.1,
        )),
        "chip": (96, 28, 14, [14, 14, 14, 14], lambda d: _render_panel(
            96, 28, 14,
            (34, 50, 92) if d else (232, 239, 253),
            (28, 42, 80) if d else (224, 234, 252),
            (60, 84, 144, 200) if d else (220, 229, 247, 255),
            rim_w=1.0,
        )),
        "header": (360, 56, 0, None, lambda d: _vgrad(
            360 * SCALE, 56 * SCALE,
            (14, 26, 61) if d else (226, 237, 254),
            (14, 26, 61) if d else (226, 237, 254),
            alpha=(120, 0) if d else (110, 0),
        )),
        "navbar": (360, 80, 0, None, lambda d: _render_panel(
            360, 80, 0,
            (18, 28, 56) if d else (247, 250, 255),
            (14, 22, 46) if d else (238, 242, 254),
            (48, 68, 122, 235) if d else (255, 255, 255, 255),
            alpha=(192, 178) if d else (182, 168),
            rim_w=1.3,
        )),
        "dialog": (320, 200, 24, [24, 24, 52, 24], lambda d: _render_panel(
            320, 200, 24,
            (24, 36, 70) if d else (255, 255, 255),
            (18, 28, 56) if d else (244, 248, 255),
            (64, 90, 152, 220) if d else (220, 230, 250, 255),
            watermark=((78, 110, 190), 85) if d else ((182, 203, 250), 120),
        )),
    }

    assets = {
        "background": "assets/background.webp",
        "hero": "assets/hero.webp",
        "accent": "assets/accent.webp",
    }
    meta = {
        "background": {"width": 1080, "height": 2378, "scale": "crop"},
        "hero": {
            "width": hero_src.width,
            "height": hero_src.height,
            "scale": "overflow",
            "overflowScale": 1.13,
            "overflowRightRatio": 0.042,
            "overflowTopFraction": 1.0,
        },
        "accent": {"width": 1188, "height": 159, "scale": "overflow"},
    }
    assets_dark = {}
    meta_dark = {}

    # heroCard (aspect-preserving cover scale)
    hc_l = _render_hero_card(dark=False)
    hc_d = _render_hero_card(dark=True)
    hc_l.save(os.path.join(tiles_dir, "heroCard.webp"), "WEBP", quality=90, method=6)
    hc_d.save(os.path.join(tiles_dark_dir, "heroCard.webp"), "WEBP", quality=90, method=6)
    assets["heroCard"] = "assets/tiles/heroCard.webp"
    assets_dark["heroCard"] = "assets/tiles-dark/heroCard.webp"
    meta["heroCard"] = {"width": 328, "height": 149, "scale": "cover"}
    meta_dark["heroCard"] = {"width": 328, "height": 149, "scale": "cover"}

    for slot, (dw, dh, r, npatch, fn) in tiles_spec.items():
        rel = f"assets/tiles/{slot}.webp"
        rel_dark = f"assets/tiles-dark/{slot}.webp"
        fn(False).save(os.path.join(BUILD, rel), "WEBP", quality=92, method=6)
        fn(True).save(os.path.join(BUILD, rel_dark), "WEBP", quality=92, method=6)
        assets[slot] = rel
        assets_dark[slot] = rel_dark
        m = {"width": dw, "height": dh}
        if npatch:
            m["ninePatch"] = npatch
        meta[slot] = m
        meta_dark[slot] = dict(m)

    # 3. 底部导航 7 枚定制图标（来自 底部 Tap.svg）
    for nm in ["navDashboard", "navDownload", "navServer", "navFiles", "navTerminal", "navSettings", "navMore"]:
        rel = f"assets/nav/{nm}.webp"
        Image.open(os.path.join(SRC, f"{nm}.png")).convert("RGBA").save(
            os.path.join(BUILD, rel), "WEBP", quality=92, method=6
        )
        assets[nm] = rel
        meta[nm] = {"width": 28, "height": 28}

    # 4. 缩略图
    _render_preview(tiles_dir, bg_path, hero_path)

    # 5. manifest & tokens
    manifest = {
        "schemaVersion": 1,
        "id": ID,
        "name": NAME,
        "version": VERSION,
        "author": AUTHOR,
        "description": DESC,
        "minAppVersionCode": 61,
        "supportsDark": True,
        "preview": "preview.webp",
        "tokens": "tokens.json",
        "assets": assets,
        "assetsMeta": meta,
        "assetsDark": assets_dark,
        "assetsMetaDark": meta_dark,
    }
    tokens = {
        "schemaVersion": 1,
        "shape": SHAPE,
        "metrics": METRICS,
        "color": {"light": LIGHT, "dark": DARK},
        "ext": {"light": LIGHT_EXT, "dark": DARK_EXT},
        "typography": TYPO,
    }
    with open(os.path.join(BUILD, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    with open(os.path.join(BUILD, "tokens.json"), "w", encoding="utf-8") as f:
        json.dump(tokens, f, ensure_ascii=False, indent=2)

    # 6. 打包 + 校验
    subprocess.run([sys.executable, TOOL, "pack", BUILD, "-o", OUT_KIT], check=True)
    subprocess.run([sys.executable, TOOL, "validate", OUT_KIT], check=True)
    shutil.copyfile(OUT_KIT, OUT_DOC)
    os.makedirs(os.path.dirname(OUT_BUILTIN), exist_ok=True)
    shutil.copyfile(OUT_KIT, OUT_BUILTIN)
    print("->", OUT_KIT, os.path.getsize(OUT_KIT) // 1024, "KB")
    print("->", OUT_DOC, os.path.getsize(OUT_DOC) // 1024, "KB")
    print("->", OUT_BUILTIN, os.path.getsize(OUT_BUILTIN) // 1024, "KB")


if __name__ == "__main__":
    main()
