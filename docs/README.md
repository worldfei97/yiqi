# 意栖文档导航

意栖（yiqi）的文档按读者分为三类。当前版本：源码 `1.0.0`、数据库 Schema v9、离线备份 schema 19、同步协议 v2。**1.0.0 尚未发布安装包**，请先阅读[版本提示](../README.md#版本提示)。

## 普通用户

- [Windows 入门与多项目实例](user/windows-getting-started.md)：从源码运行或自行打包、四域速览、用「搬家 / 产品发布 / 学习」三个示例串起捕获想法、转项目待排期任务、拆步骤、排期与日历。
- [备份与迁移](user/backup-and-migration.md)：ZIP 离线备份、滚动自动备份、升级前快照、旧包风险与恢复路径。
- [Windows 端多项目管理指南](windows-project-management.md)：五视图、状态看板、待规划隔离、模板、关联记事、删除与归档规则。
- [Windows 端数据迁移与跨端兼容性指南](windows-migration.md)：Schema v4/v6/v7/v8/v11 → v9、旧包受损记录的识别与保护、Backup v13–v19、协议 v2 混用保护与跨端恢复。
- [Windows 端 UI 设计与交互规范（Phase 3–6）](windows-ui-guidelines.md)：窗口下限 `840 × 580`、四档断点、拖拽布局、快捷键与对比度规范。
- [Windows 桌面端 UI/UX 优化与信息层级重构](desktop-ui-refinement.md)：视觉降噪、侧栏与工具栏重构、按需筛选、项目资料抽屉、记事专注写作模式、设置分类导航与功能入口迁移对照。

## 自托管者

- [服务端部署与升级](self-hosting/deployment.md)：`server`（`yiqi-sync`）本地运行、Docker / Compose 部署、端口与数据卷、环境变量、健康检查、升级与备份恢复。
- [离线备份与自托管同步架构](architecture/overview.md#4-数据流与同步)：备份、同步协议 v2 与安全边界。

## 贡献者

- [贡献指南](../CONTRIBUTING.md)：环境、四模块边界、测试选择、禁止事项与提交说明。
- [开发环境](development/setup.md)：JDK 17、Android SDK 35、Gradle Wrapper、离线构建。
- [测试与验证](development/testing.md)：JVM 单测、分层 E2E、本地统一验证入口、文档与 YAML 检查、仪器测试纪律。
- [发布流程](development/release.md)：Windows 便携 ZIP、MSI、签名 APK 与受控草稿发布工作流。
- [架构总览](architecture/overview.md)：四个 Gradle 模块、数据流、Schema v9、Backup v19、协议 v2。Mermaid 架构图见文内。
- [第三方说明](../THIRD_PARTY_NOTICES.md) · [安全反馈](../SECURITY.md) · [变更日志](../CHANGELOG.md) · [英文首页](../README_EN.md)

## 历史记录

以下文档保留原有路径与内容，仅作历史参考，不再代表当前版本的行为：

- [历史归档索引](archive/README.md)
- [路线图与阶段记录](roadmap.md)
- [Android 端 UI/UX 巡检记录（历史）](android-ui-ux-polish.md)
- [Windows 桌面端 UI 与交互规范（v1.0/v1.2 历史基线）](desktop-ui-ux-polish.md)
- [3D 桌宠渲染（VRM）架构与取舍](pet3d.md)
- [旧版单机安卓记录](legacy.md)
- [阶段 A](phase-a.md) · [阶段 B](phase-b.md) · [阶段 C](phase-c.md) · [阶段 D](phase-d.md)

> 说明：文档检查脚本 `scripts/doc-check.ps1` 会校验本地链接、锚点、图片、路径大小写与关键版本说明；历史文档仅校验链接/图片，当前文档同时校验版本口径。
