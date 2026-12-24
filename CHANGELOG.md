# HotcocoEconomy 更新记录

## 0.1.1 · 统一钱包指令

适用 Lophine 26.3、Java 25 和 HotcocoAPI 0.2.0。

### 升级前请先检查菜单和脚本

所有操作统一从 `/hotcoco economy` 进入。旧的独立命令和短别名均已移除。请同步更新菜单、NPC、命令方块和定时发奖任务，控制台命令省略开头的斜杠。

| 操作 | 新写法 |
| --- | --- |
| 查看钱包 | `/hotcoco economy` |
| 查看可用命令 | `/hotcoco economy help` |
| 查看排行榜 | `/hotcoco economy top` |
| 转给 Steve 10 金币 | `/hotcoco economy pay Steve 10 coin` |
| 给 Steve 发 5 积分 | `/hotcoco economy give Steve 5 point` |
| 核对订单 | `/hotcoco economy receipt <完整流水号>` |

停服备份后，用 `HotcocoEconomy-0.1.1.jar` 替换 0.1.0 的经济插件。保留原前置、配置和数据库，完整重启。已安装的服务器请勿用新服包覆盖配置。

### 本次修正

- 由 HotcocoAPI 统一管理指令注册、权限和补全。钱包帮助、错误提示和交易核对入口使用同一套写法。
- 无权查他人余额时不提示目标名和对应币种。普通玩家查他人钱包只提示公开余额的币种，转账补全排除本人和不可转币种。
- 只有可公开的输入提示会发给玩家。数据库异常的细节留在控制台，交易结果不确定时显示带流水号的核对指令。
- 原权限节点、余额、流水和银行数据保留。开发包与 0.1.0 内容相同，无需为本次指令调整重新编译调用方。

已在 Windows 隔离服验证 SQLite 和 MySQL 8.4.9 的 0.1.0 升级、重启、并发转账、OP 权限变更和停用撤销。使用两名自动测试玩家检查实际指令和 Tab 返回。未进行 Linux 正式服或高峰负载测试。
