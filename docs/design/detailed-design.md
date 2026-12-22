# 从推荐到原图交付的详细设计

**交付条件**　发起人确认用途和版本后，服务器在打包前、发送前分别复核整份清单。任一条目失效，整包拒绝。只读推荐、成员可见的清单条目和可下载的原图有不同的权限边界。

[系统架构与 ER 图](../03-architecture.md) · [接口契约](../api/openapi.yaml) · [迭代测试计划](iteration-test-plan.md) · [双账号操作](../api/local-walkthrough.md#从入组到导出的双账号验收)

## 三种数据分别由谁改变

以下用 `E` 表示 `/api/events/{eventId}`。后端从会话或开发身份中取得操作者，在活动内检查角色。浏览器会话的写请求还须携带 CSRF 凭据。

| 对象 | 发起人的操作 | 持久化与读回 |
|---|---|---|
| 活动默认目标 | 创建时填写，或 `PUT E/selection-target` 明确修改 | `events.desired_photo_count` 给推荐表单提供初值。例中为 3 |
| 本次推荐 | `POST E/selections` 传 `count` 和 `purpose` | 按活动与用途替换最近一次快照。临时传 2 只改这份结果。成员通过 `GET E/selections?purpose=INTERNAL_SHARE` 读回 |
| 已确认清单 | 在「分享确认进度」选择用途和具体版本，`POST E/confirmed-selections` | 新建 `selectionId`，固定用途和有序条目。重新计算不改旧清单，另行确认才有新清单 |

推荐提供候选建议。即使没有推荐，发起人也能手动确认符合条件的版本。导出只接受活动和清单标识，服务器从已保存的清单取用途、版本和顺序。

## 构件一　授权与交付复核

[授权服务](../../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) 汇集每张可见照片的当前版本、正式名单和该用途下的个人决定。[授权判定](../../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java) 产出资格及内部原因。推荐使用整批资格，确认和导出则在锁定照片后逐项核对。

| 输入条件 | 推荐阶段 | 确认或再次导出 |
|---|---|---|
| 名单从未确认 | 排除，计入 `ROSTER_UNCONFIRMED` | 等发起人核对名单。明确确认的空名单可通过 |
| 已确认的名单中有拒绝或待确认 | 均计入 `AUTHORIZATION_REQUIRED`，对外只报数量 | 任一人未同意即拦截。评分再高也不放行 |
| 该版本、修订和用途下全员允许 | 交给选片算法 | 仍须核对活动、当前版本与名单修订。群内允许不推导出公开允许 |
| 名单修订、换版或照片获批删除 | 旧版本或旧决定不能沿用 | 含旧条目的已有清单返回 409。新版本获准后仍须另行确认 |

### UC-21　确认最终清单

[用例](../11-srs.md#uc-21-确认最终清单) · [页面](../../frontend/src/components/EventShareProgress.vue) · [交付服务](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportService.java)

1. 发起人读取 `GET E/consent-progress?purpose=…`，按当前版本的 `eligible` 勾选。列表与进度不符时先刷新。页面独立选择清单用途。
2. 提交 `purpose` 与 1–100 个 `{photoId, photoVersionId, subjectRevision}` 条目，同一照片重复提交返回 400。服务按照片 ID 排序加锁，避免重叠清单因选择顺序不同而反向取锁。
3. 在同一个 `READ_COMMITTED` 事务里复核并写 `confirmed_selections` 和 `confirmed_selection_items`。明细的 `sort_order` 采用提交顺序。成功返回 201。若保存结果不明，先 GET 核对，再决定是否重试。
4. `GET E/confirmed-selections` 在可重复读事务中查询。发起人看原始清单，成员仅看仍符合该用途与修订的条目。没有合格条目时该清单对成员不可见。这个过滤结果不能用于生成部分 ZIP。

### UC-22　导出经过复核的照片

[用例](../11-srs.md#uc-22-导出经过复核的照片) · [复核顺序图](../../models/export-review-sequence.md) · [导出控制器](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportController.java)

发起人请求 `GET E/confirmed-selections/{selectionId}/export`。服务器先核对角色，再按活动和清单 ID 装载条目。

1. **打包前**　事务一按固定顺序锁照片，核对精确版本、修订和当前用途资格，得到对应私有原图的引用。失败时不读原图。
2. **准备文件**　释放事务锁，在临时目录按清单顺序写 ZIP。每个条目以版本 ID 和真实格式扩展名命名。慢速文件读写期间，出镜人仍可修改决定。
3. **发送前**　事务二重新锁定并复核整单。若此时已撤回，尝试清理暂存文件并返回 409。只有两次复核都通过才写出 `application/zip`、`attachment` 与 `Cache-Control: no-store`。发送结束或中断后关闭并清理临时文件。已发出的数据无法追溯收回。

| 响应 | 页面应如何恢复 |
|---|---|
| 200 且附件类型正确 | 下载 `photos-{selectionId}.zip`，保留清单供核对 |
| 401 / 403 | 恢复登录或说明角色不足，普通成员无下载操作 |
| 404 / 409 | 找不到清单时刷新。已有清单失效时提示重新核对并确认，绝不跳过失效项 |
| 准备原图或 ZIP 失败 503、网络中断 | 保留已展开的清单，允许显式重试。错误内容不保存为 ZIP |

基线 `a6211a7` 已支持页面确认和接口导出。[网页下载交互设计](https://github.com/Jdeciderz23/frame-and-say/issues/115#issuecomment-7941579207) 还需验证同一活动防重复提交、切换活动或退出时取消请求，以及忽略迟到的响应。[构件一专项设计及双会话复验](https://github.com/Jdeciderz23/frame-and-say/blob/81da40a5f66797353207148c8ad717d7eafe6cee/docs/design/consent-export.md) 采用 [#121](https://github.com/Jdeciderz23/frame-and-say/pull/121) 的固定版本。

## 构件二　推荐生成与快照读取

[UC-15](../11-srs.md#uc-15-获得符合用途的推荐组合) · [调用顺序](../../models/recommendation-sequence.md) · [推荐服务](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationService.java) · [构件二专项设计](https://github.com/Jdeciderz23/frame-and-say/issues/117)

**生成**　`RecommendationService.select` 校验发起人，在 `READ_COMMITTED` 事务内锁定活动行。构件一提供所选用途的资格，服务读取成员及评分。[CandidateFilter](../../backend/src/main/java/com/groupphoto/consensus/recommendation/CandidateFilter.java) 先过滤，[FairSelector](../../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java) 再逐张选取。每一步优先最大化入选后最低成员累计评分，并列时取总分高者，再按版本 ID 字典序取小者。未评分暂按 0 参与计算，存储上仍与明确评分 0 区分。

**保存**　[RecommendationStore](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationStore.java) 在同一事务中保存 `recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons`。同一活动的并发生成串行写入，后一次不会拼入前一次的顺序或原因。不同用途各自保存最近一次结果。

**读取**　`read` 要求活动成员，在 `REPEATABLE_READ` 事务中取快照。尚未生成返回 404。按版本 ID 排序，比较该用途全部当前可见版本的 ID、名单修订、资格及原因。指纹变化便返回原结果和 `stale=true`。只改评分或增加成员不改变这组字段，效用仍解释生成时的评分。重新生成才采用新输入。

### 四候选推演

| 照片 | A、B 的评分 | 群内资格 | 处理 |
|---|---|---|---|
| X | +1、0 | 允许 | 合格 |
| Y | 0、+1 | 允许 | 合格 |
| Z | 未评、未评 | 待确认 | 排除 |
| W | +1、+1 | 拒绝 | 排除 |

X、Y 单独入选时最低分均为 0、总分均为 1，先取版本 ID 较小者，再加入另一张，累计为 (1, 1)。目标 3 时选 2、缺 1、授权受限 2。改为 2 后顺序保持，最低效用 1、总效用 2，缺口消失。成员读到相同汇总，响应不包含被拒者身份或被排除的版本 ID。[契约与实测](../api/recommendation-dto.md#recommendation-http-check)

### B 撤回其中一张后

- [成员端](../../frontend/src/components/useMemberRecommendation.ts) 返回相册、切换用途或刷新时重读快照。失效时仍可查看生成时的记录。
- [发起人端](../../frontend/src/components/usePhotoRecommendation.ts) 返回相册时复核非空入选集合，入选版本失格就隐藏旧结果并提示重算。读取失败提示核对未完成。这里检查入选资格，范围小于服务端的全体候选指纹。
- 两端均在操作时核对。即使页面停留在旧状态，交付服务也独立复核。A 仍看到原清单两项，B 只看到合格的一项，原清单整单导出返回 409。重算后若只想交付剩余一张，A 必须另行确认。

## 部署与依赖

[部署图](https://github.com/Jdeciderz23/frame-and-say/blob/165baadccde2a25348b4c520b2c9c260b02344a1/models/previews/deployment.png) · [图源](https://github.com/Jdeciderz23/frame-and-say/blob/165baadccde2a25348b4c520b2c9c260b02344a1/models/deployment.mmd) · [启动与重启核对](https://github.com/Jdeciderz23/frame-and-say/blob/165baadccde2a25348b4c520b2c9c260b02344a1/docs/compose-deployment.md) 取自 [#119](https://github.com/Jdeciderz23/frame-and-say/pull/119) 的固定提交 `165baad`。运行参数以 [Compose 配置](../../docker-compose.yml) 为准。

在 `app` 配置下，浏览器访问宿主机回环端口 5173，映射到 Nginx 的 80 端口。`/api` 经代理到 `backend:8080`。后端等 `mysql:3306` 健康后迁移，前端等后端就绪。业务记录保存在 `mysql-data`，原图和缩略图保存在 `photo-data`。浏览器不能直读私有卷。

本机开发由 Vite 转发，默认 demo 使用内存 H2。可选 [OIDC 登录](oidc-login-validation.md) 通过浏览器回调、后端换取令牌并建立应用会话。默认 Compose 启动不依赖 Keycloak、H2 或 MinIO。
