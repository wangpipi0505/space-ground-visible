# -*- coding: utf-8 -*-
"""
P2 环形锥（天底角）与仰角带换算关系（matplotlib 双联图）。

依据：《可见窗口算法说明（2026-12-28）》——
§7.3：圆锥/环形锥角度定义一律自天底量起（θ=视线与天底方向的夹角），判定为
inner−tol ≤ θ ≤ outer+tol；常量表：对空监视 59°～79°、对空跟踪 53°～150°、
对地监视 57.5°、对地跟踪 65.0°；进入容差 1e−9°、已进入弧段退出滞回 1e−6°；
“环形锥从天底量角，不存在 elev=90−θ 换算”。
§4.8：单时刻验证接口输出 α=E+90°（离天底角，由 LVLH 俯仰换算，方向相反）。
§10.3 D-cone：测试口径以 [59,79]° 天底角 ⇔ [11,31]° 仰角近似换算落盘；
换算含地心径向 vs 大地水平面基准差（垂线偏差 ≤0.19°）。

运行：python -X utf8 scripts/p2-cone-band.py
输出：docs/算法说明图示-20261228/P2-环形锥与仰角带换算.png（dpi=200）
"""
from pathlib import Path

import numpy as np
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Arc, Circle, FancyArrowPatch, FancyBboxPatch, Polygon

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "P2-环形锥与仰角带换算.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

GREEN, GREEN_D = "#2FBF71", "#1E8449"
PURPLE, RED_D, ORANGE_D = "#8E44AD", "#B03A2E", "#CA6F1E"

fig = plt.figure(figsize=(16, 9), dpi=200)
gs = fig.add_gridspec(1, 2, width_ratios=[1.0, 1.0], wspace=0.05,
                      left=0.015, right=0.99, top=0.86, bottom=0.10)
axL = fig.add_subplot(gs[0, 0])
axR = fig.add_subplot(gs[0, 1])
for ax in (axL, axR):
    ax.set_aspect("equal")
    ax.axis("off")


def arrow(ax, p0, p1, color, lw=2.0, style="-|>", zorder=6, ms=14):
    ax.add_patch(FancyArrowPatch(p0, p1, arrowstyle=style, mutation_scale=ms,
                                 color=color, lw=lw, zorder=zorder,
                                 shrinkA=0, shrinkB=0))


# ================= 左图：环形锥剖面（θ 自天底量起） =================
SAT = np.array([0.0, 2.3])
axL.plot(*SAT, marker="o", ms=10, color="#1B2631", zorder=8)
axL.text(SAT[0], SAT[1] + 0.16, "卫星", fontsize=12, ha="center", va="bottom",
         color="#1B2631", zorder=8)

# 地球（示意圆剖面，位于下方）
axL.add_patch(Circle((0.0, -3.6), 2.8, facecolor="#3B6EA5", edgecolor="#2C5886",
                     lw=1.2, alpha=0.95, zorder=2))
axL.text(0.0, -2.6, "地球", color="white", fontsize=12, ha="center", zorder=3)

# 天底方向（θ=0 的基准轴）
axL.plot([SAT[0], 0.0], [SAT[1], -0.85], ls=(0, (6, 4)), color="#333333", lw=1.6, zorder=5)
axL.text(0.10, 1.35, "天底方向\n（θ 自天底量起）", fontsize=10.5, color="#333333",
         ha="right", va="center", zorder=7)

# 水平方向参考（θ=90°）
axL.plot([-2.95, 2.95], [SAT[1], SAT[1]], ls=(0, (1, 3)), color="#888888", lw=1.3, zorder=4)
axL.text(-2.90, SAT[1] + 0.10, "θ=90°（水平方向，示意）", fontsize=9.5,
         color="#777777", ha="left", va="bottom", zorder=7)

# 环形锥允许区：59°～79°（对空监视常量），天底两侧对称
TH_IN, TH_OUT = np.radians(59.0), np.radians(79.0)
LEN = 3.1
for sgn in (+1, -1):
    d_in = np.array([sgn * np.sin(TH_IN), -np.cos(TH_IN)])
    d_out = np.array([sgn * np.sin(TH_OUT), -np.cos(TH_OUT)])
    axL.add_patch(Polygon(np.array([SAT, SAT + LEN * d_out, SAT + LEN * d_in]),
                          closed=True, facecolor=GREEN, alpha=0.20, edgecolor="none",
                          zorder=3))
    for d, c, lw in ((d_in, GREEN_D, 1.8), (d_out, GREEN_D, 1.8)):
        axL.plot([SAT[0], SAT[0] + LEN * d[0]], [SAT[1], SAT[1] + LEN * d[1]],
                 color=c, lw=lw, zorder=5)

# 内外角圆弧标注（屏幕角度：正下方为 270°）
axL.add_patch(Arc(SAT, 2.4, 2.4, theta1=270, theta2=270 + 59,
                  color=GREEN_D, lw=1.8, zorder=6))
axL.add_patch(Arc(SAT, 3.6, 3.6, theta1=270, theta2=270 + 79,
                  color=GREEN_D, lw=1.8, zorder=6))
axL.text(SAT[0] - 1.55, SAT[1] - 1.02, "inner=59°", fontsize=11, color=GREEN_D,
         ha="right", va="center", zorder=7)
axL.text(SAT[0] - 2.30, SAT[1] - 0.44, "outer=79°", fontsize=11, color=GREEN_D,
         ha="right", va="center", zorder=7)
axL.text(0.62, -0.30, "允许区（示意楔形，两侧对称）\ninner−tol ≤ θ ≤ outer+tol",
         fontsize=10.5, color=GREEN_D, ha="left", va="center", zorder=7,
         bbox=dict(facecolor="white", edgecolor=GREEN, alpha=0.9, pad=3))

# 判定式与容差（§7.3）
axL.text(0.0, 3.28,
         r"判定：$\mathrm{inner}-tol\ \leq\ \theta\ \leq\ \mathrm{outer}+tol$"
         "（θ 自天底量起）\n"
         r"进入容差 $10^{-9\circ}$；已进入弧段的退出滞回 $10^{-6\circ}$"
         "（标准载荷与下传链不使用滞回）",
         fontsize=10.8, color="#1B2631", ha="center", va="bottom", zorder=7)

# 常量表（§7.3 表，逐条照录）
tbl = ("常量（一律自天底量起，§7.3 表）：\n"
       "· 对空监视（环形锥内角～外角）：59°～79°\n"
       "· 对空跟踪（环形锥内角～外角）：53°～150°\n"
       "· 对地监视（简单圆锥半角）：57.5°\n"
       "· 对地跟踪（简单圆锥半角）：65.0°")
axL.text(-3.32, -2.95, tbl, fontsize=10.2, color="#1B2631", ha="left", va="bottom",
         linespacing=1.6, zorder=9,
         bbox=dict(facecolor="white", edgecolor="#BCC7D6", alpha=0.92,
                   boxstyle="round,pad=0.45"))
axL.set_xlim(-3.45, 3.45)
axL.set_ylim(-3.35, 3.75)
axL.set_title("左：环形锥剖面——θ 自天底方向量起（§7.3）", fontsize=13,
              color="#1B2631", pad=6)

# ================= 右图：θ=90°−E 换算对照（仅数值对照，非判定） =================
SAT2 = np.array([0.0, 2.05])
axR.plot(*SAT2, marker="o", ms=10, color="#1B2631", zorder=8)
axR.text(SAT2[0] - 0.12, SAT2[1] + 0.14, "卫星", fontsize=12, ha="right",
         va="bottom", color="#1B2631", zorder=8)

# 当地水平面（E=0）与径向轴
axR.plot([-2.55, 2.55], [SAT2[1], SAT2[1]], ls=(0, (6, 4)), color="#888888",
         lw=1.4, zorder=4)
axR.text(-2.50, SAT2[1] + 0.10, "当地水平面（E=0°）", fontsize=10, color="#777777",
         ha="left", va="bottom", zorder=7)
arrow(axR, SAT2, SAT2 + np.array([0.0, 1.30]), "#B03A2E", lw=2.2)
axR.text(SAT2[0] + 0.10, SAT2[1] + 1.34, "+R（径向/天顶）", fontsize=10.5,
         color="#B03A2E", ha="left", va="bottom", zorder=7)
axR.plot([SAT2[0], 0.0], [SAT2[1], -0.85], ls=(0, (6, 4)), color="#333333",
         lw=1.5, zorder=5)
axR.text(0.12, 0.35, "−R（天底）", fontsize=10, color="#555555", ha="left",
         va="center", zorder=7)

# 仰角带 [11°,31°]（示例 LOS 取带中心 21°）
E1, E2, EC = np.radians(11.0), np.radians(31.0), np.radians(21.0)
BAND = 2.45
d1 = np.array([np.cos(E1), np.sin(E1)])
d2 = np.array([np.cos(E2), np.sin(E2)])
dc = np.array([np.cos(EC), np.sin(EC)])
axR.add_patch(Polygon(np.array([SAT2, SAT2 + BAND * d2, SAT2 + BAND * d1]),
                      closed=True, facecolor=GREEN, alpha=0.22, edgecolor="none",
                      zorder=3))
arrow(axR, SAT2, SAT2 + BAND * dc, "#333333", lw=2.4, zorder=6)
axR.text(SAT2[0] + BAND * dc[0] + 0.02, SAT2[1] + BAND * dc[1] - 0.06,
         "视线（示例，E=21°）", fontsize=10.5, color="#333333", ha="left",
         va="top", zorder=7)
axR.text(SAT2[0] + 1.02, SAT2[1] + 0.56, "仰角带\nE∈[11°,31°]", fontsize=10.5,
         color=GREEN_D, ha="left", va="center", zorder=7,
         bbox=dict(facecolor="white", edgecolor=GREEN, alpha=0.9, pad=2.5))

# 两条换算弧：θ=90°−E（自 +R 到视线）与 α=E+90°（自 −R 到视线，方向相反）
axR.add_patch(Arc(SAT2, 3.30, 3.30, theta1=21, theta2=90, color=PURPLE,
                  lw=2.0, zorder=6))
axR.text(1.30, SAT2[1] + 1.16, r"$\theta=90^{\circ}-E$（换算关系）", fontsize=11,
         color=PURPLE, ha="left", va="center", zorder=7)
axR.add_patch(Arc(SAT2, 2.30, 2.30, theta1=270, theta2=381, color=RED_D,
                  lw=2.0, zorder=6))
axR.text(1.52, SAT2[1] - 0.78, r"$\alpha=E+90^{\circ}$" "\n（离天底角，方向相反，§4.8）",
         fontsize=10.5, color=RED_D, ha="left", va="center", zorder=7)

# 对照框：[59,79]° 天底角 ⇔ [11,31]° 仰角（§10.3 测试口径）
axR.text(2.90, 0.15,
         "[59,79]° 天底角\n$\\Leftrightarrow$ [11,31]° 仰角\n（§10.3 D-cone 测试口径\n近似换算落盘）",
         fontsize=10.2, color="#1B2631", ha="right", va="center", zorder=7,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.4"))

# 显著注记框（本图核心提示）
box = FancyBboxPatch((-3.05, -2.48), 3.80, 1.42,
                     boxstyle="round,pad=0.14", facecolor="#FDEBD0",
                     edgecolor=ORANGE_D, lw=1.6, zorder=8)
axR.add_patch(box)
axR.text(-2.86, -1.77,
         "显著注记：环形锥判定不做 elev=90°−θ 换算——\n"
         "换算仅为数值对照；且含地心径向 vs\n"
         "大地水平面基准差（垂线偏差 ≤0.19°）。",
         fontsize=10.3, color="#7E3E05", ha="left", va="center", zorder=9,
         linespacing=1.6)
axR.set_xlim(-3.0, 3.3)
axR.set_ylim(-2.55, 3.75)
axR.set_title("右：θ=90°−E 与 α=E+90°（换算仅为数值对照）", fontsize=13,
              color="#1B2631", pad=6)

fig.suptitle("P2  环形锥（天底角）与仰角带换算关系", fontsize=17, weight="bold",
             color="#1B2631", x=0.5, y=0.955)
fig.text(0.008, 0.008,
         "依据：《可见窗口算法说明（2026-12-28）》§7.3（口径与常量表）、§4.8（α=E+90°）、§10.3（D-cone 测试口径）",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
