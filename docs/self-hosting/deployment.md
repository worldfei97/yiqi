# 自托管服务端部署与升级

`server` 模块是可选的 `yiqi-sync` 轻量同步服务端（Kotlin JVM 17 + `jdk.httpserver` + SQLite WAL）。客户端在不登录时完整离线可用；只有需要多端同步时才部署。

> 核对依据：仓库根目录 `Dockerfile`、`docker-compose.yml`、`server/build.gradle.kts`、`ServerConfig.kt`、`Database.kt`。下列端口、路径与环境变量均与这些文件逐项对应；未在 Docker 守护进程上实际执行镜像构建的条目会在验收报告中单独标注。

## 1. 本地运行（不使用 Docker）

```powershell
.\gradlew.bat :server:installDist
server\build\install\yiqi-sync\bin\yiqi-sync.bat
```

- 默认监听 `0.0.0.0:8742`，数据目录 `./data`。
- 健康检查：`GET http://127.0.0.1:8742/health`。
- 服务端数据库文件：`<YIQI_DATA_DIR>/yiqi-server.db`（SQLite WAL 模式）；媒体文件与自动生成的密钥位于同一数据目录（`/data/server.secret`）。
- 协议版本：`/api/v1/meta` 返回 `protocol = 2`、`min_protocol = 2`。

## 2. Docker / Docker Compose 部署

根目录 `Dockerfile` 为多阶段构建：

| 阶段 | 基础镜像 | 说明 |
|---|---|---|
| builder | `gradle:8.9-jdk17` | 只复制 `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties` 与 `server/`，不要求 Android SDK；执行 `gradle :server:installDist` |
| runtime | `eclipse-temurin:17-jre-alpine` | 安装目录 `/opt/yiqi-server`，数据目录 `/data`（属主 `yiqi`），`VOLUME ["/data"]`，`EXPOSE 8742`，`HEALTHCHECK` 访问 `/health`，入口 `/opt/yiqi-server/bin/yiqi-sync` |

`docker-compose.yml` 逐项核对：

| 配置 | 值 | 说明 |
|---|---|---|
| 服务名 / 容器名 | `yiqi-sync` | — |
| 镜像 | 本地构建 `yiqi-sync:latest` | `build.context: .`、`dockerfile: Dockerfile` |
| 端口映射 | `${YIQI_PORT:-8742}:8742` | 宿主机端口可通过 `YIQI_PORT` 覆盖，容器内固定 8742 |
| 环境变量 | `YIQI_HOST=0.0.0.0`、`YIQI_PORT=8742`、`YIQI_DATA_DIR=/data`、`YIQI_JWT_SECRET=${YIQI_JWT_SECRET:-}` | 密钥留空时服务端生成并持久化到 `/data/server.secret` |
| 持久化卷 | 命名卷 `yiqi-data` 挂载到 `/data` | 包含数据库、媒体与密钥；**备份此卷即可迁移** |
| 重启策略 | `unless-stopped` | — |

```bash
docker compose up -d --build
curl http://127.0.0.1:8742/health
docker compose logs -f yiqi-sync
docker compose down        # 默认保留 yiqi-data 卷
```

## 3. 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `YIQI_HOST` | `0.0.0.0` | 监听地址 |
| `YIQI_PORT` | `8742` | 监听端口（0–65535；非法值启动失败） |
| `YIQI_DATA_DIR` | `./data`（镜像中 `/data`） | 数据目录：`yiqi-server.db`、媒体、`server.secret` |
| `YIQI_JWT_SECRET` | 空（自动生成并持久化） | 令牌签名密钥；也可用 `YIQI_TOKEN_SECRET` 作为别名 |
| `YIQI_ACCESS_TTL_MS` | `3600000`（1 小时） | 访问令牌有效期 |
| `YIQI_REFRESH_TTL_MS` | `2592000000`（30 天） | 刷新令牌有效期 |
| `YIQI_MAX_MEDIA_BYTES` | `104857600`（100 MiB） | 单媒体大小上限 |

## 4. 备份与升级

1. **先备份**：停止写入（`docker compose stop yiqi-sync`）后备份 `yiqi-data` 卷（或 `YIQI_DATA_DIR` 整个目录）。SQLite 使用 WAL 模式，运行中直接复制文件可能丢失未 checkpoint 的事务；最稳妥是先停容器或在低峰停止服务后复制。
2. **获取新版本**：拉取/切换到包含目标版本源码的分支或标签，重新构建镜像 `docker compose build --no-cache`。
3. **升级数据库**：服务端启动时 `Database.initSchema()` 幂等执行 `CREATE TABLE IF NOT EXISTS` 并通过 `PRAGMA table_info` 对已有库 `ALTER TABLE` 补齐列（`projects.default_view`、`tasks.project_uuid/sort/exec_status/follow_up_date` 等），不会清空已有数据。升级前仍建议保留步骤 1 的备份。
4. **重启与验证**：`docker compose up -d`，访问 `/health` 与 `/api/v1/meta` 确认 `protocol = 2`。客户端需同步升级到协议 v2 版本；服务端会对 `protocol_version < 2` 的旧 Windows 客户端拒绝项目删除墓碑与任务解绑。
5. **恢复**：停止服务 → 用备份替换数据目录/卷内容 → 启动 → `/health` 检查。

## 5. 安全建议

- 通过 HTTPS 反向代理暴露服务，不要在公网明文 HTTP 上传令牌与媒体。
- 设置强随机 `YIQI_JWT_SECRET`；若留空，务必保护 `/data/server.secret`。
- 定期备份 `/data`；限制宿主机端口访问范围；不要将 `server.secret`、数据库或令牌提交到仓库或公开 Issue。
- 多账号数据在服务端按账号隔离，但请勿与他人共享同一账号。
