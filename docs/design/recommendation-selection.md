# 推荐选片与快照失效详细设计

发起人选定用途和张数后，系统先按授权资格筛选，再按公平规则逐张推荐。每个活动的每种用途各保存一份最新结果，普通成员可只读查看。重算只更新该用途的推荐，不修改活动默认张数或已确认清单。

读取推荐时，系统比较生成时与当前的资格指纹。指纹不同，成员会看到标记为历史记录的原结果。下载时，服务端另行核对清单内每个版本的当前资格。

对应 [UC-15 获得符合用途的推荐组合](../11-srs.md#uc-15)、[UC-16 读懂入选理由](../11-srs.md#uc-16)、[UC-17 核对数量不足的原因](../11-srs.md#uc-17)、[UC-18 调整数量重新计算](../11-srs.md#uc-18) 及 [NFR-02 小规模推荐响应时间](../11-srs.md#nfr-02)。调用顺序与契约基线见 [UC-15 推荐顺序图](../../models/recommendation-sequence.md)、[推荐输入输出契约](../api/recommendation-dto.md) 与 [OpenAPI 契约](../api/openapi.yaml)。授权与导出复核见[构件一详细设计](consent-export.md)，各构件的协作方式见总稿 [#114](https://github.com/Jdeciderz23/frame-and-say/issues/114)（[PR #122](https://github.com/Jdeciderz23/frame-and-say/pull/122)）。

## 构件职责与双入口调用顺序

[RecommendationController](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationController.java) 在 `/api/events/{eventId}/selections` 提供两个操作。发起人调用 `POST` 生成并覆盖当前用途快照，活动成员调用 `GET` 只读查询最近一次快照。

| 类 | 输入 | 输出 | 职责边界 |
|---|---|---|---|
| [RecommendationService](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationService.java) | `eventId`、`actorId`、`purpose`（生成另含 `count`） | [SelectionResult](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionResult.java)（生成 `stale = false`，读取按指纹返回 `false/true`） | 管理权限、事务与锁。读取资格、成员和评分，计算指纹并保存结果 |
| [CandidateFilter](../../backend/src/main/java/com/groupphoto/consensus/recommendation/CandidateFilter.java) | [SelectionInput](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInput.java) | `FilteredCandidates(eligible, excludedByReason, shortfall)` 与 `toReasonCounts()` | 仅放行 `eligible = true && reason = ELIGIBLE`。原因缺失或与资格矛盾时抛出 `IllegalArgumentException`。将 `CONSENT_DENIED` 与 `CONSENT_PENDING` 合并为 `AUTHORIZATION_REQUIRED`，只计数量不暴露个人 |
| [FairSelector](../../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java) | `SelectionInput` | `SelectionResult`（`stale` 初始为 `false`） | 依次通过 [SelectionInputValidator](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInputValidator.java) 校验和 `CandidateFilter.filter` 过滤，按贪心 max-min 选片并汇总指标与原因 |
| [RecommendationStore](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationStore.java) | 读写均传 `eventId`、`purpose`，写入另传 `result`、`fingerprint` | 读取返回 `Optional<StoredSelection>`，写入无返回值 | 读写 V11 三张表（`recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons`）。按 `sort_order` 还原入选顺序，按 `ReasonCode` 枚举顺序还原原因顺序 |

### 1. 生成入口（`POST /api/events/{eventId}/selections`）

1. **身份与参数校验**　[安全过滤器](../../backend/src/main/java/com/groupphoto/consensus/api/ApiSecurity.java)先检查身份，匿名请求返回 `401`。Spring MVC 在调用控制器前校验请求体，要求 `count` 为 1–100、`purpose` 为有效用途，参数不合法返回 `400`。控制器通过 `CurrentActor.requireId()` 取得用户 ID。
2. **角色与行锁**　`RecommendationService.select` 在 `READ_COMMITTED` 事务中调用 [EventMembership.requireOrganizer](../../backend/src/main/java/com/groupphoto/consensus/membership/EventMembership.java)。没有该活动的发起人角色时返回 `403`。检查通过后，`lockEvent` 才用 `SELECT … FOR UPDATE` 锁定活动行，此时找不到活动行才返回 `404`。
3. **单次读取资格**　调用构件一 [ConsentService.recommendationEligibility](../../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) 取得该活动所有未删除照片的**当前最新版本**、最新 `subject_revision` 及在所选 `purpose` 下的 [Publications.Eligibility](../../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java)。推荐模块只读取该结论，不重算、不放宽授权。
4. **构造完整输入并计算**
   - 调用 `EventMembership.list(eventId, actorId)` 取得当前活动成员列表（发起人与普通成员同等参与效用计算）。
   - `preferences(eventId, members, candidates)` 基于上述已取得的成员 ID 与候选版本 ID 集合做 `LEFT JOIN photo_preferences`，生成「成员 × 候选版本」完整矩阵（未评分行显式为 `score = null`，与明确评 `0` 分区分）。
   - `FairSelector.select(input)` 完成校验、过滤和选片，返回 `SelectionResult`（`stale = false`）。
5. **保存结果和资格指纹**　复用第 3 步取得的全部当前版本，按 `photoVersionId` 升序排列。每项写成 `photoVersionId:subjectRevision:eligible:reason`，以逗号连接后计算 SHA-256。`RecommendationStore.save` 在同一事务中删除该活动、该用途的旧结果，级联清除明细，再写入新结果、入选版本和原因。提交后释放活动行锁并返回 `200`。

### 2. 读取入口（`GET /api/events/{eventId}/selections?purpose=...`）

1. 匿名请求返回 `401`。登录后，`purpose` 缺省为 `INTERNAL_SHARE`，非法用途返回 `400`。
2. `RecommendationService.read` 在只读的 `REPEATABLE_READ` 事务中调用 `requireMember`，非成员返回 `403`。
3. `RecommendationStore.find` 按活动和用途查找快照。**该用途尚未生成时直接返回 `404`**，没有 `stale` 字段，也不会自动生成推荐。
4. 已有快照时，服务重新读取资格并比较指纹。相同则返回 `stale: false`，不同则返回 `stale: true`。两种情况都保留生成时的入选顺序、原因和效用，不改写数据库。

### 3. 事务边界与并发验证

| 场景 | 处理方式 |
|---|---|
| 同一活动并发生成 | 活动行锁让生成请求依次执行。`READ_COMMITTED` 使等待结束的事务能读到已提交的最新结果。每次只替换指定用途的快照。 |
| 读取成员后有人入组 | 评分查询用 `m.user_id IN (:memberIds)` 限定已读取的成员集合，防止新成员的评分混入本次输入。新成员从下次生成起参与计算。 |
| 成员读取时发起人重算 | 只读事务在同一快照内查询结果、版本和原因，避免拼接两次生成的明细。 |
| 生成期间有人撤回许可 | 推荐生成锁活动行，不锁照片行。若读取资格后发生撤回，后续读取可按指纹识别变化。确认和导出会独立锁定照片并复核资格。 |

[并发修复](https://github.com/Jdeciderz23/frame-and-say/commit/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9)对应的 [H2 集成测试](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java) 用两个线程同时请求 1 张和 2 张，连续 8 轮检查两次响应均为 `200`、每轮只保留一份结果且明细与目标一致。MySQL 升级和持久化另见文末验收记录。

## 四候选样例推演与排序规则

沿用 [推荐输入输出契约](../api/recommendation-dto.md#recommendation-contract-examples) 与主线集成测试的固定四候选场景。活动 `E` 已保存默认目标 `events.desired_photo_count = 3`，包含发起人 `A`、普通成员 `B`（仅 `B` 出镜，四张照片名单修订均为 `1`），且 `A` 事先已对 `X`、`Y` 确认过一份群内清单 `S0`。

| 照片（版本 ID 示意） | `A`、`B` 评分 | 群内授权结论（`INTERNAL_SHARE`） | 候选过滤结果 |
|---|---|---|---|
| `X`（`<v1>`，字典序较小） | `+1`、`0` | 全员允许 → `(true, ELIGIBLE)` | 进入合格候选 |
| `Y`（`<v2>`，字典序较大） | `0`、`+1` | 全员允许 → `(true, ELIGIBLE)` | 进入合格候选 |
| `Z`（`<v3>`） | `null`、`null`（未评） | 待确认 → `(false, CONSENT_PENDING)` | 排除，归入 `AUTHORIZATION_REQUIRED` |
| `W`（`<v4>`） | `+1`、`+1` | 拒绝 → `(false, CONSENT_DENIED)` | 排除，归入 `AUTHORIZATION_REQUIRED`（高分不放行） |

### 排序与并列规则（[FairSelector](../../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java)）

![公平推荐选片算法流程图。输入经过硬约束过滤排除未获准照片后，进入贪心 Max-Min 逐张循环，依次按最低成员效用最大、总效用最大和版本 ID 字典序最小选片，最终输出入选序列、脱敏原因与公平指标。](assets/fair-selector-flowchart.png)

[放大查看选片算法流程图（PNG）](assets/fair-selector-flowchart.png) · [矢量图源（SVG）](assets/fair-selector-flowchart.svg)

成员效用是该成员对入选照片的评分之和，初始为 0。未评分在输入中记为 `null`，求和时按 0 处理。算法逐张选择，先让最低成员效用尽量高，并列时取总效用更高的版本。若仍并列，按版本 ID 的字典序取较小者。同样的输入总能得到相同的顺序，这种贪心选择不保证全局最优。

### 逐步推演

目标为 3 张时，`CandidateFilter.filter` 保留 X 和 Y。Z 待确认，W 已拒绝，两个原因各计 1 次。`toReasonCounts()` 对外合并为 `AUTHORIZATION_REQUIRED: 2`，另列缺口 `INSUFFICIENT_CANDIDATES: 1`（3 − 2 = 1）。

| 轮次 | 试选版本 | 加入后 A、B 的累计效用 | 最低效用 | 总效用 | 选择依据 |
|---|---|---|---|---|---|
| 第一轮 | X | (1, 0) | 0 | 1 | 两项指标并列，X 的版本 ID 较小，先选 X |
| 第一轮 | Y | (0, 1) | 0 | 1 | 保留到下一轮 |
| 第二轮 | Y | (1, 1) | 1 | 2 | 仅剩 Y 合格，选入 Y |

首次结果为 `requestedCount: 3`、`complete: false`、`stale: false`。A 提交 `{"count": 2, "purpose": "INTERNAL_SHARE"}` 重算后，核对三类数据。

- **推荐快照**　`requestedCount: 2`、`complete: true`。两次的 `selectedPhotoVersionIds` 均为 `["<v1>", "<v2>"]`，最低效用 1、总效用 2。缺口归零，`reasons` 只保留 `AUTHORIZATION_REQUIRED: 2`。
- **活动默认目标**　`GET /api/events` 返回的 `desiredPhotoCount` 仍为 3。
- **已确认清单**　`GET /api/events/{E}/confirmed-selections` 仍只有原清单 `S0`，其 `selectionId`、版本和顺序不变。

## 可重复验证用例与失效语义

沿用上述四候选数据。A、B 分别在两个独立会话中操作，接口路径省略 `/api/events/{E}`。用例对应总测试计划的 `A1`、`A2`、`A4`，请求与响应见[可重复演示样例](../api/recommendation-dto.md#recommendation-contract-examples)。

### 1. 基线快照与只读恢复用例

| 编号 | 操作步骤 | 预期结果 |
|---|---|---|
| R1 未生成与只读隔离 | 发起人未生成前，`B` 查 `GET /selections?purpose=INTERNAL_SHARE`。`A` 以目标 3 生成后，`B` 刷新重读，再直接调用 `POST /selections`，并切换查 `PUBLIC_POST` | 未生成返回 `404`（页面提示发起人尚未生成）。生成后 `B` 只读查回与 `A` 完全一致的版本顺序、缺口、汇总原因和效用（`stale: false`），响应不含 `v3`/`v4` 或成员身份。`B` 调 `POST` 返回 `403`。未生成的 `PUBLIC_POST` 独立返回 `404`。非法用途返回 `400`。 |
| R2 临时目标重算与隔离 | `A` 事先确认群内清单 `S0`（含 `X`、`Y`），再将推荐表单目标临时改为 `2` 重算。随后 `A` 查活动列表与已确认清单，`B` 刷新推荐 | 重算返回 `requestedCount: 2`、`complete: true`，版本与顺序不变，缺口归零。`desiredPhotoCount` 仍为 `3`，`S0` 未改写。`B` 读到最新的目标 2 完整快照。 |
| R3 临时故障同用途重试 | `B` 选定 `PUBLIC_POST` 或 `INTERNAL_SHARE` 期间模拟 `GET /selections` 返回 `503` 或断网，恢复后点击「重新读取」 | 前端保留当前所选用途，展示错误与「重新读取」按钮。点击后仅按原用途重发 `GET`，不发 `POST`，不重置用途，也不被切回前的旧响应覆盖（`AbortController` 取消在途读取）。 |

### 2. 推荐是否过期，清单能否下载

从 R2 的群内推荐和清单 `S0`（X、Y）开始。只要尚未生成公开推荐，即使授权、名单或版本发生变化，查询 `PUBLIC_POST` 仍返回 `404`。**要核对下表的两个用途，先由 A 分别生成群内、公开两份推荐**，确认两次读取均为 `stale: false`。各行独立执行，每次从上述基线开始，确保原图可用。每次变更后立即读取推荐并下载原单，期间不重算。

| 操作 | 群内 `stale` | 公开 `stale` | A 下载原群内清单 `S0` |
|---|---|---|---|
| 仅修改评分 | `false` | `false` | `200`。评分不影响授权，重算后才采用新评分。 |
| B 撤回 X 的群内许可 | `true` | `false` | `409`，无附件。B 重读清单时只看到 Y。拒绝期间重算推荐也不能交付原单。 |
| B 撤回 X 的群内许可，再在原版本、原名单修订下恢复允许 | `true → false` | `false` | `409 → 200`。恢复后原清单可再次通过复核。 |
| 重复确认 X 已确认的相同名单 | `false` | `false` | `200`。修订号和许可不变。 |
| 增删 X 的出镜人，名单修订号递增 | `true` | `true` | `409`。即使新修订全员允许，旧单仍绑定旧修订。 |
| 上传 X 的新版本 | `true` | `true` | `409`。新版需重新核实名单，获准后也不能替换旧单中的 X。 |
| 仅给清单外的 Z 换版 | `true` | `true` | `200`。推荐指纹涵盖所有候选，清单只复核 X 和 Y。 |

`stale` 比较的是读取时和生成时的资格指纹。成员列表、评分或个人决定发生变化，若版本、修订、汇总资格及原因都保持一致，指纹就不变。若撤回期间曾重算，恢复许可后应与**重算时**的指纹比较。

### 3. 页面提示与交付边界

- **普通成员**　[成员端](../../frontend/src/components/useMemberRecommendation.ts)返回相册、切换用途或刷新时重读推荐。[入选理由](../../frontend/src/components/PhotoRecommendation.vue)将过期结果标为「历史记录」，仍保留生成时的入选版本 ID。若旧版本已不在当前列表，页面提示「当前相册中不可用」。
- **发起人**　[相册页](../../frontend/src/views/AlbumView.vue)保存本人评分、名单或新版后清空原推荐。本人更改分享决定只影响对应用途。[推荐面板](../../frontend/src/components/usePhotoRecommendation.ts)返回时通过 `verifyEligibility()` 核对非空入选集合。入选版本失格则提示重新计算，核对失败则提示重试，不自动生成。其他成员仅改评分时，原推荐仍按生成时评分展示。
- **重新交付**　[导出服务](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportService.java)在打包前、发送前复核清单全部条目。若 X 仍被拒绝，只交付 Y 需要另行确认单图清单。X 换版或名单修订后，要交付新的 X，须按当前版本及修订重新确认并取得新的 `selectionId`。重算推荐不会修改 `S0`。
- **隐私边界**　推荐只列出生成时入选的版本。被排除的版本只按 `ROSTER_UNCONFIRMED` 和 `AUTHORIZATION_REQUIRED` 汇总数量，缺口另列为 `INSUFFICIENT_CANDIDATES`。不展示个人决定或拒绝者身份。

## 验收对照与缺口清单（供 #36–#38 结项判断）

以下对照基于主线 [`a6211a7`](https://github.com/Jdeciderz23/frame-and-say/commit/a6211a7011dd836ee3ac8f00194ae639e3924c82) 核对，沿用已有 [MySQL 8.4.13 迁移实测](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548)（整理入 [PR #119](https://github.com/Jdeciderz23/frame-and-say/pull/119)）与 [NFR-02 算法基准](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7832578880)（10 成员 × 100 照片目标 10 张，[RecommendationPerformanceTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationPerformanceTest.java) 主线实测 `p95 = 1.861 ms < 1 s`），不重复做已完成实验。

| 需求 / 场景 | 四候选样例与期望 | 自动化测试断言 | 已有主线与联调证据 | 缺口与结项判断 |
|---|---|---|---|---|
| **US-18 / UC-16 / [#36](https://github.com/Jdeciderz23/frame-and-say/issues/36)** 读懂入选理由与成员只读 | `(+1,0)`、`(0,+1)` 选两张得最低效用 `1.0`、总效用 `2.0`。未生成 `404`、生成后只读同快照、`POST` 为 `403`、撤回 `stale = true`、不披露个人决定 | [FairSelectorTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java)（12 项）、[SelectionResultSerializationTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/SelectionResultSerializationTest.java)（4 项）、[RecommendationIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java)（5 项）、[AuthorizationBoundaryIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java)（含推荐相关断言）、前端 [recommendation.test.ts](../../frontend/src/api/recommendation.test.ts)（4 项）与 [useMemberRecommendation.test.ts](../../frontend/src/components/useMemberRecommendation.test.ts)（4 项） | [主线接口收口](https://github.com/Jdeciderz23/frame-and-say/issues/36#issuecomment-7832567974) · [主线响应式截图](https://github.com/Jdeciderz23/frame-and-say/issues/36#issuecomment-7941733877) · [OIDC 双会话只读核对](https://github.com/Jdeciderz23/frame-and-say/issues/116#issuecomment-7958587290) · 组长 `a6211a7` 双窗口核对（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | 已覆盖，可核对关闭 #36 |
| **US-19 / UC-17 / [#37](https://github.com/Jdeciderz23/frame-and-say/issues/37)** 核对数量不足的原因 | 目标 3 张，4 个候选中选 2 张（1 待确认 + 1 高分被拒），返回 2 版本、`complete: false`、`AUTHORIZATION_REQUIRED: 2`、`INSUFFICIENT_CANDIDATES: 1`，不含拒绝者或被排版本 | [CandidateFilterTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/CandidateFilterTest.java)（8 项）、[SelectionInputValidatorTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/SelectionInputValidatorTest.java)（13 项）、`FairSelectorTest` 缺口与零候选断言、`RecommendationIntegrationTest.fourCandidateFlow…`、`AuthorizationBoundaryIntegrationTest.recommendationUsesCurrentPurpose…` | [主线接口收口](https://github.com/Jdeciderz23/frame-and-say/issues/37#issuecomment-7832571264) · [主线数量不足截图](https://github.com/Jdeciderz23/frame-and-say/issues/37#issuecomment-7941734800) · 组长复核（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | 已覆盖，可核对关闭 #37 |
| **US-20 / UC-18 / [#38](https://github.com/Jdeciderz23/frame-and-say/issues/38)** 调整数量重新计算 | 临时目标从 3 改为 2 后重算，组合与顺序不变、`complete: true`、缺口消失、活动默认目标仍 3、既有确认清单不变、成员只读同步更新 | `RecommendationIntegrationTest.fourCandidateFlowPreservesSavedTargetAndConfirmedSelectionAndExposesStaleRead`、`AuthorizationBoundaryIntegrationTest` 重算断言、前端 [usePhotoRecommendation.test.ts](../../frontend/src/components/usePhotoRecommendation.test.ts)（12 项） | [主线及 MySQL 8.4.13 复验](https://github.com/Jdeciderz23/frame-and-say/issues/38#issuecomment-7832575062) · [主线重算前后截图](https://github.com/Jdeciderz23/frame-and-say/issues/38#issuecomment-7941735869) · 组长复核（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | 已覆盖，可核对关闭 #38 |
| **并发生成与 V11 迁移** | H2 双线程并发 `count=1/2` 均 `200`、仅留一份主子表一致快照。V9 → V10 → V11 保留旧数据及约束生效 | `RecommendationIntegrationTest.concurrentGenerationsSerialize…`（8 轮 `CyclicBarrier`）、`flywayUpgradeFromV9ThroughV10ToV11…`、`memberJoiningAfterTheRosterRead…` | [MySQL 8.4.13 实测](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548) · [主线 Compose CI](https://github.com/Jdeciderz23/frame-and-say/actions/runs/50250026814/job/154982884636) | 沿用既有证据，无须重做迁移实验 |

### 后续验证与设计边界

1. **自动化测试**　`RecommendationIntegrationTest` 已覆盖撤回许可、新增照片和成员中途入组。可补充仅修改评分、同修订重新允许、变更名单和换版后未重算时的 `stale` 断言。换版后重算排除新版已有 `AuthorizationBoundaryIntegrationTest` 覆盖。
2. **发起人返回相册**　`verifyEligibility()` 只检查已有入选版本。若仅未入选版本的资格改变，或原推荐为空，这次检查不会清空推荐。发起人可手动重算。
3. **联合验收**　网页下载和错误恢复（A5）由 [#115](https://github.com/Jdeciderz23/frame-and-say/issues/115) 跟进。会话过期后恢复活动（A6 余项）沿用 [#116 的 OIDC 双会话环境](https://github.com/Jdeciderz23/frame-and-say/issues/116#issuecomment-7958587290)，与独立 Compose 环境的重启、换版及交付验证（B2–B5）一并由 [#114](https://github.com/Jdeciderz23/frame-and-say/issues/114) 跟踪。
4. **算法选择**　未评分是否继续按 0 计入效用、贪心 max-min 是否替换为精确 leximin，见[推荐输入输出契约](../api/recommendation-dto.md#待团队确认的技术问题)。
