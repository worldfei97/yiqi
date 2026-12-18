# 发布流程（Windows 优先 · 受控草稿）

> 本轮只提供可演练的发布工作流与本地脚本，**不会**自动公开发布、创建标签或覆盖已有 Release。实际打标签与发布由维护者在确认全部测试通过后单独操作。

## 1. 版本口径

本次首发使用 `v1.0.0`。历史 `v1.1.0` 和 `v1.2.0` 标签保留，不得重写。后续补丁可使用 `v1.0.1` 等未占用编号。发布时按实际发布时间和指定版本核对下载入口，不能按最大版本号选择历史包。

版本统一来自 `gradle.properties`：

```properties
yiqi.version=1.0.0
yiqi.packageVersion=1.0.0
yiqi.versionCode=14
```

- Android `versionName = yiqi.version`、`versionCode = yiqi.versionCode`，正式包命名 `yiqi-<yiqi.version>.apk`。
- Windows MSI 由自定义打包任务按 `packageVersion` 去掉末尾 `.0` 命名，即 `1.0.0` → `yiqi-1.0.msi`。
- 对外发布统一命名在**独立的打包输出目录**中完成（不使用 `dist/`，也不破坏 `e2e/artifacts-e2e.ps1` 的现有路径）：
  - `yiqi-<version>-portable-win-x64.zip`
  - `yiqi-<version>.msi`（有 WiX 时）
  - `yiqi-<version>.apk`（仅签名验证通过的正式包）
  - `SHA256SUMS.txt`

## 2. 本地脚本

| 脚本 | 作用 |
|---|---|
| `scripts/release/validate-release.ps1` | 校验版本格式、与 `gradle.properties` 一致、标签格式 `v<version>`、草稿模式下标签已存在且指向当前提交；生成发布说明草稿 |
| `scripts/release/pack-windows.ps1` | 基于 `:desktopApp:createDistributable` 产物打包便携 ZIP（exe + app + runtime），可复制 MSI 与已验签 APK，生成 `SHA256SUMS.txt` 与发布说明，解压到临时目录复核文件与哈希 |
| `scripts/release/rehearse-release.ps1` | 一键演练：调用上述脚本完成打包与校验，并构造版本不匹配、缺文件、校验和不符、非法标签等反向样例确认失败保护生效 |

本地演练：

```powershell
.\gradlew.bat :desktopApp:createDistributable :server:installDist
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release\rehearse-release.ps1
```

本地演练只生成 Windows 便携包。默认结果位于 `build/reports/verify/release-rehearsal/`，已有目录时会另建子目录。重新打包会对比演练指定的应用目录和 ZIP 内容，保留旧报告。单独使用 `pack-windows.ps1` 时请指定空的输出目录。只有显式传入 `-MsiPath` 或 `-SignedApkPath` 才会加入对应附件，避免混入以前的构建。正式 APK 需要通过 apksigner 签名验证和 aapt 包名、版本、调试标记检查。发布前另行核对签名证书与上一个正式版本一致。

## 3. GitHub Actions 工作流 `.github/workflows/release.yml`

- **触发**：仅 `workflow_dispatch` 手动触发。
- **输入**：
  - `version`：不带 `v` 的版本号，必须与 `gradle.properties` 的 `yiqi.version` 一致；
  - `tag`：可选；格式必须为 `^v\d+\.\d+\.\d+$` 且等于 `v<version>`；
  - `mode`：默认 `dry-run`（只产出构建附件，不依赖真实标签、无远端写操作）；`draft` 为受控草稿模式。
- **权限**：工作流顶层 `permissions: contents: read`；只有 `draft-release` 作业单独声明 `contents: write`，只允许在 master 分支手动选择草稿模式，且在其他作业全部成功后才运行。打包后再次核对远端标签指向、同名草稿与附件哈希，查询失败时停止。
- **draft 模式门槛**：显式选择 `draft` + `tag` 非空且格式合法 + `tag == v<version>` + 仓库中存在该标签且指向本次构建提交 + 版本与 `gradle.properties` 完全匹配 + Linux 共享/服务端/Android Debug 测试与 Windows 桌面测试全部通过。
- **禁止事项**：不创建标签、不公开/覆盖已有 Release、不在 `run` 中直接拼接 `${{ inputs.* }}`（通过环境变量传入脚本）；若同名 Release 已存在则直接失败。
- **产物**：便携 ZIP 与 `SHA256SUMS.txt` 为第一目标；有 WiX 时额外构建并统一命名 MSI；Android 持续执行 Debug 构建，正式 APK 只有在存在签名环境且 `apksigner verify` 通过时才作为附件；缺少签名环境时在发布说明中写明「已跳过」，绝不用 Debug 包冒充正式包。

## 4. 维护者发布清单

1. 确认主分支 CI 全绿，本地 `scripts/verify.ps1` 通过。
2. 在 GitHub 确认仓库设置：Actions 权限、分支保护、私密漏洞报告（见 [SECURITY.md](../../SECURITY.md)）。
3. 若仍有旧 Release（如 v1.1.0）位于顶部，先编辑其说明顶部加入旧包风险警示（文案见本轮验收报告）。
4. 如需在确认素材授权前准备草稿，使用 GitHub 的未公开 Release 草稿，目标指向验收通过的源码提交。仅上传经过校验的附件，保留历史标签，不提前推送新标签。公开前更新草稿中的授权、验证结论和升级提示。
5. 采用已有标签的自动化流程时，完成授权与公开标签审批后再执行以下步骤。
   - 手动运行 `Release` 工作流，`mode=dry-run`，检查下载的工作流附件与 SHA-256；
   - 在受控环境验证 MSI 全新安装与覆盖升级、Android 正式 APK 签名连续性；
   - 由维护者创建标签 `v1.0.0` 并推送（Workflow 本身不会创建标签）；
   - 手动运行 `Release` 工作流，`mode=draft`、`tag=v1.0.0`，生成 Release 草稿；
   - 在草稿中核对文件名、平台、升级提示、已知限制与校验和，确认无误后再手动发布。
6. 发布后以未登录访客视角重新下载校验，再更新中文/英文首页的版本提示与下载入口。

## 5. 设计说明与已知限制

- Windows 端 MSI 打包脚本 `packageYiqiMsi` 仍输出 `yiqi-1.0.msi`（兼容既有 e2e 契约）；发布目录中复制为 `yiqi-1.0.0.msi`。
- 便携包不含 MSI 安装向导；MSI 需要本机 WiX Toolset 3.11+（`WIX_PATH` 或 `PATH`）。CI 的 `windows-latest` 未预装 WiX 时，MSI 构建将按「不可用」跳过并在说明中标注，不伪造产物。
- Android 签名需要 `keystore.properties` 与 `.keystore`，二者均已 `.gitignore`，不会出现在日志或上传附件中。
