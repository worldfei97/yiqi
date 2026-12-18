## 改动摘要

- 做了什么：
- 为什么：

## 影响平台

- [ ] Windows 桌面端（desktopApp）
- [ ] Android 客户端（androidApp）
- [ ] 共享核心（shared）
- [ ] 自托管服务端（server）
- [ ] 文档 / 构建 / 工作流 / 发布脚本

## 版本与数据兼容性

- 涉及版本号变化：是 / 否（当前源码版本 1.0.0；Schema v9；Backup v19；同步协议 v2）
- 数据库 Schema / 迁移：无 / 有（请说明）
- 离线备份格式：无 / 有（请说明兼容范围）
- 同步协议 / 服务端兼容：无 / 有（请说明）
- 是否影响旧版恢复保护或项目归属：否 / 是（请说明）

## 测试证据

- [ ] `scripts/doc-check.ps1`（改动文档时）
- [ ] `scripts/yaml-check.ps1`（改动工作流/模板时）
- [ ] `:\shared:jvmTest`
- [ ] `:server:test`
- [ ] `:desktopApp:test`
- [ ] `:androidApp:assembleDebug`
- [ ] `scripts/verify.ps1` 或 e2e 脚本
- 实际执行的命令与结果摘要（不贴完整日志）：

## 界面变化

- 是否修改界面：否 / 是
- 若修改，已检查：`840×580` 深色 / `1024×768` 浅色（或说明无法执行原因）
- 证据说明（离屏渲染/隔离数据/虚构演示数据；**不要把验收截图、APK、MSI、ZIP、日志或真实数据提交入库**）：

## 检查清单

- [ ] 已保留原有接口、快捷键、布局、数据与交互行为（或说明有意变更）
- [ ] 未删除测试、未放宽断言、未跳过失败用例
- [ ] 未提交 `keystore.properties`、`*.keystore`、`local.properties`、`dist/`、`build/`、备份 ZIP、数据库或令牌
- [ ] 未使用 Android connected 任务或触碰真实用户数据
- [ ] 文档已同步更新（README / docs/README / 相关指南）
