# -*- coding: utf-8 -*-
"""
S1 空间目标可见判断三维示意（含地影）——matplotlib 3D 双视角图（全局 + 局部放大）。

依据：《可见窗口算法说明（2026-12-28）》——
§1.1：三类对象与“载荷能否观测目标”的场景总览；
§4.1：视线/几何可见性；§4.2：地球遮挡（视线被 WGS84 椭球挡住→不可见）；
§4.4：太阳回避与观测星本影豁免；§8.2：三态地影（本影/半影/光照）。
画法仅作示意：地球半径、轨道半径、目标与视线位置均为示意值（比例经夸张），
不承载任何新数值口径；太阳—地球—阴影楔—可见弧四者几何一致（阴影在反日侧）。
视角 elev≈20°、azim≈−60°（00-图示方案.md §6）。配色按方案 §6 配色表。

运行：python -X utf8 scripts/s1-scene3d.py
输出：docs/算法说明图示-20261228/S1-三维可见判断示意图.png（dpi=200，全局+局部两个视角）
"""
from pathlib import Path

import numpy as np
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.lines import Line2D
from mpl_toolkits.mplot3d.art3d import Poly3DCollection

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "S1-三维可见判断示意图.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

# 方案 §6 配色表
C_EARTH, C_GRID = "#3B6EA5", "#DCE6F2"
C_SHADOW = "#1F2430"
C_ORBIT = "#9AA0A6"
C_VISARC = "#E8A33D"
C_LOS_OK, C_LOS_BLK, C_LOS_AVOID = "#2FBF71", "#D64545", "#E67E22"
C_TARGET, C_SUN = "#F2C14E", "#F5D76E"

R_ORB = 1.5          # 示意轨道半径（地球半径=1，比例经夸张以便观察）

# ---------------- 场景构造 ----------------
s_hat = np.array([-0.443, -0.536, 0.719])       # 太阳方向（指向太阳，示意）
s_hat = s_hat / np.linalg.norm(s_hat)
w = -s_hat                                       # 反日方向（地影延伸方向）

T_g = s_hat + 0.25 * np.array([0.866, 0.5, 0.0])       # 地面目标（向阳面，示意）
T_g = T_g / np.linalg.norm(T_g)

# 轨道面：含目标方向（轨道从目标上空经过，保证存在真实可见弧段），
# 法向 n·z=cos(倾角)≈0.548 → 倾角约 57°（倾斜圆轨道，示意）
n_orb = np.array([0.403, 0.732, 0.548])
n_orb /= np.linalg.norm(n_orb)
e1 = T_g.copy()
e2 = np.cross(n_orb, e1)
e2 /= np.linalg.norm(e2)

t_grid = np.linspace(0.0, 2.0 * np.pi, 721)
orbit = np.array([R_ORB * (np.cos(t) * e1 + np.sin(t) * e2) for t in t_grid])


def seg_min_dist(p, q):
    """线段 p->q 到地心（原点）的最小距离及最小点参数（限制在内部 (0,0.999)）。"""
    d = q - p
    dd = d @ d
    if dd < 1e-12:
        return np.linalg.norm(p), 0.0
    u = -(p @ d) / dd
    u = min(max(u, 0.0), 0.999)
    m = p + u * d
    return np.linalg.norm(m), u


def los_blocked(p, q):
    """视线是否被地球挡住（目标在球面上时端点接触不算遮挡）。"""
    md, _ = seg_min_dist(p, q)
    return md < 1.0 - 1e-6


blocked_mask = np.array([los_blocked(p, T_g) for p in orbit])
clear_mask = ~blocked_mask

# 可见弧段：最长连续未遮挡弧（允许跨 0 点环绕）
ext = np.concatenate([clear_mask, clear_mask])
best_len, best_i = 0, 0
i = 0
N = len(t_grid)
while i < N:
    if ext[i]:
        j = i
        while ext[j]:
            j += 1
        if j - i > best_len:
            best_len, best_i = j - i, i
        i = j
    else:
        i += 1
vis_idx = np.arange(best_i, best_i + best_len) % N
sat_vis = orbit[(best_i + best_len // 2) % N]          # 可见弧中点的卫星位置

# 被地球遮挡的视线：取“穿透最深”的遮挡采样
blk_idx = np.where(blocked_mask)[0]
clearances = np.array([seg_min_dist(orbit[k], T_g)[0] for k in blk_idx])
sat_blk = orbit[blk_idx[int(np.argmin(clearances))]]

# 卫星本影弧段（圆柱影近似：反日侧且垂直距离<1）
par = orbit @ s_hat
perp = np.linalg.norm(orbit - np.outer(par, s_hat), axis=1)
umbra_mask = (par < 0) & (perp < 1.0)

# 太阳回避示例：未遮挡采样中视线与太阳方向的最小夹角
U_all = np.array([(T_g - p) / np.linalg.norm(T_g - p) for p in orbit])
theta_all = np.degrees(np.arccos(np.clip(U_all @ s_hat, -1.0, 1.0)))
cand = np.where(clear_mask)[0]
theta_min_i = cand[int(np.argmin(theta_all[cand]))]
theta_min = theta_all[theta_min_i]
G_AVOID = 45.0                                          # 对地缺省回避半角（§4.7）
use_avoid_los = theta_min < G_AVOID - 1.0               # 留 1° 余量保证语义成立
print(f"[diag] theta_min={theta_min:.1f} deg -> use_avoid_los={use_avoid_los}")

print(f"[diag] visible arc: idx {best_i}..{best_i + best_len} ({best_len} pts), "
      f"sat_vis in umbra={bool(((sat_vis @ s_hat) < 0) and (np.linalg.norm(sat_vis - (sat_vis @ s_hat) * s_hat) < 1.0))}")
print(f"[diag] blocked clearance min={clearances.min():.3f}")

# ---------------- 绘图 ----------------
fig = plt.figure(figsize=(16, 8.8), dpi=200)
gs = fig.add_gridspec(1, 2, width_ratios=[1.15, 1.0], wspace=0.02,
                      left=0.005, right=0.995, top=0.80, bottom=0.045)
axG = fig.add_subplot(gs[0, 0], projection="3d")
axZ = fig.add_subplot(gs[0, 1], projection="3d")


def sphere_points():
    uu = np.linspace(0, 2 * np.pi, 49)
    vv = np.linspace(-np.pi / 2, np.pi / 2, 25)
    x = np.outer(np.cos(uu), np.cos(vv))
    y = np.outer(np.sin(uu), np.cos(vv))
    z = np.outer(np.ones_like(uu), np.sin(vv))
    return x, y, z


def draw_scene(ax, zoom_center=None, zoom_half=0.92, show_legend=False):
    """按方案要素绘制三维场景；zoom_center 给定时为局部放大模式——
    跳过远离放大窗口的元素（太阳箭头/标签、地影楔、反日侧与遮挡标注），
    避免 mplot3d 不裁剪 3D 元素导致的图外游离投射。"""
    full = zoom_center is None
    # 地球球体 + 经纬网格 + 赤道参考环
    X, Y, Z = sphere_points()
    ax.plot_surface(X, Y, Z, color=C_EARTH, linewidth=0, antialiased=True,
                    shade=True, rstride=1, cstride=1, alpha=1.0, zorder=2)
    for phi in np.radians((-60, -30, 30, 60)):
        r_lat = np.cos(phi)
        z_lat = np.sin(phi)
        tt = np.linspace(0, 2 * np.pi, 121)
        ax.plot(r_lat * np.cos(tt), r_lat * np.sin(tt), z_lat * np.ones_like(tt),
                color=C_GRID, lw=0.7, alpha=0.55, zorder=3)
    tt = np.linspace(0, 2 * np.pi, 181)
    ax.plot(np.cos(tt), np.sin(tt), np.zeros_like(tt), color="#FFE9A8",
            lw=1.4, ls=(0, (5, 3)), alpha=0.95, zorder=4)          # 赤道参考环
    for lam0 in np.radians(np.arange(0, 180, 30)):
        th = np.linspace(0, 2 * np.pi, 121)
        ax.plot(np.sin(th) * np.cos(lam0), np.sin(th) * np.sin(lam0), np.cos(th),
                color=C_GRID, lw=0.7, alpha=0.45, zorder=3)

    # 反日侧地影区（本影锥示意：近圆柱状深色半透明楔形；仅全景模式绘制）
    tmp = np.array([0.0, 0.0, 1.0]) if abs(w[2]) < 0.9 else np.array([1.0, 0.0, 0.0])
    a_ = np.cross(w, tmp)
    a_ /= np.linalg.norm(a_)
    b_ = np.cross(w, a_)
    L0, R0, L1, R1 = 1.03, 0.985, 2.27, 0.90
    ang = np.linspace(0, 2 * np.pi, 37)
    ring0 = [L0 * w + R0 * (np.cos(a) * a_ + np.sin(a) * b_) for a in ang]
    ring1 = [L1 * w + R1 * (np.cos(a) * a_ + np.sin(a) * b_) for a in ang]
    polys = [[ring0[i], ring0[i + 1], ring1[i + 1], ring1[i]] for i in range(len(ang) - 1)]
    pc_sh = Poly3DCollection(polys, facecolor=C_SHADOW, alpha=0.38,
                             edgecolor="none", zsort="min")
    pc_sh.set_zorder(1)
    if full:
        ax.add_collection3d(pc_sh)

    # 轨道（灰线）+ 可见弧段（实色加粗）+ 本影弧段（深色标记）
    ax.plot(orbit[:, 0], orbit[:, 1], orbit[:, 2], color=C_ORBIT, lw=1.3,
            alpha=0.9, zorder=5)
    vis_pts = orbit[np.sort(vis_idx)]
    ax.plot(vis_pts[:, 0], vis_pts[:, 1], vis_pts[:, 2], color=C_VISARC, lw=3.4,
            alpha=1.0, zorder=6)
    runs, kk = [], 0
    ext_u = np.concatenate([umbra_mask, umbra_mask])
    while kk < N:
        if ext_u[kk]:
            jj = kk
            while ext_u[jj]:
                jj += 1
            if jj - kk > 2:
                runs.append((kk, jj))
            kk = jj
        else:
            kk += 1
    seen = set()
    for r0, r1 in runs:
        key = r0 % N
        if key in seen:
            continue
        seen.add(key)
        pts = orbit[np.arange(r0, min(r1, r0 + N)) % N]
        ax.plot(pts[:, 0], pts[:, 1], pts[:, 2], color=C_SHADOW, lw=2.8,
                alpha=0.95, zorder=6)

    # 三类视线
    ax.plot([sat_vis[0], T_g[0]], [sat_vis[1], T_g[1]], [sat_vis[2], T_g[2]],
            color=C_LOS_OK, lw=2.6, zorder=7)                    # 可见：绿色实线
    ax.plot([sat_blk[0], T_g[0]], [sat_blk[1], T_g[1]], [sat_blk[2], T_g[2]],
            color=C_LOS_BLK, lw=1.9, ls=(0, (4, 3)), zorder=7)   # 遮挡：红色虚线
    d_blk = T_g - sat_blk
    dd = d_blk @ d_blk
    roots = []
    bb = 2 * (sat_blk @ d_blk)
    cc = sat_blk @ sat_blk - 1.0
    disc = bb * bb - 4 * dd * cc
    if disc >= 0:
        for r in ((-bb - np.sqrt(disc)) / (2 * dd), (-bb + np.sqrt(disc)) / (2 * dd)):
            if 0.02 < r < 0.98:
                roots.append(r)
    if len(roots) == 2:
        c1 = sat_blk + roots[0] * d_blk
        c2 = sat_blk + roots[1] * d_blk
        ax.plot([c1[0], c2[0]], [c1[1], c2[1]], [c1[2], c2[2]], color="#7B241C",
                lw=2.6, ls=(0, (1, 2)), zorder=7)

    if use_avoid_los:
        sat_av = orbit[theta_min_i]
        ax.plot([sat_av[0], T_g[0]], [sat_av[1], T_g[1]], [sat_av[2], T_g[2]],
                color=C_LOS_AVOID, lw=2.0, ls=(0, (1, 2.4)), zorder=7)
        ax.scatter(*sat_av, s=70, color=C_LOS_AVOID, edgecolor="#7E3E05",
                   zorder=8, depthshade=False)
    else:
        # 回避锥示意（可见弧卫星处，绕太阳方向半角 G=45°：取含示意视线的剖面三角形）
        a2 = np.cross(s_hat, np.array([0.0, 0.0, 1.0]) if abs(s_hat[2]) < 0.9
                      else np.array([1.0, 0.0, 0.0]))
        a2 /= np.linalg.norm(a2)
        apex = sat_vis
        d1 = np.cos(np.radians(45.0)) * s_hat + np.sin(np.radians(45.0)) * a2
        d2 = np.cos(np.radians(45.0)) * s_hat - np.sin(np.radians(45.0)) * a2
        pc_cone = Poly3DCollection([[apex, apex + 0.62 * d1, apex + 0.62 * d2]],
                                   facecolor=C_LOS_AVOID, alpha=0.20,
                                   edgecolor=C_LOS_AVOID, lw=0.8, zsort="min")
        pc_cone.set_zorder(6)
        ax.add_collection3d(pc_cone)
        stub_dir = (np.cos(np.radians(20.0)) * s_hat
                    + np.sin(np.radians(20.0)) * a2)
        stub = apex + 0.88 * stub_dir
        ax.plot([apex[0], stub[0]], [apex[1], stub[1]], [apex[2], stub[2]],
                color=C_LOS_AVOID, lw=2.0, ls=(0, (1, 2.4)), zorder=7)

    # 卫星与目标标记
    ax.scatter(*sat_vis, s=95, color="#1B2631", edgecolor="white", zorder=9,
               depthshade=False)
    ax.scatter(*sat_blk, s=80, color="#1B2631", edgecolor=C_LOS_BLK, zorder=9,
               depthshade=False)
    ax.scatter(*T_g, s=210, marker="*", color=C_TARGET, edgecolor="#B8860B",
               zorder=9, depthshade=False)

    # 太阳方向箭头（画面外上方射入；仅全景模式）
    if full:
        ax.quiver(*(3.15 * s_hat), *(-1.45 * s_hat), color=C_SUN, lw=3.0,
                  arrow_length_ratio=0.14, zorder=8)

    # 三维文字标注（白底保证可读）
    ax.text(*(T_g + np.array([0.05, 0.30, -0.02])), "地面目标（向阳面）", fontsize=9.5,
            color="#5D4037", ha="left", zorder=10,
            bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
    ax.text(*(sat_vis + 0.14 * np.array([0, 0, 1])), "观测星（可见弧）", fontsize=9.5,
            color="#1B2631", ha="center", zorder=10,
            bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
    if full:
        ax.text(*(sat_blk + 0.14 * np.array([0, 0, -1])), "被地球遮挡", fontsize=9.5,
                color="#7B241C", ha="center", zorder=10,
                bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
        ax.text(*(2.60 * w), "反日侧地影区（本影示意）", fontsize=9.5, color="#1F2430",
                ha="center", zorder=10,
                bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
        ax.text(*(3.25 * s_hat), "太阳方向（DE405，§8.1）", fontsize=9.5,
                color="#9A7D0A", ha="center", zorder=10,
                bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))
    if not use_avoid_los:
        ax.text(*(sat_vis + 0.72 * s_hat + np.array([0, 0, 0.12])),
                "太阳回避锥（θ≤G 被拒绝，§4.4）", fontsize=9.5, color="#7E3E05",
                ha="center", zorder=10,
                bbox=dict(facecolor="white", edgecolor="none", alpha=0.8, pad=1.5))

    # 视野
    if zoom_center is None:
        ax.set_xlim3d(-3.5, 3.5)
        ax.set_ylim3d(-3.5, 3.5)
        ax.set_zlim3d(-3.5, 3.5)
    else:
        c0 = np.asarray(zoom_center)
        ax.set_xlim3d(c0[0] - zoom_half, c0[0] + zoom_half)
        ax.set_ylim3d(c0[1] - zoom_half, c0[1] + zoom_half)
        ax.set_zlim3d(c0[2] - zoom_half, c0[2] + zoom_half)
    ax.set_box_aspect((1, 1, 1), zoom=1.35)
    ax.view_init(elev=20, azim=-60)
    ax.set_axis_off()


draw_scene(axG, show_legend=True)
draw_scene(axZ, zoom_center=0.5 * (sat_vis + T_g) + 0.05 * np.array([0, 0, 1.0]),
           zoom_half=0.80)

axG.set_title("全局视角（elev≈20°，azim≈−60°；比例经夸张）", fontsize=12.5,
              color="#1B2631", pad=2)
axZ.set_title("局部放大：可见弧段与视线", fontsize=12.5, color="#1B2631", pad=2)

# 共享图例（中文）
avoid_lbl = ("视线落入太阳回避锥\n（θ≤G，不可见）" if use_avoid_los
             else "太阳回避锥示意\n（θ≤G 的视线被拒绝）")
handles = [
    Line2D([0], [0], color=C_ORBIT, lw=1.6, label="观测星轨道（倾斜圆轨道，示意）"),
    Line2D([0], [0], color=C_VISARC, lw=3.2, label="可见弧段（几何+约束均满足）"),
    Line2D([0], [0], color=C_SHADOW, lw=2.6, label="卫星处于本影的弧段（豁免太阳回避，§4.4）"),
    Line2D([0], [0], color=C_LOS_OK, lw=2.4, label="可见视线（实线）"),
    Line2D([0], [0], color=C_LOS_BLK, lw=2.0, ls=(0, (4, 3)), label="被地球遮挡视线（虚线，§4.2）"),
    Line2D([0], [0], color=C_LOS_AVOID, lw=2.0, ls=(0, (1, 2.4)), label=avoid_lbl),
    Line2D([0], [0], marker="*", color="none", markerfacecolor=C_TARGET,
           markersize=13, label="地面目标点"),
    Line2D([0], [0], color=C_SUN, lw=3.0, label="太阳方向（DE405）"),
    Line2D([0], [0], color="#FFE9A8", lw=1.4, ls=(0, (5, 3)), label="赤道参考环"),
    Line2D([0], [0], color=C_SHADOW, lw=8, alpha=0.45, label="反日侧地影区（本影示意）"),
]
fig.legend(handles=handles, loc="upper center", ncol=5, fontsize=9.0,
           framealpha=0.92, bbox_to_anchor=(0.5, 0.955), borderaxespad=0.2,
           handlelength=2.2, columnspacing=1.4)

fig.suptitle("S1  空间目标可见判断三维示意（含地影）", fontsize=17, weight="bold",
             color="#1B2631", x=0.5, y=0.995)
fig.text(0.008, 0.008,
         "依据：《可见窗口算法说明（2026-12-28）》§1.1（场景总览）、§4.1/§4.2/§4.4（几何与约束）、§8.2（三态地影）；示意画法，不承载新数值口径",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
