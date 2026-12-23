# 推荐选片与快照失效详细设计

活动默认目标、本次推荐快照与已确认清单分开维护。发起人选择分享用途与本次目标张数后，系统先消费构件一给出的授权结论排除不合格照片，再按确定性公平规则选片并按 `(event_id, purpose)` 落库，供普通成员只读查看同一份汇总；当授权、名单或照片版本变化时，只读接口通过资格指纹标记 `stale = true`，而不自动重算，也不会改写活动默认目标或已确认清单。

对应 [UC-15 获得符合用途的推荐组合](../11-srs.md#uc-15)、[UC-16 读懂入选理由](../11-srs.md#uc-16)、[UC-17 核对数量不足的原因](../11-srs.md#uc-17)、[UC-18 调整数量重新计算](../11-srs.md#uc-18) 及 [NFR-02 小规模推荐响应时间](../11-srs.md#nfr-02)。调用顺序与契约基线见 [UC-15 推荐顺序图](../../models/recommendation-sequence.md)、[推荐输入输出契约](../api/recommendation-dto.md) 与 [OpenAPI 契约](../api/openapi.yaml)；上游授权资格判定与下游整单导出复核见构件一 [#116](https://github.com/Jdeciderz23/frame-and-say/issues/116)（[PR #121](https://github.com/Jdeciderz23/frame-and-say/pull/121)），全链路串接见总稿 [#114](https://github.com/Jdeciderz23/frame-and-say/issues/114)（[PR #122](https://github.com/Jdeciderz23/frame-and-say/pull/122)）。

## 构件职责与双入口调用顺序

对外 HTTP 入口由 [RecommendationController](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationController.java) 暴露在同一路径 `/api/events/{eventId}/selections`：发起人调用 `POST` 生成并覆盖当前用途快照，活动成员调用 `GET` 只读查询最近一次快照。内部四个核心类职责分工如下：

| 类 | 输入 | 输出 | 职责边界 |
|---|---|---|---|
| [RecommendationService](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationService.java) | `eventId`、`actorId`、`purpose`（生成另含 `count`） | [SelectionResult](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionResult.java)（生成 `stale = false`，读取按指纹返回 `false/true`） | 编排权限、事务与锁；调用构件一读取资格、查成员与完整评分矩阵、计算资格指纹，协调算法与落库 |
| [CandidateFilter](../../backend/src/main/java/com/groupphoto/consensus/recommendation/CandidateFilter.java) | [SelectionInput](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInput.java) | `FilteredCandidates(eligible, excludedByReason, shortfall)` 与 `toReasonCounts()` | 纯 Java 硬约束过滤：仅放行 `eligible = true && reason = ELIGIBLE`；结论缺失或矛盾抛 `IllegalArgumentException`；将 `CONSENT_DENIED` 与 `CONSENT_PENDING` 合并为 `AUTHORIZATION_REQUIRED`，只计数量不暴露个人 |
| [FairSelector](../../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java) | `SelectionInput` | `SelectionResult`（`stale` 初始为 `false`） | 纯 Java 唯一算法入口：依次调用 [SelectionInputValidator](../../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInputValidator.java) 校验、`CandidateFilter.filter` 过滤、贪心 max-min 选片、汇总指标与原因 |
| [RecommendationStore](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationStore.java) | 写入：`(eventId, purpose, result, fingerprint)`；读取：`(eventId, purpose)` | 写入：`void`；读取：`Optional<StoredSelection>` | 读写 V11 三张表（`recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons`）；按 `sort_order` 还原入选顺序，按 `ReasonCode` 枚举顺序还原原因顺序 |

### 1. 生成入口（`POST /api/events/{eventId}/selections`）

1. **身份与参数校验**：控制器先通过 `CurrentActor.requireId()` 确认已登录身份（匿名返回 `401`），校验 `count` 在 `1–100` 且 `purpose` 非空（非法返回 `400`），进入 `RecommendationService.select`。
2. **角色与行锁**：在 `@Transactional(isolation = Isolation.READ_COMMITTED)` 内，依次调用 `EventMembership.requireOrganizer(eventId, actorId)`（普通成员或非成员返回 `403`）和 `EventMembership.lockEvent(eventId)`（对 `events` 主键行执行 `SELECT id FROM events WHERE id = ? FOR UPDATE`，活动不存在返回 `404`）。
3. **单次读取资格**：调用构件一 [ConsentService.recommendationEligibility](../../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) 取得该活动所有未删除照片的**当前最新版本**、最新 `subject_revision` 及在所选 `purpose` 下的 [Publications.Eligibility](../../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java)。推荐模块只读取该结论，不重算、不放宽授权。
4. **构造完整输入并计算**：
   - 调用 `EventMembership.list(eventId, actorId)` 取得当前活动成员列表（发起人与普通成员同等参与效用计算）。
   - 执行 `preferences(eventId, members, candidates)`：基于上述已取得的成员 ID 与候选版本 ID 集合做 `LEFT JOIN photo_preferences`，生成「成员 × 候选版本」完整矩阵（未评分行显式为 `score = null`，与明确评 `0` 分区分）。
   - 调用 `FairSelector.select(input)`：结构校验 → 硬约束过滤 → 贪心 max-min 选片 → 输出 `SelectionResult`（`stale = false`）。
5. **计算指纹并覆盖落库**：基于第 3 步的**同一批 `eligibilities`** 计算 `eligibilityFingerprint`（按 `photoVersionId` 升序拼接 `photoVersionId:subjectRevision:eligible:reason` 后取 SHA-256），在同一事务内调用 `RecommendationStore.save`：先 `DELETE FROM recommendation_results WHERE event_id = :eventId AND purpose = :purpose`（依赖外键 `ON DELETE CASCADE` 清除两张子表），再依次插入主表、`recommendation_selected_versions`（记录 `sort_order`）和 `recommendation_reasons`。事务提交后释放活动行锁并返回 `200 OK`。

### 2. 读取入口（`GET /api/events/{eventId}/selections?purpose=...`）

1. **身份与参数校验**：`purpose` 缺省为 `INTERNAL_SHARE`，非法枚举值返回 `400`；匿名返回 `401`。
2. **只读一致性快照**：`RecommendationService.read` 运行在 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`，先调用 `EventMembership.requireMember(eventId, actorId)`（非成员返回 `403`）。
3. **查回快照**：调用 `RecommendationStore.find(eventId, purpose)` 读取主表与两张明细表；若发起人尚未为该用途生成过推荐，返回 `404 application/problem+json`（`The organizer has not generated a recommendation for this purpose`），**不会**按活动默认目标自动补算。
4. **指纹比对**：调用 `ConsentService.recommendationEligibility` 计算当前资格指纹，与已保存的 `eligibility_fingerprint` 比对。若一致则直接返回原结果（`stale = false`）；若不一致则返回原结果并置 `stale = true`，不改写数据库。

### 3. 事务边界与并发防混写

| 场景 | 隔离级别与锁 | 如何避免混写与脏读 |
|---|---|---|
| 同一活动并发 `POST` 生成 | `READ_COMMITTED` + `events` 行锁（`SELECT … FOR UPDATE`） | 两个并发生成请求在 `lockEvent` 处串行排队；同一事务内原子执行「级联删除旧快照 → 写入新主表与两张子表」，因此后到的请求不会把前一次的入选顺序或原因拼进本次结果，表内始终只有一份完整的 `(event_id, purpose)` 快照。 |
| 为何生成不用 `REPEATABLE_READ` | 已由 `48c7b6a` 实测修复 | 若 `select` 用 `REPEATABLE_READ`，等待行锁的第二个事务在先前的 `requireOrganizer` 查询时就已固定 MVCC 快照；获得锁后执行 `DELETE` 看不到第一事务刚提交的行，随后的 `INSERT` 会触发主键冲突（`DuplicateKeyException`）。改用 `READ_COMMITTED` 后，等锁放行的 `DELETE` 可见最新已提交行，8 轮双线程 `CyclicBarrier` 并发生成全部返回 `200`。 |
| 生成期间有新成员入组 | 评分查询限定 `memberIds` | `READ_COMMITTED` 下读取评分时用 `WHERE m.event_id = :eventId AND m.user_id IN (:memberIds)` 锁定已读取的成员集合，避免出现 `SelectionInputValidator` 的 `UNKNOWN_PREFERENCE_MEMBER` 或半套评分矩阵；中途入组的成员从下一次生成开始计入效用。 |
| 成员并发 `GET` 读取 | `readOnly = true, REPEATABLE_READ` | 成员在单个一致性快照中读取主表、入选版本表和原因表，不会读到只删未插或主子表版本错位的中间态；不同用途在 `(event_id, purpose)` 上相互独立，互不覆盖。 |

> **与构件一锁粒度的边界**：推荐生成锁活动行（`events`），不持有 `photos` 行锁；构件一在授权写入、名单更新、换版、确认清单与导出复核时锁照片行（`photos`）。推荐不参与交付放行，即使生成过程中出镜人并发撤回授权，后续 `GET` 读取会通过指纹检测出 `stale = true`，而确认清单与导出仍由构件一按 `photos` 行锁独立拦截。

## 四候选样例推演与排序规则

沿用 [推荐输入输出契约](../api/recommendation-dto.md#recommendation-contract-examples) 与主线集成测试的固定四候选场景。活动 `E` 已保存默认目标 `events.desired_photo_count = 3`，包含发起人 `A`、普通成员 `B`（仅 `B` 出镜，四张照片名单修订均为 `1`），且 `A` 事先已对 `X`、`Y` 确认过一份群内清单 `S0`：

| 照片（版本 ID 示意） | `A`、`B` 评分 | 群内授权结论（`INTERNAL_SHARE`） | 候选过滤结果 |
|---|---|---|---|
| `X`（`<v1>`，字典序较小） | `+1`、`0` | 全员允许 → `(true, ELIGIBLE)` | 进入合格候选 |
| `Y`（`<v2>`，字典序较大） | `0`、`+1` | 全员允许 → `(true, ELIGIBLE)` | 进入合格候选 |
| `Z`（`<v3>`） | `null`、`null`（未评） | 待确认 → `(false, CONSENT_PENDING)` | 排除，归入 `AUTHORIZATION_REQUIRED` |
| `W`（`<v4>`） | `+1`、`+1` | 拒绝 → `(false, CONSENT_DENIED)` | 排除，归入 `AUTHORIZATION_REQUIRED`（高分不放行） |

### 排序与并列规则（[FairSelector](../../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java)）

- **效用口径**：成员效用 = 该成员对当前已选照片集合的评分之和；`null`（未评分）在存储层保留缺失状态，在现行原型算法中按 `0` 计入求和（是否区分未评分与 `0` 分以及是否替换为精确 leximin 继续作为契约待决项跟踪）。
- **逐张贪心选择与三级并列规则**：初始所有成员累计效用为 `0`。每一步遍历剩余合格候选，模拟加入该候选后所有成员的新累计效用，按以下优先级择优：
  1. **最低成员累计评分最大**（`min > bestMin`）；
  2. **并列时比较总分**（所有成员累计评分之和 `total > bestTotal`）；
  3. **仍并列时按 `photoVersionId` 字符串字典序取较小者**（`candidate.photoVersionId().compareTo(bestVersionId) < 0`），确保任意两次同输入运行顺序完全一致。

### 逐步推演

1. **过滤阶段（目标 3 张）**：`CandidateFilter.filter` 得到 `eligible = [<v1>, <v2>]`（`eligiblePhotoCount = 2`）、`excludedByReason = {CONSENT_PENDING: 1, CONSENT_DENIED: 1}`、`shortfall = max(0, 3 - 2) = 1`。`toReasonCounts()` 按固定顺序输出 `AUTHORIZATION_REQUIRED: 2`（不区分待确认与拒绝，也不透露 `Z`/`W` 的版本 ID 或拒绝者身份）与 `INSUFFICIENT_CANDIDATES: 1`。
2. **第 1 轮选片**（当前效用 `(A=0, B=0)`）：
   - 试选 `<v1>`（X）：新效用 `(1, 0)` → 最低分 `0`，总分 `1`；
   - 试选 `<v2>`（Y）：新效用 `(0, 1)` → 最低分 `0`，总分 `1`；
   - 最低分与总分均并列，按 `photoVersionId` 字典序选中较小的 `<v1>`，累计效用更新为 `(1, 0)`。
3. **第 2 轮选片**（剩余合格候选仅 `<v2>`）：
   - 加入 `<v2>`（Y）：新效用 `(1, 1)` → 最低分 `1`，总分 `2`；
   - 合格候选已用尽（选中 2 张 < 目标 3 张），输出 `requestedCount: 3`、`complete: false`、`selectedPhotoVersionIds: ["<v1>", "<v2>"]`、`minimumMemberUtility: 1.0`、`totalMemberUtility: 2.0`、`stale: false`。
4. **临时改选 2 张重算（`POST {"count": 2, "purpose": "INTERNAL_SHARE"}`）**：
   - 过滤得到相同 `eligible = [<v1>, <v2>]`，但 `shortfall = max(0, 2 - 2) = 0`；
   - 选片顺序与效用完全一致（`["<v1>", "<v2>"]`，最低 `1.0`、总分 `2.0`），状态变为 `requestedCount: 2`、`complete: true`；`reasons` 不再出现 `INSUFFICIENT_CANDIDATES`，仍保留 `AUTHORIZATION_REQUIRED: 2` 以解释被排除的两张照片；
   - **三类数据隔离核对**：`GET /api/events` 读回活动默认目标 `desiredPhotoCount` **仍为 `3`**；`GET /api/events/{E}/confirmed-selections` 读回的已确认清单 `S0` 的 `selectionId` 与条目顺序**保持原值不变**；仅 `recommendation_*` 中 `(E, INTERNAL_SHARE)` 的快照被更新为目标 2 的完整结果。

## 可重复验证用例与失效语义（12/25 联调）

以下用例沿用上方四候选数据（`A` 为发起人，`B` 为普通成员，两个隔离会话），接口请求/响应原文见 [可重复演示样例](../api/recommendation-dto.md#recommendation-contract-examples)，与总测试计划中的 `A1`、`A2`、`A4` 直接对应：

### 1. 基线快照与只读恢复用例

| 编号 | 操作步骤 | 预期结果 |
|---|---|---|
| R1 未生成与只读隔离 | 发起人未生成前，`B` 查 `GET /selections?purpose=INTERNAL_SHARE`；`A` 以目标 3 生成后，`B` 刷新重读，再直接调用 `POST /selections`，并切换查 `PUBLIC_POST` | 未生成返回 `404`（页面提示发起人尚未生成）；生成后 `B` 只读查回与 `A` 完全一致的版本顺序、缺口、汇总原因和效用（`stale: false`），响应不含 `v3`/`v4` 或成员身份；`B` 调 `POST` 返回 `403`；未生成的 `PUBLIC_POST` 独立返回 `404`；非法用途返回 `400`。 |
| R2 临时目标重算与隔离 | `A` 事先确认群内清单 `S0`（含 `X`、`Y`），再将推荐表单目标临时改为 `2` 重算；随后 `A` 查活动列表与已确认清单，`B` 刷新推荐 | 重算返回 `requestedCount: 2`、`complete: true`，版本与顺序不变，缺口归零；`desiredPhotoCount` 仍为 `3`，`S0` 未改写；`B` 读到最新的目标 2 完整快照。 |
| R3 临时故障同用途重试 | `B` 选定 `PUBLIC_POST` 或 `INTERNAL_SHARE` 期间模拟 `GET /selections` 返回 `503` 或断网，恢复后点击「重新读取」 | 前端保留当前所选用途，展示错误与「重新读取」按钮；点击后仅按原用途重发 `GET`，不发 `POST`，不重置用途，也不被切回前的旧响应覆盖（`AbortController` 取消在途读取）。 |

### 2. 四类变更对服务端 `stale` 与前端提示的影响

服务端指纹按 `photoVersionId` 升序拼接当前用途下**全部未删除照片当前版本**的 `photoVersionId:subjectRevision:eligible:reason` 做 SHA-256；前端由 [useMemberRecommendation](../../frontend/src/components/useMemberRecommendation.ts)（普通成员）、[usePhotoRecommendation](../../frontend/src/components/usePhotoRecommendation.ts) 与 [AlbumView](../../frontend/src/views/AlbumView.vue)（发起人）分别处理提示：

| 变更类型 | 服务端 `GET` 的 `stale` | 普通成员端提示（`PhotoRecommendation.vue`） | 发起人端提示（`usePhotoRecommendation` + `AlbumView`） | 与已确认清单 / 导出的关系 |
|---|---|---|---|---|
| **仅评分变化**（`PUT /preferences/me`） | **`false`**（指纹不含评分与成员列表；效用仍解释生成时评分） | 返页/刷新重读得 `stale: false`，继续显示生成时快照，提示「以下为发起人最近一次生成的推荐，效用按当时的评分计算。」 | **本人改评分**：`PhotoPreference` 触发 `@saved` → `invalidate()`（不限用途），清空旧结果并提示重新计算（保存未明触发 `ratingUncertain`）；**他人改评分**：返页 `verifyEligibility()` 仅查 `GET /consent-progress`，不清空旧结果，点「重新计算」后采用新评分 | 评分不参与授权，**不影响**已确认清单与导出 |
| **撤回授权**（`PUT /consents/me` 改 `DENY`） | **同用途 `true`**，另一用途保持 `false`（该用途任一当前版本资格变化即触发） | 返页、切用途或点「刷新推荐」重读得 `stale: true`；保留生成时记录供核对，状态标为「历史记录」，提示「照片、名单或授权已变化。以下为生成时的记录，推荐已失效，请等待发起人重新生成。」 | **本人撤回同用途**：`PhotoConsent` 触发 `@saved(purpose)` → `invalidate(purpose, 'updated')` 清空旧结果（另一用途不变；保存未明触发 `uncertain`）。**他人撤回**：返页触发只读 `verifyEligibility()`（或分享进度回调 `applyProgress()`），核对**非空入选集合**：入选版本失格则清空旧结果并提示 `ineligible`；仅未入选版本变化时发起人端不主动清空（范围小于服务端全候选指纹）；核对接口失败时显示 `verifyWarning`，不自动 `POST` | 含该照片的旧清单在重算前后导出均返回 `409`（无附件），成员清单列表自动隐藏失效项；**重算推荐不会修复旧清单**，须另行确认新清单 |
| **出镜名单变更**（`PUT /subjects` 首次确认或增删人员） | **两个用途均 `true`**（`subject_revision` 递增且旧修订许可失效；注：重复提交已确认的相同名单不递增修订号，`stale` 仍 `false`） | 返页/刷新重读得 `stale: true`，标为「历史记录」并提示等待发起人重新生成 | 发起人改名单后 `PhotoSubjects` 触发 `@saved` → `updatePhotoVersion` 调用 `invalidate()`（刷新相册列表检测到 `photoListSignature` 含 `subjectRevision` 变化亦触发），立即清空旧结果并提示重新计算；若通过他端变更导致入选版本变为待确认，返页 `verifyEligibility()` 也触发 `ineligible` | 旧清单绑定的 `subject_revision` 已过期，即使成员在新修订下重新允许，旧清单导出仍返回 `409`，必须**重新确认** |
| **换版**（`POST /photos/{id}/versions` 上传新版本） | **两个用途均 `true`**（当前版本 ID 替换，新版初始 `roster_confirmed = FALSE`、`subject_revision = 0`） | 照片列表更新或返页触发重读得 `stale: true`，标为「历史记录」；入选列表若找不到旧版本 ID，则显示「版本 `<id>`（当前相册中不可用）」而非错指新版 | 发起人本人换版触发 `PhotoVersions` `@current-version` → `updatePhotoVersion` 调用 `invalidate()`；原上传者换版后，发起人返页 `verifyEligibility()` 取回的 `consent-progress` 已变为新版本 ID，旧入选 ID 不在合格集合内，触发 `ineligible` 清空旧结果并提示重新计算 | 旧清单绑定旧 `photoVersionId`，即使新版确认名单并获准，旧清单导出仍返回 `409`，必须对新版**另行确认** |

### 3. 区分「重算推荐」与「重新确认清单」及隐私边界

- **重算不等于确认**：`POST /selections` 只覆写 V11 推荐快照，既不修改 `events.desired_photo_count`，也不修改、删除或新建 `confirmed_selections`。发起人在撤回、名单修订或换版后，即使已按最新条件重算推荐，旧清单 `S0` 导出依然被构件一拒绝（`409`）；必须前往「分享确认进度」按当前合格版本和最新 `subject_revision` 提交 `POST /confirmed-selections` 取得新 `selectionId` 才能下载。
- **只展示汇总理由**：无论发起人还是普通成员，推荐接口及页面仅输出公开原因码（`ROSTER_UNCONFIRMED`、`AUTHORIZATION_REQUIRED`、`INSUFFICIENT_CANDIDATES`）与张数、可选照片数及群体效用指标，绝不返回被排除的照片版本 ID、个人授权状态或拒绝者身份。

## 验收对照与缺口清单（供 #36–#38 结项判断）

以下对照基于主线 [`a6211a7`](https://github.com/Jdeciderz23/frame-and-say/commit/a6211a7011dd836ee3ac8f00194ae639e3924c82) 核对，沿用已有 [MySQL 8.4.13 迁移实测](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548)（整理入 [PR #119](https://github.com/Jdeciderz23/frame-and-say/pull/119)）与 [NFR-02 算法基准](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7832578880)（10 成员 × 100 照片目标 10 张，[RecommendationPerformanceTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationPerformanceTest.java) 主线实测 `p95 = 1.861 ms < 1 s`），不重复做已完成实验。

| 需求 / 场景 | 四候选样例与期望 | 自动化测试断言 | 已有主线与联调证据 | 缺口与结项判断 |
|---|---|---|---|---|
| **US-18 / UC-16 / [#36](https://github.com/Jdeciderz23/frame-and-say/issues/36)** 读懂入选理由与成员只读 | `(+1,0)`、`(0,+1)` 选两张得最低效用 `1.0`、总效用 `2.0`；未生成 `404`、生成后只读同快照、`POST` 为 `403`、撤回 `stale = true`、不披露个人决定 | [FairSelectorTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java)（12 项）、[SelectionResultSerializationTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/SelectionResultSerializationTest.java)（4 项）、[RecommendationIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java)（5 项）、[AuthorizationBoundaryIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java)（推荐相关 2 项）、前端 [recommendation.test.ts](../../frontend/src/api/recommendation.test.ts)（4 项）与 [useMemberRecommendation.test.ts](../../frontend/src/components/useMemberRecommendation.test.ts)（4 项） | [主线接口收口](https://github.com/Jdeciderz23/frame-and-say/issues/36#issuecomment-7832567974) · [主线响应式截图](https://github.com/Jdeciderz23/frame-and-say/issues/36#issuecomment-7941733877) · [OIDC 双会话只读核对](https://github.com/Jdeciderz23/frame-and-say/issues/116#issuecomment-7958587290) · 组长 `a6211a7` 双窗口核对（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | **无阻塞结项的功能缺口**；可供组长核对关闭 #36 |
| **US-19 / UC-17 / [#37](https://github.com/Jdeciderz23/frame-and-say/issues/37)** 核对数量不足的原因 | 目标 3、4 选 2（1 待确认 + 1 高分被拒）：返回 2 版本、`complete: false`、`AUTHORIZATION_REQUIRED: 2`、`INSUFFICIENT_CANDIDATES: 1`，不含拒绝者或被排版本 | [CandidateFilterTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/CandidateFilterTest.java)（8 项）、[SelectionInputValidatorTest](../../backend/src/test/java/com/groupphoto/consensus/recommendation/SelectionInputValidatorTest.java)（13 项）、`FairSelectorTest` 缺口与零候选断言、`RecommendationIntegrationTest.fourCandidateFlow…`、`AuthorizationBoundaryIntegrationTest.recommendationUsesCurrentPurpose…` | [主线接口收口](https://github.com/Jdeciderz23/frame-and-say/issues/37#issuecomment-7832571264) · [主线数量不足截图](https://github.com/Jdeciderz23/frame-and-say/issues/37#issuecomment-7941734800) · 组长复核（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | **无阻塞结项的功能缺口**；可供组长核对关闭 #37 |
| **US-20 / UC-18 / [#38](https://github.com/Jdeciderz23/frame-and-say/issues/38)** 调整数量重新计算 | 临时目标 3 → 2 重算：同组合与顺序不变、`complete: true`、缺口消失、活动默认目标仍 3、既有确认清单不变、成员只读同步更新 | `RecommendationIntegrationTest.fourCandidateFlowPreservesSavedTargetAndConfirmedSelectionAndExposesStaleRead`、`AuthorizationBoundaryIntegrationTest` 重算断言、前端 [usePhotoRecommendation.test.ts](../../frontend/src/components/usePhotoRecommendation.test.ts)（12 项） | [主线及 MySQL 8.4.13 复验](https://github.com/Jdeciderz23/frame-and-say/issues/38#issuecomment-7832575062) · [主线重算前后截图](https://github.com/Jdeciderz23/frame-and-say/issues/38#issuecomment-7941735869) · 组长复核（[#19](https://github.com/Jdeciderz23/frame-and-say/issues/19)） | **无阻塞结项的功能缺口**；可供组长核对关闭 #38 |
| **并发生成与 V11 迁移** | 双线程并发 `count=1/2` 均 `200`、仅留一份主子表一致快照；V9 → V10 → V11 保留旧数据及约束生效 | `RecommendationIntegrationTest.concurrentGenerationsSerialize…`（8 轮 `CyclicBarrier`）、`flywayUpgradeFromV9ThroughV10ToV11…`、`memberJoiningAfterTheRosterRead…` | [MySQL 8.4.13 实测](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548) · [主线 Compose CI](https://github.com/Jdeciderz23/frame-and-say/actions/runs/50250026814/job/154982884636) | 沿用既有证据，无须重做迁移实验 |

### 明确标出的剩余缺口与边界

1. **后端细粒度 `stale` 自动化断言（可按需补测，不阻塞 #36–#38 结项）**：`RecommendationIntegrationTest` 目前已直接断言「撤回授权 → `stale: true`」「新增照片 → `stale: true`」和「中途新成员入组并评分 → 原快照不变且 `stale: false`」，但尚未单独编写端到端断言覆盖「生成后**仅修改已有成员评分**保持 `stale: false`」「**出镜名单变更**（`subjectRevision` 递增）触发 `stale: true`」和「**上传新版本（换版）**后重算前 `GET` 返回 `stale: true`」（`AuthorizationBoundaryIntegrationTest` 目前仅测了换版后重算排除新版）。若组内评审认为需要落自动化回归，可在独立测试 PR 中补一条集成用例覆盖上述三项。
2. **发起人端返页核对范围（已知设计权衡）**：发起人返页的 `verifyEligibility()` 只检查非空 `selectedPhotoVersionIds` 是否仍满足当前用途，范围小于服务端的全候选指纹；当仅未入选照片资格变化或原推荐为空时，发起人端不会自动清空，需手动点击「重新计算」。
3. **跨模块联调与第二轮部署验收（分别跟踪既有周卡）**：网页导出按钮与错误恢复（`A5`）待 [#115](https://github.com/Jdeciderz23/frame-and-say/issues/115) 接入后联调；OIDC 会话过期后的活动恢复（`A6` 余项）跟踪 [#116](https://github.com/Jdeciderz23/frame-and-say/issues/116)；独立 Compose 全栈环境的第二轮重启与换版全程验收（`B2`–`B5`）按 [#114](https://github.com/Jdeciderz23/frame-and-say/issues/114) 排期执行。
4. **算法与效用契约待决项**：未评分（`null`）暂按 `0` 计入效用、贪心 max-min 是否替换为精确 leximin，继续在 [推荐输入输出契约](../api/recommendation-dto.md#待团队确认的技术问题) 跟踪评审结论。
