# C08验收驱动

这些驱动仅用于本项已建立的隔离demo。HTTP固定loopback 18088（小型浏览器demo）/18089（独立容量库），写入前必须得到DEMO_ANONYMOUS能力；不接受任意外部URL或伪造身份。大文件/数据库/服务日志在Temp，源码不包含密码或本地应用配置。

- `run_command.py` 保存实际argv/cwd/UTC/退出码、原始分离双流和执行前后产品源SHA。
- `http_acceptance.py` 为真实multipart/轮询/提交公共驱动，初始探针和修复后失败事实以原双流为准。
- `capacity.py` 生成唯一C08合成20k TARGET CSV并走真实API；`--sample` 对100k容量库做10次预热和50次分页采样，nearest-rank P95。100k受控seed与同数据迁移的方法、逐表摘要见报告，不冒称全经上传。
- `revalidation_capacity.py` 检查版本/validatedAt推进，区分真实20k重校验与仍在调度中的no-op。
- `functional_followup.py` 和 `recovery.py` 验证冻结快照、错误无部分写、真实进程中断恢复；停止进程前核对本任务PID/端口/Temp根。只能衔接本任务的ignored `verification/runtime/C08` 元数据，不能修改元数据去指向其他服务。
- `run_browser.py` 调用已安装Playwright CLI，不是组件测试。各`browser_*.js`通过实际Vue控件/HTTP走四格式、真实规划、历史、冲突、编辑删除恢复、回滚、下载、差异与最终静态页面；失败旧命令不覆盖。某些单次脚本衔接已有状态，重跑前读报告前置条件。

`runtime-drivers`只保存本项使用的隔离构建/合成/计时/数据摘要等辅助驱动源码，不含运行配置、实际POM、DB、JAR或大数据。原命令指向ignored runtime是当时实际执行路径；这些源码用于审查生成规则，不授权停止任何未知/原服务。正式部署遵循项目部署分册，标准库同源验收网关不代表已实测生产Nginx。
