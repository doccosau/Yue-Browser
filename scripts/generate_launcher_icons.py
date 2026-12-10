#!/usr/bin/env python3
"""
Generate flagship Yue Browser launcher icons ("Nguyet Quy" - Lunar Orbit & Silk Wind):
- Rich multi-layer Celadon-Indigo-Midnight radial + linear sky backdrop with subtle orbital halo
- Sculpted Pearl-to-Celadon gradient Crescent Moon with golden-ratio tapered cusps
- Aerodynamic tapered Silk Wind swoosh (evoking Tich Phong wind + browser velocity)
- Delicate 4-point guiding star spark nested inside the lunar arc
Outputs 5 mipmap densities (square + round) + Adaptive Icon v26 (with multi-stop gradients)
+ Android 13+ <monochrome> + status bar vector icon.
"""
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES_DIR = os.path.join(ROOT, "android", "app", "src", "main", "res")

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}


def png_chunk(ctype, data):
    return (
        struct.pack(">I", len(data))
        + ctype
        + data
        + struct.pack(">I", zlib.crc32(ctype + data) & 0xFFFFFFFF)
    )


def write_rgba_png(path, width, height, rgba_bytes):
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)
        raw.extend(rgba_bytes[y * stride : (y + 1) * stride])
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = (
        b"\x89PNG\r\n\x1a\n"
        + png_chunk(b"IHDR", ihdr)
        + png_chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + png_chunk(b"IEND", b"")
    )
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(png)


def clamp(v, lo=0.0, hi=1.0):
    return lo if v < lo else (hi if v > hi else v)


def smoothstep(edge0, edge1, x):
    t = clamp((x - edge0) / (edge1 - edge0))
    return t * t * (3.0 - 2.0 * t)


def lerp(a, b, t):
    return a + (b - a) * t


def blend_over(dst, src_rgb, alpha):
    a = clamp(alpha)
    return (
        dst[0] * (1.0 - a) + src_rgb[0] * a,
        dst[1] * (1.0 - a) + src_rgb[1] * a,
        dst[2] * (1.0 - a) + src_rgb[2] * a,
    )


def precompute_ribbon(p0, p1, p2, p3, w_start, w_mid, w_end, steps=44):
    pts = []
    for k in range(steps + 1):
        t = k / steps
        mt = 1.0 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        # Smooth aerodynamic taper: sharp tail -> sleek belly -> sharp tip
        env = math.sin(math.pi * (t ** 0.85))
        radius = w_start * (1.0 - t) + w_end * t + w_mid * (env ** 1.15)
        pts.append((x, y, radius, t))
    return pts


RIBBON_MAIN = precompute_ribbon(
    (-0.46, 0.34), (-0.12, 0.24), (0.20, 0.12), (0.50, -0.14),
    w_start=0.004, w_mid=0.056, w_end=0.005, steps=20
)
RIBBON_SUB = precompute_ribbon(
    (-0.24, 0.44), (0.04, 0.36), (0.26, 0.26), (0.44, 0.10),
    w_start=0.003, w_mid=0.026, w_end=0.003, steps=16
)


def ribbon_sdf(px, py, pts):
    best_sd = 1e9
    best_t = 0.0
    for i in range(len(pts) - 1):
        x0, y0, r0, t0 = pts[i]
        x1, y1, r1, t1 = pts[i + 1]
        vx, vy = x1 - x0, y1 - y0
        c2 = vx * vx + vy * vy
        u = clamp(((px - x0) * vx + (py - y0) * vy) / c2) if c2 > 1e-12 else 0.0
        cx, cy = x0 + u * vx, y0 + u * vy
        r = r0 + u * (r1 - r0)
        sd = math.hypot(px - cx, py - cy) - r
        if sd < best_sd:
            best_sd = sd
            best_t = t0 + u * (t1 - t0)
    return best_sd, best_t


def star4_sdf(px, py, cx, cy, size):
    # Sleek concave 4-point diamond star (astroid-like)
    dx = abs(px - cx) / size
    dy = abs(py - cy) / size
    # Superellipse p = 0.58 produces graceful sharp star points
    v = (dx ** 0.58 + dy ** 0.58) ** (1.0 / 0.58)
    return (v - 1.0) * size


def sample_icon(nx, ny, is_round, px_size):
    aa = max(0.012, 2.2 / px_size)

    # Outer mask (squircle or circle)
    if is_round:
        mask_sd = math.hypot(nx, ny) - 0.96
    else:
        # Superellipse / MagicOS continuous squircle (n = 4.6)
        ax, ay = abs(nx) / 0.92, abs(ny) / 0.92
        mask_sd = ((ax ** 4.6 + ay ** 4.6) ** (1.0 / 4.6) - 1.0) * 0.92

    outer_alpha = 1.0 - smoothstep(-aa, aa, mask_sd)
    if outer_alpha <= 0.001:
        return (0.0, 0.0, 0.0, 0.0)

    # 1. Rich Multi-Layer Celadon-Indigo-Midnight Backdrop
    diag = clamp((nx * 0.42 + ny * 0.58 + 0.95) / 1.90)
    if diag < 0.48:
        u = diag / 0.48
        col = (
            lerp(32.0, 17.0, u),   # #206B7A -> #113C59
            lerp(107.0, 60.0, u),
            lerp(122.0, 89.0, u),
        )
    else:
        u = (diag - 0.48) / 0.52
        col = (
            lerp(17.0, 10.0, u),   # #113C59 -> #0A1626
            lerp(60.0, 22.0, u),
            lerp(89.0, 38.0, u),
        )

    # Luminous moonlight radial aura behind the emblem
    d_aura = math.hypot(nx - 0.02, ny + 0.04)
    aura = math.exp(-d_aura * d_aura * 3.2) * 0.38
    col = blend_over(col, (76.0, 206.0, 218.0), aura)

    # Subtle top-left specular glass sheen (MagicOS 11 polish)
    d_sheen = math.hypot(nx + 0.58, ny + 0.62)
    sheen = math.exp(-d_sheen * d_sheen * 2.4) * 0.22
    col = blend_over(col, (145.0, 232.0, 238.0), sheen)

    # 2. Celestial Browser Orbital Ring (subtle open luminous ring behind crescent)
    d_orbit = abs(math.hypot(nx, ny) - 0.60) - 0.015
    ang = math.atan2(ny, nx)  # [-pi, pi]
    # Fade ring gracefully on upper-right to keep airy negative space
    orbit_arc = 0.65 + 0.35 * math.cos(ang - 2.2)
    orbit_a = (1.0 - smoothstep(-aa, aa, d_orbit)) * 0.30 * orbit_arc
    if orbit_a > 0.001:
        col = blend_over(col, (124.0, 222.0, 232.0), orbit_a)

    # 3. Soft drop shadow beneath Crescent Moon for crisp elevation
    d_sh_out = math.hypot(nx + 0.04, ny - 0.03) - 0.47
    d_sh_in = -(math.hypot(nx - 0.16, ny + 0.07) - 0.39)
    sh_sd = max(d_sh_out, d_sh_in)
    sh_a = (1.0 - smoothstep(-0.02, 0.10, sh_sd)) * 0.26
    if sh_a > 0.001:
        col = blend_over(col, (4.0, 12.0, 24.0), sh_a)

    # 4. Sculpted Pearl-to-Celadon Crescent Moon ("Yue")
    d_m_out = math.hypot(nx + 0.05, ny + 0.01) - 0.46
    d_m_in = -(math.hypot(nx - 0.145, ny + 0.105) - 0.375)
    moon_sd = max(d_m_out, d_m_in)
    moon_a = 1.0 - smoothstep(-aa, aa, moon_sd)
    if moon_a > 0.001:
        # Illuminated pearl top-left fading into soft moonlit celadon-silver at bottom-right
        mt = clamp((nx * 0.45 + ny * 0.75 + 0.48) / 1.05)
        moon_rgb = (
            lerp(255.0, 168.0, mt * 0.72),
            lerp(255.0, 232.0, mt * 0.68),
            lerp(253.0, 240.0, mt * 0.52),
        )
        col = blend_over(col, moon_rgb, moon_a)

    # 5. Subtle shadow & Secondary Celadon Silk Breeze Ribbon
    sd_sub, t_sub = ribbon_sdf(nx, ny, RIBBON_SUB)
    sub_a = (1.0 - smoothstep(-aa, aa, sd_sub)) * 0.82
    if sub_a > 0.001:
        sub_rgb = (
            lerp(108.0, 198.0, t_sub),
            lerp(214.0, 246.0, t_sub),
            lerp(224.0, 250.0, t_sub),
        )
        col = blend_over(col, sub_rgb, sub_a)

    # 6. Primary Aerodynamic Silk Wind Swoosh (crosses lower lunar curve with soft drop shadow)
    sd_main_sh, _ = ribbon_sdf(nx, ny - 0.025, RIBBON_MAIN)
    main_sh_a = (1.0 - smoothstep(-0.01, 0.06, sd_main_sh)) * 0.24
    if main_sh_a > 0.001:
        col = blend_over(col, (6.0, 20.0, 36.0), main_sh_a)

    sd_main, t_main = ribbon_sdf(nx, ny, RIBBON_MAIN)
    main_a = 1.0 - smoothstep(-aa, aa, sd_main)
    if main_a > 0.001:
        # Luminous turquoise-mist tail gliding into pure white-pearl highlight crest
        crest = math.sin(math.pi * clamp(t_main * 0.85 + 0.12))
        main_rgb = (
            lerp(176.0, 255.0, crest),
            lerp(240.0, 255.0, crest),
            lerp(246.0, 255.0, crest),
        )
        col = blend_over(col, main_rgb, main_a)

    # 7. Guiding 4-Point Celestial Star Spark nestled inside upper-right lunar hollow
    star_cx, star_cy = 0.23, -0.24
    d_star_glow = math.hypot(nx - star_cx, ny - star_cy)
    star_glow = math.exp(-d_star_glow * d_star_glow * 24.0) * 0.45
    col = blend_over(col, (255.0, 250.0, 224.0), star_glow)

    sd_star = star4_sdf(nx, ny, star_cx, star_cy, 0.145)
    star_a = 1.0 - smoothstep(-aa, aa, sd_star)
    if star_a > 0.001:
        col = blend_over(col, (255.0, 252.0, 240.0), star_a)

    # Subtle inner rim highlight on squircle edge
    if not is_round:
        rim = (1.0 - smoothstep(0.0, 0.035, abs(mask_sd + 0.012))) * 0.14
        col = blend_over(col, (180.0, 238.0, 244.0), rim)

    return (col[0], col[1], col[2], outer_alpha * 255.0)


def render_icon(size, is_round):
    out = bytearray(size * size * 4)
    inv_sz = 2.0 / size
    for y in range(size):
        ny = (y + 0.5) * inv_sz - 1.0
        row_off = y * size * 4
        for x in range(size):
            nx = (x + 0.5) * inv_sz - 1.0
            r, g, b, a = sample_icon(nx, ny, is_round, size)
            if a > 0.5:
                idx = row_off + x * 4
                out[idx] = 255 if r > 255 else int(r + 0.5)
                out[idx + 1] = 255 if g > 255 else int(g + 0.5)
                out[idx + 2] = 255 if b > 255 else int(b + 0.5)
                out[idx + 3] = 255 if a > 255 else int(a + 0.5)
    return bytes(out)


def write_adaptive_xmls():
    draw_dir = os.path.join(RES_DIR, "drawable")
    v26_dir = os.path.join(RES_DIR, "mipmap-anydpi-v26")
    os.makedirs(draw_dir, exist_ok=True)
    os.makedirs(v26_dir, exist_ok=True)

    # Rich multi-layer luminous Celadon-Indigo-Midnight Adaptive Background
    bg_xml = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:startX="10"
                android:startY="4"
                android:endX="98"
                android:endY="104"
                android:type="linear">
                <item android:offset="0.0" android:color="#FF206B7A" />
                <item android:offset="0.48" android:color="#FF113C59" />
                <item android:offset="1.0" android:color="#FF0A1626" />
            </gradient>
        </aapt:attr>
    </path>
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:centerX="55"
                android:centerY="52"
                android:gradientRadius="42"
                android:type="radial">
                <item android:offset="0.0" android:color="#664CCEDA" />
                <item android:offset="0.55" android:color="#222E8EA3" />
                <item android:offset="1.0" android:color="#000A1626" />
            </gradient>
        </aapt:attr>
    </path>
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:centerX="22"
                android:centerY="20"
                android:gradientRadius="46"
                android:type="radial">
                <item android:offset="0.0" android:color="#3891E8EE" />
                <item android:offset="1.0" android:color="#0091E8EE" />
            </gradient>
        </aapt:attr>
    </path>
</vector>
"""

    # Flagship Sculpted Pearl Crescent + Orbital Halo + Tapered Silk Wind Swoosh + 4-Point Guiding Star
    # Safe zone in 108x108 adaptive icon is centered circle diameter 66dp (x,y in 21..87)
    fg_xml = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- Subtle Celestial Browser Orbital Ring -->
    <path
        android:pathData="M54,26 A28,28 0 1,0 82,54 A28,28 0 1,0 54,26"
        android:strokeColor="#487CDEE8"
        android:strokeWidth="1.25" />

    <!-- Soft Lunar Shadow -->
    <path
        android:fillColor="#38040C18"
        android:pathData="M57.5,33.5 A21.5,21.5 0 1,0 74.5,69.5 A17.4,17.4 0 1,1 57.5,33.5 Z" />

    <!-- Sculpted Pearl-to-Celadon Crescent Moon ("Yue") -->
    <path android:pathData="M56.5,31.5 A21.5,21.5 0 1,0 73.5,67.5 A17.4,17.4 0 1,1 56.5,31.5 Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:startX="34"
                android:startY="32"
                android:endX="72"
                android:endY="74"
                android:type="linear">
                <item android:offset="0.0" android:color="#FFFFFFFF" />
                <item android:offset="0.58" android:color="#FFEBF9FB" />
                <item android:offset="1.0" android:color="#FFA6E3EC" />
            </gradient>
        </aapt:attr>
    </path>

    <!-- Secondary Celadon Mist Ribbon (tapered filled silhouette) -->
    <path android:pathData="M41.5,73.5 C53.5,70.5 65.0,66.2 74.8,57.5 C66.2,68.2 55.2,73.8 41.5,73.5 Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:startX="42"
                android:startY="74"
                android:endX="75"
                android:endY="57"
                android:type="linear">
                <item android:offset="0.0" android:color="#AA6CD6E0" />
                <item android:offset="0.55" android:color="#E8B8F2F7" />
                <item android:offset="1.0" android:color="#CC96E8F0" />
            </gradient>
        </aapt:attr>
    </path>

    <!-- Primary Aerodynamic Silk Wind Swoosh (tapered calligraphy-meets-velocity curve) -->
    <path android:pathData="M31.0,69.2 C47.0,63.8 62.5,58.0 78.2,45.8 C65.8,61.8 50.8,69.2 31.0,69.2 Z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:startX="31"
                android:startY="69"
                android:endX="78"
                android:endY="46"
                android:type="linear">
                <item android:offset="0.0" android:color="#DDF0FAFC" />
                <item android:offset="0.45" android:color="#FFFFFFFF" />
                <item android:offset="1.0" android:color="#FFE4F8FA" />
            </gradient>
        </aapt:attr>
    </path>

    <!-- Guiding 4-Point Celestial Star Spark -->
    <path
        android:fillColor="#FFFFFCF0"
        android:pathData="M65.2,35.8 Q65.5,41.6 71.2,42.0 Q65.5,42.4 65.2,48.2 Q64.9,42.4 59.2,42.0 Q64.9,41.6 65.2,35.8 Z" />
</vector>
"""

    mono_xml = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#FF000000"
        android:pathData="M56.5,31.5 A21.5,21.5 0 1,0 73.5,67.5 A17.4,17.4 0 1,1 56.5,31.5 Z" />
    <path
        android:fillColor="#FF000000"
        android:pathData="M31.0,69.2 C47.0,63.8 62.5,58.0 78.2,45.8 C65.8,61.8 50.8,69.2 31.0,69.2 Z" />
    <path
        android:fillColor="#FF000000"
        android:pathData="M65.2,35.8 Q65.5,41.6 71.2,42.0 Q65.5,42.4 65.2,48.2 Q64.9,42.4 59.2,42.0 Q64.9,41.6 65.2,35.8 Z" />
</vector>
"""

    # Matching refined status-bar notification icon (24x24 white monochrome)
    stat_xml = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M13.2,3.4 A8.2,8.2 0 1,0 19.6,17.1 A6.6,6.6 0 1,1 13.2,3.4 Z" />
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M3.5,17.6 C9.6,15.6 15.5,13.4 21.4,8.8 C16.7,14.9 11.0,17.6 3.5,17.6 Z" />
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M16.4,5.0 Q16.6,7.3 18.8,7.5 Q16.6,7.7 16.4,10.0 Q16.2,7.7 14.0,7.5 Q16.2,7.3 16.4,5.0 Z" />
</vector>
"""

    adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""
    with open(os.path.join(draw_dir, "ic_launcher_background.xml"), "w", encoding="utf-8") as f:
        f.write(bg_xml)
    with open(os.path.join(draw_dir, "ic_launcher_foreground.xml"), "w", encoding="utf-8") as f:
        f.write(fg_xml)
    with open(os.path.join(draw_dir, "ic_launcher_monochrome.xml"), "w", encoding="utf-8") as f:
        f.write(mono_xml)
    with open(os.path.join(draw_dir, "ic_stat_yue.xml"), "w", encoding="utf-8") as f:
        f.write(stat_xml)
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        with open(os.path.join(v26_dir, name), "w", encoding="utf-8") as f:
            f.write(adaptive_xml)


def main():
    for dens, sz in DENSITIES.items():
        d_dir = os.path.join(RES_DIR, f"mipmap-{dens}")
        write_rgba_png(os.path.join(d_dir, "ic_launcher.png"), sz, sz, render_icon(sz, False))
        write_rgba_png(os.path.join(d_dir, "ic_launcher_round.png"), sz, sz, render_icon(sz, True))
    write_adaptive_xmls()
    print("GENERATED_FLAGSHIP_YUE_ICONS: 5 densities x 2 shapes + gradient adaptive v26 + monochrome + stat")


if __name__ == "__main__":
    main()
