# C09 LF 最终复验报告

本轮仅将既有7个修改/新增源文件从UTF8 CRLF统一为UTF8 LF，没有逻辑改动，没有产品源-text豁免。转换前7源原字节保存在 epoch-source-before-lf/ 下各原路径加.bin，映射和SHA见 epoch-source-before-lf-manifest.json；前一epoch的543测试、c5f160包及其证据原样保留。

最终权威命令使用 scripts/verify_lf_backend.py，前缀lf-final-targeted、lf-final-java8-full、lf-final-isolated-package。实际cwd为backend，Java8，独立UTF8 Temp POM与build，绝对src/resources；未运行clean，未碰默认target活包。每个命令原始双流、执行前后全部后端源码SHA、UTC时间、退出码及时间窗Surefire XML和skip详情均留存。前端未变未重跑。

结果以 lf-final-implementer-frozen.json 为最终权威：定向26项；完整543项，其中2项因既有Windows符号链接权限不足而跳过，未写为通过；独立package显式-DskipTests避免重复执行。三次执行均需exit0、执行内源码不变、共同对应同一最终LF源码，封存驱动将逐项断言。

封存还逐一检查7源无CR/BOM，比较 git hash-object --no-filters 与 --path=该路径的过滤结果，两者必须相同；只读取Git对象hash，不add/commit。对旧c5f包和最终LF包的全部BOOT-INF/classes/*.class逐字节SHA集合比较，要求产品class完全一致且365类均major52；新的JAR与资源字节映射独立记录，不能将旧CRLF包验收宣称为LF包实际执行。

本实施者未操作数据库、服务、凭据或Git索引。根代理负责最终LF包实际启动和MySQL验收收口。7源码白名单、Git过滤核验、全部后端冻结源、实际JAR/POM路径与SHA及class等价证据见 lf-final-implementer-frozen.json，本轮证据白名单见 lf-final-implementer-evidence-whitelist.json。
