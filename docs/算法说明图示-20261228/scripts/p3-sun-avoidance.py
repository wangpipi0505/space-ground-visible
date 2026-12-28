# -*- coding: utf-8 -*-
"""
P3 太阳回避锥与观测星本影豁免（matplotlib 双联图）。

依据：《可见窗口算法说明（2026-12-28）》——
§4.4：放行 ⟺ ¬(G>0 ∧ sunAvoidanceApplies ∧ θ≤G)，θ=arccos(clamp(U·S))；
θ>G 严格放行（θ=G 拒绝）；sunAvoidanceApplies = 观测星状态 ≠ UMBRA——
观测星处于本影（UMBRA）时豁免，半影与光照（含环食区）照常执行（8.2）；
豁免主体是观测星的地影状态（保护的是观测相机），不是目标；只有本影豁免。
§4.7：太阳回避半角缺省 对地 45° / 对空 90°（∈[0,180]，0 关闭）。
§8.1：太阳方向唯一来源 DE405。

运行：python -X utf8 scripts/p3-sun-avoidance.py
输出：docs/算法说明图示-20261228/P3-太阳回避与本影豁免几何.png（dpi=200）
"""
from pathlib import Path

import numpy as np
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Arc, Circle, FancyArrowPatch, Polygon

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "P3-太阳回避与本影豁免几何.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

GOLD_D, RED, RED_D, GREEN_D = "#D4AC0D", "#D64545", "#B03A2E", "#1E8449"
WBOX = dict(facecolor="white", edgecolor="none", alpha=0.82, pad=2.0)


def rot(v, ang):
    """平面旋转向量 v（弧度制）。"""
    c, s = np.cos(ang), np.sin(ang)
    return np.array([v[0] * c - v[1] * s, v[0] * s + v[1] * c])


fig = plt.figure(figsize=(16, 9), dpi=200)
gs = fig.add_gridspec(1, 2, width_ratios=[1.0, 1.06], wspace=0.06,
                      left=0.012, right=0.99, top=0.86, bottom=0.085)
axL = fig.add_subplot(gs[0, 0])
axR = fig.add_subplot(gs[0, 1])
for ax in (axL, axR):
    ax.set_aspect("equal")
    ax.axis("off")


def arrow(ax, p0, p1, color, lw=2.0, style="-|>", zorder=6, ms=15):
    ax.add_patch(FancyArrowPatch(p0, p1, arrowstyle=style, mutation_scale=ms,
                                 color=color, lw=lw, zorder=zorder,
                                 shrinkA=0, shrinkB=0))


# ================= 左图：太阳回避锥（绕 S 的禁视锥剖面） =================
O = np.array([0.0, 0.0])
S = np.array([0.62, 0.785])                   # 太阳单位方向（指向太阳，右上）
S = S / np.linalg.norm(S)
G = np.radians(45.0)                          # 示意取对地缺省 45°

# 太阳方向箭头
arrow(axL, 0.42 * S, 1.95 * S, GOLD_D, lw=3.0, ms=20, zorder=7)
axL.text(1.98 * S[0] + 0.05, 1.98 * S[1], "太阳方向 S（单位向量）", fontsize=11.5,
         color="#9A7D0A", ha="left", va="center", zorder=8)

# 禁视锥（半角 G，绕 S；θ≤G 的视线方向被拒绝）
b1, b2 = rot(S, G), rot(S, -G)
axL.add_patch(Polygon(np.array([O, 1.85 * b1, 1.85 * b2]), closed=True,
                      facecolor=RED, alpha=0.16, edgecolor="none", zorder=3))
for b in (b1, b2):
    axL.plot([0, 1.85 * b[0]], [0, 1.85 * b[1]], ls=(0, (3, 3)), color=RED_D,
             lw=1.3, zorder=5)
axL.text(0.98 * (b1[0] + b2[0]) / 2 + 0.14, 0.98 * (b1[1] + b2[1]) / 2 - 0.20,
         "禁视锥（回避半角 G）\nθ≤G → 拒绝（含 θ=G）", fontsize=10.8,
         color=RED_D, ha="left", va="center", zorder=7, bbox=WBOX)

# 边界线 θ=G（严格拒绝）
axL.plot([0, 1.85 * b2[0]], [0, 1.85 * b2[1]], ls=(0, (1, 2)), color=RED_D,
         lw=1.2, zorder=5)
axL.text(1.92 * b2[0] - 0.05, 1.92 * b2[1] - 0.10, "θ=G：拒绝（严格 θ>G）",
         fontsize=9.6, color=RED_D, ha="right", va="top", zorder=7, bbox=WBOX)

# 放行的视线示例（θ>G，绿色）
TH1 = np.radians(105.0)
U1 = rot(S, TH1)
arrow(axL, O, 1.80 * U1, GREEN_D, lw=2.5, zorder=7)
axL.text(1.86 * U1[0] - 0.05, 1.86 * U1[1], "U：θ>G → 放行（严格）", fontsize=11,
         color=GREEN_D, ha="right", va="center", zorder=8)
# 拒绝的视线示例（θ<G，红色）
TH2 = np.radians(22.0)
U2 = rot(S, -TH2)
arrow(axL, O, 1.62 * U2, RED, lw=2.2, zorder=7)
axL.text(1.66 * U2[0] + 0.10, 1.66 * U2[1] - 0.06, "θ≤G → 拒绝", fontsize=10.5,
         color=RED, ha="left", va="top", zorder=8, bbox=WBOX)

# θ 圆弧标注（弧在 S 与放行视线之间，标注置于弧左侧）
s_ang = np.degrees(np.arctan2(S[1], S[0]))
axL.add_patch(Arc(O, 1.55, 1.55, theta1=s_ang, theta2=s_ang + 105,
                  color="#555555", lw=1.5, zorder=6))
mid_th = np.radians(s_ang + 55)
axL.text(1.24 * np.cos(mid_th) - 0.06, 1.24 * np.sin(mid_th) + 0.02,
         r"$\theta=\arccos(\mathrm{clamp}(U\cdot S))$", fontsize=11,
         color="#333333", ha="right", va="bottom", zorder=8, bbox=WBOX)

# 卫星标记
axL.plot(*O, marker="o", ms=10, color="#1B2631", zorder=9)
axL.text(0.06, -0.24, "观测星（视线 U 自此处发出）", fontsize=10, color="#1B2631",
         ha="left", va="top", zorder=9)

# 判定式与缺省值
axL.text(-2.62, 2.66,
         r"放行 $\Leftrightarrow \neg(G>0\ \wedge\ \mathrm{sunAvoidanceApplies}\ \wedge\ \theta\leq G)$"
         "\n"
         r"$\theta=\arccos(\mathrm{clamp}(U\cdot S))$；$G=0$ 关闭",
         fontsize=11.5, color="#1B2631", ha="left", va="top", zorder=8, linespacing=1.7)
axL.text(-2.62, 1.72,
         "sunAvoidanceApplies = 观测星状态 ≠ UMBRA（§8.2）\n"
         "回避半角 G 缺省：对地 45°／对空 90°（§4.7；∈[0,180]）",
         fontsize=10.2, color="#4A4A4A", ha="left", va="top", zorder=8,
         linespacing=1.6,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.4"))
axL.set_xlim(-2.75, 2.75)
axL.set_ylim(-2.05, 2.95)
axL.set_title("左：太阳回避锥——视线与太阳方向夹角 θ 的判定（§4.4）", fontsize=13,
              color="#1B2631", pad=6)

# ================= 右图：观测星本影豁免（豁免主体是观测星） =================
C = np.array([-1.80, 0.0])                    # 地心（左移，右侧留给本影楔与标注）
axR.add_patch(Circle(C, 1.0, facecolor="#3B6EA5", edgecolor="#2C5886", lw=1.2,
                     alpha=0.95, zorder=3))
axR.text(C[0], C[1] + 0.40, "地球", color="white", fontsize=12, ha="center", zorder=4)

# 太阳光自左侧射来；S2 指向太阳（左上）
d = np.array([1.0, -0.34])
d /= np.linalg.norm(d)                        # 光传播方向
S2 = -d                                       # 指向太阳
arrow(axR, np.array([-3.55, 1.30]), np.array([-3.55, 1.30]) + 1.15 * d,
      GOLD_D, lw=3.0, ms=20, zorder=7)
axR.text(-3.55, 1.44, "太阳方向 S（DE405 唯一来源，§8.1）", fontsize=10.5,
         color="#9A7D0A", ha="left", va="bottom", zorder=8)

# 反日侧本影楔（示意，深色半透明，自地球背阳面延伸）
u = -S2                                       # 反日方向
n = np.array([u[1], -u[0]])
w0, w1, L0, L1 = 0.92, 0.68, 1.02, 2.68
axR.add_patch(Polygon(np.array([C + L0 * u + w0 * n, C + L0 * u - w0 * n,
                                C + (L0 + L1) * u - w1 * n,
                                C + (L0 + L1) * u + w1 * n]),
                      closed=True, facecolor="#1F2430", alpha=0.30,
                      edgecolor="#1F2430", lw=0.8, zorder=4))
axR.text(1.35, -1.55, "地球本影（UMBRA，反日侧）", fontsize=9.8,
         color="#1F2430", ha="center", va="center", zorder=7, bbox=WBOX)

# 目标（地表金色标记，地球下缘偏右）
T = C + 1.01 * np.array([0.55, -0.835]) / np.linalg.norm(np.array([0.55, -0.835]))
axR.plot(*T, marker="*", ms=17, color="#B8860B", zorder=9)
axR.text(T[0] - 0.07, T[1] - 0.18, "目标 q", fontsize=11, color="#5D4037",
         ha="center", va="top", zorder=9, bbox=WBOX)

# 观测星 A：本影中 -> 豁免太阳回避（绿色视线：豁免后照常判定）
A = C + 2.10 * u + 0.12 * n
axR.plot(*A, marker="o", ms=10, color="#1F2430", zorder=9)
axR.text(A[0] + 0.14, A[1] + 0.16, "观测星 A：本影（UMBRA）\n→ 豁免太阳回避",
         fontsize=10.5, color="#1F2430", ha="left", va="bottom", zorder=9,
         bbox=dict(facecolor="white", edgecolor="#999999", alpha=0.92, pad=3))
arrow(axR, A, T, GREEN_D, lw=2.4, zorder=6)
axR.text(-1.35, -1.42, "豁免后照常判定可见性\n（示例：可见）", fontsize=10,
         color=GREEN_D, ha="center", va="top", zorder=8, linespacing=1.5, bbox=WBOX)

# 观测星 B：光照 -> 照常执行回避（其视线落入回避锥 -> 拒绝）
B = np.array([1.50, -2.70])
axR.plot(*B, marker="o", ms=10, color="#1B2631", zorder=9)
axR.text(B[0] + 0.10, B[1] - 0.12, "观测星 B：光照/半影（含环食区）\n→ 照常执行回避",
         fontsize=10.5, color="#1B2631", ha="left", va="top", zorder=9,
         bbox=dict(facecolor="white", edgecolor="#999999", alpha=0.92, pad=3))
# B 处的禁视锥（绕 S 半角 G=45°，示意）
bb1, bb2 = rot(S2, G), rot(S2, -G)
axR.add_patch(Polygon(np.array([B, B + 0.55 * bb1, B + 0.55 * bb2]), closed=True,
                      facecolor=RED, alpha=0.16, edgecolor="none", zorder=5))
UB = (T - B) / np.linalg.norm(T - B)
theta_B = np.degrees(np.arccos(np.clip(UB @ S2, -1, 1)))
arrow(axR, B, T, RED, lw=2.2, zorder=6)
axR.text(0.43, -1.92,
         r"$\theta=" + f"{theta_B:.0f}" + r"^\circ\leq G$ → 不可见" + "\n（视线落入回避锥）",
         fontsize=10.2, color=RED_D, ha="left", va="top", zorder=8,
         linespacing=1.5, bbox=WBOX)

# 政策边界注记（右上空白区）
axR.text(0.60, 1.80,
         "两条政策边界（§4.4）：\n"
         "· 豁免主体是观测星的地影状态\n"
         "  （保护的是观测相机），不是目标；\n"
         "· 只有本影豁免——半影按保守原则\n"
         "  照常执行（环食区输出 SUNLIT，同样执行）。",
         fontsize=9.8, color="#4A4A4A", ha="left", va="top", zorder=8,
         linespacing=1.65,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.45"))
axR.set_xlim(-3.65, 4.0)
axR.set_ylim(-3.55, 2.10)
axR.set_title("右：观测星本影豁免——只有 UMBRA 豁免（§4.4/§8.2）", fontsize=13,
              color="#1B2631", pad=6)

fig.suptitle("P3  太阳回避锥与观测星本影豁免", fontsize=17, weight="bold",
             color="#1B2631", x=0.5, y=0.955)
fig.text(0.008, 0.008,
         "依据：《可见窗口算法说明（2026-12-28）》§4.4（判定式与政策边界）、§4.7（G 缺省值）、§8.1/§8.2（DE405 与三态地影）",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
