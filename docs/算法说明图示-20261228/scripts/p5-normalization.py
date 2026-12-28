# -*- coding: utf-8 -*-
"""
P5 窗口归一化四步与 validate-window 保护外扩（matplotlib 双联时间轴图）。

依据：《可见窗口算法说明（2026-12-28）》——
§5.4：归一化固定顺序 4 步（顺序影响结果，不可调换）：
① 状态型前保护（仅 SUNLIT/SHADOW 且 preGuard>0）：effectiveStart=max(状态进入+preGuard, 窗口起点)；
② 排序并按 allowedGapSec 归并；③ 扣前保护（仅 ANY）/后保护；④ 瞬时段过滤 <30 s 仅非 ANY 生效。
§5.7 算例数值（前保护 300 s、允许断链 0）：SHADOW 窗1 与 ANY 窗5 同终点 16:50:12、
ANY 起点恰晚 300 s；窗2/3/4 起点 +300 s 对应 ANY 窗6/7/8 起点；
SHADOW 窗2/3/4 终点被“出本影”截断（终点仰角 7.36°/18.91°/9.27°）；ANY 窗4 仅 39 s 仍保留。
§5.5：validate-window 保护外扩（起点前移 ⌈preGuard/粗选步长⌉×粗选步长、终点后移同式）→
执行一次完整下传规划 → 闭区间包含判定 s≤请求起点 且 e≥请求终点；
外扩量与保护扣除量正好相抵，窗口明细全部落在所选时段之内。
下图为示意时间轴，外扩/扣减几何按 §5.5 语义构造，时段长度为示意值。
版面（DOC01 修正）：上图“归一化 4 步”说明框与“出本影截断”注记框整体上移至
条块带之上的独立分区（原位与时间轴条块及窗徽相互遮挡）；时间轴在 SHADOW 窗1
起点与 ANY 窗5 起点（+300 s）两处直接印出 16:40:50 / 16:45:50 刻度标注
（小字号＋点线引导，与既有元素不重叠）。

运行：python -X utf8 scripts/p5-normalization.py
输出：docs/算法说明图示-20261228/P5-窗口归一化与保护时段示意.png（dpi=200）
"""
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import Rectangle

BASE = Path(__file__).resolve().parent.parent
OUT = BASE / "P5-窗口归一化与保护时段示意.png"

plt.rcParams["font.family"] = "sans-serif"
plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei"]
plt.rcParams["axes.unicode_minus"] = False

C_ANY, C_SH = "#7FB3D5", "#2E5E8C"
C_BAND, C_ARC, C_COV = "#E8A33D", "#E8A33D", "#1E8449"
WBOX = dict(facecolor="white", edgecolor="none", alpha=0.82, pad=2.0)


def utc_to_min(h, m, s):
    """UTC 时刻 -> 当日分钟数（浮点）。"""
    return h * 60 + m + s / 60.0


# §5.7 傍晚 4 对窗口（起点/终点，分钟；时长为文档标注值）
SHADOW_W = [("窗1", utc_to_min(16, 40, 50), utc_to_min(16, 50, 12), 562),
            ("窗2", utc_to_min(18, 27, 39), utc_to_min(18, 44, 5), 986),
            ("窗3", utc_to_min(20, 20, 55), utc_to_min(20, 32, 38), 703),
            ("窗4", utc_to_min(22, 18, 29), utc_to_min(22, 21, 11), 162)]
ANY_W = [("窗5", utc_to_min(16, 45, 50), utc_to_min(16, 50, 12), 262),
         ("窗6", utc_to_min(18, 32, 39), utc_to_min(18, 44, 42), 723),
         ("窗7", utc_to_min(20, 25, 55), utc_to_min(20, 36, 30), 635),
         ("窗8", utc_to_min(22, 23, 29), utc_to_min(22, 28, 29), 300)]

fig = plt.figure(figsize=(16, 9), dpi=200)
gs = fig.add_gridspec(2, 1, height_ratios=[1.14, 1.0], hspace=0.34,
                      left=0.030, right=0.988, top=0.885, bottom=0.078)
axU = fig.add_subplot(gs[0, 0])
axL = fig.add_subplot(gs[1, 0])

# ================= 上图：ANY 与 SHADOW 的前保护对照（§5.7 数据） =================
H_SH, H_ANY, BH = 1.0, 0.0, 0.34
for name, s, e, dur in SHADOW_W:
    axU.add_patch(Rectangle((s, H_SH), e - s, BH, facecolor=C_SH, edgecolor="none",
                            alpha=0.95, zorder=4))
    if e - s >= 8:                       # 条内白字窗徽
        axU.text((s + e) / 2, H_SH + BH / 2, name, fontsize=9.5, color="white",
                 ha="center", va="center", zorder=6)
    else:                                # 窄条（窗4）：窗徽放条上方
        axU.text((s + e) / 2, H_SH + BH + 0.05, name, fontsize=9.5, color="#1B2631",
                 ha="center", va="bottom", zorder=6)
for name, s, e, dur in ANY_W:
    axU.add_patch(Rectangle((s, H_ANY), e - s, BH, facecolor=C_ANY, edgecolor="none",
                            alpha=0.95, zorder=4))
    if e - s >= 8:
        axU.text((s + e) / 2, H_ANY + BH / 2, name, fontsize=9.5, color="#1B2631",
                 ha="center", va="center", zorder=6)
    else:                                # 窄条（窗5/窗8）：窗徽放条下方
        axU.text((s + e) / 2, H_ANY - 0.05, name, fontsize=9.5, color="#1B2631",
                 ha="center", va="top", zorder=6)

# 前保护 300 s 竖带（SHADOW 起点 -> ANY 起点，恰差 300 s）
for (n1, s1, e1, d1), (n2, s2, e2, d2) in zip(SHADOW_W, ANY_W):
    axU.add_patch(Rectangle((s1, H_ANY), s2 - s1, H_SH + BH - H_ANY,
                            facecolor=C_BAND, alpha=0.30, edgecolor="#B8860B",
                            lw=0.6, ls=(0, (2, 2)), zorder=2))

axU.text(942, 1.60, "SHADOW（要求本影，前保护 300 s）", fontsize=10.5,
         color="#1B2631", ha="left", va="bottom", zorder=6)
axU.text(942, 0.56, "ANY（不限光照）", fontsize=10.5, color="#1B2631",
         ha="left", va="bottom", zorder=6)

# 首个竖带的解释（箭头指向 16:40–16:45 带）
axU.annotate("前保护 300 s（=5 min）：SHADOW 起点 +300 s = ANY 起点\n"
             "SHADOW：①状态型前保护不裁剪起点（本影已稳定>300 s，起点保持站点可见边界≈5°）\n"
             "ANY：③扣前保护（起点=弧起点+300 s，起点仰角远高于 5°）",
             xy=(1003.3, 0.72), xytext=(1080, 1.95), fontsize=9.6,
             color="#7E3E05", ha="left", va="center", zorder=7, linespacing=1.6,
             arrowprops=dict(arrowstyle="->", color="#B8860B", lw=1.4),
             bbox=dict(facecolor="#FDEBD0", edgecolor="#CA6F1E", alpha=0.95,
                       boxstyle="round,pad=0.4"))

# 归一化 4 步（§5.4）——移至上图顶部左侧独立分区，移出时间轴条块所在带
axU.text(894, 3.93,
         "窗口归一化固定顺序 4 步（§5.4，顺序影响结果，不可调换）：\n"
         "① 状态型前保护（仅 SUNLIT/SHADOW 且 preGuard>0）：\n"
         "    effectiveStart = max(状态进入+preGuard, 窗口起点)，ANY 不执行\n"
         "② 排序并按 allowedGapSec 归并（间隔≤允许断链→合并，取 max 终点）\n"
         "③ 扣前保护（仅 ANY 在此扣减）与后保护（终点−postGuard）\n"
         "④ 瞬时段过滤：时长<30 s 丢弃，仅“配置了前保护且光照非 ANY”时生效",
         fontsize=9.2, color="#1B2631", ha="left", va="top", zorder=7,
         linespacing=1.5,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.45"))

# 出本影截断注记——移至上图顶部右侧（原位与窗8 条块及 4 步框相互遮挡）
axU.text(1362, 3.93,
         "SHADOW 窗2/3/4 终点被“出本影”截断\n"
         "（终点仰角 7.36°/18.91°/9.27°，非 5°）；\n"
         r"窗1 $\leftrightarrow$ 窗5 同终点 16:50:12；" + "\n"
         "ANY 窗4 仅 39 s 仍保留（ANY 不执行 30 s 过滤）",
         fontsize=9.0, color="#4A4A4A", ha="right", va="top", zorder=7,
         linespacing=1.5,
         bbox=dict(facecolor="#F4F6F9", edgecolor="#BCC7D6", alpha=0.95,
                   boxstyle="round,pad=0.4"))

# 首对窗口的两端时刻直接印在时间轴上（原仅以“SHADOW 起点 +300 s = ANY 起点”间接表达）：
# SHADOW 窗1 起点 16:40:50 与 ANY 窗5 起点 16:45:50（=起点+300 s），小字号＋点线引导
X_SH1 = SHADOW_W[0][1]            # 16:40:50
X_ANY5 = ANY_W[0][1]              # 16:45:50
axU.plot([X_SH1, X_SH1], [-0.02, -0.28], ls=(0, (2, 2)), color="#8A8A8A",
         lw=0.9, zorder=3)
axU.plot([X_ANY5, X_ANY5], [-0.02, -0.56], ls=(0, (2, 2)), color="#8A8A8A",
         lw=0.9, zorder=3)
axU.text(X_SH1 - 0.8, -0.30, "16:40:50", fontsize=8.6, color="#2E5E8C",
         ha="right", va="top", zorder=7)
axU.text(X_ANY5 + 0.8, -0.58, "16:45:50", fontsize=8.6, color="#1F618D",
         ha="left", va="top", zorder=7)

axU.set_xlim(890, 1368)
axU.set_ylim(-0.90, 4.05)
axU.set_yticks([])
ticks = [utc_to_min(h, 0, 0) for h in range(17, 23)]
axU.set_xticks(ticks)
axU.set_xticklabels([f"{h:02d}:00" for h in range(17, 23)], fontsize=10)
for sp in ("top", "right", "left"):
    axU.spines[sp].set_visible(False)
axU.spines["bottom"].set_color("#999999")
axU.set_title("上图：ANY 与 SHADOW 的前保护对照（§5.7 算例数值，UTC 时间轴）",
              fontsize=13, color="#1B2631", pad=6)

# ================= 下图：validate-window 保护外扩示意（§5.5 语义） =================
A_SEL, B_SEL = 100.0, 180.0        # 所选时段（示意：80 min）
EXT = 5.0                          # 前移 ⌈300 s/30 s⌉×30 s = 300 s = 5 min（postGuard=0 不后移）
LANES = [(2.55, 0.38, "#2FBF71", 0.45, None),
         (1.75, 0.38, "#AEB6BF", 0.60, "外扩时段：起点前移 300 s、终点后移 0（postGuard=0）→ 执行一次完整下传规划"),
         (0.95, 0.38, C_ARC, 0.75, "可见弧（在外扩时段内扫描所得，被扫描窗裁剪于 [起点−300 s, 终点]）"),
         (0.15, 0.38, C_COV, 0.90, "覆盖窗 [s,e]：s=弧起点+preGuard=起点，e=弧终点−postGuard=终点")]
for y, h, c, al, lbl in LANES:
    axL.add_patch(Rectangle((A_SEL - (EXT if y in (1.75, 0.95) else 0), y),
                            (B_SEL - A_SEL) + (EXT if y in (1.75, 0.95) else 0), h,
                            facecolor=c, edgecolor="#555555", lw=1.0, alpha=al,
                            hatch="///" if y == 1.75 else None, zorder=3))
    if lbl is not None:
        axL.text(A_SEL - EXT - 1.5, y + h / 2, lbl, fontsize=9.8, color="#1B2631",
                 ha="right", va="center", zorder=6)
# “所选时段”标签放在条内（避开左上角注记框）
axL.text(140.0, 2.55 + 0.19, "所选时段 [起点, 终点]（用户自选）", fontsize=9.8,
         color="#1B2631", ha="center", va="center", zorder=6)

# 所选起终点虚线引导（顶部不放标签，改由 x 刻度标注）
for xv in (A_SEL, B_SEL):
    axL.plot([xv, xv], [0.02, 2.96], ls=(0, (5, 4)), color="#333333", lw=1.3, zorder=5)

# 外扩 / 扣前保护 标注（前移 5 min 区间）
axL.annotate("", xy=(A_SEL, 2.13), xytext=(A_SEL - EXT, 2.13),
             arrowprops=dict(arrowstyle="<->", color="#B8860B", lw=1.6), zorder=7)
axL.text(A_SEL - EXT / 2, 2.20,
         r"前移 $\lceil 300/30\rceil\times30\,\mathrm{s}=300\,\mathrm{s}$",
         fontsize=10.2, color="#7E3E05", ha="center", va="bottom", zorder=7)
axL.annotate("", xy=(A_SEL, 0.62), xytext=(A_SEL - EXT, 0.62),
             arrowprops=dict(arrowstyle="<->", color="#B8860B", lw=1.6), zorder=7)
axL.text(A_SEL - EXT / 2, 0.66, "扣前保护\n+300 s", fontsize=9.6, color="#7E3E05",
         ha="center", va="bottom", zorder=7)

# 结论框与反例注记（图顶部左右分区，均不压任何条带）
axL.text(112, 3.98,
         "包含判定（闭区间）：s ≤ 所选起点 且 e ≥ 所选终点 → satisfied=true；\n"
         "外扩量与保护扣除量正好相抵——覆盖窗起点不早于所选起点、终点不晚于所选终点，\n"
         "响应中的窗口明细全部落在所选时段之内（§5.5）。",
         fontsize=10.2, color="#1B2631", ha="left", va="top", zorder=7,
         linespacing=1.62,
         bbox=dict(facecolor="#EAF7EF", edgecolor=C_COV, alpha=0.95,
                   boxstyle="round,pad=0.45"))
axL.text(63.5, 3.98,
         "若不外扩：可见弧被时段裁剪 →\n"
         "扣 300 s 后覆盖窗起点=所选起点+300 s，\n"
         "包含判定失真；外扩使可见弧在扣除\n"
         "保护之前保持完整。preGuard/postGuard\n"
         "只影响覆盖窗区间本身，不参与包含判定。",
         fontsize=9.6, color="#7B241C", ha="left", va="top", zorder=7,
         linespacing=1.55,
         bbox=dict(facecolor="#FDF2F0", edgecolor="#D64545", alpha=0.95,
                   boxstyle="round,pad=0.4"))

axL.set_xlim(44, 186)
axL.set_ylim(-0.10, 4.15)
axL.set_yticks([])
axL.set_xticks([A_SEL, B_SEL])
axL.set_xticklabels(["所选起点", "所选终点"], fontsize=10)
for sp in ("top", "right", "left"):
    axL.spines[sp].set_visible(False)
axL.spines["bottom"].set_color("#999999")
axL.set_title("下图：validate-window 保护外扩与闭区间包含判定（§5.5 语义示意）",
              fontsize=13, color="#1B2631", pad=6)

fig.suptitle("P5  窗口归一化四步与 validate-window 保护外扩", fontsize=17,
             weight="bold", color="#1B2631", x=0.5, y=0.96)
fig.text(0.008, 0.008,
         "依据：《可见窗口算法说明（2026-12-28）》§5.4（归一化顺序）、§5.5（validate-window 语义）、§5.7（算例数值）",
         fontsize=9, color="#5A5A5A", ha="left", va="bottom")

fig.savefig(OUT, dpi=200, facecolor="white")
plt.close(fig)
print("saved:", OUT)
