# -*- coding: utf-8 -*-
"""
P4 地球遮挡判别几何——线段与 WGS84 椭球求交（matplotlib 图）。

依据：《可见窗口算法说明（2026-12-28）》§4.2——
把视线写成线段 P(u)=p+u(q−p)，代入椭球方程得关于 u 的二次方程 Au²+Bu+C=0；
空间口径：A=0（零长视线）→不可见；判别式<0→可见（不再检查端点）；
判别式≥0（相切按有根处理）先排除端点深入椭球内部（任一端点椭球度量<1−1e−12→遮挡）；
再看根是否落在 (1e−10, 1−1e−10) 内，是则遮挡；紧贴端点的擦边根放行。
弹道口径：两端先转同一时刻 ECEF；判别式≤0（含相切）→可见；根容差 1e−9；
不做端点内部检查。两点如实说明与兼容球体口径（R=6 371 008.8 m 最近点判据）
均逐字取自该节；主图扁率经夸张以便观察，图中已注明。

运行：python -X utf8 scripts/p4-earth-block.py
输出：docs/算法说明图示-20261228/P4-地球遮挡判别几何.png（dpi=200）
"""
from pathlib import Path

import numpy as np
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Circle, FancyArrowPatch, Polygon

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "P4-地球遮挡判别几何.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

BLUE, BLUE_E = "#3B6EA5", "#2C5886"
GREEN_D, RED, RED_DK = "#1E8449", "#D64545", "#7B241C"


def ellipse_metric(pt, a, b):
    """子午面内椭球度量：(x/a)²+(z/b)²，=1 在椭球面上，<1 在内部。"""
    return (pt[0] / a) ** 2 + (pt[1] / b) ** 2


def seg_ellipse_roots(p, q, a, b):
    """线段 P(u)=p+u(q−p) 与椭球求交：返回 (判别式, 两根列表)。"""
    d = q - p
    A = (d[0] / a) ** 2 + (d[1] / b) ** 2
    B = 2 * (p[0] * d[0] / a ** 2 + p[1] * d[1] / b ** 2)
    C = ellipse_metric(p, a, b) - 1.0
    disc = B * B - 4 * A * C
    if A == 0 or disc < 0:
        return disc, []
    r1 = (-B - np.sqrt(disc)) / (2 * A)
    r2 = (-B + np.sqrt(disc)) / (2 * A)
    return disc, [r1, r2]


fig = plt.figure(figsize=(16, 9), dpi=200)
gs = fig.add_gridspec(3, 3, width_ratios=[1.30, 1.0, 1.0],
                      height_ratios=[1.0, 1.0, 0.72], hspace=0.10, wspace=0.06,
                      left=0.015, right=0.99, top=0.875, bottom=0.035)
axM = fig.add_subplot(gs[0:2, 0])
axC1 = fig.add_subplot(gs[0, 1])
axC2 = fig.add_subplot(gs[0, 2])
axC3 = fig.add_subplot(gs[1, 1])
axC4 = fig.add_subplot(gs[1, 2])
axT = fig.add_subplot(gs[2, :])
for ax in (axM, axC1, axC2, axC3, axC4):
    ax.set_aspect("equal")
    ax.axis("off")
axT.set_aspect("auto")
axT.axis("off")


def draw_earth(ax, a, b, alpha=0.95):
    from matplotlib.patches import Ellipse
    ax.add_patch(Ellipse((0, 0), 2 * a, 2 * b, facecolor=BLUE, edgecolor=BLUE_E,
                         lw=1.2, alpha=alpha, zorder=2))


def arrow(ax, p0, p1, color, lw=2.0, style="-|>", zorder=6, ms=14):
    ax.add_patch(FancyArrowPatch(p0, p1, arrowstyle=style, mutation_scale=ms,
                                 color=color, lw=lw, zorder=zorder,
                                 shrinkA=0, shrinkB=0))


# ================= 主图：遮挡判别几何 =================
A_M, B_M = 1.0, 0.86          # 图中扁率夸张示意（真实 WGS84：b/a≈0.9966）
draw_earth(axM, A_M, B_M)
P = np.array([-1.80, 1.35])
Q = np.array([1.95, -0.95])
disc, roots = seg_ellipse_roots(P, Q, A_M, B_M)
u1, u2 = sorted(roots)

# 视线（红色虚线，穿椭球）
axM.plot([P[0], Q[0]], [P[1], Q[1]], ls=(0, (5, 4)), color=RED, lw=2.2, zorder=6)
# 椭球内的弦（深色实线段）
c1, c2 = P + u1 * (Q - P), P + u2 * (Q - P)
axM.plot([c1[0], c2[0]], [c1[1], c2[1]], color=RED_DK, lw=3.4, zorder=7,
         solid_capstyle="round")
for cpt in (c1, c2):
    axM.plot(*cpt, marker="o", ms=7, color=RED_DK, zorder=8)

# 端点标记
axM.plot(*P, marker="s", ms=11, color="#1B2631", zorder=9)
axM.plot(*Q, marker="*", ms=18, color="#B8860B", zorder=9)
axM.text(P[0] - 0.08, P[1] + 0.10, "观测星 p", fontsize=12, color="#1B2631",
         ha="right", va="bottom", zorder=9)
axM.text(Q[0] + 0.06, Q[1] - 0.08, "目标 q", fontsize=12, color="#5D4037",
         ha="left", va="top", zorder=9)

# 公式与根区间标注
mid = 0.5 * (P + Q)
axM.text(mid[0] + 0.06, mid[1] + 0.52,
         r"线段 $P(u)=p+u\,(q-p)$" "\n" r"代入椭球方程 $\Rightarrow Au^2+Bu+C=0$",
         fontsize=12, color="#1B2631", ha="left", va="bottom", zorder=9,
         bbox=dict(facecolor="white", edgecolor="#BCC7D6", alpha=0.92, pad=3.5))
axM.text(mid[0] + 0.68, mid[1] + 0.35,
         "两实根落在开区间\n" r"$u\in(10^{-10},\ 1-10^{-10})$" "\n→ 遮挡",
         fontsize=11, color=RED_DK, ha="left", va="top", zorder=9,
         bbox=dict(facecolor="white", edgecolor=RED, alpha=0.92, pad=3.5))

# 椭球参数标注
axM.annotate("a=6 378 137 m（赤道半径）", xy=(A_M, 0), xytext=(1.30, -1.55),
             fontsize=10.5, color="#1B2631",
             arrowprops=dict(arrowstyle="->", color="#888888", lw=1.0), zorder=9)
axM.annotate("b=6 356 752.3 m（极半径；图中扁率夸张示意）", xy=(0, B_M),
             xytext=(-2.35, 2.05), fontsize=10.5, color="#1B2631",
             arrowprops=dict(arrowstyle="->", color="#888888", lw=1.0), zorder=9)
axM.text(0, -0.10, "WGS84 椭球\n（子午面剖面）", fontsize=11, color="white",
         ha="center", va="center", zorder=4)

# 判定次序注记（空间口径）
axM.text(-2.42, -1.62,
         "空间口径判定次序（§4.2）：\n"
         "① A=0（零长视线）→ 不可见\n"
         "② 判别式<0 → 可见（不再检查端点）\n"
         "③ 判别式≥0（相切按有根处理）：先查端点——\n"
         "    任一端点椭球度量<1−1e−12 → 遮挡\n"
         "④ 根∈(1e−10, 1−1e−10) → 遮挡；紧贴端点擦边根放行",
         fontsize=10.2, color="#1B2631", ha="left", va="bottom", zorder=9,
         linespacing=1.6,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.45"))
axM.set_xlim(-2.55, 2.55)
axM.set_ylim(-1.95, 2.15)
axM.set_title("线段—椭球求交几何（空间口径示例：穿越→遮挡）", fontsize=13,
              color="#1B2631", pad=6)


# ================= 四小分格 =================
def case_panel(ax, title, P, Q, verdict, vcolor, a=0.72, b=0.63, mark_inside=False):
    draw_earth(ax, a, b)
    ax.set_title(title, fontsize=11.5, color=vcolor, pad=4)
    ax.plot([P[0], Q[0]], [P[1], Q[1]], ls=(0, (5, 4)) if vcolor == RED else "-",
            color=vcolor, lw=2.0, zorder=6)
    disc, roots = seg_ellipse_roots(P, Q, a, b)
    if len(roots) == 2:
        u1, u2 = sorted(roots)
        c1, c2 = P + u1 * (Q - P), P + u2 * (Q - P)
        ax.plot([c1[0], c2[0]], [c1[1], c2[1]], color=RED_DK, lw=3.0, zorder=7,
                solid_capstyle="round")
    ax.plot(*P, marker="s", ms=8, color="#1B2631", zorder=8)
    if mark_inside:
        ax.plot(*Q, marker="X", ms=11, color=RED_DK, zorder=8)
    else:
        ax.plot(*Q, marker="*", ms=14, color="#B8860B", zorder=8)
    ax.text(-1.62, 0.98, verdict, fontsize=9.8, color="#1B2631", ha="left",
            va="top", zorder=9, linespacing=1.5,
            bbox=dict(facecolor="white", edgecolor=vcolor, alpha=0.94, pad=3))
    ax.set_xlim(-1.75, 1.75)
    ax.set_ylim(-1.18, 1.30)


case_panel(axC1, "① 判别式<0 → 可见",
           np.array([-1.30, 0.55]), np.array([1.45, 1.02]),
           "无实根 → 可见\n（不再检查端点）", GREEN_D)

case_panel(axC2, "② 实根∈(1e−10, 1−1e−10) → 遮挡",
           np.array([-1.30, 0.85]), np.array([1.45, -0.75]),
           "根在开区间内 → 遮挡\n（相切按有根处理）", RED)

# ③ 擦边根：目标恰在椭球面上、视线沿外法向接近（线段不进入椭球，根恰在端点 u≈1）
draw_earth(axC3, 0.72, 0.63)
Q3 = np.array([0.72 * np.cos(np.radians(45.0)), 0.63 * np.sin(np.radians(45.0))])
n3 = np.array([Q3[0] / 0.72 ** 2, Q3[1] / 0.63 ** 2])
n3 /= np.linalg.norm(n3)
P3 = Q3 + 1.05 * n3
axC3.set_title("③ 擦边根（紧贴端点）→ 放行", fontsize=11.5, color=GREEN_D, pad=4)
axC3.plot([P3[0], Q3[0]], [P3[1], Q3[1]], color=GREEN_D, lw=2.0, zorder=6)
axC3.plot(*P3, marker="s", ms=8, color="#1B2631", zorder=8)
axC3.plot(*Q3, marker="*", ms=14, color="#B8860B", zorder=8)
axC3.text(-1.62, 0.98,
          "根紧贴端点（u≈1）：\n根不在 (1e−10, 1−1e−10) 内\n→ 放行", fontsize=9.8,
          color="#1B2631", ha="left", va="top", zorder=9, linespacing=1.5,
          bbox=dict(facecolor="white", edgecolor=GREEN_D, alpha=0.94, pad=3))
axC3.set_xlim(-1.75, 1.75)
axC3.set_ylim(-1.18, 1.30)

# ④ 端点深入椭球内部 → 遮挡
case_panel(axC4, "④ 端点深入椭球内部 → 遮挡",
           np.array([-1.30, 0.95]), np.array([0.30, -0.18]),
           "判别式≥0 时先查端点：\n端点椭球度量<1−1e−12\n→ 遮挡", RED,
           mark_inside=True)

axT.text(0.0, 0.98, "两口径对照与口径边界（§4.2，逐项照录）：", fontsize=10.8,
         color="#1B2631", ha="left", va="top", transform=axT.transAxes, weight="bold")
axT.text(0.0, 0.81,
         "空间口径（空间目标观测/地面站链路）：同一时刻惯性系位置直接求交｜恰好相切=遮挡｜判别式无实根=可见｜根端点容差 1e−10｜端点内部检查=有（判别式≥0 之后）。",
         fontsize=9.6, color="#1B2631", ha="left", va="top", transform=axT.transAxes)
axT.text(0.0, 0.65,
         "弹道口径（地面目标观测）：两端先转到同一时刻 ECEF｜恰好相切=可见｜判别式无实根=可见｜根端点容差 1e−9｜端点内部检查=无。",
         fontsize=9.6, color="#1B2631", ha="left", va="top", transform=axT.transAxes)
axT.text(0.0, 0.49,
         "两点如实说明：① 两套口径对“切”的处理相反，是各自业务的现行验收口径；② 空间口径下“两端点均在椭球内部且线段不与椭球面相交”的退化情形会因判别式<0 被判为可见。",
         fontsize=9.6, color="#7B241C", ha="left", va="top", transform=axT.transAxes)
axT.text(0.0, 0.33,
         "兼容球体口径（弹道域仅传单一全锥角的入口）：半径 6 371 008.8 m 球体最近点判据——最近点参数 u∈(1e−9, 1−1e−9) 且最近距离≤R → 遮挡（内部相切不可见）；",
         fontsize=9.6, color="#4A4A4A", ha="left", va="top", transform=axT.transAxes)
axT.text(0.0, 0.17,
         "标准载荷与带绝对时刻的判定均使用上表 WGS84 椭球口径。",
         fontsize=9.6, color="#4A4A4A", ha="left", va="top", transform=axT.transAxes)
axT.set_xlim(0, 1)
axT.set_ylim(0, 1)

fig.suptitle("P4  地球遮挡判别几何（线段—WGS84 椭球求交）", fontsize=17,
             weight="bold", color="#1B2631", x=0.5, y=0.965)
fig.text(0.008, 0.008,
         "依据：《可见窗口算法说明（2026-12-28）》§4.2（两口径对照表、两点如实说明、兼容球体口径）",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
