# 阶段 A · 验证批记录

2026-11-13 执行完毕。三项验证全部通过，**技术路线成立**（roadmap 第五节风险 #1 解除）。

## 结果一览

| 验证项 | 结果 |
|---|---|
| KMP 工程骨架（shared / androidApp / desktopApp） | ✅ 三模块全部编译通过，`androidApp-debug.apk` 产出 |
| QuickAdd Java→Kotlin + 25+1 用例 JVM 单测 | ✅ 26/26 全绿（毫秒级，`--offline` 可跑） |
| Windows 空窗口 + 中文 IME（微软拼音） | ✅ 组合、候选框跟随、上屏全部正常 |

## 版本组合（定稿依据）

| 组件 | 版本 | 备注 |
|---|---|---|
| Kotlin | 2.2.21 | compose 插件同版号（`org.jetbrains.kotlin.plugin.compose`） |
| Compose Multiplatform | 1.9.0 | 见下方坑 #1：不是最新 1.12.x |
| material3 | 1.9.0 | 与 CMP 1.9.0 同版号配对 |
| AGP | 8.7.3 | 旧工作区缓存已有 |
| Gradle | 8.9 | 离线发行版已有 |
| kotlinx-datetime | 0.8.0 | shared 以 `api` 外露（`TimeZone` 在 QuickAdd.parse 公开签名里） |

## 踩坑记录

1. **CMP 1.10–1.12 与 AGP 8.7 不兼容**：androidx compose 1.12.x 线的 AAR 元数据要求 AGP 9.1+。CMP 1.9.0 的 androidx 依赖仍在 AGP 8.x 时代，故锁定 1.9.0。升 CMP 到 1.10+ 必须连 Gradle + AGP 一起升。
2. **material3 从 1.10 起拆独立版本线**：`org.jetbrains.compose.material3:material3` 不再跟 CMP 版号（1.10.0/1.11.0/1.12.0 稳定版根本不存在）。插件内置映射的权威来源是 `compose-gradle-plugin` 的 class 常量池（grep 可查，CMP 1.12.2 ↔ material3 1.9.0）。
3. **CMP 构件的类命名空间是 `androidx.compose.*`**：Maven 坐标 `org.jetbrains.compose.*`，但 import 一律写 `androidx.compose.*`（桌面专有的 `ui.window` 也是）。
4. **kotlinx-datetime 0.8 的 `month` 返回 Month 枚举**：弃用提示说 `monthNumber` 弃用改用 `month`，但 `month` 是枚举不能进 `%d` 格式化；格式化场景保留 `monthNumber`/`dayOfMonth`（弃用警告无害）。
5. **kotlin.time.Instant 是 ExperimentalTime**：kotlinx-datetime 0.7+ 底层切到 kotlin.time.Instant，commonMain 需要 `@file:OptIn(ExperimentalTime::class)`。
6. **PowerShell 5.1 对无 BOM 的 UTF-8 脚本按 ANSI 读**：脚本里有中文时要么存成带 BOM 的 UTF-8，要么脚本内只用 ASCII。

## IME 验证（风险 #1，一票否决项）

方法：真实键盘事件（SendInput 注入拼音键流），微软拼音在组合态、上屏态分别截屏取证。截图是验收当时的临时产物、已不入仓，下列文件名仅作记录标识：

- `1-window.png`：空窗口 + 输入框（自动聚焦），标题「意栖 · 阶段 A 验证窗」，标语「想法有落脚处」。
- `2-composition.png`：输入框内出现组合串 `ming'ian`（微软拼音分段下划线），**候选条跟随光标渲染在输入框正下方**（1明天 2今天 3名…）。组合/候选框跟随 ✓
- `7-pass2-final.png`：数字键显式选词上屏「明天夏午3点开会」，解析预览实时联动：标题「夏午 开会」、时间「11月14日 03:00」（明天→+1 天、裸 3 点→03:00，与解析器语义一致）。上屏 + shared 解析链路 ✓

附注：
- 「夏午」而非「下午」是 IME 词频预测行为，与 Compose/IME 集成无关；真人选词不受影响。
- 本机 zh-CN 只启用了美式键盘 + 系统拼音 IME 一个提示（`Get-WinUserLanguageList` 只列出一项），搜狗未装；如需搜狗复测，装好后按同样方法再跑一遍即可。
- 测试脚本要点：无 BOM 编码坑（坑 #6）、`SetForegroundWindow` 需 AttachThreadInput 技巧、WScript SendKeys 的空格是字面 `" "` 而非 `{SPACE}`。

## 构建与测试命令

```bash
JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot" \
GRADLE_USER_HOME="F:\01-Program\TickTick\.gradle-user" \
"F:\01-Program\TickTick\.tools\gradle-8.9\bin\gradle.bat" -p "F:\20_projects\yiqi" \
  :shared:jvmTest :androidApp:assembleDebug :desktopApp:compileKotlin --offline
```

桌面窗口：`... gradle.bat -p "F:\20_projects\yiqi" :desktopApp:run`。

首次拉依赖需去掉 `--offline`（KMP/CMP 依赖已一次性补进 `.gradle-user` 缓存，之后恒可离线）。
