# yiqi 迁移路线图

KMP 重写的完整计划。决策依据与旧项目背景见 `AGENTS.md` 与 `docs/legacy.md`。

## 一、现状与目标

- 旧版：`F:\01-Program\TickTick`，纯 Java 安卓单机版 v0.23（DB v11：tasks/lists/series/reminders/subs/tags/notes/attachments，ZIP 备份），已冻结。
- 目标：KMP 三模块，Android + Windows 双端，业务层一份代码；后续可扩 iOS/Linux，同步与账号按阶段叠加。
- 数据连续性：备份 ZIP 格式（`app=yiqi`）两代通用，是第一阶段的"同步协议"。

## 二、目标架构

```
┌─ shared（KMP，一份代码两端跑）──────────────────┐
│  QuickAdd     中文解析（25 用例随迁，JVM 单测）   │
│  Recurrence   occurrence() 月末/夏令时数学        │
│  Reminds      提醒偏移                            │
│  Store        SQLDelight：SQL 即源码，schema 一份 │
│  Backup       ZIP 备份读写（data.json + media/）  │
│  主题令牌      Pal 语义色表                        │
└─────────────────────────────────────────────────┘
   ↓ expect/actual 平台层
┌─ android ──────────────┐  ┌─ desktop (JVM) ────────────────┐
│ Compose（即 Jetpack    │  │ Compose Desktop                 │
│ Compose）              │  │ 闹钟 → 托盘常驻 + Scheduler     │
│ setAlarmClock / 强提醒 │  │ 通知 → Toast 库                 │
│ 锁屏全屏 / JobScheduler│  │ 自启 → 注册表 Run 键            │
│ 开机广播恢复           │  │                                 │
└────────────────────────┘  └─────────────────────────────────┘
```

同步「事实」（任务/清单/规则/记事），不同步「派生状态」（闹钟、通知、series.cursor）——每端各自调度。这是旧版已验证的架构原则，延续。

## 三、组件选型

| 关注点 | 选型 | 说明 |
|---|---|---|
| UI | Compose Multiplatform | 旧版手写 View 的路子与声明式自绘风格一致；日历 Timeline 用 `Canvas {}` 平移 |
| 数据库 | SQLDelight 2.x | 旧版手写 SQL 无缝迁移；驱动 Android SQLite / JDBC(xerial) 各接各的 |
| JSON | kotlinx.serialization | 备份 v2 进 shared，两平台一个序列化器 |
| 偏好 | DataStore 或自封 KeyValueStore 接口 | expect/actual |
| 测试 | 业务层 JVM 单测 | 旧版模拟器套件里的解析/规则用例平移，毫秒级 |

## 四、迁移路径（四阶段）

1. **阶段 A · 验证批（先做，约一个周末）**
   - KMP 向导建工程（Android + Desktop targets）
   - `QuickAdd` Java→Kotlin 转换进 shared，25 个解析用例改 JVM 单测跑绿
   - Windows 空窗口 + 输入框试中文 IME（微软拼音/搜狗上屏、候选框跟随）
   - **两项全绿 = 技术路线成立**；IME 不过则 fallback C#/WPF（Kotlin→C# 机械转换）
2. **阶段 B · shared 补齐**
   - Recurrence / Reminds / Backup(ZIP) / SQLDelight schema（以旧库 v11 为起点）平移
   - 旧版 `CoreInstrumentation` 的断言改写为 JVM 单测 + Android 仪器测试两层
   - 注意：同步地基（六表 uuid / updated_at / lists.series 墓碑扩展）做进新 schema，不在旧库上补——旧版停在 v11 当稳定版
3. **阶段 C · Android 端 Compose 重写（已完成并持续打磨定稿）**
   - 对照旧 README「已实现」清单逐屏验收，并完成三域模型收敛、闹钟级强提醒与 `JobScheduler` 兜底巡检、柔彩大圆角界面 + 「小栖」动静态双模式、原生卡片删除粒子消散引擎（详见 `docs/phase-c.md`）
   - 旧版安装身份不同（包名要换），首次用备份导入迁移数据
4. **阶段 D · Windows 端**
   - Compose Desktop UI + expect/actual；官方插件出 MSI（内置 JRE，~50MB）
   - 提醒：v1 托盘常驻 + ScheduledExecutor；进阶做开机自启 + 计划任务兜底
   - 全局快捷键（JNA RegisterHotKey，对应旧版「记一笔」快捷方式）

每个阶段独立可用、可停。

## 五、风险清单（按优先级）

1. **Compose Desktop 的 Windows 中文 IME**——最大不确定点，阶段 A 第一天验证。核心交互就是中文快速添加，IME 可靠性一票否决。
2. **Windows 托盘与通知**：Compose Desktop 无自带托盘，用 JNA 系库（dorkbox SystemTray/Notify），工作量不大但要试。
3. **关窗后的提醒**：Windows 没有 AlarmManager，v1 靠托盘常驻。
4. **安装包体积**：内置 JRE ~50MB，单机工具可接受。

## 六、同步规划（Windows 版之后）

| 方案 | 做法 | 结论 |
|---|---|---|
| 文件互通 | Windows 版读写同一备份 ZIP；云盘/手动导出导入 | **第一阶段就做**，成本≈0 |
| 云盘目录自动同步 | 约定文件 + 两端检测 | 不做——云盘冲突文件行为不可控 |
| 小型同步服务 | push/pull 增量（updated_at watermark），服务端 LWW 裁决 | 第二阶段，Cloudflare Workers + D1（D1 即 SQLite，SQL 心智无缝） |

数据模型地基（做进新 schema）：六表加 `uuid`（行身份）、`updated_at`（LWW 裁决）、墓碑扩展到 lists/series（旧版只有 tasks 有软删）。重复实例不发 uuid——`(series_uuid, slot)` 自然键幂等去重，这是旧版设计的优点。

## 七、账号规划（多人使用时）

- **文件互通阶段不需要账号**——每个人的文件/目录就是身份。
- 服务阶段推荐：**邮箱 + 验证码登录**（免费、可恢复），新设备用**配对码**加入（已登录设备出示或邮箱兜底）。账号 = UUID，服务端所有表挂 `account_id` 分区。
- 不推荐：短信验证码（成本+资质）、微信 OAuth（个人开发者难申请）、Google（国内不可用）。
- 可选加分：端到端加密（数据密钥本地生成，账号密码派生 KEK 包裹后服务端只存密文）。账号设计阶段要留出「服务端只存不透明 blob」的余地。
- **明确不做**：多人共享同一份清单（协作系统复杂度，与单机哲学冲突）。

## 八、冲突处理规则（提前定死）

| 场景 | 规则 |
|---|---|
| 两端改同一字段 | `updated_at` 新者胜（LWW），按行不做字段级合并 |
| 一端删、一端改 | 删除胜（墓碑时间戳比较） |
| 两端各建任务 | uuid 不同，各自插入 |
| 重复实例 | `(series_uuid, slot)` 幂等去重 |
| series.cursor | 不同步，由实例反推 max(slot)+1 |
| 闹钟/通知 | 不同步，每端各自调度 |
