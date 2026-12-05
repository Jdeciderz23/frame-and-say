# UC-15 获得符合用途的推荐组合

发起人选定分享用途和目标张数。只有该活动未删除照片的当前版本可以参与推荐，出镜名单和分享决定按最新修订及本次用途核对。选片推荐取得资格后再读取成员偏好。UC-16 解释入选结果，UC-17 说明数量缺口。HTTP 入口 `POST /api/events/{eventId}/selections` 已接通。[需求规格](../docs/11-srs.md#uc-15) · [接口契约](../docs/api/openapi.yaml) · [四候选联调](../docs/api/recommendation-dto.md#recommendation-http-check)

![UC-15 从资格和评分到完整推荐或数量不足](previews/recommendation-sequence.png)

[可编辑的 Mermaid 顺序图](recommendation-sequence.mmd)

## 同一批候选，两个目标

V1 至 V4 分别代表四张照片的当前版本。发起人选择群内分享，三位合成成员的评分如下。0 表示成员明确选了「一般」。如果成员尚未评分，读取时保留这个状态，现有算法仅在计算效用时将其贡献计为 0。[推荐输入输出契约](../docs/api/recommendation-dto.md)

| 候选 | 此用途的授权资格 | 成员甲／乙／丙的评分 | 处理 |
|---|---|---|---|
| V1 | 全员允许 | +1／0／0 | 入选 |
| V2 | 全员允许 | 0／+1／0 | 入选 |
| V3 | 有决定待确认 | +1／+1／0 | 排除 |
| V4 | 有出镜者拒绝 | +1／+1／+1 | 排除，即使总分最高 |

- **目标 2 张。** 在合格版本中，规则每次优先提高最低成员效用，再比较总效用，并用稳定的版本顺序打破平局。同一输入两次都得到 V1、V2。三位成员的效用分别为 1、1、0，因此最低效用为 0，总效用为 2。面向发起人的排除说明合并为「受授权限制 2 张」，个人决定仅用于资格判断。[UC-16 入选理由](../docs/11-srs.md#uc-16) · [四候选契约测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java)
- **目标改为 3 张。** 沿用这批候选，仍只返回 V1、V2，同时说明可选 2 张、缺 1 张、授权受限 2 张。增加目标不会放宽授权或启用旧版本。发起人随后可补充照片、等待确认或调整目标。两种返回都是候选组合，发起人另行确认后才形成最终清单。[UC-17 数量不足](../docs/11-srs.md#uc-17) · [UC-21 确认最终清单](../docs/11-srs.md#uc-21)

## 追溯

| 需求／用例 | 顺序图中的交互 | 现有实现或测试 |
|---|---|---|
| US-08 · UC-15 | 核对发起人、合法目标、候选版本与活动成员 | [活动角色](../backend/src/main/java/com/groupphoto/consensus/membership/EventMembership.java) · [目标和输入校验](../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionInputValidator.java) · [推荐 HTTP 入口](../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationController.java) |
| US-08 · UC-15 | 分享授权按当前版本、名单修订与请求用途返回资格 | [授权读取](../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) · [资格判定](../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java) · [用途与名单隔离测试](../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) |
| US-08 · UC-15 | 取得各成员对候选版本的评分，区分未评分与 0 | [个人评分读写](../backend/src/main/java/com/groupphoto/consensus/preference/PreferenceService.java) · [推荐输入与评分矩阵](../docs/api/recommendation-dto.md) · [输入校验测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/SelectionInputValidatorTest.java) |
| US-18 · UC-16 | 在合格版本中确定顺序，返回公平指标和汇总说明 | [确定性公平选择](../backend/src/main/java/com/groupphoto/consensus/recommendation/FairSelector.java) · [四候选与效用测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java) |
| US-19 · UC-17 | 候选不足时返回全部可用版本、缺口与汇总原因 | [候选过滤与缺口](../backend/src/main/java/com/groupphoto/consensus/recommendation/CandidateFilter.java) · [结果结构](../backend/src/main/java/com/groupphoto/consensus/recommendation/SelectionResult.java) · [不足与零候选测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java) |

组内关联任务见 [#35 推荐组合](https://github.com/Jdeciderz23/frame-and-say/issues/35)、[#36 入选理由](https://github.com/Jdeciderz23/frame-and-say/issues/36)及 [#37 数量不足](https://github.com/Jdeciderz23/frame-and-say/issues/37)。
