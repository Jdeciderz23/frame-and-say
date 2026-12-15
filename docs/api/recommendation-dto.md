# 推荐输入输出契约

对应代码位于 `backend/src/main/java/com/groupphoto/consensus/recommendation/`。算法模块保持纯 Java，应用服务负责读取数据库并构造输入。

活动发起人通过 [`POST /api/events/{eventId}/selections`](openapi.yaml) 提交 `count` 与 `purpose`，得到当前候选、偏好与授权条件下的 `Selection`。活动相册的「推荐选片」可以从已保存的活动目标取初始值，也可以在表单中为本次计算指定数量。查看结果时可展开入选理由。清单确认和导出仍按各自接口复核。

普通成员通过 [`GET /api/events/{eventId}/selections`](openapi.yaml) 只读查看发起人最近一次为该用途实际生成的推荐：结果按活动与用途落库查回，成员只能切换用途，不能生成或重算。返回同一份 `Selection`（入选版本、完整度、汇总原因码与效用），只给数量口径，不披露个人授权决定。发起人尚未为该用途生成时返回 `404`；生成后授权或名单已变化时返回 `stale: true`，并保留旧结果供查看。

本文件定义“应用用例交给算法什么”和“算法能返回什么”：先列当前可用的能力，再给出输入/输出契约、待确认的规则与验证方法。推荐流程的顺序图见 [models/recommendation-sequence.md](../../models/recommendation-sequence.md)。

## 当前可用的能力

| 能力 | 入口 | 说明 |
|---|---|---|
| 输入契约 | `SelectionInput`、`Candidate`、`EventMember`、`Preference` | 不可变 DTO，定义应用用例交给算法的全部字段 |
| 结构校验 | `SelectionInputValidator.validate` / `requireValid` | 一次返回全部问题；`requireValid` 在有问题时抛 `InvalidSelectionInputException` |
| 候选过滤 | `CandidateFilter.filter` | 只放行 `eligible = true` 且 `reason = ELIGIBLE`，按原因计数并给出缺口 |
| 对外原因码 | `FilteredCandidates.toReasonCounts` | 汇总 `ROSTER_UNCONFIRMED` / `AUTHORIZATION_REQUIRED` / `INSUFFICIENT_CANDIDATES` |
| 结果结构 | `SelectionResult` | 与 OpenAPI `Selection` 一致 |
| 公平选择 | `FairSelector.select` | 贪心 max-min 选择，输出确定选片、效用指标与不足原因（#12） |

## 输入

| 类型 | 字段 | 说明 |
|---|---|---|
| `SelectionInput` | `eventId` | 活动 ID，用于日志和审计，不参与计算 |
| | `purpose` | 授权用途，复用 `Publications.Purpose`：`INTERNAL_SHARE` 或 `PUBLIC_POST` |
| | `requestedCount` | 目标数量，取值 1–100 |
| | `members` | 参与本次选片的成员 |
| | `candidates` | 确切照片版本及其授权结论 |
| | `preferences` | 每位成员对每个候选版本的评分 |
| `EventMember` | `memberId` | 成员 ID。角色不影响计数，发起人同样计入成员效用 |
| `Candidate` | `photoId` | 照片 ID |
| | `photoVersionId` | 确切照片版本 ID；算法只处理传入的版本，不自行取“最新版本” |
| | `subjectRevision` | 出镜名单修订号，用于追溯授权结论绑定的修订 |
| | `authorization` | 授权策略给出的 `Publications.Eligibility`（`eligible` + `reason`） |
| `Preference` | `memberId` / `photoVersionId` | 评分对象 |
| | `score` | `-1`、`0`、`1`，或 `null`（明确未评分） |

## 评分语义

- 三档评分与偏好表 `preference_value` 的 `CHECK (preference_value BETWEEN -1 AND 1)` 一致，不另设档位。
- `null` 表示**未评分**，与评分为 `0` 不同。未评分必须显式写一条 `Preference` 记录，**不能靠缺少条目表达**。
- 输入要求“完整矩阵”：每位成员 × 每个候选版本都必须有一条记录。缺少条目视为调用方构造错误，由校验报出 `MISSING_PREFERENCE`，而不是悄悄当成 0 或中性。

## 授权语义（不可放宽）

- `Candidate.authorization` 只能来自授权模块的 `Publications.evaluate(...)` 结论。推荐算法**只读取**它，不调用数据库、不重新计算、不修改。
- `eligible = false`（拒绝、未确认、名单未确认）的候选一律不进入可选集合，评分再高也不能入选。
- 只有 `eligible = true` 且 `reason = ELIGIBLE` 的结论才进入可选集合；`reason` 为空、或 `eligible` 与 `reason` 不匹配的结论被校验标记，`CandidateFilter` 则抛出明确的输入错误，而不是静默放行。
- 校验只检查结论结构，不判断授权是否正确；授权判定仍由 `authorization` 模块唯一负责。

## 结构校验

`SelectionInputValidator.validate(input)` 返回全部问题，`requireValid(input)` 在有问题时抛出 `InvalidSelectionInputException`，便于接口层统一转成 `400`。

| 代码 | 触发条件 |
|---|---|
| `BLANK_EVENT_ID` | 活动 ID 为空白 |
| `INVALID_REQUESTED_COUNT` | 目标数量不在 1–100 |
| `BLANK_MEMBER_ID` / `BLANK_PHOTO_ID` / `BLANK_PHOTO_VERSION_ID` | 标识为空白 |
| `DUPLICATE_MEMBER_ID` | 成员 ID 重复 |
| `DUPLICATE_PHOTO_ID` | 同一张照片出现两次（即使版本不同） |
| `DUPLICATE_PHOTO_VERSION_ID` | 照片版本 ID 重复 |
| `NEGATIVE_SUBJECT_REVISION` | 名单修订号为负 |
| `INCONSISTENT_ELIGIBILITY` | `eligible` 与 `reason` 互相矛盾 |
| `MISSING_ELIGIBILITY_REASON` | 授权结论缺少 `reason`（为 `null`） |
| `BLANK_PREFERENCE_MEMBER` / `BLANK_PREFERENCE_VERSION` | 评分记录里的标识为空白 |
| `UNKNOWN_PREFERENCE_MEMBER` / `UNKNOWN_PREFERENCE_CANDIDATE` | 评分指向输入中不存在的成员或候选 |
| `INVALID_SCORE` | 评分不在 -1–1（`null` 合法） |
| `DUPLICATE_PREFERENCE` | 同一成员对同一版本有多条评分 |
| `MISSING_PREFERENCE` | 缺少某位成员对某个候选版本的记录 |

## 过滤结果与对外原因码

`CandidateFilter.filter(input)` 只应用授权结论，输出：

- `eligible`：只有 `eligible = true` 且 `reason = ELIGIBLE` 的候选，按输入顺序参与后续选择；结论不完整或不一致时抛 `IllegalArgumentException`；
- `excludedByReason`：按 `Publications.Reason` 统计的排除数量；
- `shortfall`：`目标数量 - 有效候选数`，小于 0 时记 0；
- `toReasonCounts()`：转成公开原因码，拒绝与未确认合并为 `AUTHORIZATION_REQUIRED`，只给数量，**不暴露是谁拒绝**。

| 公开原因码 | 来源 |
|---|---|
| `ROSTER_UNCONFIRMED` | 名单未确认的照片数量 |
| `AUTHORIZATION_REQUIRED` | `CONSENT_DENIED` + `CONSENT_PENDING` 的照片数量 |
| `INSUFFICIENT_CANDIDATES` | `shortfall` |

`SelectionResult` 与 OpenAPI 的 `Selection` 结构一致：`purpose`、`selectedPhotoVersionIds`、`requestedCount`、`complete`、`reasons`、`metrics` 与 `stale`。其中 `POST` 生成接口固定返回 `stale: false`，`GET` 只读接口在生成后授权或名单变化时返回 `stale: true`。`purpose` 回填本次选片的授权用途（`INTERNAL_SHARE` / `PUBLIC_POST`）：同一套候选与评分在两个用途下选片序列相同，但用途是选片记录的归属，结果必须显式保留，调用方据此区分归属（#12）。JSON 响应始终包含 `metrics` 对象（含 `eligiblePhotoCount`）。未计算的效用在 Java 中为 `null`，序列化时省略对应字段。

## 模拟数据

`backend/src/test/java/com/groupphoto/consensus/recommendation/SyntheticScenario.java` 是人工构造的固定样例：

- 5 位合成成员 `member-a` 至 `member-e`，7 个合成照片版本（固定 UUID 字符串）；
- 完整评分矩阵，含一条明确未评分记录；
- 覆盖入选、拒绝、未确认、名单未确认四种结论。

样例不含真实照片、真实用户或伪造的真实偏好，可通过 JUnit 重复运行，结果一致（`CandidateFilterTest` 有确定性断言）。

## 公平选择算法（#12）

`FairSelector.select(input)` 是唯一入口：结构校验 → 硬约束过滤 → 贪心 max-min 选择 → 汇总指标与原因，返回 `SelectionResult`。

- **成员效用** = 该成员对已入选照片的评分之和；未评分（`null`）暂按 0 计入，与评分为 0 同等参与求和。这是原型口径，见下方待确认清单第 3 条。
- **贪心 max-min**：每步在剩余可选候选中选一个，使「最小成员效用」最大；并列比较总效用；仍并列按 `photoVersionId` 字典序取最小者。结果确定、可重复。这是启发式原型口径，见下方待确认清单第 4 条。
- **指标**：`eligiblePhotoCount` 为可选候选数；`minimumMemberUtility` / `totalMemberUtility` 由算法计算。成员为空时 `minimumMemberUtility` 为 `null`（无成员可求最小值）。
- **完整度**：凑够 `requestedCount` 时 `complete = true`；否则选中全部可选候选并 `complete = false`，`reasons` 由 `FilteredCandidates.toReasonCounts()` 给出（含 `INSUFFICIENT_CANDIDATES` 缺口）。

这是启发式贪心，**不保证全局最优（leximin 公平解）**：它只看当前一步的最小效用，不做回溯。`FairSelectorTest` 的 `fairSelectionSacrificesTotalUtilityToRaiseTheMinimum` 构造了偏好分歧案例，说明公平选择会牺牲总效用、抬高最低效用，并与普通总分排序对比。

## 待团队确认的技术问题

以下条目仍需连同团队评审后写入正式契约：

1. 评分档位维持 `-1 / 0 / 1` 三档。
2. 页面以活动的 `desiredPhotoCount` 初始化推荐数量。接口要求明确传入 `count`。
3. 未评分（`null`）暂按 0 计入成员效用，与评分为 0 同等参与求和；是否区分「未评分」与「评 0 分」待确认。
4. 公平排序采用贪心 max-min：每步最大化最小成员效用，并列比较总效用，再并列按 `photoVersionId` 字典序取最小。这是启发式，不保证全局最优（leximin），是否替换为精确求解待确认。

## 运行

```sh
./scripts/maven.sh -B test -Dtest='AuthorizationBoundaryIntegrationTest,RecommendationIntegrationTest,SelectionInputValidatorTest,CandidateFilterTest,SelectionResultSerializationTest,FairSelectorTest'
./scripts/check.sh
```

<a id="recommendation-http-check"></a>

## 四候选联调

在同一活动给两张照片取得群内授权，另外两张分别待确认和拒绝。对两张可选照片，两位成员分别给 `(+1, 0)` 和 `(0, +1)`。被拒照片给两位成员都记为 `+1`，以核对高分下的授权边界。

| 需求 | 结果 |
| --- | --- |
| [#36](https://github.com/Jdeciderz23/frame-and-say/issues/36) | 「查看入选理由」显示最低成员效用 1、总效用 2，可按评分复算；普通成员只读查看发起人最近一次生成结果，不披露个人授权决定。 |
| [#37](https://github.com/Jdeciderz23/frame-and-say/issues/37) | 群内目标 3 张，选 2 张、缺 1 张、授权受限 2 张。响应只有公开原因码和数量。 |
| [#38](https://github.com/Jdeciderz23/frame-and-say/issues/38) | 本次目标改为 2 张，重算后返回同一组合和顺序，状态为完整。活动已保存的目标仍为 3 张，已确认清单保持原值。 |

使用 Windows、Chromium、Vite 和 Java 21/H2 复现。同一接口的集成测试也覆盖切换用途、当前版本更新、普通成员、匿名身份、并发生成与 V9→V10→V11 升级边界。[目标 3 张截图](../design/assets/recommendation-375.png) · [重算目标 2 张截图](../design/assets/recommendation-recalculation-375.png) · [授权边界测试](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) · [推荐全链路与并发测试](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java)

<a id="recommendation-contract-examples"></a>

## 可重复演示的请求与响应样例（#102）

以下样例沿用上方四候选场景（活动已保存目标 `desiredPhotoCount = 3`，已存在两张合格照片的群内确认清单；`v1`、`v2` 为群内合格版本，两位成员评分分别为 `(+1, 0)` 与 `(0, +1)`；`v3` 待确认、`v4` 高分 `(+1, +1)` 被拒）。其中 `{E}` 为活动 ID，`<ORG>` 与 `<MEM>` 分别为发起人和普通成员的认证凭据。

### 1. 尚未生成：成员只读返回 `404`

```http
GET /api/events/{E}/selections?purpose=INTERNAL_SHARE
Authorization: Bearer <MEM>
```

```http
HTTP/1.1 404 Not Found
Content-Type: application/problem+json

{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "The organizer has not generated a recommendation for this purpose",
  "instance": "/api/events/{E}/selections"
}
```

前端普通成员侧展示空态提示「发起人尚未生成该用途的推荐，请等待发起人生成后查看」，不出现重试按钮。

### 2. 发起人生成推荐（目标 3 张，候选不足）

```http
POST /api/events/{E}/selections
Authorization: Bearer <ORG>
Content-Type: application/json

{"count": 3, "purpose": "INTERNAL_SHARE"}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "purpose": "INTERNAL_SHARE",
  "selectedPhotoVersionIds": ["<v1>", "<v2>"],
  "requestedCount": 3,
  "complete": false,
  "reasons": [
    {"code": "AUTHORIZATION_REQUIRED", "photoCount": 2},
    {"code": "INSUFFICIENT_CANDIDATES", "photoCount": 1}
  ],
  "metrics": {
    "eligiblePhotoCount": 2,
    "minimumMemberUtility": 1.0,
    "totalMemberUtility": 2.0
  },
  "stale": false
}
```

响应不包含 `v3`、`v4` 或任何成员身份，仅给出公开原因码和汇总数量；结果按 `(event_id, purpose)` 落入 V11 推荐表。普通成员调用同一 `POST` 端点返回 `403 Forbidden`。

### 3. 成员只读查看最近一次生成结果

```http
GET /api/events/{E}/selections?purpose=INTERNAL_SHARE
Authorization: Bearer <MEM>
```

返回与步骤 2 相同的 `200 OK` JSON 汇总（`requestedCount: 3`、`complete: false`、`stale: false`）。另一用途 `GET /api/events/{E}/selections?purpose=PUBLIC_POST` 相互独立，尚未生成时仍返回 `404`。

### 4. 发起人以临时目标 2 张重算（≠ 活动默认值 3）

```http
POST /api/events/{E}/selections
Authorization: Bearer <ORG>
Content-Type: application/json

{"count": 2, "purpose": "INTERNAL_SHARE"}
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "purpose": "INTERNAL_SHARE",
  "selectedPhotoVersionIds": ["<v1>", "<v2>"],
  "requestedCount": 2,
  "complete": true,
  "reasons": [
    {"code": "AUTHORIZATION_REQUIRED", "photoCount": 2}
  ],
  "metrics": {
    "eligiblePhotoCount": 2,
    "minimumMemberUtility": 1.0,
    "totalMemberUtility": 2.0
  },
  "stale": false
}
```

重算覆盖 `(E, INTERNAL_SHARE)` 的推荐记录，缺口归零（不再输出 `INSUFFICIENT_CANDIDATES`，仅保留被排除的 `AUTHORIZATION_REQUIRED: 2`），且**不改变**活动已保存目标（`GET /api/events` 读回 `desiredPhotoCount = 3`），也**不改变**已确认清单（`GET /api/events/{E}/confirmed-selections` 保持原值）。成员再次 `GET` 读到 `requestedCount: 2`、`complete: true`、`stale: false`。

### 5. 撤回许可后成员重读识别失效（`stale: true`）

成员打开照片页把 `v1` 的 `INTERNAL_SHARE` 决定改为 `DENY` 并保存（`PUT /api/events/{E}/photos/{P1}/consents/me` 返回 `204`），返回相册后 `AlbumView` 递增 `recommendationRevision`，`PhotoRecommendation` 按当前用途重发 `GET`：

```http
GET /api/events/{E}/selections?purpose=INTERNAL_SHARE
Authorization: Bearer <MEM>
```

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "purpose": "INTERNAL_SHARE",
  "selectedPhotoVersionIds": ["<v1>", "<v2>"],
  "requestedCount": 2,
  "complete": true,
  "reasons": [
    {"code": "AUTHORIZATION_REQUIRED", "photoCount": 2}
  ],
  "metrics": {
    "eligiblePhotoCount": 2,
    "minimumMemberUtility": 1.0,
    "totalMemberUtility": 2.0
  },
  "stale": true
}
```

资格指纹比对不一致，响应保持旧结果供核对并将 `stale` 标为 `true`；页面顶部提示「该推荐对应的授权或名单已变化，内容可能已失效，请等待发起人重新生成」。

### 6. 临时读取故障与同用途重试

成员在已选用途（如 `PUBLIC_POST` 或 `INTERNAL_SHARE`）下 `GET /api/events/{E}/selections?purpose=...` 遇到 `503` 或网络错误时，前端保留当前所选用途并展示错误提示与「重新读取」按钮；点击后仅按原用途重发 `GET`，不发 `POST`，不重置用途。

### 7. V11 推荐表结构与并发写入说明（配合 #103）

迁移文件 [V11__recommendation_results.sql](../../backend/src/main/resources/db/migration/V11__recommendation_results.sql) 新增三张表，满足第三范式并与 `#98` 的 `V10__oidc_accounts.sql` 无命名冲突：

| 表名 | 主键 | 外键与级联 | 作用 |
| --- | --- | --- | --- |
| `recommendation_results` | `(event_id, purpose)` | `event_id → events(id)` | 按活动与用途保存最近一次生成快照（含 `requested_count`、`complete`、指标与 `eligibility_fingerprint`） |
| `recommendation_selected_versions` | `(event_id, purpose, sort_order)` | `(event_id, purpose) → recommendation_results` (`ON DELETE CASCADE`) | 按顺序保存入选版本 ID（应用层按版本归属核对） |
| `recommendation_reasons` | `(event_id, purpose, reason_code)` | `(event_id, purpose) → recommendation_results` (`ON DELETE CASCADE`) | 按原因码保存公开汇总数量 |

`RecommendationService.select` 在 `READ_COMMITTED` 事务内先执行 `membership.lockEvent(eventId)`（`SELECT ... FOR UPDATE`）串行化同一活动的并发生成，保证等锁放行后 `DELETE` 能看见上一事务提交的记录，避免两个写入方同时 `DELETE` 未命中后 `INSERT` 触发主键冲突，并在同一次资格读取上同时计算结果与资格指纹；`RecommendationService.read` 在只读 `REPEATABLE_READ` 事务中查询主表与两张子表，保证成员始终读到一份完整一致的结果。
