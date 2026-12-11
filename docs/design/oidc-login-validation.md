# OIDC 登录和应用会话验收

对应 [#21](https://github.com/Jdeciderz23/frame-and-say/issues/21)、[US-11／UC-01](../11-srs.md#uc-01) 和 [本周分工 #95](https://github.com/Jdeciderz23/frame-and-say/issues/95)。

## 联调环境

后端 Java 21、Spring Boot demo／H2，前端 Vite，提供方为使用 JRE 25 的 Keycloak 26.8.2。浏览器从 `http://127.0.0.1:5173` 发起登录，精确回调为 `http://127.0.0.1:8080/login/oauth2/code/frame`。采用同一主机名，以便回调和应用共享会话 Cookie。

按[测试应用说明](../api/identity-invitations.md#21-本地测试应用)为本次联调生成客户端密钥及 A、B 的密码，并向两个进程提供相同的客户端密钥。在 Windows 上，从仓库根目录复制 realm 到新 Keycloak 的 `data/import/`，在 Keycloak 的 PowerShell 终端用 JRE 25 执行：

```powershell
$import = New-Item -ItemType Directory -Path (Join-Path $kcDir 'data/import') -Force
Copy-Item -LiteralPath 'scripts/fixtures/oidc/frame-test-realm.json' -Destination $import.FullName
& (Join-Path $kcDir 'bin/kc.bat') start-dev --import-realm --http-host=127.0.0.1 --http-port=8180 --hostname=http://127.0.0.1:8180
```

`$kcDir` 指向该 Keycloak 解压目录，`JAVA_HOME` 指向本机 JRE 25，三个夹具环境变量按上文的测试应用说明设置。

在 PowerShell 的应用启动终端设置下面的环境变量，再按 [Windows 本地启动](../windows-local-development.md#powershell-启动)构建并启动应用。用 2 分钟做过期场景，其余本地验收可沿用默认 15 分钟。测试专用的 Cookie 配置供回环 HTTP 使用，HTTPS 部署沿用 Secure 默认值。

```powershell
$env:APP_OIDC_ENABLED = 'true'
$env:APP_BOOTSTRAP_ENABLED = 'false'
$env:APP_SESSION_COOKIE_SECURE = 'false'
$env:APP_SESSION_TIMEOUT = '2m'
node scripts/dev.mjs
```

## 验收步骤

| 操作 | 预期 |
|---|---|
| 无会话读取 `GET /api/events`。从「我的活动」点登录，用测试账号 A 登录。 | 前者 `401`。授权请求含 S256、state 和 nonce，回调后建立应用会话。`GET /api/auth/session` 返回内部账号 ID，并且激活后的会话 ID 已轮换。 |
| A 创建活动 E，使用同一会话发出一次没有 CSRF 凭据的创建请求。再用页面「退出登录」。 | 页面创建 `201`，缺 CSRF 的请求 `403`。退出 `204`，原会话再次读取 `/api/events` 为 `401`。 |
| 从 `/album?event={E}` 重新登录 A。另开隔离的浏览器会话，用 B 打开同一链接并登录。 | A 重登的内部账号 ID 与首次一致，回到 E。B 的 ID 不同，未加入时读成员为 `403`。A 夹带 B 的 ID 试图指定操作者时得到 `400`，B 的活动列表保持原状。 |
| A 生成邀请，让已退出的 B 从邀请链接登录后接受。 | 登录回到原邀请页，接受成功后打开 E。 |
| A 正常访问活动后，让原会话闲置 2 分钟以上，再持原 Cookie 读取 `GET /api/events`。 | 等待前为 `200`，闲置到期后为 `401`。整个等待期间保持 A 的会话没有请求。 |

可在网络面板按路径核对状态码。本机密码、客户端密钥、Cookie 和 CSRF 凭据只供本机验收。[接口契约](../api/openapi.yaml) · [账号映射和并发首次登录测试](../../backend/src/test/java/com/groupphoto/consensus/identity/AccountDirectoryIntegrationTest.java)

## 12 月 10 日实测

在 Windows 11 上通过无头 Chrome、Vite 代理、H2 与本地 Keycloak 完成上述步骤。A、A、B 分别走真实授权码回调，A 的两次内部账号 ID 一致，B 的 ID 不同。A 重登后返回 E，B 在入组前读取 E 的成员得到 `403`，接受邀请后可打开 E。

匿名读取为 `401`，缺 CSRF 的写请求为 `403`，夹带操作者字段的写请求为 `400`。主动退出为 `204`，然后复用原会话得到 `401`。过期场景先关闭两个页面，确认 A 原会话仍返回 `200`，静置 125 秒后再次读取，返回 `401`。

Maven `verify` 的后端 168 项、前端 47 项测试和生产构建均通过。关闭 OIDC 后原 demo 的合法 Bearer 请求为 `200`，无凭据请求为 `401`。部署环境的提供方另见 D-06。

## 12 月 11 日评审返修复验

在相同的本地 Keycloak、Vite、H2 和无头 Chrome 环境中复验。启用 OIDC，关闭联调种子，使用默认的 15 分钟会话超时。测试账号 A、B 的提供方姓名分别为 `Fixture A`、`Fixture B`。

| 前提与操作 | 预期 | 实际 |
|---|---|---|
| 保持 Keycloak 停止，先启动后端与前端。请求 `GET /api/health`，再从「我的活动」点击登录。随后启动 Keycloak，在原浏览器页面点击登录重试。 | 后端可独立启动，健康检查返回 `200`。首次登录失败时页面提示重试。提供方就绪后，原后端进程可完成登录。 | 健康检查 `200`，首次登录进入失败页并可重试。Keycloak 就绪后，原浏览器完成真实授权码回调并返回活动列表。全程核对后端进程 ID 一致。 |
| A 创建活动 E 并退出，从 `/album?event={E}` 发起登录。在本地测试中用原请求的 `state` 构造一次 `access_denied` 回调，再从失败页点击登录并用 A 完成认证。B 在独立浏览器会话中使用 `/invite#<邀请令牌>` 重复该失败及重试步骤。 | A 返回原活动，B 返回包含原片段的邀请页并可接受邀请。 | A 返回 E 并保持原内部账号 ID。B 返回完整邀请地址，接受后进入 E。 |
| B 入组后，A 读取成员接口、打开「查看成员」，再上传合成照片并打开「核对出镜名单」。 | 接口及两处界面都能用姓名区分 A、B，同时保留各自的内部账号 ID。 | 成员接口的 `displayName` 与两个页面均显示 `Fixture A`、`Fixture B`，成员接口的 `userId` 与出镜者选项值分别对应 A、B 的原账号 ID。 |

Maven `verify` 的后端 171 项测试、前端 50 项测试和生产构建均通过。自动化测试另覆盖提供方发现返回 `503` 后重试、缺少姓名时的回退、超长姓名截断，以及原有联调成员标签。[PR #98](https://github.com/Jdeciderz23/frame-and-say/pull/98)
