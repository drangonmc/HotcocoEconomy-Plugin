# HotcocoEconomy

适用于 Minecraft Java 26.3 的 Lophine 服务端，使用 Java 25。唯一前置为 [HotcocoAPI 0.2.0](https://github.com/drangonmc/HotcocoAPI-Plugin)。钱包、公共银行、权限组和聊天资料均由本插件提供。无需安装 Vault。

## 第一次开服

1. 先停服。把 `HotcocoAPI-0.2.0.jar` 和 `HotcocoEconomy-0.1.0.jar` 放进 `plugins`。已有前置时只加经济插件，保留原配置和数据库。同一个插件只能留一份。不要把名字带 `sdk` 或 `smoke` 的文件放进去。
2. 启动后等控制台显示“经济服务就绪”。使用 `/hotcoco api status` 查看数据库连接。第一次进入服务器就会获得钱包。
3. 玩家输入 `/money` 看余额，`/money help` 看命令。两名玩家都进过服后，可以用 `/pay Steve 12.34` 尝试转账。把 Steve 换成实际玩家名。
4. 需要修改规则时，停服编辑 `plugins/HotcocoEconomy/config.yml`，再完整启动。修改前请备份。

默认沿用 HotcocoAPI 的数据库。单服选 SQLite 即可。Linux x86_64 新装前置可能同时启动内置 MySQL 和 Redis。只有在确认其他插件也不需要这两个服务时，才在前置的 `config.yml` 里把 `embedded.mysql` 和 `embedded.redis` 设为 `false`。经济插件自身不需要 Redis。

## 常用命令

表里的 Steve 代表已经开通过钱包的玩家。尖括号内填实际内容，方括号内可省略。所有 `/money` 子命令也可用 `/hotcoco economy` 执行。

| 想做什么 | 输入 |
| --- | --- |
| 看自己的钱包、查看币种 | `/money`、`/money list` |
| 看自己的积分 | `/money balance @s point` |
| 看其他玩家公开的余额 | `/money Steve` 或 `/money balance Steve coin` |
| 查看财富榜 | `/baltop` 或 `/money top coin 2` |
| 向玩家转账 | `/pay Steve 12.34` 或 `/money pay Steve 12.34 coin` |
| 看近期成功收支 | `/money history [页码]` |
| 查看我的收款与提醒开关 | `/money settings` |
| 拒收或恢复玩家转账 | `/money settings receive off`、`/money settings receive on` |
| 关闭或开启在线到账提醒 | `/money settings notify off`、`/money settings notify on` |

普通玩家只能调整自己的收款和提醒。拒收只影响玩家之间的转账，管理员仍然能发钱。默认允许给离线玩家转账，离线期间的收支可以上线后查明细。查不到或重名时，可以把玩家名换成完整 UUID。玩家从未用这个插件开过户时，请先让他进服。系统不会根据一个拼错的名字凭空建钱包。

### 服主和 OP

| 操作 | 示例与结果 |
| --- | --- |
| 额外发钱 | `/money give Steve 50 coin` 给 Steve 增加 50 金币，OP 自己不扣钱 |
| 扣钱 | `/money take Steve 30 coin` 直接扣除 30 金币，余额不足则全部取消 |
| 设成指定值 | `/money set Steve 200 point` 把积分改为 200，不管之前有多少 |
| 清空某个币种 | `/money set Steve 0 coin` 只清空金币 |
| 查全部余额 | `/money balance Steve` 包括未公开的币种 |
| 查单笔流水 | `/money receipt <完整流水号>` 核对操作来源、账户和金额 |

管理指令和玩家付款都会给出结果。成功时会显示流水号。**如果收到“交易结果待核对”，先查流水和余额，再决定如何处理。** 每次手动再次输入都会产生一笔新订单。查不到记录也可能是数据库仍在处理，请先确认连接和最终状态。

## 服主配置

| 设置 | 初始值及用途 |
| --- | --- |
| `default-currency` | `coin`，省略币种时使用 |
| `world-defaults` | `{}`，可写成 `{world_nether: point}`，让下界默认用积分。各世界共享同编号钱包，想分账需使用不同编号 |
| `page-size` | 每页 10 条，可填 1 到 20 |
| `allow-offline-pay` | `true` 允许给离线玩家付款。改成 `false` 后按处理命令时的在线状态判断 |
| `prefix` | 聊天栏消息前的名称，默认“钱包” |

初始金币为 100.00，最多两位小数，单笔可转 0.01 至 1,000,000 金币。积分从 0 开始，只收整数，默认不允许互转、不上榜、对其他普通玩家隐藏。单个钱包每币种上限默认 10 亿。

### 增加一个新币种

在 `currencies:` 下方与 `coin:` 同级加入这一段。金额建议使用带引号的普通十进制写法。

```yaml
  ticket:
    name: 活动券
    decimals: 0
    initial: '0'
    maximum: '5000'
    transferable: true
    min-payment: '1'
    max-payment: '100'
    ranked: false
    public-balance: false
```

重启后用 `/money list` 确认，再用 `/money give Steve 3 ticket` 试发。若要保密，`ranked` 和 `public-balance` 都要关闭。

- 支持 1 到 64 种货币。编号以小写字母开头，可用数字、短横线和下划线，总长不超过 32。改显示名只改 `name`。
- `decimals` 允许 0 到 6 位。已使用的编号会锁定小数位，改错会停止开放钱包。新上限低于现有余额时也会拒绝启用。修正配置后重启即可，不要删库。
- `initial` 每个钱包只领一次。新增币种时，已经开过户的离线玩家也会领到。删除配置只会隐藏币种，原编号重新启用时会恢复旧余额。更换编号相当于创建新币种。
- `transferable` 控制玩家互转。每笔限制由 `min-payment` 和 `max-payment` 决定。发钱、扣钱、设定余额仍受余额范围限制。
- 玩家每次付款都会核对资金和对方上限。禁止透支、负数、自转以及超出精度的金额，不收手续费。排名同分时按账户编号固定排序，银行不上榜。

## 权限

下表各项均以 `hotcocoeconomy.` 开头。例如只给活动管理员发钱权限，授予 `hotcocoeconomy.admin.give` 即可。

| 后缀 | 默认 | 作用 |
| --- | --- | --- |
| `use` | 所有人 | 钱包入口、查自己、币种列表、帮助 |
| `others` | 所有人 | 查询他人公开余额 |
| `pay`、`top`、`history`、`settings` | 所有人 | 分别控制转账、榜单、个人明细、收款设置 |
| `admin.inspect` | OP | 看他人的非公开余额 |
| `admin.give`、`admin.take`、`admin.set` | OP | 发钱、扣钱、设定 |
| `admin.receipt` | OP | 查指定流水 |
| `admin` | OP | 包含上面五项管理权限 |

## 保存、备份和兼容

- 默认数据在 `plugins/HotcocoAPI/hotcoco.db`。停服后整体备份前置目录和经济插件配置。使用 MySQL 时另行备份所选数据库。切换默认数据库不会自动搬钱。不要在有余额的服上直接换库或改玩家身份验证方式。
- 每笔提交的订单都保留唯一流水，包括业务拒绝结果。玩家明细只列成功的操作。流水不自动清理，长期运行请监测磁盘并定期备份。丢掉流水也会丢掉重复订单的识别依据。
- 只使用前置的数据库连接。在后台完成扣款和入账，出错时一起撤回。余额查询按需读取，榜单和明细分页读取。没有后台定时全服扫描，也不把所有离线玩家余额留在内存里。
- 银行、权限组和聊天资料供其他插件调用。插件不会强制改变聊天排版。只认识 Vault 的旧插件需要作者接入本项目的接口。已有 Vault 经济数据不会自动导入。与其他钱包插件并装时请注意 `/money`、`/pay` 等名称可能冲突，可使用 `/hotcoco economy`。
- 源码包名为 `cn.hotcoco.economy`。构建、插件接入和复验见 [开发接入](docs/开发接入.md)。
