# 推荐流程顺序图 · UC-15

对应 [US-08 获得符合用途的推荐组合](../docs/09-user-stories.md) · UC-15 · 增量 3 · [#35](https://github.com/Jdeciderz23/frame-and-say/issues/35)。

本图覆盖「发起推荐 → 读取有效授权 → 返回候选」的完整链路。示例固定为一个用途（`INTERNAL_SHARE`）、目标两张、四个候选版本：两个已获全员许可、一个待确认、一个被拒且评分最高。授权结论只能由授权策略给出，选片算法只读取、不重算。

![UC-15 从逐候选读取用途授权到确定推荐组合](previews/recommendation-sequence.png)

[可编辑的 Mermaid 顺序图](recommendation-sequence.mmd)

## 验收场景

本例为四个候选版本预设以下资格和评分：

| 版本 | 授权结论 | 评分（成员 a/b/c） | 结果 |
|---|---|---|---|
| V1 | `ELIGIBLE`（全员许可） | 1 / 0 / 0 | 入选 |
| V2 | `ELIGIBLE`（全员许可） | 0 / 1 / 0 | 入选 |
| V3 | `CONSENT_PENDING`（待确认） | 1 / 1 / 0 | 排除 |
| V4 | `CONSENT_DENIED`（被拒，评分总和最高） | 1 / 1 / 1 | 排除 |

V4 评分总和最高（3），但被拒后仍被硬约束排除；V3 待确认同样排除。两次运行结果一致、顺序一致。

## 输入 / 预期 / 实测

选片契约测试 `FairSelectorTest.issue35TwoEligibleOfFourVersionsAreSelectedDeterministically` 预置下表中的候选资格，验证过滤、选择和两次运行的顺序。授权读取另由 `purposesAreIndependentAndRevocationChangesEligibility` 和 `rosterChangeRequiresRefreshAndNewExplicitDecisions` 覆盖。[授权边界集成测试](../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java)

| 项 | 值 |
|---|---|
| 输入 | `eventId=event-35`、`purpose=INTERNAL_SHARE`、`requestedCount=2`、成员 `member-a/b/c`、4 个候选（上表）、完整评分矩阵 |
| 预期 | `selected=[v1, v2]`，`complete=true`，`v3`/`v4` 排除，`reasons=[AUTHORIZATION_REQUIRED×2]`，两次运行结果相等 |
| 实测 | 通过：`selectedPhotoVersionIds=[v1, v2]`，`complete=true`，`reasons` 为 `AUTHORIZATION_REQUIRED` 计数 2，`eligiblePhotoCount=2`、`minimumMemberUtility=0.0`、`totalMemberUtility=2.0`；两次 `select` 结果相等 |

## 追溯

| 需求 | 用例 | 模型元素（本图消息/生命线） | 代码 |
|---|---|---|---|
| US-08 | UC-15 | 发起推荐（发起人 → 应用用例） | [选片接口](../docs/api/openapi.yaml) `POST /api/events/{eventId}/selections` |
| | | 逐候选核对发起人和当前版本，按当前名单修订、出镜者和请求用途读取决定 | [`ConsentService.evaluateForRecommendation`](../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) |
| | | 按名单确认状态和所读决定汇总候选资格（`evaluate`） | [`Publications.evaluate`](../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java) |
| | | 结构校验（`requireValid`） | [`SelectionInputValidator`](../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInputValidator.java) |
| | | 候选过滤（排除待确认/被拒） | [`CandidateFilter.filter`](../backend/src/main/java/com/groupphoto/consensus/recommendation/CandidateFilter.java) |
| | | 公平选择（贪心 max-min） | [`FairSelector.select`](../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java) |
| | | 返回候选（`SelectionResult`） | [`SelectionResult`](../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionResult.java) |

输入输出契约详见[推荐输入输出契约](../docs/api/recommendation-dto.md)，需求追溯矩阵见[13-traceability](../docs/13-traceability.md)。
