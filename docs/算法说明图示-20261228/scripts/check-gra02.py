# -*- coding: utf-8 -*-
"""GRA02 交付校验：逐图检查 .vsdx 与 .png 的真实性与内容要素。

检查项：
1. .vsdx 存在且为 ZIP 魔数；visio/pages/page1.xml 可解析；
2. 字体求值：页面 XML 中不得出现 #VALUE!（字体公式失败回退），且存在 V='Microsoft YaHei'；
3. .png 存在、PNG 魔数 \\x89PNG\\r\\n\\x1a\\n、struct 解析 IHDR 宽高、宽度 >= 1600px；
4. 逐图与《docs/可见窗口算法说明-20261228.md》/《00-图示方案.md》§4 要素核对：关键文本逐一命中；
5. 形状计数输出（供人工核对节点数/分支数）。
运行：python -I -X utf8 check-gra02.py
退出码：全部通过 0；任一失败 1。
"""
import re
import struct
import sys
import zipfile
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent

CHARTS = [
    ('F1-可见性判定主流程', [
        'F1 可见性判定主流程', '起始：时刻 t', '观测星位置 p、速度 v，目标位置 q（§4.1）',
        '闸门：视线长度为零', '或被地球遮挡？', 'EARTH_BLOCK',
        '① 距离：最近 ≤ d ≤ 最远？', '闭区间；最远 0 不限', 'DISTANCE',
        '② 太阳回避：G>0 且观测星非本影', '且 θ ≤ G ？', 'SUN_AVOIDANCE',
        'θ>G 严格：θ=G 拒绝；G=0 关闭回避', '豁免主体是观测星（保护相机）不是目标',
        '③ 俯仰：下限 ≤ E ≤ 上限？', 'ELEVATION_WINDOW',
        '③ 方位（后方位）：', '0 < ((λ−min) mod 360)', '≤ ((max−min) mod 360) ？', 'AZIMUTH_WINDOW',
        '左开右闭，floorMod360 恒非负', '支持跨 0° 环绕', '330→30 判 (330,360]∪(0,30]',
        '④ 速度有效且 ω < L ？', '严格小于，ω=L 拒绝', 'RATE_LIMIT',
        'ω = ‖r×v‖ / ‖r‖²', '空间窗口链/单时刻验证链在姿态窗后拒、', '弹道标准链在距离后即拒（§1.2）',
        '可见', '输出（§4.8）：d、α=E+90°、λ、E、θ、ω、visible、', 'firstFailedCondition（按 §1.2 顺序归因）',
        '兼容分支（§1.2 末）：对地“天底全锥角”', '不判姿态窗口与视线角速度',
        '仅单一全锥角入口遮挡用 R=6371008.8 m', '球体最近点判据（§4.2 末）',
        '链差异注记（§1.2）：三条实现链', '布尔结果为同一合取，可见与否一致',
        '判别式<0 → 可见（不再查端点）；', '再看根 ∈ (1e-10, 1−1e-10) → 遮挡；',
        '空间口径：相切=遮挡、有端点检查；', '弹道口径：相切=可见、根容差 1e-9、', '无端点检查（两口径归属相反）',
        'WGS84', '是', '否',
    ]),
    ('F2-下传规划与窗口归一化', [
        '输入（§5.1/§5.3）：', '站址经度/纬度/高程 → ECEF；卫星 TEME → GMST 旋转 → ECEF',
        '粗选缺省 60 s、精选 1 s、最小关注事件缺省 30 s',
        '谓词① 站点仰角（§5.1）：E=atan2(up, √(east²+north²))',
        '最低 ≤ E ≤ 最高（闭区间，最高 ≤0 不限上限；缺省 10°/90°）',
        '“最小观测角”半角换算：保存 10° → 按 ≥5° 判定（≤0 原值）',
        '谓词② 光照要求（§5.2）：ANY 不限 / SUNLIT 光照 / SHADOW 本影',
        'SHADOW 用圆柱影二态模型（§8.3，无半影状态）', '下传主线不带载荷约束，只用“仰角 + 光照”',
        '扫描出窗（§5.3，共用 §6.1 机制，布尔可见性）：', '粗选 60 s → 精选 1 s → 同态合并',
        '窗口终点 = 末个可见采样点（布尔扫描语义）',
        '窗口归一化固定顺序 4 步（§5.4）：顺序影响结果，不可调换',
        '① 状态型前保护：仅 SUNLIT/SHADOW 且 preGuard > 0',
        'effectiveStart = max(状态进入 + preGuard, 窗口起点)',
        '② 排序并按允许断链归并：按起点排序', '相邻窗口间隔 ≤ allowedGapSec 即合并为一条（取 max 终点）',
        '③ 扣前保护与后保护：', '④ 瞬时段过滤：时长 < 30 s 的窗口丢弃',
        '仅“配置了前保护且光照要求非 ANY”时生效（ANY 不执行）',
        '输出：覆盖窗口', 'preGuard 300 s / postGuard 0 s / allowedGapSec 0 s',
        '多链路覆盖归并（§5.6）：全部链路窗口压平，按（起点,终点）排序',
        'next.start ≤ current.end（含相等，首尾相接）→ 并入并取 max 终点',
        '间隔哪怕 1 毫秒也保留为两条', '每段记录去重后的贡献链路',
        '输出：任务覆盖窗口（含各段贡献链路）',
        '侧支 validate-window（§5.5）：自选时段校验', '保护外扩：起点前移 ⌈preGuard/粗选步长⌉×粗选步长',
        '终点后移 ⌈postGuard/粗选步长⌉×粗选步长', '向上取整对齐粗选网格；粗选步长非法按 1 s 计',
        '用外扩时段执行一次完整的下传规划（同主链）',
        '闭区间包含判定：存在覆盖窗 [s,e]', '使 s ≤ 请求起点 且 e ≥ 请求终点 → satisfied=true',
        '不把含断链的总包络当作连续覆盖',
        '语义要点：外扩量与保护扣除量正好相抵',
        '覆盖窗起点=可见弧起点+preGuard、终点=可见弧终点−postGuard',
        '响应中的窗口明细全部落在所选时段之内',
    ]),
    ('F3-窗口搜索与best选取', [
        'A. 窗口扫描机制（§6.1）：粗选 / 状态变化精选 / 探针 / 收尾',
        '粗选：整数纳秒网格，粗选步长缺省 60 s', '起点算初始状态（§6.1）',
        '状态签名：目标观测 = 不可见 / 可见+（观测星光照, 目标光照）；', '下传 = 布尔可见性（§5.3）',
        '相邻粗选点', '状态不同？',
        '状态变化区间精选', '按精选步长（缺省 1 s）逐点重扫', '切换时刻 = 首个新状态采样点',
        '前一状态区间以该点为终点',
        '端点相同也探内部', '先试区间中点、再递归左右子区间中点', '共 2^depth−1 个探针',
        '任一探针异态 → 整个粗选区间逐秒精选',
        '自适应探针深度（§6.1 公式）：', '粗选步长逐次折半至 ≤ 最小关注事件，折半次数即深度',
        '深度 > 16 抛“最小关注事件时长过小，扫描采样预算超限”',
        '例：60/10 → 深度 3（探针 30/15/7.5 s 共 7 个）；30/30 → 深度 0',
        '最小关注事件不是窗口过滤阈值：', '只决定探针深度；下传缺省 30 s、', '目标观测 10 s（§5.3）；', '扫描输出不按时长过滤',
        '收尾（§6.1）：末尾补 [最后起点, 时段终点]', '不可见区间不输出；同态首尾相接就地合并',
        '终点语义·状态签名扫描（目标观测）', '窗口终点 = 首个异状态采样点', '或时段终点',
        '终点语义·布尔扫描（下传）', '可见区间终点 < 时段终点 → 窗口终点 = 区间终点 − 精选步长',
        '（末个可见精选采样点）；否则 = 区间终点', '终点 ≤ 起点 → 窗口丢弃',
        '边界注记（§6.1 末）：窗口边界落在 1 s 精选栅格上，无插值、无求根',
        '完全落在探针点之间、持续 ≤ 探针间隔（60 s 粗选时最深 7.5 s）',
        '的短窗可能漏检——固有探测边界，非过滤行为',
        'B. 空间搜索：候选偏移与 best 选取（§6.3）',
        '候选循环：offset_i = startOffset + step·i，次数 ∈ [1, 361]',
        '第 i 候选调用平移后 [start+δ_i, end+δ_i] 的空间规划——轨道不动',
        '每候选逐（卫星×载荷×目标）状态签名扫描', '每组累计 visibleDurationSec（秒+纳秒精确累加）',
        '不同卫星/载荷/目标时间重叠不做并集',
        '新候选累计 > 当前 best ？', '严格更大才替换',
        '替换该组 best', '并列保留先算的候选', '两类载荷可各取不同最优偏移', '保留先算的 best',
        '输出：各组 best（含 finalVisibleWindow 外包范围，可跨不可见空档）',
        '单星归一→组合交集→累计验收（§6.2）：', '（0 保护、0 断链）；',
        '交集片段累计 ≥ minDurationSec 整组通过；', '中间的真实空档不会伪装成连续',
        '光照组合约束五种预置模式', 'ANY / TARGET_SUNLIT / OBSERVER_SHADOW_',
        'TARGET_SUNLIT / BOTH_SHADOW / CUSTOM', '为任务级过滤；独立搜索固定按 ANY 计算',
        '是', '否',
    ]),
    ('F4-弹道目标窗口与发射偏移搜索', [
        '轨迹文件解析（§7.1）：', '.xlsx/.xls/.xlsm 首表转 CSV 或 CSV；跳过空行与表头行',
        '格式识别：分列 UTC 20 列（前三列整数、年 1900～2200）',
        '首条有效记录 = 参考历元（不叠加时区偏移）',
        '斜杠 UTC 18 列：历元取第 2 列，叠加 utcOffsetSec（HTTP 恒 0）',
        '无有效点抛错；点按 t_sec 排序',
        '采样（§6.4）：步长 = 请求值（有限正数，下限 0.001，无上限）',
        '或 max(0.001, min(1.0, 文件最小行间隔))，缺省 1.0 s',
        '轨迹点之间按该步长线性插值（末端补到轨迹终点）',
        '发射偏移语义（§7.2）：候选发射时刻 = 基准发射时刻 + δ_i',
        '地固轨迹不变；绝对时刻 = 发射 J2000 秒 + 相对秒（随偏移变化）',
        '按该绝对时刻 rotZ(+GAST) → 逆章动 → 逆岁差 旋转到惯性系', '卫星位置按新绝对时刻外推',
        '载荷口径？（§7.3）',
        '标准载荷', '走第 4 章同一套判定：', '太阳方向 DE405（J2000 秒→UTC Instant 单向转换）',
        '观测星本影豁免；WGS84 椭球弹道口径', '无滞回容差',
        '圆锥/环形锥（中文类型 / 简单全锥角入口）', 'θ 自天底量起：inner−tol ≤ θ ≤ outer+tol',
        '进入容差 1e-9°、退出滞回 1e-6°', '太阳：视线—太阳夹角 < G−1e-9° → 不可见（等号放行）',
        '不做本影豁免；仅限最大探测距离，无最近距离约束',
        '单一全锥角入口遮挡：R=6371008.8 m 球体最近点判据（§4.2 末）',
        '阶段过滤状态机（§7.4）：同一遍采样并列多跑一套',
        '共享边界：锚点阶段（助推/滑翔/再入）含两端，过渡段开区间',
        '恰等再入开始归再入段；发射前（< −1e-9 s）不属于任何阶段',
        '海拔门槛：椭球高 + 1e-8 ≥ 最低海拔（恰等门槛满足）',
        '稳定弧段过滤（§6.4）：点数 ≥ 2 且 时长+1e-9 ≥ 0.001 s 才保留',
        '弧段终点 = 末个可见采样点（真实结束在其后一个采样步长以内）', '不跨卫星、跨载荷合并',
        '候选循环（§6.5）：offset_i = startOffset + step·i', '缺省 startOffset=−500、step=10、次数 101',
        '§7.5 算例 361 个候选：−500 ～ +3100 s；单目标逐偏移顺序执行',
        '两层 best（§6.5）：域层 = 全体累计可观测时长最大',
        '严格更大才替换、并列保留首个；逐弧段相加、重叠不相减',
        'HTTP 层按载荷类型分组再各自选优（并列保留首偏移）',
        '算例锚点（§7.5）：对地最优 +2610 s（发射 08:40:30 UTC）',
        '累计 1328.9 s = 289.0 + 430.0 + 436.0 + 173.9',
        '相邻 +2600 / +2620 s = 1314.9 / 1316.9 s 均更小',
        '默认对空 0 个偏移有窗（俯仰普查全部被拒）',
    ]),
    ('F5-光照三态判定与豁免衔接', [
        '输入（§8.2）：观测星位置 r 与太阳方向 s（单位向量）', '同一时刻、同一惯性系（同刻同帧）',
        '太阳方向唯一来源 DE405（§8.1）：按 UTC 整秒缓存',
        '数据目录或 .405 文件缺失直接报错——无解析降级', '（解析式近似不参与生产计算）',
        '中间量（§8.2）：n = −r/‖r‖（背向地心单位向量）',
        'α = arccos(clamp(s·n))；β = arcsin(min(1, Re/‖r‖))，Re = 6378137 m',
        'γ = 16′ = 0.26666…°（太阳视半径）',
        '两路帧（§8.1）：', '空间口径转 TEME（与轨道状态一致）；', '弹道（地面目标观测）转 EME2000；',
        'TEME 与 EME2000 表达相差约 0.36°', '（纯帧旋转，岁差量级）',
        'β > γ ？',
        '近地族（β > γ）', 'α < β−γ → UMBRA', 'β−γ ≤ α ≤ β+γ → PENUMBRA', 'α > β+γ → SUNLIT',
        '两端等号归半影',
        '深空族（β ≤ γ）', '无 UMBRA；γ−β ≤ α ≤ β+γ → PENUMBRA',
        'α < γ−β → 环食区（输出 SUNLIT，回避照常执行）',
        'β=γ>0 归入 β≤γ 分支（半影 0 ≤ α ≤ 2β）', '三态完备、互斥，覆盖 α 全域',
        '观测星状态 = UMBRA ？',
        '豁免太阳回避（§4.4 / §8.2）', '仅本影（UMBRA）豁免', '豁免主体是观测星（保护相机），不是目标',
        '照常执行太阳回避', 'PENUMBRA / SUNLIT（含环食区）不豁免', '半影按保守原则照常执行',
        '三态输出：UMBRA / PENUMBRA / SUNLIT（环食区记 SUNLIT）',
        '用于可见性判定豁免、状态签名与光照组合约束（§8.4）',
        '下传域：圆柱影二态模型（§8.3）', '沿卫星位置太阳正向射线与 WGS84 椭球求交：',
        '任一根 ≥ 0 → UMBRA，否则 SUNLIT', '无半影状态；SHADOW → 本影，半影不并入',
        '与载荷判定域三态模型是两套独立口径，互不混用', '是', '否',
    ]),
]

PNG_MAGIC = b'\x89PNG\r\n\x1a\n'


def read_vsdx_text(path: Path):
    """返回 (形状数, 全部文本拼接, 页面XML)。文本已去标签、反转义。"""
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        page_names = sorted(n for n in names if re.match(r'visio/pages/page\d+\.xml$', n))
        if not page_names:
            raise RuntimeError('vsdx 内无页面 XML')
        xml = z.read(page_names[0]).decode('utf-8')
    shape_count = len(re.findall(r'<Shape [^>]*ID=', xml))
    texts = re.findall(r'<Text>(.*?)</Text>', xml, re.S)
    joined = []
    for t in texts:
        t = re.sub(r'<[^>]+>', '', t)
        t = t.replace('&lt;', '<').replace('&gt;', '>').replace('&amp;', '&')
        t = t.replace('&quot;', '"').replace('&apos;', "'")
        t = re.sub(r'[\x00-\x1f]+', ' ', t)
        joined.append(t)
    return shape_count, '\n'.join(joined), xml


def check_chart(name, keywords):
    ok = True
    vsdx = BASE / (name + '.vsdx')
    png = BASE / (name + '.png')

    # vsdx
    if not vsdx.is_file():
        print(f'[FAIL] {name}.vsdx 不存在')
        return False
    with open(vsdx, 'rb') as f:
        if f.read(2) != b'PK':
            print(f'[FAIL] {name}.vsdx 非 ZIP 头')
            ok = False
    try:
        shape_count, text, xml = read_vsdx_text(vsdx)
    except Exception as e:
        print(f'[FAIL] {name}.vsdx 解析失败: {e}')
        return False
    print(f'[OK]   {name}.vsdx 存在，页面形状 {shape_count} 个，文本 {len(text)} 字符')

    # 字体求值检查：不得有 #VALUE!（字体公式失败），须有 YaHei 求值结果
    n_value_err = xml.count('#VALUE!')
    n_yahei = len(re.findall(r"V='Microsoft YaHei'", xml))
    if n_value_err:
        print(f'[FAIL] {name}.vsdx 存在 {n_value_err} 处 #VALUE! 求值错误（字体设置失败）')
        ok = False
    else:
        print(f'[OK]   {name}.vsdx 字体求值无 #VALUE!')
    if n_yahei == 0:
        print(f'[FAIL] {name}.vsdx 无 V=\'Microsoft YaHei\' 字体求值结果（回退宋体？）')
        ok = False
    else:
        print(f'[OK]   {name}.vsdx 字体 Microsoft YaHei 求值结果 {n_yahei} 处')

    # png
    if not png.is_file():
        print(f'[FAIL] {name}.png 不存在')
        return False
    data = png.read_bytes()
    if data[:8] != PNG_MAGIC:
        print(f'[FAIL] {name}.png 魔数错误: {data[:8]!r}')
        ok = False
    else:
        print(f'[OK]   {name}.png 魔数 \\x89PNG\\r\\n\\x1a\\n')
    w, h = struct.unpack('>II', data[16:24])
    if w < 1600:
        print(f'[FAIL] {name}.png 宽 {w}px < 1600px')
        ok = False
    else:
        print(f'[OK]   {name}.png 尺寸 {w}×{h}px（宽 ≥ 1600）')

    # DOC06 反向校验：页面文字不得再出现图内出处行（用户 2026-12-29 反馈②）
    for neg in ('GRA02 Visio 绘制', '依据：《'):
        if neg in text:
            print(f'[FAIL] {name} 页面文字仍含出处行片段“{neg}”（应已从源头删除）')
            ok = False
        else:
            print(f'[OK]   {name} 无图内出处行（{neg}）')

    # 关键要素
    missing = [k for k in keywords if k not in text]
    if missing:
        ok = False
        print(f'[FAIL] {name} 缺少 {len(missing)} 个关键要素:')
        for k in missing:
            print(f'       - {k}')
    else:
        print(f'[OK]   {name} 关键要素 {len(keywords)}/{len(keywords)} 全部命中')
    return ok


def main():
    all_ok = True
    print(f'基准目录: {BASE}')
    for name, kws in CHARTS:
        all_ok = check_chart(name, kws) and all_ok
    print('==== 总结 ====')
    print('全部通过' if all_ok else '存在失败项')
    return 0 if all_ok else 1


if __name__ == '__main__':
    sys.exit(main())
