# -*- coding: utf-8 -*-
"""
P1 LVLH 坐标系与方位/俯仰角定义（matplotlib 公式图示）。

依据：《可见窗口算法说明（2026-12-28）》§4.1——
L=q-p、d=|L|、U=L/|L|；R/T/N 三轴定义；E=arcsin(clamp(U·R))；
lambda=atan2(U·N, U·T)；“lambda∈(90°,270°) 等价于 U·T<0（后半球）”、
视线恰沿当地垂线时 atan2(0,0) 返回 0°、纯径向退化（T 无法构造）等注记
全部取自该节现行口径；图中卫星/视线位置仅为几何示意，不承载任务数值。

运行（00-图示方案.md §1 专项结论路径 2：matplotlib 为 --user 安装，运行不带 -I）：
    python -X utf8 scripts/p1-lvlh.py
输出：docs/算法说明图示-20261228/P1-LVLH坐标系与方位俯仰几何.png（dpi=200）
"""
from pathlib import Path

import numpy as np
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Circle, FancyArrowPatch, Polygon

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "P1-LVLH坐标系与方位俯仰几何.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

# ---------- 简单正交投影（方位 AZ 绕 z 轴、仰角 EL），用 2D 投影实现立体示意 ----------
AZ, EL = np.radians(35.0), np.radians(28.0)


def proj(v):
    """世界坐标 -> 屏幕坐标（正交投影）。"""
    x, y, z = v
    xr = x * np.cos(AZ) + y * np.sin(AZ)
    yr = -x * np.sin(AZ) + y * np.cos(AZ)
    return np.array([xr, yr * np.sin(EL) + z * np.cos(EL)])


# ---------- LVLH 场景（世界系：地心为原点；卫星在 +z 轴上；R=+z、T=+x、N=+y） ----------
R_ORB, R_E = 1.6, 1.0
sat = np.array([0.0, 0.0, R_ORB])            # 观测星位置 p（示意值）
R_hat = np.array([0.0, 0.0, 1.0])            # R = p/|p|：当地径向，正向背离地球
T_hat = np.array([1.0, 0.0, 0.0])            # T：速度在水平面上的投影方向（示意）
N_hat = np.array([0.0, 1.0, 0.0])            # N = R × T：轨道面法向

# 视线单位向量 U：取“低于水平面、位于后半球”的示例方向（仅示意几何）
u_t, u_n, u_r = -0.866, 0.379, -0.325        # U·T<0 -> λ∈(90°,270°)；U·R<0 -> E<0
U = u_t * T_hat + u_n * N_hat + u_r * R_hat
U /= np.linalg.norm(U)
DIST = 1.9
tgt = sat + DIST * U                          # 目标 q（空间目标示例，|q|>R_E 在地球之外）

S = proj(sat)  # 卫星的屏幕坐标（作为屏幕原点）


def to2d(v):
    """世界坐标 -> 以卫星为原点的屏幕坐标。"""
    return proj(np.asarray(v, dtype=float)) - S


def arrow(p0, p1, color, lw=2.2, style="-|>", zorder=6, ms=15):
    ax.add_patch(FancyArrowPatch(to2d(p0), to2d(p1), arrowstyle=style,
                                 mutation_scale=ms, color=color, lw=lw,
                                 zorder=zorder, shrinkA=0, shrinkB=0))


def seg2(pts, **kw):
    """折线：世界坐标点列。"""
    ps = np.array([to2d(p) for p in pts])
    ax.plot(ps[:, 0], ps[:, 1], **kw)


fig = plt.figure(figsize=(16, 9), dpi=200)
gs = fig.add_gridspec(1, 2, width_ratios=[1.28, 1.0], wspace=0.06,
                      left=0.012, right=0.995, top=0.90, bottom=0.045)
ax = fig.add_subplot(gs[0, 0])
ax.set_aspect("equal")
ax.axis("off")
ax2 = fig.add_subplot(gs[0, 1])
ax2.axis("off")

# ---------- 地球（放在地心，屏幕上位于卫星左下方） ----------
e_sc = to2d(np.zeros(3))
ax.add_patch(Circle(e_sc, R_E, facecolor="#3B6EA5", edgecolor="#2C5886",
                    lw=1.2, alpha=0.95, zorder=2))
ax.text(e_sc[0] + 0.30, e_sc[1] - 0.28, "地球", color="white",
        fontsize=12, ha="center", va="center", zorder=3)

# ---------- 当地水平面（过卫星、垂直于 R，由 T 与 N 张成） ----------
corners = [sat + a * 0.95 * T_hat + b * 0.62 * N_hat for a in (-1, 1) for b in (-1, 1)]
ax.add_patch(Polygon(np.array([to2d(c) for c in [corners[0], corners[1], corners[3], corners[2]]]),
                     closed=True, facecolor="#C9D6E8", edgecolor="#7C93B0",
                     lw=1.0, ls="--", alpha=0.55, zorder=3))
# 标注置于水平面内部（卫星右侧、λ 弧线右侧空档），不再越过左栏面板边界——
# 修正原版标注漂入右栏与 T 公式“‖v−(v·R)R‖/T 速度在水平面上的投影方向”重叠的问题
s_sc = to2d(sat)
ax.text(s_sc[0] + 0.47, s_sc[1] - 0.06, "当地水平面（⊥R）：E=0°",
        fontsize=10, color="#31465F", ha="left", va="bottom", zorder=7)

# ---------- 速度 v 与其水平投影（虚线，落在水平面内沿 T 方向） ----------
v_dir = 0.80 * T_hat - 0.28 * R_hat          # 速度示意方向（含向内的径向分量）
v_dir /= np.linalg.norm(v_dir)
arrow(sat, sat + 0.78 * v_dir, "#4A4A4A", lw=1.8, zorder=5)
arrow(sat, sat + 0.74 * T_hat, "#4A4A4A", lw=1.3, style="-|>", zorder=5)
seg2([sat, sat + 0.74 * T_hat], ls=(0, (4, 3)), color="#4A4A4A", lw=1.0, zorder=5)
v_lbl = to2d(sat + 0.78 * v_dir)
ax.text(v_lbl[0] + 0.06, v_lbl[1] - 0.10, "v（速度）", fontsize=10,
        color="#333333", ha="left", va="top", zorder=7)

# ---------- R / T / N 三轴与天底 ----------
arrow(sat, sat + 1.00 * R_hat, "#B03A2E", lw=2.6)
r_lbl = to2d(sat + 1.06 * R_hat)
ax.text(r_lbl[0], r_lbl[1] + 0.03, "R（当地径向，背离地球）", fontsize=11.5,
        color="#B03A2E", ha="center", va="bottom", zorder=7)

arrow(sat, sat - 0.42 * R_hat, "#666666", lw=1.6, style="-|>")
nd_lbl = to2d(sat - 0.40 * R_hat)
ax.text(nd_lbl[0] + 0.10, nd_lbl[1] - 0.02, "−R（天底）：E=−90°", fontsize=9.5,
        color="#555555", ha="left", va="center", zorder=7,
        bbox=dict(facecolor="white", edgecolor="none", alpha=0.75, pad=1.5))

arrow(sat, sat + 0.98 * T_hat, "#1F618D", lw=2.6)
t_lbl = to2d(sat + 1.04 * T_hat)
ax.text(t_lbl[0] + 0.02, t_lbl[1] - 0.06, "T：λ=0°（沿速度方向）", fontsize=11.5,
        color="#1F618D", ha="left", va="top", zorder=7)

arrow(sat, sat + 0.86 * N_hat, "#117A65", lw=2.6)
n_lbl = to2d(sat + 0.92 * N_hat)
ax.text(n_lbl[0], n_lbl[1] + 0.05, "N=R×T（轨道面法向）：λ=90°", fontsize=11.5,
        color="#117A65", ha="left", va="bottom", zorder=7)

# ---------- 视线 U、其水平面投影 U_h、目标 q ----------
arrow(sat, tgt, "#333333", lw=2.6, zorder=8)
Uh_full = (u_t * T_hat + u_n * N_hat)         # U 在水平面上的投影（未归一）
arrow(sat, sat + 1.30 * Uh_full / np.linalg.norm(Uh_full), "#888888",
      lw=1.4, style="-|>", zorder=5)
seg2([tgt, sat + DIST * Uh_full], ls=(0, (2, 3)), color="#888888", lw=1.1, zorder=5)

ax.plot(*to2d(tgt), marker="*", ms=17, color="#B8860B", zorder=9)
q_lbl = to2d(tgt)
ax.text(q_lbl[0] - 0.06, q_lbl[1] - 0.06, "目标 q", fontsize=11,
        color="#5D4037", ha="right", va="top", zorder=9)
u_lbl = to2d(sat + 0.45 * U)
ax.text(u_lbl[0] + 0.14, u_lbl[1] - 0.16, "U（视线单位向量）", fontsize=9.5,
        color="#333333", ha="right", va="top", zorder=8,
        bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
drop = to2d(tgt)
mid = to2d(sat + 0.62 * DIST * Uh_full)
ax.text(mid[0] + 0.16, mid[1] + 0.24,
        "U_h：U 的水平面投影（灰色虚线）\nU·R<0：视线在水平面之下（E<0，朝地为负）",
        fontsize=9.8, color="#333333", ha="left", va="bottom", zorder=8,
        bbox=dict(facecolor="white", edgecolor="#CCCCCC", alpha=0.85, pad=2.5))

# 俯仰角 E 的圆弧：在 U_h 与 R 张成的平面内，从 U_h 转向 U（向下为负）
Uh_unit = Uh_full / np.linalg.norm(Uh_full)
arc_e = [sat + 0.62 * (np.cos(ph) * Uh_unit + np.sin(ph) * R_hat)
         for ph in np.linspace(0.0, np.arcsin(u_r / np.linalg.norm([u_t, u_n, u_r])), 24)]
seg2(arc_e, color="#B03A2E", lw=1.8, zorder=7)
e_lbl = to2d(sat + 0.78 * (np.cos(0.5 * np.arcsin(u_r / np.linalg.norm([u_t, u_n, u_r]))) * Uh_unit
                           + np.sin(0.5 * np.arcsin(u_r / np.linalg.norm([u_t, u_n, u_r]))) * R_hat))
ax.text(e_lbl[0] - 0.05, e_lbl[1] + 0.09, "E = arcsin(clamp(U·R))", fontsize=10.5,
        color="#B03A2E", ha="right", va="center", zorder=8,
        bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))

# 方位角 λ 的圆弧：水平面内从 T 转向 U_h（λ≈156°，落在后半球）
lam = np.arctan2(u_n, u_t) % (2 * np.pi)
arc_l = [sat + 0.40 * (np.cos(ps) * T_hat + np.sin(ps) * N_hat)
         for ps in np.linspace(0.0, lam, 40)]
seg2(arc_l, color="#117A65", lw=1.8, zorder=7)
l_lbl = to2d(sat + 0.55 * (np.cos(lam / 2) * T_hat + np.sin(lam / 2) * N_hat))
ax.text(l_lbl[0] + 0.02, l_lbl[1] - 0.03, "λ = atan2(U·N, U·T)\n（本例位于后半球）",
        fontsize=9.8, color="#0E6655", ha="left", va="center", zorder=8)

# 后半球提示（-T 方向的半平面）
neg_t = to2d(sat - 0.92 * T_hat)
ax.text(neg_t[0], neg_t[1] - 0.30,
        r"λ∈(90°,270°) $\Leftrightarrow$ U·T<0（后半球）", fontsize=9.5, color="#0E6655",
        ha="center", va="top", zorder=7, bbox=dict(facecolor="white",
                                                   edgecolor="#BCC7D6", alpha=0.85, pad=2.5))

# 观测星标记
ax.plot(*to2d(sat), marker="o", ms=10, color="#1B2631", zorder=10)
ax.text(to2d(sat)[0] - 0.90, to2d(sat)[1] + 0.33, "观测星（位置 p，速度 v）",
        fontsize=11, color="#1B2631", ha="right", va="bottom", zorder=10)

# 视野范围（以卫星为中心的屏幕坐标）
allpts = np.array([to2d(v) for v in
                   [sat + 1.15 * R_hat, sat - 0.70 * R_hat,
                    sat + 1.15 * T_hat, sat + 1.0 * N_hat, tgt,
                    np.zeros(3) - np.array([R_E, R_E, 0])]])
pad = 0.42
ax.set_xlim(allpts[:, 0].min() - pad - 0.35, allpts[:, 0].max() + pad)
ax.set_ylim(allpts[:, 1].min() - pad, allpts[:, 1].max() + pad)
ax.set_title("几何示意：观测星处的 LVLH 三轴与视线角度（未按真实比例）",
             fontsize=13, color="#1B2631", pad=8)

# ---------- 右栏：公式本体（mathtext）与变量标注 ----------
ax2.text(0.02, 0.985, "公式与定义（《可见窗口算法说明（2026-12-28）》§4.1）",
         fontsize=13, color="#1B2631", ha="left", va="top", weight="bold")

lines = [
    (r"$L=q-p,\qquad d=\Vert L\Vert,\qquad U=L/\Vert L\Vert$"
     "\n   L 视线（LOS），d 视线距离（m），U 视线单位向量", 0.905, 12.2),
    (r"$R=p/\Vert p\Vert$"
     "\n   R 当地径向：正向背离地球", 0.775, 12.2),
    (r"$T=\dfrac{v-(v\cdot R)R}{\Vert v-(v\cdot R)R\Vert}$"
     "\n   T 速度在水平面上的投影方向", 0.655, 12.2),
    (r"$N=R\times T$"
     "\n   N 轨道面法向", 0.545, 12.2),
    (r"$E=\arcsin(\mathrm{clamp}_{[-1,1]}(U\cdot R))$"
     "\n   俯仰（°）：水平面 0°，朝地为负，天底 −90°", 0.445, 12.2),
    (r"$\lambda=\mathrm{atan2}(U\cdot N,\ U\cdot T)$"
     "\n   方位（°）：沿速度方向 0°，负值加 360°", 0.330, 12.2),
]
for txt, y, fs in lines:
    ax2.text(0.03, y, txt, fontsize=fs, color="#1B2631", ha="left", va="top",
             linespacing=1.55)

notes = (
    "注记（§4.1，逐条照录）：\n"
    "· 视线不沿当地垂线时，λ∈(90°,270°) 等价于 U·T<0（目标位于相对速度方向的后半球）；\n"
    "  视线恰沿当地垂线时 atan2(0,0) 返回 0°。\n"
    "· 纯径向退化：观测星速度与径向平行时 T 轴范数为 0，LVLH 角度无法构造——\n"
    "  姿态窗口只要配置了任意一项就判不可见，俯仰、方位都留空才放行。\n"
    "· LVLH 方位/俯仰无条件计算（不论是否配置了窗口），判定与输出统计出自同一套数值。\n"
    "· 方位窗口为左开右闭 (下限, 上限]，先判俯仰、后判方位（§4.5）。"
)
ax2.text(0.03, 0.225, notes, fontsize=10.3, color="#4A4A4A", ha="left", va="top",
         linespacing=1.62,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", boxstyle="round,pad=0.5"))

fig.suptitle("P1  LVLH 坐标系与方位/俯仰角定义", fontsize=17, weight="bold",
             color="#1B2631", x=0.5, y=0.965)
fig.text(0.008, 0.008, "依据：《可见窗口算法说明（2026-12-28）》§4.1（图示几何为示意，不承载任务数值口径）",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
