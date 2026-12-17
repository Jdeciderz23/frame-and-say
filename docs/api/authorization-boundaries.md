# 成员与发布授权边界验证

对应 [#11](https://github.com/Jdeciderz23/frame-and-say/issues/11)，依据 [#7 权限评审](https://github.com/Jdeciderz23/frame-and-say/issues/7#issuecomment-7129522773)。本轮沿用现有接口和 `Publications.evaluate` 发布策略，补齐边界测试与双身份联调。

## 两个身份与活动

自动测试在独立 H2 中创建两场活动：活动 A 由 `organizer` 发起，`participant` 加入为普通成员；活动 B 由 `participant` 发起，`organizer` 不是成员。两场活动各有一张合成照片。账号名称不决定全局角色，权限按所在活动判断。

所有固定测试凭据只在 `src/test` 中配置。实际本机联调使用初始化脚本在 `.env` 中生成的随机令牌。业务身份始终来自 Bearer 凭据，不能通过请求体选择操作者。

## 本轮边界

| 场景 | 预期结果 |
|---|---|
| A 的普通成员查询 A 的成员 | 能读取本活动成员及角色。 |
| 非成员查询 B 的成员或授权 | 403；不新增授权记录。 |
| 同时属于两场活动，但混用活动、照片或版本 ID | 404；成员身份不替代资源归属校验。 |
| 发起人夹带 userId/actorId 试图代签 | 未知字段 400；不在出镜名单中的发起人直接提交也为 403。 |
| 普通成员读取或修改正式出镜名单 | 403；刷新本人授权状态应使用 `consents/me`。 |
| 发起人读取本人状态，而其他出镜者已拒绝 | 只获得发起人本人的状态，不返回其他人的具体决定。 |
| 群内同意、公开拒绝，或反向组合 | 两个用途分别判定，同意不能跨用途使用。 |
| 多人照片仅部分人同意 | 保持待确认，所有出镜者对当前版本、用途、修订均同意后才可用；任一人拒绝则不可用。 |
| 名单新增或移除人员 | 有效变更递增修订，旧许可不沿用；旧修订提交 409，已移除人员用当前修订提交为 403。 |
| 重复提交相同的已确认名单 | 修订不变，现有决定保留。 |
| 未确认空名单与发起人明确确认空名单 | 前者不具备发布资格；后者依照现有契约按空出镜集合判断。 |
| 产生新照片版本 | 新版本需要确认名单及用途；旧版本授权 GET/PUT 和候选资格检查均返回版本过期冲突。 |

名单变化后的测试同时核对历史记录仍存在、当前决定变为待确认、刷新前不新增记录，以及本人读取新修订并重新确认后的结果。

新版本场景使用测试专用 SQL 建立第二版元数据，并遵循照片行锁约定。该夹具只验证版本隔离；版本上传和文件交付分别由 #39、#42 实现。推荐资格的断言调用授权服务，不将其当成选片 HTTP 端点或导出链路已实现的证据。

## 演示身份限制

基础配置将 `app.bootstrap.enabled` 设为 false；demo、local、test 启用。启用时，所有实际使用的 profile 都必须属于这三类；未显式激活 profile 时检查默认 profile。其他环境默认拒绝演示令牌，强制启用则启动失败，混合 `production,demo` 也不能启用。格式错误、相同的双身份令牌和缺少令牌继续按现有规则处理。

这项限制不提供正式登录。第三方账号、会话过期、注销、正式账号目录和邀请仍按[身份与邀请方案](identity-invitations.md)评审。

## 验证入口

后端运行 `AuthorizationBoundaryIntegrationTest` 与 `BootstrapActorsTest`，完整检查使用：

```sh
./scripts/maven.sh -B clean verify
```

双身份 HTTP 联调继续使用现有脚本，MySQL Compose CI 也执行相同入口：

```sh
node --env-file=.env scripts/smoke-compose.mjs create /path/to/temporary-state.json
```

其中包含成员查询、活动隔离、代签拒绝、两个用途、修订过期后的刷新和显式重新确认。使用 MySQL 时，再由 `verify` 阶段检查重启后的数据及文件；H2 重启后数据清空。

## 2026-11-24 本机结果

基于主线 `bd2c171`，使用 Windows 11、Java 21.0.10、Maven Wrapper 3.9.9、Node 24.13.0、pnpm 11.25.0。

| 检查 | 实际结果 |
|---|---|
| 定向测试 | `BootstrapActorsTest` 11 项、`AuthorizationBoundaryIntegrationTest` 13 项，全部通过。 |
| 完整后端 | 在根目录执行 `backend/mvnw.cmd -f backend/pom.xml -Dmaven.repo.local=.cache/m2 -B -ntp clean verify`，54 项通过，0 失败、0 错误、0 跳过，打包成功。清理了切换分支后可能残留的旧测试产物。 |
| 前端 | `pnpm --dir frontend test` 的 6 项测试通过；`pnpm --dir frontend build` 的类型检查和生产构建通过。 |
| 实际 HTTP | 用构建后的 JAR、demo H2 和真实 Vite 代理，在随机本机端口运行增强后的 `smoke-compose.mjs create`，双身份与修订刷新检查通过。 |
| 非开发环境 | 为独立启动的 production profile 配置测试用内存 H2 和随机演示令牌，健康接口正常，两身份的业务请求均被拒绝为 401；显式设置 `app.bootstrap.enabled=true` 时启动失败。 |
| 静态检查 | `node --check scripts/smoke-compose.mjs`、OpenAPI YAML 解析、文档内部链接及 `git diff --check` 通过。 |

HTTP 验证使用进程环境中的随机凭据，临时日志与状态写入忽略的 `.cache`；验证后已停止本次启动的进程。Maven 使用仓库缓存与本机已有 JDK，未修改系统工具链设置。

本机 Docker 引擎尚未运行，未完成本机 MySQL 实连。增强脚本的 MySQL 结果及重启持久化验证以本 PR 的 `mysql-compose` CI 为准。新版本上传、导出和正式身份不属于本轮已实现能力。

## 第六周登录、成员与本人授权联调

对应 [#101](https://github.com/Jdeciderz23/frame-and-say/issues/101)。登录和浏览器会话按 [PR #98 的提交 a272e20](https://github.com/Jdeciderz23/frame-and-say/commit/a272e20754583925e9bc24d330019a696bcfc7de) 验证，对照[该提交的 OpenAPI](https://github.com/Jdeciderz23/frame-and-say/blob/a272e20754583925e9bc24d330019a696bcfc7de/docs/api/openapi.yaml)。活动成员和本人授权的业务规则见[主线接口契约](openapi.yaml)。复现使用 [Keycloak 夹具及浏览器步骤](https://github.com/Jdeciderz23/frame-and-say/blob/a272e20754583925e9bc24d330019a696bcfc7de/docs/design/oidc-login-validation.md)。

| 边界 | 职责 |
|---|---|
| 外部身份提供方 | Keycloak 验证 A、B 的身份，通过授权码回调提供身份。后端验证 OIDC 回调，按 `issuer + subject` 映射稳定的内部账号 ID。 |
| 应用会话 | 应用通过会话 Cookie 识别当前账号。浏览器写请求带 `X-CSRF-TOKEN`。应用退出或闲置到期后，受保护接口需要重新登录。 |
| 活动角色与出镜名单 | 活动成员能读本活动的名册，发起人确认正式出镜名单。当事人符合当前名单条件时，可以写入自己对指定版本、名单修订和用途的决定。 |

### 正常登录和按用途决定

1. A 创建合成活动 E 并生成邀请，B 用独立浏览器会话打开邀请并通过 Keycloak 登录。应用回到原邀请页，B 接受后进入 E。用 A、B 各自的会话查询成员，核对姓名和角色。A 是 `ORGANIZER`，B 是 `PARTICIPANT`。
2. A 上传合成照片 P 并确认版本 V 的出镜名单，仅 B 出镜。B 按群内用途查询本人状态，读取响应的 `photoVersionId`、`subjectRevision` 和 `canDecide`。当 `canDecide=true` 时提交本人决定。以下请求体以实际读到的修订号为 `1` 举例，版本 ID 替换为 V 的实际 UUID。

   ```json
   {
     "photoVersionId": "10000000-0000-4000-8000-000000000001",
     "subjectRevision": 1,
     "purpose": "INTERNAL_SHARE",
     "decision": "ALLOW"
   }
   ```

3. B 对 `PUBLIC_POST` 另行提交 `DENY`，再按两种用途查询，分别得到 `ALLOW` 和 `DENY`。退出后，再次查询成员接口应返回 `401`。

| 接口 | 请求与响应 |
|---|---|
| `GET /api/auth/session` | 无请求体。启用 OIDC 时返回 `200`，登录后包含内部 `userId` 和 `csrfToken`，匿名时这两项均为 `null`。 |
| `POST /api/auth/logout` | 带应用会话 Cookie 和 `X-CSRF-TOKEN`，成功为 `204`。 |
| `GET /api/events/{eventId}/members` | 本活动成员得到 `200` 和 `userId`、`displayName`、`role`。受保护读取无有效会话为 `401`，已登录但未入组为 `403`。 |
| `GET /api/events/{eventId}/photos/{photoId}/consents/me` | 查询参数为 `photoVersionId` 和 `purpose`。`200` 返回本人决定、当前修订和 `canDecide`。 |
| `PUT /api/events/{eventId}/photos/{photoId}/consents/me` | 使用会话和 CSRF 凭据，按上面的请求体写入。保存成功为 `204`。已登录且不在当前确认名单内时为 `403`，例如名单里没有 A 时 A 也无权提交。名单修订或照片版本过期时为 `409`。 |

### 登录失败与名单过期后的恢复

1. 停止 Keycloak，先启动应用，从「我的活动」点击登录。应用的 readiness 和 `GET /api/health` 仍为 `200`，浏览器提示「登录未完成，请重新登录」。启动 Keycloak 后在原页面点击登录，在同一后端进程上完成回调。再分别从活动地址和邀请地址验证回调失败后的重试，成功后回到原活动查询参数或邀请片段。联调可在原授权请求的 `state` 下用 `access_denied` 回调模拟一次取消。
2. A 在同一版本的出镜名单中加入 A，继续保留 B。B 用上一笔决定携带的旧 `subjectRevision` 提交，应得到 `409`。页面清除未保存的选择，提示刷新。B 重新读取照片列表和本人授权状态，核对当前修订和用途，确认仍能决定后显式提交。刷新后该修订的两种用途均从 `PENDING` 开始，确认群内分享后公开用途仍为 `PENDING`。

### 12 月 17 日验收记录

在 Windows 11、Java 21、H2 的固定提交 `a272e20` 上复跑既有后端身份、活动成员、账号目录、OIDC 发现、授权边界和照片换版测试，53 项通过。前端 `pnpm --dir frontend test src/api/browserSession.test.ts` 的 3 项测试通过。

```powershell
backend/mvnw.cmd -f backend/pom.xml '-Dmaven.repo.local=.cache/m2' -B -ntp -o '-Dtest=IdentityBoundaryIntegrationTest,EventMembershipIntegrationTest,AccountDirectoryIntegrationTest,OidcProviderAvailabilityTest,AuthorizationBoundaryIntegrationTest,PhotoVersionIntegrationTest' test
```

同一提交使用无头 Chrome、Vite 与本地 Keycloak 26.8.2 再走一遍双账号流程。

| 检查 | 实际结果 |
|---|---|
| 提供方离线与恢复 | Keycloak 停止时 readiness 与健康检查均为 `200`，登录失败页可重试。Keycloak 启动后通过真实授权码回调，观察到后端进程 ID 一致。 |
| 回跳、身份与名册 | A 在模拟取消后回到原相册并保持同一内部 ID。B 回到保留原片段的邀请页，入组前读成员为 `403`，入组后进入 E。名册接口、「查看成员」和「核对出镜名单」均显示 `Fixture A`、`Fixture B`，选项值与各自内部 ID 对应。 |
| 权限与本人决定 | 匿名会话查询为 `200` 且两项身份字段为空，匿名读活动为 `401`。名单外的 A 提交及 B 缺 CSRF 提交均为 `403`。B 的群内允许和公开拒绝各返回 `204`，分用途读取得到相应决定。 |
| 旧修订与退出 | B 提交旧修订返回 `409`，获取新修订后两用途均为 `PENDING`。B 显式重新确认群内用途返回 `204`，公开保持 `PENDING`。B 退出为 `204`，再次读成员为 `401`。 |
