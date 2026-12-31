# 自动记账（AutoLedger）变更说明

本文件记录 AutoLedger 的版本变更，最新条目在最前；v1.4.0 移除无障碍的完整说明保留在后半部分。

## v1.9.0 无障碍被系统关闭的发现与恢复（当前版本）

| 项目 | 内容 |
|---|---|
| 版本变更 | v1.8.1（versionCode 13）→ **v1.9.0（versionCode 14）** |
| 变更类型 | 问题修复 / 体验增强：无障碍被系统解绑后的发现、提醒与一键恢复 |
| 数据库 | 保持 v2，仅 SharedPreferences 增加「上次解绑时间」 |
| 产物 | `AutoLedger-v1.9.0.apk`（235,082 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | 新增 `AccessibilityGuardTest`（3 个用例），全量 24 个测试文件 186 个用例全部通过 |

### 变更背景

用户反馈「无障碍服务总是被系统自动解绑」。系统（尤其国产 ROM）会在省电清理、应用被强行停止、应用更新后关闭无障碍服务，且**不允许任何第三方应用自行开启**，所以「自动重开」不可实现。此前项目只有 `onUnbind` 里的一行日志：用户不看日志就不知道页面采集已失效，只能等发现商户名缺失才去排查。

### 变更内容

| 项目 | 说明 |
|---|---|
| 统一解绑处理 | 新增 `core/AccessibilityGuard.kt`：`onUnbound()` 记录断开时间（`Prefs.setAccessibilityLostAt`）、写运行日志、推一条可点击的消息通知（直达系统无障碍设置），并返回 true；服务 `onUnbind` 改为委托它，另新增 `onRebind` 记录系统重新绑定 |
| 首页提示 | 无障碍被关闭且页面采集仍开启时，首页 banner 显示「无障碍服务已被系统关闭…点击重新开启 →」，点击直达无障碍设置；关闭页面采集时不再提示 |
| 设置页提示与说明 | 状态行显示「被系统关闭（MM-dd HH:mm）· 点击查看原因与对策」；点击弹出说明：原因（省电回收 / 强行停止 / 更新重置 / 受限设置）与对策（电池优化不限制、允许自启动、锁定最近任务、更新后回查），并提供「去开启」「电池优化」按钮 |
| 常驻通知 | 新增 `Notifier.serviceNotificationText()`：无障碍断开时正文变为「页面采集已断开（无障碍被系统关闭），点此重新开启」 |
| 兜底能力 | 无障碍关闭后通知监听照常记账，缺失的商户名 / 支付方式 / 时间进入待确认，可配合批量补全与未命中补规则消化 |
| 版本信息 | `versionCode 14` / `versionName "1.9.0"`；设置页版本文字与 `ActivitySmokeTest` 断言同步 |

### 兼容性与验证

- 构建与校验：`assembleRelease` 成功，`AutoLedger-v1.9.0.apk` 235,082 字节；`apksigner` v2 通过，`aapt2` 确认 `1.9.0 / versionCode 14`，权限不变且不含 INTERNET。
- 测试：24 个测试文件、186 个用例全部通过（新增「解绑记录时间并返回 true」「首页 + 设置页提示与原因弹窗」「常驻通知文案随状态切换」）。
- 限制说明：应用无法自行开启无障碍（需要系统设置授权），本版只保证「尽快知道 + 一键回去 + 少被关」。

---

## v1.8.1 复盘口径修正（历史版本）

| 项目 | 内容 |
|---|---|
| 版本变更 | v1.8.0（versionCode 12）→ **v1.8.1（versionCode 13）** |
| 变更类型 | 缺陷修复：命中率口径与环比百分比 |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.8.1.apk`（233,966 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | `ReviewReportTest` 增加 2 个用例，全量 23 个测试文件 183 个用例全部通过 |

### 变更内容

| 项目 | 说明 |
|---|---|
| 命中率只算支出 | `RuleCoverageCalculator` 只统计「已入账 + 支出」记录。收入分类只有「工资收入 / 其他收入」两类，与商户关键词规则关系不大；实测中「星巴克」的退款记录被算成「星巴克未命中」，会误导用户去加一条对收入无效的规则 |
| 环比不截断 | 原实现复用占比用的 `StatsCalculator.percent()`（上限 100），「结余从 −¥3,045 转正」显示成 ↑100%。新增 `core.changePercent()` 按真实比例四舍五入、不限上限（同场景实测 ↑492%），`MonthlyReview.toText()` 与复盘页共用 |
| 文案口径 | 复盘页顶部说明与底部口径说明、复盘文本「自动分类效果（仅支出）」标题同步更新，明确只统计支出 |
| 版本信息 | `versionCode 13` / `versionName "1.8.1"`；设置页版本文字与 `ActivitySmokeTest` 断言同步 |

### 兼容性与验证

- 构建与校验：`assembleRelease` 成功，`AutoLedger-v1.8.1.apk` 233,966 字节；`apksigner` v2 通过，`aapt2` 确认 `1.8.1 / versionCode 13`，权限不含 INTERNET。
- 测试：23 个测试文件、183 个用例全部通过（新增「收入记录不计入命中率」「环比不截断」）。
- 场景实测：造 4 笔已入账支出 + 1 笔工资 + 2 笔待确认，复盘页渲染命中率 2/4 = 50%、未命中列表只剩真正漏掉的「楼下小店（2 笔）」、结余环比 ↑492%。

---

## v1.8.0 分类规则命中率与月度复盘（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.7.0（versionCode 11）→ **v1.8.0（versionCode 12）** |
| 变更类型 | 功能新增：规则命中率复盘 + 月度复盘报表 |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.8.0.apk`（233,858 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | 新增 `ReviewReportTest`（12 个用例），全量 23 个测试文件 181 个用例全部通过 |

### 变更背景

分类规则是自动记账的核心，但此前只有「规则列表」和「关键词列表」，用户看不到规则到底起作用了没有：命中率多少、哪些商户老是漏、哪条规则和人工分类打架。本版把规则效果变成可量化、可自助修的东西，并把「这个月过得怎么样」的复盘一起做出来。

### 变更内容

| 项目 | 说明 |
|---|---|
| 命中率引擎 | `core/RuleCoverage.kt`：对所选月份每条已入账记录用 `CategoryEngine.explain` 重跑一遍，统计用户规则命中 / 内置关键词命中 / 未命中 / 规则分类与记录分类不一致，并给出命中率（四舍五入百分比）、关键词命中次数 Top8、未命中商户 Top8、需复核规则 Top8 |
| 匹配同源 | `CategoryEngine` 新增 `explain()` 返回「命中关键词 + 分类 + 来源」，`classify()` 改为 `explain()?.category`，匹配排序与过滤逻辑完全复用，保证复盘结论与真实自动记账一致；`MatchSource`（USER / BUILTIN）同时对外暴露 |
| 月度复盘 | `core/ReviewReport.kt`：本月支出 / 收入 / 结余与上月环比、笔数、有记账天数、日均支出；支出结构按净额（扣除关联退款 / AA 回款）并标注环比涨跌（含本月归零的分类）；支出商户 Top3（净支出 / 客单价）；待确认积压总数、本月新增、可直接批量确认笔数、集中商户 Top5；`toText()` 生成纯文本复盘 |
| 复盘页面 | 新增 `ui/ReviewActivity.kt` + `res/layout/activity_review.xml` + `res/layout/item_review_row.xml`：月份前后切换（只回看历史）、命中率大字卡片、未命中商户（点击预填商户名直接加规则，保存后命中率立即刷新）、需复核规则（点击跳转分类规则管理）、月度收支与结构与商户 Top、待确认积压卡（一键跳待确认批量处理）、复制复盘文本 |
| 规则弹窗 | `RuleDialogs.showAddRule` 增加 `initialKeyword` 参数（默认空，原调用不受影响），支持从复盘页预填商户名 |
| 设置页 | 「记账管理」新增「分类效果与复盘」行（`set_review`），版本文字改为 v1.8.0 |
| 清单 | 注册 `ReviewActivity`（`exported=false`）；仍不申请 INTERNET |
| 版本信息 | `versionCode 12` / `versionName "1.8.0"`；`ActivitySmokeTest` 版本断言同步为 1.8.0 并断言 `set_review` 入口存在 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 新增 | `app/src/main/java/com/personal/autoledger/core/RuleCoverage.kt` | 规则命中率统计 |
| 新增 | `app/src/main/java/com/personal/autoledger/core/ReviewReport.kt` | 月度复盘计算与文本 |
| 新增 | `app/src/main/java/com/personal/autoledger/ui/ReviewActivity.kt` | 复盘页面 |
| 新增 | `app/src/main/res/layout/activity_review.xml`、`res/layout/item_review_row.xml` | 复盘页与行布局 |
| 新增 | `app/src/test/java/com/personal/autoledger/ReviewReportTest.kt` | 12 个用例覆盖命中率、复盘与页面闭环 |
| 修改 | `core/CategoryEngine.kt` | 新增 `explain` / `MatchSource` / `CategoryMatch`，`classify` 行为不变 |
| 修改 | `ui/RuleDialogs.kt` | 规则弹窗支持预填关键词 |
| 修改 | `ui/MainActivity.kt`、`res/layout/page_settings.xml`、`AndroidManifest.xml` | 设置页入口、版本文字 v1.8.0、注册 Activity |
| 修改 | `app/build.gradle.kts`、测试 `ActivitySmokeTest.kt` | 版本 1.8.0 / versionCode 12 与版本断言 |
| 新增 | `AutoLedger-v1.8.0.apk` | 新 Release 包；`AutoLedger-v1.7.0.apk` 保留为旧版备份 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、功能清单、复盘说明与测试统计 |

### 兼容性与验证

- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.8.0.apk` 233,858 字节；数据库保持 v2，可覆盖安装同签名旧版本。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.8.0 / versionCode 12`，权限列表不变（不含 INTERNET）。
- 单元测试：23 个测试文件、181 个用例全部通过（0 失败 / 0 错误 / 0 跳过），原 169 个用例全绿即为「CategoryEngine 重构未改变分类结果」的回归证据。
- 只读性：复盘页只读数据库（规则、交易、别名），不写任何数据；唯一的写操作是用户在「未命中商户」上主动加规则。

---

## v1.7.0 待确认批量处理 + 一键生成规则（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.6.0（versionCode 10）→ **v1.7.0（versionCode 11）** |
| 变更类型 | 功能新增：待确认多选批量处理（确认入账 / 改分类 / 生成规则 / 删除） |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.7.0.apk`（217,906 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | 新增 `BatchPendingTest`（12 个用例），全量 22 个测试文件 169 个用例全部通过 |

### 变更背景

待确认列表此前只能逐条点开编辑：字段不完整或未命中分类的记录一多，逐条补全几乎不可用；而规则页与关键词页只有「关键词 → 分类」的正向录入，缺少「从已有数据反向沉淀规则」的入口。本版把这两件事连起来：先在待确认页把一批记录批量确认或批量改分类，再一键把商户与分类沉淀为用户规则，下次同类支付直接自动归类。

### 变更内容

| 项目 | 说明 |
|---|---|
| 多选模式 | `ui/TransactionAdapter.kt` 增加选中集合与 `selectionMode`；行尾勾选框（`item_check`）仅在多选模式显示；`ui/PendingActivity.kt` 支持右上角「批量」与长按条目两种入口，进入时默认全选，支持「全选 / 全不选」，操作完成后自动退出 |
| 批量确认入账 | `LedgerDao.confirmPendingBatch(ids, saveRule)`：按记录现有内容转为已入账，不修改金额、商户、时间与分类；金额 ≤ 0、商户为空、分类与类型不匹配、非待确认记录与不存在的 id 一律计入 skipped；单事务完成 |
| 批量改分类 | `LedgerDao.updateCategoryBatch(ids, category, saveRule)`：统一改分类且不改入账状态，分类与记录类型不匹配的记录跳过；`saveRule=true` 时为每条记录的非空商户写入用户规则 |
| 一键生成规则 | `LedgerDao.generateRulesBatch(ids)`：按记录生成 `merchant → category` 用户规则（`priority=1`），同一商户（忽略大小写与首尾空白）只生成一条，取列表中先出现的分类；缺商户或分类非法的记录跳过。另新增 `hasUserRule(keyword)` 便于判断是否已有同名规则 |
| 批量删除 | `LedgerDao.deleteTransactions(ids)`：单事务逐条删除，返回实际删除条数；界面侧二次确认后执行 |
| 批量结果 | 新增 `data/BatchResult(ok, skipped)`：界面按「处理 N 笔 / 跳过 M 笔」如实提示，不把跳过当成功 |
| 批量改分类弹窗 | 新增 `res/layout/dialog_batch_category.xml` + `RuleDialogs.showBatchCategory`：选择目标分类 + 「同时保存为商户分类规则」勾选项 |
| 清单 | 未新增 Activity，无需改 Manifest；仍不申请 INTERNET |
| 版本信息 | `versionCode 11` / `versionName "1.7.0"`；设置页版本文字与 `ActivitySmokeTest` 版本断言同步为 1.7.0 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 新增 | `app/src/main/res/layout/dialog_batch_category.xml` | 批量改分类弹窗布局 |
| 新增 | `app/src/test/java/com/personal/autoledger/BatchPendingTest.kt` | 12 个用例覆盖批量确认 / 改分类 / 生成规则 / 删除与页面闭环 |
| 修改 | `data/LedgerDao.kt` | 新增批量方法、`hasUserRule` 与 `BatchResult` |
| 修改 | `ui/PendingActivity.kt` | 多选模式与四个批量操作入口 |
| 修改 | `ui/TransactionAdapter.kt` | 选中集合、全选 / 切换 / 选中项查询 |
| 修改 | `ui/RuleDialogs.kt` | 新增 `showBatchCategory` |
| 修改 | `res/layout/activity_pending.xml`、`res/layout/item_transaction.xml` | 顶部「批量」按钮、底部批量操作栏、行尾勾选框 |
| 修改 | `app/build.gradle.kts`、`res/layout/page_settings.xml`、测试 `ActivitySmokeTest.kt` | 版本 1.7.0 / versionCode 11 与版本断言 |
| 新增 | `AutoLedger-v1.7.0.apk` | 新 Release 包；`AutoLedger-v1.6.0.apk` 保留为旧版备份 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、功能清单、测试统计与批量处理说明 |

### 兼容性与验证

- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.7.0.apk` 217,906 字节；数据库保持 v2，可覆盖安装同签名旧版本。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.7.0 / versionCode 11`，权限仍为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（不含 INTERNET）。
- 单元测试：22 个测试文件、169 个用例全部通过（0 失败 / 0 错误 / 0 跳过），原 157 个用例全绿即为「列表与列表行布局改动未影响账单页」的回归证据。
- 数据安全：批量确认只把「金额 > 0 且商户非空且分类合法」的记录转为已入账，其余保持待确认并提示原因；批量删除需二次确认。

---

## v1.6.0 新增「解析自检」页（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.5.0（versionCode 9）→ **v1.6.0（versionCode 10）** |
| 变更类型 | 功能新增：解析自检（解析链路可解释、多通道自检、入库预演） |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.6.0.apk`（211,446 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | 新增 `ParseCheckTest`（11 个用例），全量 21 个测试文件 157 个用例全部通过 |

### 变更背景

解析规则是这套 App 的核心，也是最不可观测的部分：真机上「明明付了钱却没记账」时，用户手上只有一条「解析放弃」的文本日志，无法判断是触发词没命中、金额歧义还是被营销词过滤。本版把解析过程变成可自助验证的能力：新增「解析自检」页，粘贴真实文本即可看到完整判定链路。

### 变更内容

| 项目 | 说明 |
|---|---|
| 解析追踪 | 新增 `parse/ParseTrace.kt`：逐步记录「通过 / 放弃」与命中的具体词；作为可选参数传入各解析器，传 null 时行为与改造前完全一致 |
| 解析器改造 | `PageParseCore`、`WeChatNotificationParser`、`AlipayNotificationParser`、`BankNotificationParser`、`PageParsers` 增加 `trace` 参数，在每个提前返回点记录失败原因；解析逻辑、触发词与判定顺序均未改动 |
| 自检运行器 | 新增 `parse/ParseCheck.kt`：`Channel`（自动识别 / 微信·通知 / 支付宝·通知 / 银行·通知 / 微信·页面 / 支付宝·页面）、自动识别按「通知优先、页面在后」跑满 5 个通道、`ChannelResult.hit` 与 `blockedReason` 统一暴露结论与原因 |
| 入库预演 | 新增 `core/IngestPreview.kt`：与 `LedgerDao.ingest` 的状态规则保持一致（金额 > 0 且商户非空且命中分类 → 已入账，否则待确认、分类暂记「其他」），并给出分类依据说明 |
| 自检页面 | 新增 `ui/ParseCheckActivity.kt` + `res/layout/activity_parse_check.xml`：来源渠道选择、多行文本输入、剪贴板粘贴 / 清空、结论卡（可否入账 + 金额 / 商户 / 支付方式 / 时间 / 分类 / 状态）、逐通道结果、解析链路、一键复制诊断文本 |
| 设置页 | 「后台保活与运行日志」新增「解析自检」行（`set_parse_check`），版本文字改为 v1.6.0 |
| 清单 | 注册 `ParseCheckActivity`（`exported=false`）；仍不申请 INTERNET |
| 版本信息 | `versionCode 10` / `versionName "1.6.0"`；`ActivitySmokeTest` 版本断言同步为 1.6.0 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 新增 | `app/src/main/java/com/personal/autoledger/parse/ParseTrace.kt` | 解析过程追踪数据结构 |
| 新增 | `app/src/main/java/com/personal/autoledger/parse/ParseCheck.kt` | 多通道自检运行器 |
| 新增 | `app/src/main/java/com/personal/autoledger/core/IngestPreview.kt` | 入库结果预演 |
| 新增 | `app/src/main/java/com/personal/autoledger/ui/ParseCheckActivity.kt` | 解析自检页面 |
| 新增 | `app/src/main/res/layout/activity_parse_check.xml` | 自检页布局 |
| 新增 | `app/src/test/java/com/personal/autoledger/ParseCheckTest.kt` | 11 个用例覆盖追踪、通道、预演与页面闭环 |
| 修改 | `parse/NotificationParsers.kt`、`parse/BankNotificationParsers.kt`、`parse/PageParsers.kt` | 增加 trace 参数与失败原因，判定逻辑不变 |
| 修改 | `ui/MainActivity.kt`、`res/layout/page_settings.xml`、`AndroidManifest.xml` | 设置页入口、版本文字 v1.6.0、注册 Activity |
| 修改 | `app/build.gradle.kts`、测试 `ActivitySmokeTest.kt` | 版本 1.6.0 / versionCode 10 与版本断言 |
| 新增 | `AutoLedger-v1.6.0.apk` | 新 Release 包；`AutoLedger-v1.5.0.apk` 保留为旧版备份 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、功能清单、5.6 自检说明、测试统计与真机清单 |

### 兼容性与验证

- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.6.0.apk` 211,446 字节；数据库保持 v2，可覆盖安装同签名旧版本。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.6.0 / versionCode 10`，权限仍为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（不含 INTERNET）；`aapt2 dump xmltree` 确认清单含 `ParseCheckActivity` 与 `PayAccessibilityService`。
- 单元测试：21 个测试文件、157 个用例全部通过（0 失败 / 0 错误 / 0 跳过），原 146 个用例全绿即为「解析器加 trace 未改变行为」的回归证据。
- 自检只读：不写数据库、不发通知、不改开关，仅读取 `rules` 表做分类预演。

---

## v1.5.0 新增无障碍服务（页面采集）（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.4.2（versionCode 8）→ **v1.5.0（versionCode 9）** |
| 变更类型 | 功能新增：无障碍服务（微信 / 支付宝支付页面采集） |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.5.0.apk`（201,502 字节，v2 签名） |
| 日期 | 2026-12-31 |
| 测试补充 | 新增 `AccessibilityServiceTest`（16 个用例：服务连接 / 解绑 / 销毁状态、无关事件过滤、页面采集开关关闭、解析边界与时间格式），全量 20 个测试文件 146 个用例全部通过 |

### 变更背景

v1.4.0 曾按交接卡移除无障碍服务与页面采集，只保留通知监听一条通道。通知本身不提供商户名，通知记录默认待确认。本版按用户要求重新加入无障碍服务：在微信 / 支付宝支付成功页与账单详情页读取页面文本，补充商户名称、支付方式与交易时间，让同一笔支付的通知记录能自动合并补全并（命中分类时）转为已入账。

### 变更内容

| 项目 | 说明 |
|---|---|
| 无障碍服务 | 新增 `service/PayAccessibilityService.kt`：`AccessibilityService`，仅响应 `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOW_CONTENT_CHANGED`，事件 500ms 节流，节点树 BFS 采集文本（最多 300 节点、深度 30），同一页面签名 10 秒内只解析一次 |
| 页面解析 | 新增 `parse/PageParsers.kt`：`PageParsers` 按包名路由 `WeChatPageParser` / `AlipayPageParser`；三重校验（方向触发词唯一命中 + 页面字段标记 + 唯一金额），失败 / 待支付 / 取消 / 退款 / 营销页 / 聊天文本 / 多金额歧义一律放弃；`TimeTextParser` 解析页面时间，`PageThrottle` 纯函数去抖 |
| 服务配置 | 新增 `res/xml/accessibility_service_config.xml`：`packageNames` 限定 `com.tencent.mm`、`com.eg.android.AlipayGphone`，`canRetrieveWindowContent=true`，`notificationTimeout=300`；`strings.xml` 新增服务名称与描述 |
| 清单 | 注册 `PayAccessibilityService`（`BIND_ACCESSIBILITY_SERVICE`、`android.accessibilityservice.AccessibilityService`、`android.accessibilityservice` meta-data）；仍不申请 INTERNET |
| 入库与开关 | `Prefs` 新增 `isPageCaptureEnabled()`（默认开启）与无障碍连接状态；`Ingestor` 对 `origin=PAGE` 检查页面采集开关；总开关或页面采集开关关闭时页面结果直接丢弃 |
| 设置页 | 「权限与状态」新增「无障碍服务」状态行 + 「去开启 / 查看」按钮（跳转系统无障碍设置）；「采集配置」新增「页面采集」开关；版本文字改为 v1.5.0 |
| 首页与文案 | 首页运行状态新增「页面采集」；采集配置弹窗补充页面采集状态与「无障碍服务」入口；首次引导、保活指引补充无障碍说明；`Origin.PAGE` 详情显示改为「页面采集」（原「页面采集（旧版）」） |
| 保活 | `KeepAliveService` 与 `MainActivity.syncKeepAliveService`：通知监听或无障碍服务任一开启即可启动 / 维持前台保活；无障碍服务连接时尝试拉起保活 |
| 版本信息 | `versionCode 9` / `versionName "1.5.0"`；`ActivitySmokeTest` 版本断言同步为 1.5.0 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 新增 | `app/src/main/java/com/personal/autoledger/service/PayAccessibilityService.kt` | 无障碍服务实现 |
| 新增 | `app/src/main/java/com/personal/autoledger/parse/PageParsers.kt` | 页面解析、时间解析与去抖纯函数 |
| 新增 | `app/src/main/res/xml/accessibility_service_config.xml` | 无障碍服务配置（包名限定微信 / 支付宝） |
| 新增 | `app/src/test/java/com/personal/autoledger/PageCaptureTest.kt` | 14 个用例覆盖解析、去抖、权限检测与开关 |
| 修改 | `AndroidManifest.xml`、`res/values/strings.xml` | 注册无障碍服务与文案 |
| 修改 | `App.kt`（Prefs）、`core/Ingestor.kt`、`core/PermissionHelper.kt` | 页面采集开关、无障碍连接状态、无障碍开启检测与跳转 |
| 修改 | `service/KeepAliveService.kt`、`ui/MainActivity.kt`、`ui/PendingEditActivity.kt`、`model/Models.kt` | 保活条件、设置页 / 首页状态与文案、采集方式显示 |
| 修改 | `res/layout/page_settings.xml` | 无障碍服务行、页面采集开关行、版本文字 v1.5.0 |
| 修改 | `app/build.gradle.kts`、测试 `ActivitySmokeTest.kt`、`KeepAliveSettingsTest.kt` | 版本 1.5.0 / versionCode 9；补齐确认入库后等待页面关闭的时序断言；按无障碍恢复更新设置页与引导断言 |
| 新增 | `AutoLedger-v1.5.0.apk` | 新 Release 包；`AutoLedger-v1.4.2.apk` 保留为旧版备份 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、功能、页面采集规则、测试统计与真机核对项 |

### 兼容性与验证

- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.5.0.apk` 201,502 字节；数据库保持 v2，可覆盖安装同签名旧版本。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.5.0 / versionCode 9`，权限仍为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（不含 INTERNET）；`aapt2 dump xmltree` 确认清单含 `PayAccessibilityService`（`BIND_ACCESSIBILITY_SERVICE` 与 intent-filter / meta-data）。
- 单元测试：14 个测试文件、130 个用例全部通过（0 失败 / 0 错误 / 0 跳过）。
- 真机环节：无障碍服务需在系统「设置 → 无障碍」手动开启；微信 / 支付宝真实页面的节点文本结构、支付成功页 / 账单详情页字段顺序需按 README 第 10.2 节真机清单核对。

---

## v1.4.2 应用图标按参考图重绘（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.4.1（versionCode 7）→ **v1.4.2（versionCode 8）** |
| 变更类型 | 应用启动图标重绘（按参考图构图与配色，原创矢量） |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.4.2.apk`（193,613 字节，v2 签名） |
| 日期 | 2026-12-28 |

### 变更背景

v1.4.1 的图标虽然也是「保险柜 + 金条」矢量图，但构图（小内胆、深色外环 + 灰绿内环、两枚孤立金条）与用户提供的参考图差异明显。用户要求「将图标换成这个」。参考图带「千库网」水印，属于图库素材，不直接使用也不去水印，改为按参考图的结构与配色重新绘制，使成品在构图、层次和配色上贴近参考图。

### 变更内容

| 项目 | 说明 |
|---|---|
| 画板与映射 | 改为在 400×400 画板上按参考图布局绘制（圆形金库门居中、左侧铰链、右侧门闩），再以 0.195 缩放 + 平移整体映射进 108dp 画布；图形占中央约 54dp，仍处于 66dp 安全区 |
| 外环与门框 | 奶油底色 + 淡奶油光晕；青绿外环含顶部暗部弧与左上方高光弧、3 颗铆钉；右侧暗灰门框弧覆盖 -74° ~ 60° 并带 2 颗铆钉与高光弧 |
| 内圈层次 | 青绿斜边环（浅色高光弧）+ 深蓝环（高光弧）+ 米色细环三层，各自带深色描边，替代原先单一的深灰 + 绿环结构 |
| 橙色内胆 | 深红边 + 4 层偏移圆构成的橙红渐变，顶部保留弧形反光；6 枚悬浮金币（外圈暗边 + 亮面 + 高光点） |
| 金条堆叠 | 放大为占据内胆主体的三段金条（顶部横条、左下条、右下条），各带顶面浅黄高光、右侧橙色暗面，并加两道反光弧 |
| 左侧铰链 | 青绿座板 + 深青凹槽 + 橙色圆柱把手（竖高光条、底部暗面、顶部亮点）+ 橙色旋钮 + 上下两颗双层圆环螺栓 |
| 右侧门闩 | 暗灰箭头底板 + 浅绿 / 深青双面楔形尖头 + 橙色横把手（高光条、右端浅色圆点） |
| 单色主题图标 | `drawable/ic_launcher_monochrome.xml` 按新构图重画：粗圆环 + 两层金条 + 3 枚金币 + 左侧竖把手 + 右侧横门闩 |
| 预览页 | `preview.html` 的遮罩内按启动器实际可见区域（中央 72dp）以 1.5 倍裁切显示，新增与参考图的并排对照 |
| 版本信息 | `app/build.gradle.kts` 升至 `versionCode 8` / `versionName "1.4.2"`；设置页文案与 `ActivitySmokeTest` 断言同步为 1.4.2 |
| 应用内界面 | 未改动，仍为蓝色 Material 主题；仅桌面与系统设置中的启动图标变化 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 修改 | `res/drawable/ic_launcher_foreground.xml` | 按参考图构图重绘的前景矢量（约 14 KB，78 条路径） |
| 修改 | `res/drawable/ic_launcher_monochrome.xml` | 按新构图重画的单色主题图标 |
| 修改 | `app/build.gradle.kts` | `versionCode 8`、`versionName "1.4.2"` |
| 修改 | `res/layout/page_settings.xml` | 设置页版本文字改为 v1.4.2 |
| 修改 | 测试 `ActivitySmokeTest.kt` | 版本断言改为 1.4.2 |
| 新增 | `AutoLedger-v1.4.2.apk` | 新 Release 包；`AutoLedger-v1.4.1.apk` 保留为旧版备份 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、APK 体积、安装命令、图标说明与真机核对项 |
| 未变 | `res/mipmap-anydpi-v26/*`、`res/values/colors.xml` | 沿用 1.4.1 的自适应图标配置：`icon_bg` 背景 + 前景 + `monochrome` 三层 |

### 兼容性与验证

- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.4.2.apk` 193,613 字节；覆盖安装同签名旧版本即可升级，数据库保持 v2。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.4.2 / versionCode 8`，权限仍为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（不含 INTERNET）；`ic_launcher` 与 `ic_launcher_round` 均含 `background` / `foreground` / `monochrome` 三层；编译后的前景矢量含 78 条 `pathData`；设置页编译文本为「自动记账 v1.4.2（离线版）」。
- 单元测试：116 个用例全部通过（0 失败 / 0 错误 / 0 跳过）；`ActivitySmokeTest` 版本断言已更新为 1.4.2。
- 真机环节：圆形 / 圆角方形遮罩下的实际观感、Android 13+ 主题图标着色仍需在真机桌面确认。

---

## v1.4.1 应用图标更新（初版，已由 v1.4.2 重绘替换）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.4.0（versionCode 6）→ **v1.4.1（versionCode 7）** |
| 变更类型 | 应用启动图标替换（离线自绘矢量图标） |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.4.1.apk`（192,093 字节，v2 签名） |
| 日期 | 2026-12-28 |

### 变更背景

用户提供一张「保险柜 / 金库门 + 金条」参考图（带「千库网」水印）要求作为 AutoLedger 图标。带水印的图库图片不能直接用作应用资源，本版按参考图的构图与配色（奶油底色、墨绿 / 青绿门框、橙红内胆、金色金条、左侧橙把手铰链、右侧门闩）离线自绘一套原创矢量图标，不引入任何位图或第三方素材。

### 变更内容

| 项目 | 说明 |
|---|---|
| 图标前景 `drawable/ic_launcher_foreground.xml` | 重写为 108dp 画布的矢量图：奶油描边环、墨蓝外环、青绿内环（6 + 4 颗铆钉）、橙红内胆、悬浮金币、交叠金条、左侧铰链把手、右侧门闩；整组按 0.94 缩放居中，位于自适应图标安全区内 |
| 单色主题图标 `drawable/ic_launcher_monochrome.xml` | 新增 Android 13+ 主题图标（圆环 + 门环 + 门把手），由系统着色 |
| 自适应图标 `mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml` | 背景由 `@color/primary` 改为 `@color/icon_bg`，前景指向新矢量，新增 `monochrome` 层 |
| 颜色 `values/colors.xml` | 新增 `icon_bg = #FDF3D4`（奶油底色，浅色 / 深色模式共用） |
| 版本信息 | `app/build.gradle.kts` 升至 `versionCode 7` / `versionName "1.4.1"`；设置页版本文案与 `ActivitySmokeTest` 断言同步为 1.4.1 |
| 应用内界面 | 未改动，仍为蓝色 Material 主题；图标只影响桌面与系统设置中的启动图标显示 |

### 文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 修改 | `res/drawable/ic_launcher_foreground.xml` | 用保险柜 + 金条矢量替换原白色徽标 |
| 新增 | `res/drawable/ic_launcher_monochrome.xml` | Android 13+ 单色主题图标 |
| 修改 | `res/mipmap-anydpi-v26/ic_launcher.xml`、`ic_launcher_round.xml` | 更换背景色引用并加入 `monochrome` 层 |
| 修改 | `res/values/colors.xml` | 新增 `icon_bg` 颜色 |
| 修改 | `app/build.gradle.kts` | `versionCode 7`、`versionName "1.4.1"` |
| 修改 | `res/layout/page_settings.xml` | 设置页版本文字改为 v1.4.1 |
| 修改 | 测试 `ActivitySmokeTest.kt` | 版本断言改为 1.4.1 |
| 更新 | `README.md`、`CHANGELOG.md` | 版本、APK 体积、图标说明与真机核对项 |

### 兼容性与验证

- 位图资源：minSdk 为 26（Android 8.0），全版本使用 `mipmap-anydpi-v26` 自适应图标，不需要各密度 PNG。
- 构建：`gradlew.bat assembleRelease` 成功，产物 `AutoLedger-v1.4.1.apk` 192,093 字节；覆盖安装同签名旧版本即可升级，数据库保持 v2。
- APK 校验：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.4.1 / versionCode 7`，权限仍为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（不含 INTERNET）；`aapt2 dump xmltree` 确认 `ic_launcher` 与 `ic_launcher_round` 均含 `background`（`color/icon_bg`）、`foreground`（`ic_launcher_foreground`）、`monochrome`（`ic_launcher_monochrome`）三层。
- 单元测试：116 个用例全部通过（0 失败 / 0 错误 / 0 跳过）；`ActivitySmokeTest` 版本断言已更新为 1.4.1。
- 真机环节：桌面图标在圆形 / 圆角方形遮罩下的显示、Android 13+ 主题图标着色效果，需要在真机桌面确认。

---

## v1.4.0 移除无障碍功能（历史版本）

| 项目 | 内容 |
|---|---|
| 应用名称 | 自动记账（AutoLedger） |
| 版本变更 | v1.3.0（versionCode 5）→ **v1.4.0（versionCode 6）** |
| 变更类型 | 功能移除（无障碍 / 页面采集）、界面与配置精简 |
| 数据库 | 保持 v2，无表结构变化 |
| 产物 | `AutoLedger-v1.4.0.apk`（189,013 字节，v2 签名） |
| 日期 | 2026-12-28 |

### 一、变更概述

按需求**取消无障碍功能**。本版删除无障碍服务与页面采集、页面解析的全部代码、资源、清单声明和界面入口；自动采集只保留**通知监听**一条通道（微信支付、支付宝、14 家银行动账通知）。后台保活指引、电池优化白名单与运行日志保留，历史数据与已写入的旧版页面采集记录不受影响。

### 变更前后对照

| 对比项 | 变更前（v1.3.0） | 变更后（v1.4.0） |
|---|---|---|
| 自动采集通道 | 通知监听 + 无障碍页面采集 | **仅通知监听** |
| 无障碍服务 | `PayAccessibilityService`，清单声明 `AccessibilityService` | 已删除，清单不再声明 |
| 需开启的系统权限 | 通知使用权、无障碍服务、电池优化白名单 | 通知使用权、电池优化白名单（两项） |
| 设置页权限项 | 含「无障碍服务」状态行 | 仅通知使用权、电池优化等本地权限项 |
| 设置页保活区块 | 「无障碍防关闭」（含连接 / 断开 / 异常诊断） | 「后台保活与运行日志」（无诊断文本） |
| 首页运行状态 | 显示无障碍、通知监听等多通道状态 | 仅「通知监听 · 微信 · 支付宝」 |
| 首页权限提示条 | 无障碍未开也会提示 | 不再检测、不再提示无障碍 |
| 首次引导弹窗 | 三项权限 | 两项权限（通知使用权、电池优化白名单），正向按钮直接跳转通知使用权设置 |
| 旧版页面采集记录 | 采集方式显示「页面采集」 | 记录保留，显示「页面采集（旧版）」 |
| 运行日志 | 记录无障碍连接 / 断开 / 页面读取 | 不再记录上述事件，其余日志照旧 |
| 数据库 | v2 | v2（无变化） |

### 二、移除内容

### 2.1 无障碍与页面采集代码

- 删除 `service/PayAccessibilityService.kt`：不再监听微信 / 支付宝窗口事件，不再遍历节点树、读取页面文本。
- 删除 `parse/PageParsers.kt`：删除微信 / 支付宝账单详情页文本解析逻辑。
- 删除 `parse/TimeTextParser.kt`：页面文本中的交易时间解析逻辑一并删除。
- 删除 `res/xml/accessibility_service_config.xml` 与 `res/drawable/ic_accessibility.xml`。
- 删除 `strings.xml` 中的无障碍服务名称、描述等文案。
- `AndroidManifest.xml` 移除原无障碍服务的 `<service>` 声明与 `BIND_ACCESSIBILITY_SERVICE` 权限绑定；清单元件仅剩通知监听服务与前台保活服务。

### 2.2 权限与检测逻辑

- `core/PermissionHelper.kt` 移除 `isAccessibilityEnabled()`、`openAccessibilitySettings()`；保留电池优化直请求、厂商自启动入口、应用详情跳转。
- `App.kt` 的 `Prefs` 移除无障碍连接 / 断开 / 最近异常摘要等诊断字段（崩溃仍写入运行日志）。
- `service/KeepAliveService.kt` 仅按通知使用权是否开启决定是否保活，不再判断无障碍状态。

### 2.3 界面与诊断展示

- 设置页：移除「无障碍服务」权限行；删除无障碍连接时间、断开时间 / 原因、最近异常等诊断文本；原「无障碍防关闭」区块更名为「后台保活与运行日志」。
- 首页：运行状态行只保留通知监听、微信、支付宝；移除无障碍状态与无障碍未开启的提示条；电池优化提醒仍保留。
- 首次引导：只说明通知使用权与电池优化白名单两项权限，不再引导开启无障碍。
- 保活指引弹窗：重写为通知监听保活指引（覆盖安装 / 强行停止 / 厂商省电策略 / 电池白名单），保留「自启动 / 后台管理」与「应用详情」入口。
- 通知监听与保活服务的名称 / 常驻通知文案保持通知采集语义（如「自动记账 · 支付通知采集」），不含无障碍表述。

### 2.4 运行日志

- 不再记录无障碍服务连接、断开与页面读取事件。
- 仍记录：应用启动、崩溃、通知监听连接 / 断开、通知解析与忽略、入库结果、账单导入 / 导出、预算修改、数据清空。

### 三、保留与兼容内容

- **通知监听自动采集不变**：微信支付、支付宝、14 家银行动账通知的解析、去重、自动入账 / 待确认、分类规则均沿用 v1.3.0 逻辑。
- **账单导入不变**：设置 → 账单导入，仍支持应用备份 CSV、微信账单 CSV、支付宝新旧版账单 CSV，编码识别与预览去重不变。
- **其他功能不变**：手动记一笔、疑似重复提示、退款 / AA 回款关联、AA 分摊人数、月度预算与预算方式、商家统计与别名合并、统计图表、深色模式、CSV 备份恢复。
- **后台保活不变**：`KeepAliveService` 前台服务、通知监听重连后尝试拉起保活、电池优化白名单直请求、厂商自启动入口均保留。
- **历史数据兼容**：数据库仍为 v2，无升级迁移；旧版页面采集写入的记录（采集方式 `PAGE`）保留，交易详情与待确认编辑页显示「页面采集（旧版）」，其数据可正常查看、编辑、统计与导出。
- **升级方式**：使用同一签名证书，v1.4.0 可直接覆盖安装 v1.0.0–v1.3.0，账目、规则、关键词与主题设置全部保留。

### 四、文件改动清单

| 类别 | 文件 | 说明 |
|---|---|---|
| 删除 | `service/PayAccessibilityService.kt` | 无障碍服务主体 |
| 删除 | `parse/PageParsers.kt` | 页面文本解析器 |
| 删除 | `parse/TimeTextParser.kt` | 页面时间文本解析器 |
| 删除 | `res/xml/accessibility_service_config.xml` | 无障碍服务配置 |
| 删除 | `res/drawable/ic_accessibility.xml` | 无障碍图标 |
| 删除 | 测试 `KeepAliveDiagTest.kt`（2 用例） | 无障碍诊断相关测试 |
| 修改 | `AndroidManifest.xml` | 移除无障碍服务声明 |
| 修改 | `App.kt` | 移除无障碍诊断字段，保留崩溃写运行日志 |
| 修改 | `core/PermissionHelper.kt` | 移除无障碍检测与跳转方法 |
| 修改 | `service/KeepAliveService.kt` | 仅按通知使用权判断保活 |
| 修改 | `ui/MainActivity.kt` | 首页状态 / 横幅、设置页、首次引导、保活指引移除无障碍；`Origin.PAGE` 显示「页面采集（旧版）」 |
| 修改 | `ui/PendingEditActivity.kt` | `Origin.PAGE` 显示「页面采集（旧版）」 |
| 修改 | `res/layout/page_home.xml` | 默认状态文案改为通知监听 / 微信 / 支付宝检测中 |
| 修改 | `res/layout/page_settings.xml` | 移除无障碍行与诊断块，区块更名，版本文字更新为 1.4.0 |
| 修改 | `res/values/strings.xml` | 删除无障碍文案，更新保活相关表述 |
| 修改 | `app/build.gradle.kts` | `versionCode 6`、`versionName "1.4.0"` |
| 修改 | 测试 `ActivitySmokeTest.kt`、`BillImportAndLogTest.kt` | 无障碍控件断言替换为通知监听断言，版本断言更新为 1.4.0 |
| 修改 | 测试 `ParseEnginesTest.kt`、`ParserBasicsTest.kt` | 删除 `PageParsersTest`（14 用例）、`TimeTextParserTest`（4 用例） |
| 新增 | 测试 `KeepAliveSettingsTest.kt`（3 用例） | 首启引导、设置页与保活指引、首页状态与电池优化跳转 |
| 更新 | `README.md` | 版本号、1.4.0 变更说明、权限步骤、测试统计与真机清单同步 |

### 五、验证情况

- **单元测试**：英文副本路径执行 `gradlew testDebugUnitTest`，`BUILD SUCCESSFUL`，**116 个用例全部通过**（v1.3.0 为 133 个；删除 20 个无障碍相关用例、新增 3 个用例）。
- **构建**：工作区路径执行 `gradlew.bat assembleRelease` 成功，开启 R8 压缩与资源裁剪。
- **APK 校验**：`apksigner verify` 通过（v2 签名，证书 `CN=AutoLedger`）；`aapt2 dump badging` 确认 `versionName 1.4.0 / versionCode 6`，权限为 `POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，不含 `INTERNET`；清单仅剩 `PayNotificationListener` 与 `KeepAliveService` 两个服务，无 `AccessibilityService`。
- **源码残留检查**：`app/src/main` 下已无 `Accessibility`、`无障碍`、`PageParsers`、`TimeTextParser` 引用。

### 六、升级后注意事项

1. 覆盖安装后无需再开启无障碍；系统无障碍列表中可能残留旧条目「自动记账 · 支付页面采集」，手动关闭即可，应用已不再使用。
2. 因不再读取支付页面，通知中缺少的商户名、支付方式等字段不会自动补全，相关记录会进入「待确认」；请在「待确认」页编辑确认，或用「手动记一笔」「账单导入」补录。
3. 首次引导只提示通知使用权与电池优化两项；请确保通知使用权已开启、电池优化已加入白名单，并按需在厂商设置中允许自启动。
4. 仍待真机核对：覆盖安装后的设置页 / 首页状态显示、首次引导跳转通知使用权、保活指引弹窗与电池优化弹窗、旧版 `PAGE` 记录文案、系统无障碍列表残留条目可手动关闭。

### 七、回退方式

项目目录保留了 `AutoLedger-v1.3.0.apk`（197,282 字节，同签名，数据库同为 v2）。如需回退：

- 保留数据：`adb install -r -d AutoLedger-v1.3.0.apk`（同签名、数据库版本一致）；
- 或卸载后安装 v1.3.0（本地数据会清空）。

### 附：版本沿革

| 版本 | versionCode | 主要内容 |
|---|---|---|
| v1.0.0 | 1 | 离线自动记账初版：通知监听 + 无障碍页面采集、CSV 备份 |
| v1.1.0 | 2 | Material 风格改版：四标签、趋势图、分组、搜索筛选、深色模式 |
| v1.2.0 | 3 | 手动记一笔、疑似重复、退款 / AA 关联、预算与今日可花、商家排行、14 家银行通知、支付平台主动同步 |
| v1.2.1 | 4 | 无障碍服务防关闭加固与诊断（历史版本） |
| v1.3.0 | 5 | 取消主动同步，新增微信 / 支付宝账单 CSV 导入与运行日志 |
| v1.4.0 | 6 | 移除无障碍功能，仅保留通知监听；保活与运行日志保留，历史数据兼容 |
| v1.4.1 | 7 | 新应用图标初版：离线自绘保险柜 + 金条矢量自适应图标（构图与参考图差异较大） |
| **v1.4.2** | **8** | **按参考图构图与配色重绘启动图标：圆型金库门、多层内圈、堆叠金条、橙色把手与楔形门闩** |
