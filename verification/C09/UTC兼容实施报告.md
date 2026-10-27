# C09 UTC JDBC 边界修复实施报告

本轮承接根代理 MySQL 5.7.33 / Connector-J 8.0.33 / Java8 Asia-Shanghai 实测：Timestamp.valueOf(10:00) 经 UTC 连接写为02:00；LocalDateTime 保留10:00。serverTimezone=UTC 单独设置不能同步数据库会话；加入 forceConnectionTimeZoneToSession=true 后会话为+00:00，NOW 与UTC_TIMESTAMP一致。MySQL DATETIME 的 getObject 实际返回 LocalDateTime。探针源码和原始双流由根代理保存在 C09，本实施者未连接数据库。

修改范围：
- CatalogWriteRepository.sql：epochTime 规范化后直接绑定 UTC LocalDateTime，避免 JVM 时区先转换 Timestamp 时刻。所有 commit/edit/delete/restore/rollback 共享 mutate 写入边界。
- CatalogRepository.putSql：新增 LocalDateTime 按 UTC 输出 ISO Z；业务历元采用既有 UTC 无时区合同，审计 DATETIME 依赖连接会话为UTC。既有 Timestamp 与 Date 分支不改。
- application.yml：默认 MySQL URL 追加标准 forceConnectionTimeZoneToSession=true，并以中文说明会话与驱动时区必须一致；不改 H2 demo URL、服务器全局时区、生产写门禁或历史数据。
- CatalogJdbcUtcTest：公共 mutate 路径跨 UTC/Asia-Shanghai JVM 时区验证绑定字段，finally恢复默认时区；公共 record 路径验证 MySQL LocalDateTime 的历元及审计输出Z；直接加载真实 backend/src/main/resources/application.yml 检查默认参数。
- CatalogWriteServiceTest：在原真实 H2 端到端轨道测试增加数据库 CAST 字面值断言，验证写入UTC值，保留既有 canonical UTC、精度与版本断言。

TDD 实际历史均保留：epoch-red 的旧 Timestamp 在上海 JVM 显示02而期望10。初版配置测试误从classpath加载了测试专用H2 application.yml，导致 epoch-red/epoch-green 的配置失败；这不是产品问题。epoch-reader-red 在旧读回边界显示不支持LocalDateTime（其配置断言尚误读H2）。改为实际源码资源后，epoch-reader-config-red 在仅未修reader/参数的条件下恰有2失败，分别为旧reader不支持LocalDateTime、真实默认MySQL URL缺会话参数。最终 epoch-final-green 实际26项全部通过；各次源前后摘要均一致。初次含逗号-Dtest的PowerShell命令被解析器拒绝未执行，已修正参数引用；不计作测试运行。

权威最终命令均由 scripts/verify_epoch_backend.py 保存 actualArgv、真实backend cwd、Java8路径、UTC起止、退出码、原始双流、源码前后SHA及时间窗XML。独立UTF8 Temp POM绝对src/resources、独立build及backend surefire cwd；未运行clean，未改默认target活JAR。所有最终成功命令对应同一最终源码，详见 epoch-implementer-frozen.json。

最终验证：epoch-final-green 26项/0失败/0错误/0跳过；epoch-java8-full 实际543项/0失败/0错误/2跳过、exit0；epoch-isolated-package -DskipTests package 实际exit0（显式跳过重复测试）。实际JAR/SHA见冻结JSON和各命令原始证据。本轮包与初轮e904包使用不同Temp目录，初轮540项/JSON兼容证据未覆盖。前端未变未重跑。两项既有符号链接权限不足的跳过不写为通过。

源码白名单、全部后端冻结映射、实际JAR/POM路径和SHA见 epoch-implementer-frozen.json；本轮实施证据白名单为 epoch-implementer-evidence-whitelist.json，不绑定根代理后续变化的实机报告。无新依赖/架构、无数值模型变更、无日期转换变更、无审计Timestamp写入变更。Git diff --check 无空白错误（仅CRLF归一化提示）；未操作索引、提交、标签或运行服务。

真实MySQL验收及实际demo外置URL加入会话参数由根代理负责；边界替代测试和H2回归不冒充MySQL/达梦/多实例/生产身份实测。
