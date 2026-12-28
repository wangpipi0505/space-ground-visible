# DOC02 重打包映射方案（老包勘察、文档映射与 Word 格式标准）

事项：DOC02 老包清单勘察、文档映射与 Word 格式标准分析（产出方案）。
日期：2026-12-29。分支：`codex/vue2-js-node14`。
老包（只读样例，绝对不得改动）：`output/deliverables/20261202-141047/`。
本方案全部结论来自本次实测命令，命令与结果在文中逐条给出；未运行的一律标注"未运行"。

---

## 1. 老包清单勘察（①）

### 1.1 顶层三件式布局

`output/deliverables/20261202-141047/` 实测四个条目：

| 条目 | 类型 | 大小 | 说明 |
| --- | --- | --- | --- |
| `space-ground-visible-vue2-source-dist/` | 目录 | 10249 文件 / 226,485,057 B (216.0 MB) | 源码交付文件夹（内嵌一份 `dist.zip`） |
| `dist.zip` | zip | 1,021,471 B | 前端生产静态页独立压缩包（8 条目，`dist/` 为根） |
| `space-ground-visible.zip` | zip | 132,210,698 B | 整包 zip（10243 条目，根为 `backend/ frontend/ docs/ 源码包说明.md dist.zip`） |
| `SHA256SUMS.txt` | 文本 | 183 B, 2 行 | sha256 清单（LF 行尾） |

内容文件夹顶层实测（`os.listdir`）：

```
space-ground-visible-vue2-source-dist/
├── backend/          2293 文件 / 132.44 MB（src, pom.xml, maven-repository/, maven-settings.xml, orekit-data/, db/, .idea/, 代码说明.md）
├── frontend/         7942 文件 /  81.74 MB（src, dist/, public/, scripts/, node_modules/, package.json, pnpm-lock.yaml, vite.config.js, .node-version/.nvmrc/.npmrc, 代码说明.md）
├── docs/             12 文件 /   0.83 MB（8 个 .md + openapi/openapi.json + openapi/examples/ 3 个 json）
├── dist.zip          1,021,471 B（与独立 dist.zip 字节一致）
└── 源码包说明.md      14,047 B
```

三处结构性实测结论：

1. **`dist.zip` ≡ `frontend/dist/`**：8/8 条目 SHA-256 逐字节一致（python zipfile 读取 + hashlib 比对，`一致 8, 不一致 0`）。
2. **内容文件夹内嵌的 `dist.zip`** 与时间戳目录顶层的独立 `dist.zip` 相同（同为 1,021,471 B；包内根目录与顶层并列提供相同前端静态包，见 `源码包说明.md` 首段与 `verification/T30/vue2-delivery-20261202/验证报告.md:12`）。
3. **`space-ground-visible.zip` 与磁盘文件夹的差异恰好为 `backend/.idea/` 全部 6 个文件**：磁盘 10249 文件，zip 10243 条目，集合差仅 `backend/.idea/.gitignore|compiler.xml|encodings.xml|jarRepositories.xml|misc.xml|workspace.xml`（python 集合差分，`仅zip有=0`）。即打 zip 时排除 `.idea`。

### 1.2 清单落盘与规模

- 清单文件：`docs/audit-20261228/DOC02-老包清单.txt`（本次生成，UTF-8，`相对路径\t字节数`，含统计头）。
- 规模：**10249 文件 / 1877 目录（含根）/ 226,485,057 字节 (216.0 MB)**。
- 扩展名分布（Top）：`.js` 4403、`.ts` 1353、`.map` 882、`.sha1` 675、`.repositories` 440、`.pom` 440、`.txt` 343、`.jar` 235、`.json` 212、`.md` 205、`.css` 196、无扩展名 171、`.vue` 141、`.java` 131、其余零星。
- **老包内 .docx 数量 = 0**（扩展名统计中无 `.docx`/`.doc`/`.pdf`）——老包没有任何 Word 文档，也没有算法说明类文档（详见第 2 节）。

### 1.3 打包脚本查证（有无入库脚本）

结论：**仓库无老包对应的入库打包脚本**。依据（本次 grep 实测）：

- `git ls-files | grep -iE "pack|deliver|打包"` 仅命中 `deploy/package.ps1`、两个 superpowers 计划 md、`frontend/package.json` 等无关或运行包文件。
- `scripts/` 目录实际内容为：`freeze_baselines.py, ledger.py, normalize_sources.py, run_baseline.py, run_space_baseline.py, run_space_regression.py, test_ledger.py, verify_ballistic_tool.ps1, verify_baseline_probe.py, verify_orbit_tool.ps1`——全是基线/台账/验证工具，无交付包打包脚本。
- `grep -rln "20261202" scripts/ docs/`（.py/.md/.sh/.ps1/.js）命中 `docs/待办事项台账.md`、`docs/接口文档.md`、`docs/目标阶段注记后端实施方案.md`、`docs/算法说明图示-20261228/`，均只作记录引用，无脚本。
- `deploy/package.ps1` 读后确认：它是**运行部署包**脚本（backend JAR + frontend dist + orekit-data + config + manifest.json），与源码交付三件式打包无关。
- 老包的打包过程只存在于记录中：`docs/待办事项台账.md:279,283`（T30 两条交付记录）与 `verification/T30/vue2-delivery-20261202/验证报告.md`（含两个 zip 的字节/SHA、包内 `dist.zip` 与独立 `dist.zip` 字节一致、`SHA256SUMS.txt` LF 行尾等核验记录）。

### 1.4 老包 SHA256SUMS 的已知缺陷（新包必须修正）

实测 `SHA256SUMS.txt`（183 B）两行：

```
17000c75093190fabf00c3d7f2052519732de62e49dc2cdb3cfb2a139e61fc0b  dist.zip
0376a6af3e42257c8b86677a39461642a744c5878a652447d25abcbe13d38737  space-ground-visible-vue2-source-dist.zip
```

缺陷：第 2 行引用的 `space-ground-visible-vue2-source-dist.zip` **在目录中不存在**（该 zip 被解压成了同名文件夹）；而实际存在的 `space-ground-visible.zip`（132,210,698 B）反而**无 sums 行覆盖**。在现目录执行 `sha256sum -c` 会报一个文件缺失。GRA05 交付清单（`docs/算法说明图示-20261228/交付清单.md` 第 1 节表格）已如实记录同一问题。新包决策见第 4 节。

### 1.5 老包业务基线

`源码包说明.md` 首段（实测读取）：本次交付更新日期 2026-12-02，业务源码来自 `codex/vue2-js-node14` 的 `87a5452`；沿用 2026-11-23 源码包的平铺目录。时间线互证：`git log -1 -- docs/接口文档.md` = `87a5452 2026-12-02 11:21:01`，包文件时间戳 2026-12-02 14:22——文档改动早于打包约 3 小时，故包内文档与仓库现行版一致（见第 2 节哈希证据）。

---

## 2. 老包文档盘点与更新映射（②）

### 2.1 文档类文件总量与分类

对全部 10249 文件按扩展名 `.md/.docx/.doc/.txt/.markdown/.pdf` 过滤（python os.walk 实测），共 **550 个**，分三类：

| 类别 | 数量 | 构成 | 处理口径 |
| --- | --- | --- | --- |
| 项目文档 | 11 | 11 个 `.md`（backend 1 + docs 8 + frontend 1 + 包根 1） | 参与逐个映射（2.3 节） |
| orekit-data 数据 | 333 | 332 `.txt`（MSAFE F10.7/空间天气等数值数据）+ 1 `.md`（数据集自带说明） | 数据文件随包原样复制，不映射 |
| node_modules 第三方 | 206 | 193 `.md` + 2 `.markdown` + 11 `.txt`（依赖包自带 README/LICENSE 等） | 第三方随包原样复制，不映射 |

**老包 `.docx`/`.doc`/`.pdf` 数量 = 0**；老包不存在任何算法说明类文档——算法说明在新包中是**新增**而非替换（2.3 映射表第 12 行）。

### 2.2 映射规则（按本事项要求）

- 同路径/同名存在于仓库 → 取**仓库现行版**；
- 仓库无对应 → 登记"无更新来源，保留老版"；
- 老版有而仓库已无 → 登记"已退役，从新包移除"并说明。

### 2.3 项目文档映射表（老包路径 → 新包来源）

逐个 SHA-256 比对（python hashlib，本次实测）结果：**11/11 与仓库现行版逐字节一致**。

| # | 老包内路径 | 仓库现行版 | 比对结果 | 新包来源 |
| --- | --- | --- | --- | --- |
| 1 | `源码包说明.md` | `源码包说明.md`（仓库根，未入库、未被 .gitignore 忽略，磁盘存在） | 一致 | 仓库现行版；**重打包时须更新首段版本行**（见 2.4） |
| 2 | `backend/代码说明.md` | `backend/代码说明.md`（git 跟踪，最后提交 627ac5b [T30]） | 一致 | 仓库现行版 |
| 3 | `frontend/代码说明.md` | `frontend/代码说明.md`（git 跟踪，最后提交 bf66b7b [T30]） | 一致 | 仓库现行版 |
| 4 | `docs/ORBIT_VISIBILITY_API.md` | 同路径（git 跟踪，最后提交 87a5452 [T30]） | 一致 | 仓库现行版 |
| 5 | `docs/TARGET_TRAJECTORY_FIT_API.md` | 同路径（git 跟踪，2ade800 [T30]） | 一致 | 仓库现行版 |
| 6 | `docs/接口文档.md` | 同路径（git 跟踪，87a5452 [T30]） | 一致 | 仓库现行版 |
| 7 | `docs/接口使用说明.md` | 同路径（git 跟踪，87a5452 [T30]） | 一致 | 仓库现行版 |
| 8 | `docs/前端载荷配置说明.md` | 同路径（git 跟踪，868d5ef [T30]） | 一致 | 仓库现行版 |
| 9 | `docs/弹道增量代码集成说明.md` | 同路径（git 跟踪，627ac5b [T30]） | 一致 | 仓库现行版 |
| 10 | `docs/空间与弹道代码集成说明.md` | 同路径（git 跟踪，bf66b7b [T30]） | 一致 | 仓库现行版 |
| 11 | `docs/载荷时间与文件口径.md` | 同路径（git 跟踪，868d5ef [T30]） | 一致 | 仓库现行版 |
| 12 | （老包无算法说明）| `docs/可见窗口算法说明-20261228.docx`（4,238,742 B，DOC03 产出）+ 同名 `.md`（64,068 B，9 章 11 图）+ `docs/算法说明图示-20261228/`（5 组 .vsdx+.png 流程图、6 张公式/三维 .png、scripts/、review/） | 新增 | **新包 `docs/` 内新增**：算法说明 docx + md + 图示目录整体纳入 |
| 13 | `docs/openapi/openapi.json` + `examples/space-window-compat-{request,response,error}.json`（3 文件，共 4 个 json） | `docs/openapi/openapi.json` 一致；仓库 `docs/openapi/examples/` 另有 `phase-notes-{request,response,error}.json` 3 个新文件（老包无） | json 为接口支撑文件，一并纳入：仓库现行版（examples 为仓库超集） | 仓库现行版整体目录 |
| 14 | （无） | 无 | — | **退役项：无**。老包 11 个项目文档在仓库全部存在，没有"已退役，从新包移除"的文件 |

### 2.4 两个需要决策跟进的点（写入方案供后续事项执行）

1. **`源码包说明.md` 版本行会失真**：该文件与老包逐字节一致，但其首段声明"本次交付更新日期为 2026-12-02，业务源码来自 `87a5452`"。重打包时的业务基线将晚于该提交，此文件首段与"一、从哪里开始阅读"后的交付描述必须按当时实际基线更新（同时新增算法说明文档的阅读入口一段，因新包 docs/ 多出算法说明三件）。本方案将其映射为"仓库现行版 + 打包时更新版本段"，具体改写由打包事项执行。
2. **`docs/` 新增内容的阅读入口**：`源码包说明.md` 现无算法说明条目，打包事项需在"从哪里开始阅读"目录树中补 `docs/可见窗口算法说明-20261228.docx/.md` 与 `docs/算法说明图示-20261228/` 一行，保持文档自洽。

---

## 3. 老 docx 格式标准清单（③，DOC03 验收基准）

对象：`docs/空间目标与地面目标可见窗口计算逻辑.docx`（302,396 B）。
方法：python `zipfile` 解包，正则解析 `word/document.xml`、`word/styles.xml`、`word/settings.xml`、`word/_rels/document.xml.rels`（本次全部实测）。

### 3.1 页面设置（sectPr，全文单节 1 个）

| 项 | 值（twips） | 换算 |
| --- | --- | --- |
| 页面 `w:pgSz` | `w:w="11906" w:h="16838"` | A4 纵向 |
| 边距 `w:pgMar` | top=1440, bottom=1440 | 上下各 2.54 cm |
| | left=1474, right=1474 | 左右各 2.60 cm |
| | header=850, footer=992, gutter=0 | 页眉 1.50 cm、页脚 1.75 cm |

### 3.2 样式体系（styles.xml：数字 styleId + 中文名；关键样式定义实测如下）

| styleId | 名称 | 定义要点 |
| --- | --- | --- |
| 1 | Normal | 宋体（ascii/hAnsi/eastAsia/cs）12pt（sz 24），行距 1.5 倍（line 360 auto），首行缩进 2 字符（firstLineChars 200），两端对齐，黑色 |
| 31 | Title | 基于 Normal；黑体 18pt 加粗，居中，段后 360，行距 288；字符间距 kern 28 |
| 3 | heading 1（大纲级别 0）| 基于 Normal；黑体 16pt 加粗，左对齐，段前 360 段后 200，行距 276；keepNext/keepLines |
| 4 | heading 2（大纲级别 1）| 黑体 14pt 加粗，左对齐，段前 240 段后 120，行距 276；keepNext/keepLines |
| 5–11 | heading 3–9（大纲级别 2–8）| 已定义，正文未使用 |
| 164 | **题注文本**（题注专用，非内置 caption 15）| 基于 Normal；黑体 10.5pt（sz 21），居中，keepLines，段前 60 段后 100，单倍行距，取消首行缩进 |
| 165 | 图片对象（图片容器段）| 宋体 12pt，居中，keepNext，段前 160 段后 60，单倍行距 |
| 166 | 代码块 | 宋体 9.5pt，灰底 `F2F4F7`，左对齐，缩进 left 102/right 57——**本 docx 已定义未使用**（pStyle 计数 0） |
| 167 | 表格文字 | 宋体 10.5pt，居中，单倍行距，取消首行缩进，段前段后 0 |
| 168 | 公式块 | Cambria Math（eastAsia 宋体）12pt，居中，段前 80 段后 80，单倍行距 |
| 33 | Table Grid（表格样式）| 基于 Normal Table；四边 + insideH/insideV 全部 `single` 边框 sz=4 |
| 15 | caption（内置英文题注样式）| 已定义未使用（题注一律走 164） |

docDefaults：主题字体（minorHAnsi/minorEastAsia/minorBidi），无段落默认值。settings.xml：`compatibilityMode=14`（Word 2010 兼容模式）、`useFELayout`（中文版式）。

### 3.3 正文实际使用统计（document.xml pStyle/元素计数实测）

| 元素 | 实测数 | 说明 |
| --- | --- | --- |
| Title 段 | 1 | 文档主标题 1 个 |
| heading 1 | 9 | 共 9 章（与算法说明 md 的 9 章结构相仿） |
| heading 2 | 30 | 二级标题 30 个；无 H3 及更深标题 |
| 表格文字段 (167) | 746 | 表格内单元格段落一律此样式 |
| 公式块段 (168) | 47 | 公式段落容器 |
| 题注段 (164) | **32** | 题注一律此样式 |
| 图片对象段 (165) | 6 | 6 个 Visio OLE 的容器段 |
| `<w:tbl>` 表格 | **26** | 全部 `tblStyle=33`（Table Grid），无嵌套表 |
| `<w:object>` OLE | **6** | `w:object` + `v:shape` + `v:imagedata` 结构（无 `w:drawing`） |
| `<w:drawing>` | 0 | 除 OLE 预览外无其他图片 |
| OMML `m:oMath` | **247** | 其中 `m:oMathPara` 显示式 56（分布于 47 个公式块段），独立行内 191 |

### 3.4 题注体系

- 32 条题注 = **图类 6 + 表类 26**，与 6 个 OLE 图、26 个表格严格 1:1 对应（题注紧跟对象之后，段落样例："图 1　可见窗口计算算法总体流程"、"表 1　单时刻可见判定的地球遮挡闸门与五条件"）。
- 编号为**手工静态文本**（"图 N　标题"/"表 N　标题"，全角空格分隔），**无 SEQ 域**（`SEQ (\w+)` 正则命中 0）。
- 图题注全列表（6 条，均为流程图）：图 1 可见窗口计算算法总体流程 / 图 2 标准载荷单时刻可见判定流程 / 图 3 标准对空载荷观测流程 / 图 4 标准对地载荷观测流程 / 图 5 地面目标阶段约束窗口流程 / 图 6 地面站下传窗口算法流程。

### 3.5 OLE 对象（Visio 链）

- `word/embeddings/oleObject1..6.bin` 共 6 个；6 个 `<o:OLEObject>` 的 `ProgID` **全部为 `Visio.Drawing.15`**。
- 关系映射：`rId6/8/10/12/14/16 → embeddings/oleObject1..6.bin`；`rId7/9/11/13/15/17 → media/image1..6.emf`（EMF 预览图，`v:imagedata` 引用）。
- media 目录只有这 6 个 `.emf`，无独立 PNG/JPG 图片——即该 docx 的全部"图"都是 Visio OLE + EMF 预览。

### 3.6 与交接口径的差异（如实记录）

交接上下文记"16 表/32 题注/6 OLE/247 OMML"。本次实测：**题注 32、OLE 6、OMML 247 三项一致；表格为 26 而非 16**（26 个 `<w:tbl>`、26 条"表 N"题注，1:1 闭合，嵌套表 0）。差异原因无法从文件本身追溯（上下文口径可能统计的是编号表之外的对象），**本方案以实测 26 为准**，DOC03 验收基准按第 3.7 节。

### 3.7 DOC03 验收基准（格式标准清单速览）

新算法说明 docx（`docs/可见窗口算法说明-20261228.docx`，DOC03 产出）应满足：

1. 页面 A4 纵向，边距上下 1440 / 左右 1474 twips，页眉 850 / 页脚 992。
2. 样式沿用老 docx 体系（可用 `pandoc --reference-doc` 继承或在老 docx 上构建）：正文 Normal 宋体 12pt 1.5 倍行距首行 2 字符；Title 黑体 18pt 居中；章标题 heading 1 黑体 16pt 加粗；节标题 heading 2 黑体 14pt 加粗；题注一律"题注文本"样式（黑体 10.5pt 居中）；表格文字宋体 10.5pt 居中；公式块 Cambria Math 12pt 居中。
3. 表格全部 `Table Grid` 样式、逐表配"表 N　标题"题注；插入图逐图配"图 N　标题"题注，图容器段用"图片对象"样式。
4. 公式用 OMML（老版基准：247 个 `m:oMath`，显示式 `m:oMathPara` 置于"公式块"段落）；Visio 图如走 OLE 链则 ProgID 为 `Visio.Drawing.15` 并带 EMF 预览（media/emf），如走 PNG 嵌入则 `w:drawing`。
5. 兼容性设置 compatibilityMode 14、useFELayout（继承老包 reference-doc 自动获得）。
6. 计数口径：DOC03 产出后须实测（python zipfile 正则）并给出实际数字，不得沿用本方案推断值；老版数字（26 表/32 题注/6 OLE/247 OMML）仅是**样式与结构基准**，不是新版必须达到的数量。

---

## 4. 新包布局设计（④，镜像老包三件式）

### 4.1 目录布局（镜像 20261202-141047）

新时间戳目录 `output/deliverables/<打包日时间戳>/`（output/ 产物不入 git，与老包及 GRA05 包同口径）：

```
<时间戳>/
├── space-ground-visible-vue2-source-dist/     # 内容文件夹（与老包同名，平铺结构不变）
│   ├── backend/                               # 镜像老包 backend/（src、pom.xml、maven-repository/、maven-settings.xml、orekit-data/、db/、代码说明.md）
│   │   └──（不再包含 .idea/ —— 老包磁盘文件夹有 .idea 而 zip 排除，新包磁盘与 zip 统一排除）
│   ├── frontend/                              # 镜像老包 frontend/（src、dist/、public/、scripts/、node_modules/、package.json、pnpm-lock.yaml、代码说明.md 等）
│   ├── docs/                                  # 仓库现行版 docs 交付子集 + 新增算法说明三件：
│   │   ├── ORBIT_VISIBILITY_API.md            # 仓库现行版
│   │   ├── TARGET_TRAJECTORY_FIT_API.md       # 仓库现行版
│   │   ├── 接口文档.md / 接口使用说明.md / 前端载荷配置说明.md
│   │   ├── 弹道增量代码集成说明.md / 空间与弹道代码集成说明.md / 载荷时间与文件口径.md
│   │   ├── 可见窗口算法说明-20261228.docx      # ★ 新增（DOC03 产出，格式标准见第 3 节）
│   │   ├── 可见窗口算法说明-20261228.md        # ★ 新增
│   │   ├── 算法说明图示-20261228/             # ★ 新增（.vsdx+.png 流程图、公式/三维 .png、scripts/、review/）
│   │   └── openapi/                           # openapi.json + examples/ 全 6 个 json（仓库现行版，超集）
│   ├── dist.zip                               # 前端静态包（= frontend/dist 的 zip，dist/ 为根；老包两处字节一致，新包保持一致）
│   └── 源码包说明.md                           # 仓库现行版 + 打包时更新版本段并补算法说明阅读入口（见 2.4）
├── dist.zip                                   # 独立前端静态包（与内容文件夹内嵌 dist.zip 字节一致）
├── space-ground-visible.zip                   # 整包 zip = 内容文件夹（排除 backend/.idea/），根为 backend/ frontend/ docs/ 源码包说明.md dist.zip
└── SHA256SUMS.txt                             # 见 4.2 修正后的清单口径
```

### 4.2 相对老包的修正点（新包执行清单）

| # | 修正 | 依据 |
| --- | --- | --- |
| M1 | `SHA256SUMS.txt` 覆盖目录内**全部实际产物**（两 zip + 内容文件夹逐文件，或至少两个 zip 都有行），采用 GRA05 口径：`<sha256>␣␣<相对路径>`（两空格、UTF-8、LF、`/` 分隔、路径相对时间戳目录），保证 `sha256sum -c` 全绿 | 老包 sums 引用不存在的 zip（1.4 节）；GRA05 交付清单第 1 节同判定 |
| M2 | `backend/.idea/` 磁盘与 zip 统一排除（老包磁盘有、zip 无的不一致收敛） | 1.1 节实测差异 |
| M3 | `docs/` 新增算法说明三件（docx 由 DOC03 产出；md 与图示目录从仓库 docs/ 原样镜像，保持 md 内 11 处相对路径图片引用可渲染） | 2.3 映射表 #12；GRA05 交付清单第 1 节布局先例 |
| M4 | `源码包说明.md` 打包时更新版本段（日期/基线提交/变更摘要）并在阅读目录树补算法说明行 | 2.4 节 |
| M5 | `dist.zip` 两处（顶层与内容文件夹内）字节一致 | 老包实测一致（1.1 节）；T30 验证报告同口径 |
| M6 | 不镜像项：node_modules 内老包与仓库的差异按"仓库现行版"重新生成依赖目录或从老包镜像复制——**由打包事项在执行时按"与工作区构建一致"原则决定并实测**（本方案只固定布局，不预设依赖来源） | 老包 node_modules 7866 文件为 Windows x64 构建依赖（源码包说明.md） |
| M7 | maven-repository/、orekit-data/ 从老包只读复制或随仓库现行目录打包，打包事项执行时按当时 POM/数据核对 | 老包随包 Maven 仓库 1790 文件、星历 349 文件（台账 283 行） |

### 4.3 打包执行口径建议（供后续打包事项采用，DOC02 不实现）

1. 仓库无入库打包脚本（1.3 节），老包为 T30 手工核验产物。新包建议**新增一次性打包脚本**（python，只读老包、只写新时间戳目录），按 4.1/4.2 执行并在交付报告记录全部哈希校验（zip testzip、SHA256SUMS 全量复算、`sha256sum -c`、dist.zip ≡ frontend/dist 比对）。
2. 老包全程只读：脚本只 `open(..., "rb")` / `zipfile` 读取，不写入 `output/deliverables/20261202-141047/` 内任何路径。
3. 验收必测项（打包事项）：内容文件夹与 zip 条目集合差 = ∅（除既定排除）；`SHA256SUMS.txt` 全行复算一致；`dist.zip` 两处字节一致；算法说明 docx 可解包且图片/章节计数与 md 一致（沿用 GRA05 第 3 节校验方法）。

---

## 5. 证据命令附录（本次实际执行）

| 命令/脚本 | 结果要点 |
| --- | --- |
| python os.walk 老包 → `docs/audit-20261228/DOC02-老包清单.txt` | 10249 文件 / 1877 目录 / 226,485,057 B |
| python os.listdir + os.walk 分类统计 | 顶层三件式；backend 2293 / frontend 7942 / docs 12 / 根 2；文档类 550 = 项目 11 + orekit 333 + node_modules 206 |
| python zipfile 读 dist.zip、space-ground-visible.zip + hashlib | dist.zip 8 条目 ≡ frontend/dist 8/8；整包 zip 10243 条目，与磁盘差 = backend/.idea/ 6 文件 |
| `git ls-files \| grep -iE "pack\|deliver\|打包"`、`grep -rln "20261202" scripts/ docs/`、读 `deploy/package.ps1`、`docs/待办事项台账.md:275-283`、`verification/T30/vue2-delivery-20261202/验证报告.md` | 无入库打包脚本；老包为 T30 手工核验产物，过程记录在台账与验证报告 |
| python hashlib 对 11 个项目文档逐一比对老包 vs 仓库 | 11/11 一致 |
| `git log -1 -- docs/接口文档.md` 等 + `stat` 包文件时间 | 87a5452 (2026-12-02 11:21) 早于打包 (14:22)，一致合理 |
| python zipfile 解包 `docs/空间目标与地面目标可见窗口计算逻辑.docx` 正则解析 document.xml/styles.xml/settings.xml/rels | 第 3 节全部数字（26 表/32 题注=6图+26表/6 OLE 全 Visio.Drawing.15/247 OMML=56 显示+191 行内/Title 1+H1 9+H2 30/样式定义/页面设置/compat 14） |
