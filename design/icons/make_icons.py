"""
AirPords 的耳机 / 充电盒图标（自绘）。
全部用多边形近似（曲线采样成足够密的折线），这样能做"挖空"而不需要遮罩，
之后可以原样转成 Android VectorDrawable 的 pathData。坐标系 24×24。
python3 design/icons/make_icons.py          生成本地图标和预览，输出到 design/build/
python3 design/icons/make_icons.py android  另更新 Android 矢量图和 README 图标
"""
import math, os

HERE = os.path.dirname(os.path.abspath(__file__))
DESIGN = os.path.dirname(HERE)
BUILD = os.path.join(DESIGN, 'build')
GAP = 0.85  # 部件之间的缝


def rot(p, deg, c=(0, 0)):
    a = math.radians(deg)
    x, y = p[0] - c[0], p[1] - c[1]
    return (c[0] + x * math.cos(a) - y * math.sin(a), c[1] + x * math.sin(a) + y * math.cos(a))


def superellipse(cx, cy, a, b, n, deg, k=160):
    """圆角方形一样的椭圆：n 越大越方"""
    pts = []
    for i in range(k):
        t = 2 * math.pi * i / k
        c, s = math.cos(t), math.sin(t)
        x = a * math.copysign(abs(c) ** (2 / n), c)
        y = b * math.copysign(abs(s) ** (2 / n), s)
        pts.append(rot((cx + x, cy + y), deg, (cx, cy)))
    return pts


def circle(cx, cy, r, k=96):
    return [(cx + r * math.cos(2 * math.pi * i / k), cy + r * math.sin(2 * math.pi * i / k)) for i in range(k)]


def pill(cx, cy, length, width, deg, k=24):
    r = width / 2
    h = length / 2 - r
    pts = []
    for i in range(k + 1):  # 右半圆
        t = -math.pi / 2 + math.pi * i / k
        pts.append((h + r * math.cos(t), r * math.sin(t)))
    for i in range(k + 1):  # 左半圆
        t = math.pi / 2 + math.pi * i / k
        pts.append((-h + r * math.cos(t), r * math.sin(t)))
    return [rot((cx + x, cy + y), deg, (cx, cy)) for x, y in pts]


def round_rect(x0, y0, x1, y1, r, k=16):
    pts = []
    for cx, cy, a0 in [(x1 - r, y0 + r, -90), (x1 - r, y1 - r, 0), (x0 + r, y1 - r, 90), (x0 + r, y0 + r, 180)]:
        for i in range(k + 1):
            t = math.radians(a0 + 90 * i / k)
            pts.append((cx + r * math.cos(t), cy + r * math.sin(t)))
    return pts


def minus_disc(poly, cx, cy, r, k=64):
    """凸多边形减去一个圆（圆和边界交两次）：把落在圆里的那段边界换成圆弧"""
    inside = [math.hypot(x - cx, y - cy) < r for x, y in poly]
    n = len(poly)
    if not any(inside):
        return poly
    # 找到从"外"进"里"和从"里"出"外"的位置
    start = next(i for i in range(n) if not inside[i] and inside[(i + 1) % n])
    out = []
    i = (start + 1) % n
    while inside[i]:
        i = (i + 1) % n
    exit_i = i  # 第一个重新回到外面的点
    a_in = math.atan2(poly[(start + 1) % n][1] - cy, poly[(start + 1) % n][0] - cx)
    a_out = math.atan2(poly[exit_i][1] - cy, poly[exit_i][0] - cx)
    # 外面那一段
    j = exit_i
    while True:
        out.append(poly[j])
        if j == start:
            break
        j = (j + 1) % n
    # 圆弧：从进入点绕回离开点，走在形状里面的那一侧（和边界走向相反）
    d = a_out - a_in
    # 选择圆弧上中点在原多边形内的方向
    def mid_inside(dd):
        am = a_in + dd / 2
        return point_in(poly, (cx + r * math.cos(am), cy + r * math.sin(am)))
    if not mid_inside(d):
        d = d - 2 * math.pi if d > 0 else d + 2 * math.pi
    for s in range(k + 1):
        am = a_in + d * s / k
        out.append((cx + r * math.cos(am), cy + r * math.sin(am)))
    return out


def point_in(poly, p):
    x, y = p
    c = False
    n = len(poly)
    for i in range(n):
        x1, y1 = poly[i]
        x2, y2 = poly[(i + 1) % n]
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            c = not c
    return c


def lower_envelope(poly, x):
    """多边形在竖线 x 上最低（y 最大）的交点"""
    ys = []
    n = len(poly)
    for i in range(n):
        x1, y1 = poly[i]
        x2, y2 = poly[(i + 1) % n]
        if (x1 - x) * (x2 - x) <= 0 and x1 != x2:
            ys.append(y1 + (y2 - y1) * (x - x1) / (x2 - x1))
    return max(ys)


def stem(x0, x1, bottom, r, head_grown, k=12):
    """耳柄：底部圆角，顶边沿着（放大了一圈的）耳机头的下边缘，留出一道缝"""
    pts = []
    for i in range(k + 1):
        x = x1 - (x1 - x0) * i / k
        pts.append((x, lower_envelope(head_grown, x)))
    for cx, a0 in [(x0 + r, 90), (x1 - r, 0)]:
        pass
    # 左下、右下圆角
    for i in range(k + 1):
        t = math.radians(180 - 90 * i / k)
        pts.append((x0 + r + r * math.cos(t), bottom - r + r * math.sin(t)))
    for i in range(k + 1):
        t = math.radians(90 - 90 * i / k)
        pts.append((x1 - r + r * math.cos(t), bottom - r + r * math.sin(t)))
    return pts


def mirror(polys):
    return [[(24 - x, y) for x, y in p][::-1] for p in polys]


def transform(polys, s, tx, ty):
    return [[(x * s + tx, y * s + ty) for x, y in p] for p in polys]


# ───────── 普通款（AirPods 4 / 5）右耳 ─────────
def pod():
    cx, cy, a, b, n, deg = 10.9, 7.4, 5.8, 5.0, 2.12, -38
    head = superellipse(cx, cy, a, b, n, deg)
    grown = superellipse(cx, cy, a + GAP, b + GAP, n, deg)
    holes = [pill(13.3, 4.6, 3.3, 1.55, -38), pill(7.3, 9.7, 2.9, 1.55, 52)]
    st = stem(12.0, 15.2, 22.0, 1.3, grown)
    return {'solid': [head] + holes + [st]}


# ───────── Pro 右耳 ─────────
def pod_pro(bottom=22.0):
    cx, cy, a, b, n, deg = 12.6, 6.9, 5.0, 4.1, 2.02, -28
    tip_c, tip_r = (7.6, 10.2), 3.5
    head = superellipse(cx, cy, a, b, n, deg)
    head = minus_disc(head, tip_c[0], tip_c[1], tip_r + GAP)
    grown = superellipse(cx, cy, a + GAP, b + GAP, n, deg)
    holes = [pill(15.3, 4.4, 2.0, 1.4, -45)]
    st = stem(12.6, 15.6, bottom, 1.3, grown)
    tip = circle(*tip_c, tip_r)
    tip_hole = pill(7.0, 10.8, 2.4, 1.3, 60)
    return {'solid': [head] + holes + [st], 'soft': [tip, tip_hole]}


def case(pro):
    if pro:
        x0, y0, x1, y1, r, lid = 2.4, 4.0, 21.6, 20.0, 5.8, 8.9
    else:
        x0, y0, x1, y1, r, lid = 3.4, 3.8, 20.6, 20.2, 6.6, 9.0
    w = 1.75
    outer = round_rect(x0, y0, x1, y1, r)
    inner = round_rect(x0 + w, y0 + w, x1 - w, y1 - w, r - w)
    # 盒盖线（贴着内壁的一条横线）+ 中间的合页按钮
    line = [(x0 + w - 0.1, lid - w / 2 + 0.05), (x1 - w + 0.1, lid - w / 2 + 0.05),
            (x1 - w + 0.1, lid + w / 2 - 0.05), (x0 + w - 0.1, lid + w / 2 - 0.05)]
    hinge = pill(12, lid, 6.4 if pro else 6.0, 2.2, 0)
    polys = [outer, inner, line, hinge]
    if not pro:
        polys.append(circle(12, 14.6, 0.95, 32))
    return {'solid': polys, 'nonzero_parts': True}


def pair(fn, s=0.6):
    one = fn()
    # 左边放右耳的形状（耳机头朝外），右边镜像；两只中间留一道缝
    right_edge = max(x for p in one['solid'] for x, _ in p)
    tx, ty = 11.3 - right_edge * s, 12 - 12 * s
    out = {}
    for key in ('solid', 'soft'):
        if key in one:
            left = transform(one[key], s, tx, ty)
            out[key] = left + mirror(left)
    return out


ICONS = {
    'pod_right': pod(), 'pod_left': {'solid': mirror(pod()['solid'])},
    'pod_pro_right': pod_pro(),
    'pod_pro_left': {k: mirror(v) for k, v in pod_pro().items()},
    'case': case(False), 'case_pro': case(True),
    'pods_pair': pair(pod), 'pods_pro_pair': pair(pod_pro),
}


def short_pro(bottom=19.3):
    """「查找」页上放大了用的 Pro 耳机：柄短一些，更接近实物。整体下移，柄底仍在 22"""
    return {k: transform(v, 1, 0, 22 - bottom) for k, v in pod_pro(bottom).items()}


ICONS['pod_pro_short_right'] = short_pro()
ICONS['pod_pro_short_left'] = {k: mirror(v) for k, v in short_pro().items()}


def path_d(polys):
    return ' '.join('M' + ' L'.join(f'{x:.2f} {y:.2f}' for x, y in p) + 'Z' for p in polys)


def case_svg(icon, color):
    o, i, line, hinge, *dot = icon['solid']
    # 外框 = 外圈减内圈（evenodd）；横线、合页、指示灯是实心
    return (f'<path fill-rule="evenodd" fill="{color}" d="{path_d([o, i])}"/>'
            f'<path fill="{color}" d="{path_d([line, hinge] + dot)}"/>')


def icon_svg(name, color):
    icon = ICONS[name]
    if icon.get('nonzero_parts'):
        return case_svg(icon, color)
    g = f'<path fill-rule="evenodd" fill="{color}" d="{path_d(icon["solid"])}"/>'
    if 'soft' in icon:
        g += f'<path fill-rule="evenodd" fill="{color}" fill-opacity="0.5" d="{path_d(icon["soft"])}"/>'
    return g


if __name__ == '__main__':
    icons_dir = os.path.join(BUILD, 'icons')
    os.makedirs(icons_dir, exist_ok=True)
    for n in ICONS:
        open(os.path.join(icons_dir, f'{n}.svg'), 'w').write(
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">{icon_svg(n, "#1d1d1f")}</svg>')
    order = ['pod_left', 'pod_right', 'case', 'pods_pair', 'pod_pro_left', 'pod_pro_right', 'case_pro', 'pods_pro_pair']
    labels = dict(zip(order, ['左耳', '右耳', '充电盒', '一对', 'Pro 左耳', 'Pro 右耳', 'Pro 充电盒', 'Pro 一对']))
    out = ['<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="1060" font-family="PingFang SC, Helvetica">',
           '<rect width="100%" height="100%" fill="#f2f2f5"/>',
           '<text x="40" y="50" font-size="26" font-weight="600" fill="#1d1d1f">AirPords 自绘图标（预览）</text>']
    place = lambda n, x, y, size, color: f'<g transform="translate({x} {y}) scale({size / 24})">{icon_svg(n, color)}</g>'
    for row, names in enumerate([order[:4], order[4:]]):
        y0 = 90 + row * 250
        for i, n in enumerate(names):
            x0 = 40 + i * 290
            out.append(f'<rect x="{x0}" y="{y0}" width="270" height="220" rx="28" fill="#fff"/>')
            out.append(place(n, x0 + 25, y0 + 30, 120, '#1d1d1f'))
            cx, cy = x0 + 210, y0 + 90
            out.append(f'<circle cx="{cx}" cy="{cy}" r="44" stroke="#e5e5ea" stroke-width="7" fill="none"/>')
            out.append(f'<path d="M{cx} {cy - 44} A44 44 0 1 1 {cx - 38} {cy + 22}" stroke="#34c759" stroke-width="7" fill="none" stroke-linecap="round"/>')
            out.append(place(n, cx - 18, cy - 18, 36, '#1d1d1f'))
            out.append(f'<text x="{x0 + 25}" y="{y0 + 195}" font-size="20" fill="#86868b">{labels[n]}</text>')
    y0 = 600
    out.append(f'<rect x="40" y="{y0}" width="1120" height="200" rx="28" fill="#1c1c1e"/>')
    for i, n in enumerate(order):
        out.append(place(n, 70 + i * 135, y0 + 40, 72, '#f5f5f7'))
    out.append(f'<text x="70" y="{y0 + 170}" font-size="18" fill="#98989d">深色模式</text>')
    y0 = 830
    out.append(f'<rect x="40" y="{y0}" width="1120" height="190" rx="28" fill="#fff"/>')
    for i, n in enumerate(order):
        for j, sz in enumerate([48, 24]):
            out.append(place(n, 70 + i * 135 + j * 60, y0 + 40 + (48 - sz) // 2, sz, '#1d1d1f'))
    out.append(f'<text x="70" y="{y0 + 160}" font-size="18" fill="#86868b">小尺寸（48 / 24 px，通知栏图标大约是 24）</text>')
    out.append('</svg>')
    open(os.path.join(BUILD, 'icons-preview.svg'), 'w').write('\n'.join(out))


# ───────── 导出成 Android VectorDrawable ─────────
def vector_paths(name, color):
    """返回 [(pathData, fillType, alpha)]"""
    icon = ICONS[name]
    if icon.get('nonzero_parts'):
        o, i, line, hinge, *dot = icon['solid']
        return [(path_d([o, i]), 'evenOdd', 1), (path_d([line, hinge] + dot), 'nonZero', 1)]
    out = [(path_d(icon['solid']), 'evenOdd', 1)]
    if 'soft' in icon:
        out.append((path_d(icon['soft']), 'evenOdd', 0.5))
    return out


def vector_xml(name, color, size_dp=24, viewport=24, scale=1.0, offset=0.0):
    paths = '\n'.join(
        f'        <path android:fillColor="{color}" android:fillType="{ft}"'
        + (f' android:fillAlpha="{a}"' if a != 1 else '') + f'\n            android:pathData="{d}" />'
        for d, ft, a in vector_paths(name, color))
    return (f'<?xml version="1.0" encoding="utf-8"?>\n'
            f'<!-- 由 design/icons/make_icons.py 生成，不要手改 -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size_dp}dp" android:height="{size_dp}dp"\n'
            f'    android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">\n'
            f'    <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="{offset}" android:translateY="{offset}">\n'
            f'{paths}\n    </group>\n</vector>\n')


def export_android(res_dir):
    d = os.path.join(res_dir, 'drawable')
    os.makedirs(d, exist_ok=True)
    # 界面里用的图标：白色，使用时再着色
    for n in ICONS:
        open(os.path.join(d, f'ic_{n}.xml'), 'w').write(vector_xml(n, '#FFFFFFFF', size_dp=96))
    # 通知栏小图标：白色
    open(os.path.join(d, 'ic_stat_pods.xml'), 'w').write(vector_xml('pods_pair', '#FFFFFFFF'))
    open(os.path.join(d, 'ic_stat_pods_pro.xml'), 'w').write(vector_xml('pods_pro_pair', '#FFFFFFFF'))
    # 桌面图标前景：108dp 画布，系统只显示中间 72dp，圆形遮罩下安全区是直径 66dp 的圆。
    # 耳机图形本身在 24 的格子里只占 14.86 × 12，按图形的实际宽度来定大小，否则四周全是空白。
    s = LAUNCHER_GLYPH_DP / PAIR_WIDTH
    open(os.path.join(d, 'ic_launcher_symbol.xml'), 'w').write(
        vector_xml('pods_pair', '#FF1D1D1F', size_dp=108, viewport=108, scale=round(s, 4), offset=round(54 - 12 * s, 3)))
    # README 用的 logo：和桌面图标同一个画面（中间 72dp），带圆角底色
    open(os.path.join(DESIGN, 'readme', 'logo.svg'), 'w').write(logo_svg(s))
    # 桌面小组件上的降噪模式图标：白色，使用时再着色
    for n in MODE_ICONS:
        open(os.path.join(d, f'ic_mode_{n}.xml'), 'w').write(mode_vector_xml(n))
    for n in ['find', 'more', *TILE_ICONS]:
        open(os.path.join(d, f'ic_tile_{n}.xml'), 'w').write(tile_vector_xml(n))


# ───────── 降噪模式图标 ─────────
# 和 App 里的 ModeIcon（app/.../ui/PodsArt.kt）同一套画法：28×28 的格子，描边为主。
# 那边在 Compose 里直接画，桌面小组件只能用资源，所以在这里再生成一份 VectorDrawable。
# VectorDrawable 不支持虚线：「通透」的两圈虚线拆成一段段短弧，和 Skia 画虚线圆一样从 3 点钟方向起、顺时针排
def circle_d(cx, cy, r):
    return f'M{cx - r:g} {cy:g}a{r:g} {r:g} 0 1 0 {2 * r:g} 0a{r:g} {r:g} 0 1 0 {-2 * r:g} 0Z'


def dashes_d(cx, cy, r, on, off):
    length = 2 * math.pi * r
    out = []
    o = 0.0
    while o < length:
        a0, a1 = o / r, min(o + on, length) / r
        p0 = (cx + r * math.cos(a0), cy + r * math.sin(a0))
        p1 = (cx + r * math.cos(a1), cy + r * math.sin(a1))
        out.append(f'M{p0[0]:.2f} {p0[1]:.2f}A{r:g} {r:g} 0 0 1 {p1[0]:.2f} {p1[1]:.2f}')
        o += on + off
    return ''.join(out)


SPARKLE_D = 'M21 3l1.4 3.6L26 8l-3.6 1.4L21 13l-1.4-3.6L16 8l3.6-1.4z'

# (fill / stroke, 线宽, pathData)
MODE_ICONS = {
    'off': [('stroke', 2.2, circle_d(14, 14, 5))],
    'transparency': [('fill', 0, circle_d(14, 14, 4)),
                     ('stroke', 2, dashes_d(14, 14, 8.5, 1.5, 4)),
                     ('stroke', 2, dashes_d(14, 14, 12.5, 1.5, 5))],
    'adaptive': [('fill', 0, circle_d(12, 16, 4)),
                 ('stroke', 2, 'M3.5 16A8.5 8.5 0 0 1 12 7.5'),
                 ('fill', 0, SPARKLE_D)],
    'anc': [('fill', 0, circle_d(14, 14, 4)),
            ('stroke', 2.2, circle_d(14, 14, 8.5)),
            ('stroke', 2.2, circle_d(14, 14, 12.5))],
}


def rrect_d(x0, y0, x1, y1, r):
    return (f'M{x0 + r:g} {y0:g}H{x1 - r:g}A{r:g} {r:g} 0 0 1 {x1:g} {y0 + r:g}'
            f'V{y1 - r:g}A{r:g} {r:g} 0 0 1 {x1 - r:g} {y1:g}'
            f'H{x0 + r:g}A{r:g} {r:g} 0 0 1 {x0:g} {y1 - r:g}'
            f'V{y0 + r:g}A{r:g} {r:g} 0 0 1 {x0 + r:g} {y0:g}Z')


# 主页卡片上的图标，24×24 的格子，描边为主（统一 1.9 圆头细线）
TILE_ICONS = {
    'audio': 'M4 10v4M8 7v10M12 4v16M16 8v8M20 10.5v3',
    # 捏一下耳机柄
    'gestures': 'M12 3.5a2.8 2.8 0 0 1 2.8 2.8v11.4a2.8 2.8 0 0 1 -5.6 0V6.3A2.8 2.8 0 0 1 12 3.5z'
                'M3 12h3.2M4.6 10l2 2l-2 2M21 12h-3.2M19.4 10l-2 2l2 2',
    'popup': 'M6.2 16.8V11a5.8 5.8 0 0 1 11.6 0v5.8l1.4 1.7H4.8zM10.3 21h3.4',
    # 自定义主页：上两小卡 + 下一长条
    'custom': rrect_d(4.4, 4.6, 10.6, 10.4, 1.6) + rrect_d(13.4, 4.6, 19.6, 10.4, 1.6)
              + rrect_d(4.4, 13.4, 19.6, 19.4, 1.8),
    # 桌面小组件：2×2 圆角小方块
    'widgets': rrect_d(4.4, 4.4, 10.4, 10.4, 1.7) + rrect_d(13.6, 4.4, 19.6, 10.4, 1.7)
               + rrect_d(4.4, 13.6, 10.4, 19.6, 1.7) + rrect_d(13.6, 13.6, 19.6, 19.6, 1.7),
    # 使用分析：底基线 + 三根圆头柱
    'usage': 'M4.5 19.2h15M7.5 15.8v-4.6M12 15.8V5.6M16.5 15.8v-7.4',
    # 电池健康：空心细线竖电池 + 两道电量横格
    'battery': rrect_d(6.8, 6.0, 17.2, 20.2, 2.2) + 'M10.2 3.6h3.6M10.0 11.4h4.0M10.0 15.4h4.0',
    # 电量优化：细线闪电
    'power': 'M13.2 3.6L6.6 13.0h5.0l-0.8 7.4L17.4 11.0h-5.0Z',
    # 调试日志：圆角细框终端
    'logs': rrect_d(4.2, 5.2, 19.8, 18.8, 2.4) + 'M8.0 10.2l2.5 2.0l-2.5 2.0M12.6 14.4h3.2',
    'time': circle_d(12, 12, 8.2) + 'M12 7.4V12l3 1.9',
}
# 查找：定位针，脚下一圈波纹
FIND_ICON = [
    ('stroke', 1.9, 'M12 17.6C8.6 14.2 6.4 11.6 6.4 8.8a5.6 5.6 0 0 1 11.2 0c0 2.8 -2.2 5.4 -5.6 8.8z'),
    ('stroke', 1.9, 'M7.4 16.6C5.2 17.1 3.8 17.9 3.8 18.8c0 1.5 3.7 2.6 8.2 2.6s8.2 -1.1 8.2 -2.6c0 -0.9 -1.4 -1.7 -3.6 -2.2'),
    ('fill', 0, circle_d(12, 8.8, 1.9)),
]
# 其他：细圆环 + 三颗小圆点（和时钟同尺寸）
MORE_ICON = [
    ('stroke', 1.9, circle_d(12, 12, 8.2)),
    ('fill', 0, circle_d(8.4, 12, 1.15)),
    ('fill', 0, circle_d(12, 12, 1.15)),
    ('fill', 0, circle_d(15.6, 12, 1.15)),
]


def mode_vector_xml(name):
    return stroke_vector_xml(MODE_ICONS[name], 28)


def tile_vector_xml(name):
    shapes = {'find': FIND_ICON, 'more': MORE_ICON}.get(name) or [('stroke', 1.9, TILE_ICONS[name])]
    return stroke_vector_xml(shapes, 24, ' android:strokeLineJoin="round"')


def stroke_vector_xml(shapes, size, join=''):
    paths = []
    for kind, width, d in shapes:
        if kind == 'fill':
            paths.append(f'    <path android:fillColor="#FFFFFFFF"\n        android:pathData="{d}" />')
        else:
            paths.append(f'    <path android:strokeColor="#FFFFFFFF" android:strokeWidth="{width:g}" android:strokeLineCap="round"{join}\n'
                         f'        android:pathData="{d}" />')
    return (f'<?xml version="1.0" encoding="utf-8"?>\n'
            f'<!-- 由 design/icons/make_icons.py 生成，不要手改 -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size}dp" android:height="{size}dp"\n'
            f'    android:viewportWidth="{size}" android:viewportHeight="{size}">\n'
            + '\n'.join(paths) + '\n</vector>\n')


# 桌面图标里耳机图形的宽度（dp）。44 时图形的外接圆半径约 28，在 33 的安全区内
LAUNCHER_GLYPH_DP = 44
# pods_pair 图形在 24 格子里的实际宽度，中心在 (12, 12)
PAIR_WIDTH = 14.86


def logo_svg(s):
    t = 36 - 12 * s
    return ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 72 72" width="144" height="144">'
            '<rect width="72" height="72" rx="16.5" fill="#F2F2F7"/>'
            f'<g transform="translate({t:.3f} {t:.3f}) scale({s:.4f})">{icon_svg("pods_pair", "#1d1d1f")}</g></svg>\n')

if __name__ == '__main__' and len(os.sys.argv) > 1 and os.sys.argv[1] == 'android':
    export_android(os.path.join(HERE, '..', '..', 'app', 'src', 'main', 'res'))
