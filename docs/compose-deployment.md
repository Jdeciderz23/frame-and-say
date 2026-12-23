# Compose 部署与启动验证

[部署图源](../models/deployment.mmd) · [放大查看部署图](../models/previews/deployment.png) · [系统架构](03-architecture.md#系统架构)

![部署图。宿主机回环端口映射到 Compose 应用，Nginx 反向代理 Spring Boot，MySQL 与私有图片各使用一个持久化卷。图中另列本机开发入口和可选 OIDC。](../models/previews/deployment.png)

左侧是 Compose 全栈，右侧是本机开发。实线表示请求或数据读写，灰色虚线表示启动依赖，紫色虚线表示可选的 OIDC 登录流程。

## 默认拓扑

| 连线 | 配置与检查点 |
|---|---|
| 浏览器 → Nginx | 默认入口为 `http://127.0.0.1:5173`，映射 `frontend:80`。Nginx 提供 Vue 页面，深层路由回退到 `index.html`。 |
| Nginx → Spring Boot | `/api/` 转发到 Compose 网络的 `backend:8080`。前端的健康检查也经这条路访问 `/api/health`。宿主机的 `127.0.0.1:8080` 可直连后端查询 `/actuator/health/readiness`。 |
| Spring Boot → MySQL | 后端使用 `local` profile，经 Compose DNS 访问 `mysql:3306`，运行 Flyway 并读写业务表。宿主机的 `127.0.0.1:3306` 供本机客户端使用。 |
| 启动依赖 | MySQL 使用应用用户执行 `SELECT 1`。后端等 MySQL 健康，Nginx 等后端 readiness 健康。图中的等待箭头由依赖方指向被依赖方。 |
| MySQL → `mysql-data` | MySQL 容器将 `/var/lib/mysql` 写入命名卷。 |
| Spring Boot → `photo-data` | 卷挂载到 `/app/data`，后端在 `/app/data/photos` 中保存原图与缩略图。浏览器用相册 API 返回的 `thumbnailUrl` 读取缩略图，请求经 Nginx 到后端，后端校验活动成员、照片及精确版本。原图由后端在获准导出时读取。 |

三个宿主机映射均绑定回环地址，可分别用 `FRONTEND_PORT`、`BACKEND_PORT`、`DB_PORT` 改宿主机端口。Compose 网络内仍使用容器端口。后端和前端归属 `app` profile，只启动默认服务时运行 MySQL。 [Compose 服务和卷](../docker-compose.yml) · [Nginx 转发](../frontend/nginx.conf)

## 本机开发与可选登录

本机开发时，`./scripts/dev.sh` 在宿主机运行 Vite `127.0.0.1:5173` 和 Spring Boot `127.0.0.1:8080`。Vite 将 `/api` 及登录入口、回调两条路由转发到本机后端。演示模式使用内存 H2。如需本机应用配合容器 MySQL，先运行 `docker compose up -d --wait mysql`，再运行 `./scripts/dev.sh --local`。默认端口下，本机开发入口和整套 Compose 应用入口分别使用。MinIO 实验配置另存。 [Vite 配置](../frontend/vite.config.ts) · [本机启动](../README.md#本地运行) · [MinIO 实验](../docker-compose.storage.yml)

OIDC 默认关闭。启用后，浏览器从 `/oauth2/authorization/frame` 发起登录，按后端指引跳转到身份提供方。登录成功后，浏览器携授权码访问已注册的回调。后端向提供方换取令牌，映射内部账号，建立会话并引导浏览器回到应用。

- **本机联调**　浏览器从 Vite 的 5173 端口发起登录，直接回调本机后端 `http://127.0.0.1:8080/login/oauth2/code/frame`。这是应用的默认回调地址。联调使用 Keycloak。
- **Compose 可选配置**　Nginx 可代理登录入口和回调。通过 Compose 覆盖文件向后端注入 OIDC 配置，注册浏览器可达的回调地址并填入 `FRAME_OIDC_REDIRECT_URI`，同时匹配 `FRAME_FRONTEND_ORIGIN`。后端容器也须能访问提供方。

[应用配置](../backend/src/main/resources/application.yml) · [本机 OIDC 验收](design/oidc-login-validation.md)

## 启动与相册冒烟

在仓库根目录执行，环境需要可用的 Docker Compose 和 Node.js 24。在新终端中整段运行。先确认宿主机的 5173、8080 和 3306 端口空闲，并使用初始化脚本生成的两份本机测试令牌。每次复验都使用独立的项目名和数据卷。

```sh
(
set -eu
./scripts/init-env.sh
export COMPOSE_PROJECT_NAME="frame-say-deploy-$(date +%s)-$$"
export FRONTEND_PORT=5173 BACKEND_PORT=8080 DB_PORT=3306
echo "Compose 项目 $COMPOSE_PROJECT_NAME"
docker compose --profile app up -d --build --wait --wait-timeout 180
docker compose --profile app ps
curl --fail --silent --show-error http://127.0.0.1:8080/actuator/health/readiness
curl --fail --silent --show-error http://127.0.0.1:5173/api/health

smoke_dir="$(mktemp -d)"
node --env-file=.env scripts/smoke-compose.mjs create "$smoke_dir/album.json"
node --env-file=.env scripts/smoke-photo-storage.mjs create "$smoke_dir/photos.json" --compose

docker compose --profile app stop backend
curl --fail --silent --show-error --max-time 5 http://127.0.0.1:5173/ --output /dev/null
health_code=$(curl --silent --show-error --max-time 5 --output /dev/null --write-out '%{http_code}' http://127.0.0.1:5173/api/health)
echo "后端停机时代理返回 HTTP $health_code"
test "$health_code" = 502 || test "$health_code" = 504

docker compose --profile app stop mysql
docker compose --profile app up -d --wait --wait-timeout 150
node --env-file=.env scripts/smoke-compose.mjs verify "$smoke_dir/album.json"
node --env-file=.env scripts/smoke-photo-storage.mjs verify "$smoke_dir/photos.json" --compose
docker compose --profile app down
)
```

脚本经 Nginx 创建合成活动、加入成员、上传照片并读取受保护的缩略图。单独停止后端时，首页应仍可访问，代理健康请求应返回 `502` 或 `504`。随后停止 MySQL，沿用原卷启动数据库与后端，按临时快照比对重启前后的 ID 和文件哈希。最后的 `down` 保留数据卷。若中途退出，使用输出的项目名执行 `docker compose -p <项目名> --profile app down` 停止该测试项目。 [网页操作](api/local-walkthrough.md) · [业务冒烟](../scripts/smoke-compose.mjs) · [照片持久化冒烟](../scripts/smoke-photo-storage.mjs)

## 已核查的结果

核查主线 `a6211a7` 的 GitHub Actions `mysql-compose` 作业及日志。作业使用 MySQL 8.4.13 并运行仓库的 Compose 全栈，以下仅列步骤和断言结果。 [CI 作业](https://github.com/Jdeciderz23/frame-and-say/actions/runs/50250026814/job/154982884636)

| 步骤 | 脱敏结果 |
|---|---|
| 初始化并等待就绪 | 三个容器均为 `Healthy`。业务冒烟对后端 readiness 断言 `UP`。 |
| 经 Nginx 访问相册 | 页面与成员相册请求成功。匿名活动读取 `401`、未入组成员请求 `403`。合成图上传和不同版本的受保护缩略图读回均通过。 |
| 后端停机 | Nginx 仍能提供页面，健康代理请求返回 `504`。 |
| 重启并沿用卷 | 活动、照片版本、评分、授权和推荐结果仍可读，原图和缩略图哈希与重启前一致。 |

历史版本升级另在架构文档保留 H2 与真实 MySQL 两组证据。 [迁移升级核对](03-architecture.md#迁移升级核对)
