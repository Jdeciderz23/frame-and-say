# 需求追溯矩阵

供第 5 课使用的追溯矩阵 v1 覆盖 24 条功能需求、4 条质量需求和 24 个用例。评分、按用途分享、推荐和导出四条路径可逐一核对图源与测试。[课堂走查](design/analysis-walkthrough.md)

从需求 ID 可进入 SRS 的验收场景，再按用例编号找到分析模型元素。表中未另附图名的领域类和操作均见[相册分析类图](../models/album-analysis.mmd)。里程碑表示目标增量。已完成的验收可在下方实测记录或对应 Issue 查阅。

| 需求及验收 | 涉及用例 | 分析模型元素 | GitHub 故事 | 负责人 | 增量 |
|---|---|---|---|---|---|
| [US-01](11-srs.md#us-01) | [UC-02](11-srs.md#uc-02) | 活动的名称、目标张数与创建活动。创建者取得本活动的发起人角色 | [#22 创建选片活动](https://github.com/Jdeciderz23/frame-and-say/issues/22) | `Jdeciderz23` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-02](11-srs.md#us-02) | [UC-05](11-srs.md#uc-05) | 活动发出活动邀请。邀请可生成、撤销，具有独立的有效期和状态 | [#25 邀请同行者并撤销邀请](https://github.com/Jdeciderz23/frame-and-say/issues/25) · [邀请验收](design/invitation-validation.md) | `lzndXJ` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-03](11-srs.md#us-03) | [UC-08](11-srs.md#uc-08) | 活动成员上传照片。照片保留一个或多个照片版本 | [#28 上传活动照片](https://github.com/Jdeciderz23/frame-and-say/issues/28) | `zqjiejie` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-04](11-srs.md#us-04) | [UC-10](11-srs.md#uc-10) | 活动成员报告名单纠错建议。发起人核实照片版本并确认出镜名单修订 | [#30 纠正并确认出镜名单](https://github.com/Jdeciderz23/frame-and-say/issues/30) | `lzndXJ` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-05](11-srs.md#us-05) | [UC-11](11-srs.md#uc-11) | 活动成员对照片版本给出个人评分。无记录与分值 0 分开 | [#31 记录并修改本人评分](https://github.com/Jdeciderz23/frame-and-say/issues/31) | `kinosakuraxuan` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-06](11-srs.md#us-06) | [UC-12](11-srs.md#uc-12) | 出镜条目按用途关联分享决定。[状态图](../models/consent-state.mmd)从待确认分别迁入允许或拒绝 | [#32 分别决定两种分享用途](https://github.com/Jdeciderz23/frame-and-say/issues/32) | `lzndXJ` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-07](11-srs.md#us-07) | [UC-14](11-srs.md#uc-14) | 出镜名单修订按用途评估用途资格。向发起人提供合格状态及汇总原因 | [#34 了解待处理的分享确认](https://github.com/Jdeciderz23/frame-and-say/issues/34) | `kinosakuraxuan` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-08](11-srs.md#us-08) | [UC-15](11-srs.md#uc-15) | [UC-15 顺序图](../models/recommendation-sequence.mmd)读取资格和评分，返回推荐组合 | [#35 获得符合用途的推荐组合](https://github.com/Jdeciderz23/frame-and-say/issues/35) | `toepyue` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-09](11-srs.md#us-09) | [UC-20](11-srs.md#uc-20) | 照片保留多个版本。[状态图](../models/consent-state.mmd)使旧决定失效，在新版已确认名单中开启新实例 | [#40 对新版本重新确认](https://github.com/Jdeciderz23/frame-and-say/issues/40) | `lzndXJ` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-10](11-srs.md#us-10) | [UC-22](11-srs.md#uc-22) | [UC-22 顺序图](../models/export-review-sequence.mmd)在打包前和发送前按最终清单逐项复核 | [#42 导出经过复核的照片](https://github.com/Jdeciderz23/frame-and-say/issues/42) | `zqjiejie` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-11](11-srs.md#us-11) | [UC-01](11-srs.md#uc-01) | 用户账号验证身份。活动成员关系决定该账号在活动内的角色 | [#21 识别当前用户](https://github.com/Jdeciderz23/frame-and-say/issues/21) · [两账号登录与会话复验](design/oidc-login-validation.md) | `lzndXJ` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-12](11-srs.md#us-12) | [UC-03](11-srs.md#uc-03) | 用户账号通过活动成员关系查找已加入的活动 | [#23 找回我加入的活动](https://github.com/Jdeciderz23/frame-and-say/issues/23) | `Jdeciderz23` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-13](11-srs.md#us-13) | [UC-04](11-srs.md#uc-04) | 活动调整目标张数。推荐组合记录本次请求张数 | [#24 调整活动选片目标](https://github.com/Jdeciderz23/frame-and-say/issues/24) | `Jdeciderz23` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-14](11-srs.md#us-14) | [UC-06](11-srs.md#uc-06) | 活动邀请领取加入，用户账号取得指定活动的成员关系 | [#26 接受活动邀请](https://github.com/Jdeciderz23/frame-and-say/issues/26) · [邀请验收](design/invitation-validation.md) | `lzndXJ` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-15](11-srs.md#us-15) | [UC-07](11-srs.md#uc-07) | 活动成员核对成员列表。角色属于本次活动 | [#27 核对成员和角色](https://github.com/Jdeciderz23/frame-and-say/issues/27) | `lzndXJ` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-16](11-srs.md#us-16) | [UC-09](11-srs.md#uc-09) | 活动成员经活动定位照片，并浏览对应照片版本的缩略图 | [#29 浏览活动缩略图](https://github.com/Jdeciderz23/frame-and-say/issues/29) | `kinosakuraxuan` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |
| [US-17](11-srs.md#us-17) | [UC-13](11-srs.md#uc-13) | [状态图](../models/consent-state.mmd)中允许与拒绝可互相迁移。按本次用途重新判定资格 | [#33 改变本人的分享决定](https://github.com/Jdeciderz23/frame-and-say/issues/33) | `lzndXJ` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-18](11-srs.md#us-18) | [UC-16](11-srs.md#uc-16) | [UC-15 顺序图](../models/recommendation-sequence.mmd)返回推荐组合及公平指标，解释入选理由 | [#36 读懂入选理由](https://github.com/Jdeciderz23/frame-and-say/issues/36) | `toepyue` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-19](11-srs.md#us-19) | [UC-17](11-srs.md#uc-17) | [UC-15 顺序图](../models/recommendation-sequence.mmd)的候选不足分支返回实际数量、缺口及汇总原因 | [#37 核对数量不足的原因](https://github.com/Jdeciderz23/frame-and-say/issues/37) | `toepyue` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-20](11-srs.md#us-20) | [UC-18](11-srs.md#uc-18) | 活动调整目标张数后重新发起推荐，推荐组合按本次资格和评分重新生成 | [#38 调整数量重新计算](https://github.com/Jdeciderz23/frame-and-say/issues/38) | `toepyue` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-21](11-srs.md#us-21) | [UC-19](11-srs.md#uc-19) | 活动成员与所上传照片关联。照片保存新版本，版本号区分修改前后 | [#39 保存修改后的独立版本](https://github.com/Jdeciderz23/frame-and-say/issues/39) | `zqjiejie` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [US-22](11-srs.md#us-22) | [UC-21](11-srs.md#uc-21) | 活动的发起人确认最终清单，固定本次用途、选定版本和名单修订 | [#41 确认最终清单](https://github.com/Jdeciderz23/frame-and-say/issues/41) | `Jdeciderz23` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-23](11-srs.md#us-23) | [UC-23](11-srs.md#uc-23) | 照片关联删除申请。批准删除后，[状态图](../models/consent-state.mmd)中旧决定退出当前资格计算 | [#43 申请删除活动照片](https://github.com/Jdeciderz23/frame-and-say/issues/43) | `zqjiejie` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [US-24](11-srs.md#us-24) | [UC-24](11-srs.md#uc-24) | 用户账号暂停后受限。账号处置记录保存管理员、动作、结果和时间 | [#44 处置异常账号](https://github.com/Jdeciderz23/frame-and-say/issues/44) · [暂停和审计验收](design/account-suspension-validation.md) | `lzndXJ` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [NFR-01](11-srs.md#nfr-01) | [UC-09](11-srs.md#uc-09)、[UC-11](11-srs.md#uc-11)、[UC-12](11-srs.md#uc-12) | 移动端走查缩略图、个人评分和分享决定。[状态图](../models/consent-state.mmd)用当前状态自环表示取消、重复确认同一名单和提交失败，用已失效状态自环表示旧提交被拒后需刷新核对 | [#45 移动端可完成浏览和确认](https://github.com/Jdeciderz23/frame-and-say/issues/45) | `kinosakuraxuan` | [2](https://github.com/Jdeciderz23/frame-and-say/milestone/2) |
| [NFR-02](11-srs.md#nfr-02) | [UC-15](11-srs.md#uc-15)、[UC-18](11-srs.md#uc-18) | [UC-15 顺序图](../models/recommendation-sequence.mmd)中的公平选片规则对应纯算法计时范围。阈值见 SRS | [#46 小规模推荐响应时间](https://github.com/Jdeciderz23/frame-and-say/issues/46) | `toepyue` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [NFR-03](11-srs.md#nfr-03) | [UC-09](11-srs.md#uc-09)、[UC-12](11-srs.md#uc-12)、[UC-22](11-srs.md#uc-22) | 活动成员限定读图范围，出镜条目限定本人决定。[UC-22 顺序图](../models/export-review-sequence.mmd)的两次复核保护原图 | [#47 隔离活动并阻止无授权交付](https://github.com/Jdeciderz23/frame-and-say/issues/47) | `lzndXJ` | [3](https://github.com/Jdeciderz23/frame-and-say/milestone/3) |
| [NFR-04](11-srs.md#nfr-04) | [UC-03](11-srs.md#uc-03)、[UC-09](11-srs.md#uc-09) | 连接恢复后，按用户账号的活动成员关系重读活动、照片版本、个人评分和分享决定。构建复现另由环境验收 | [#48 复现构建并从连接失败恢复](https://github.com/Jdeciderz23/frame-and-say/issues/48) | `zqjiejie` | [1](https://github.com/Jdeciderz23/frame-and-say/milestone/1) |

## 核心用例的分析模型与实测

第 4 课在合照 V2 上核对评分与两种用途的决定，随后用四个候选版本演示推荐，再用一份已确认清单检查两次导出复核。项目需求基线和模块分工分别记录在[基线任务 #19](https://github.com/Jdeciderz23/frame-and-say/issues/19)和[周计划 #75](https://github.com/Jdeciderz23/frame-and-say/issues/75)。

| 需求与用例 | 图中要核对的关系或操作 | 任务与验证记录 |
|---|---|---|
| [US-04 · UC-10 纠正并确认出镜名单](11-srs.md#uc-10) | 成员按照片版本和修订提交建议，由发起人核对并保存正式名单。有效修改后需重新确认分享决定。 | [#30](https://github.com/Jdeciderz23/frame-and-say/issues/30) · [两身份纠错、核对和过期复验](design/subject-correction-validation.md) |
| [US-05 · UC-11 记录并修改本人评分](11-srs.md#uc-11) | 活动成员对一个照片版本最多保留一条个人评分。未评分时没有记录，提交「一般」后值为 `0`。修改名单不影响该版本上的评分。 | [#31](https://github.com/Jdeciderz23/frame-and-say/issues/31) · [手机刷新后读回 0，另一张照片仍未评](design/dark-photo-viewer-validation.md#第一轮实测) · [评分替换和修订测试](../backend/src/test/java/com/groupphoto/consensus/photo/PhotoWorkflowIntegrationTest.java) |
| [US-06 · UC-12 分别决定两种分享用途](11-srs.md#uc-12) | 同一版本、名单修订和出镜成员，群内、公开各有一个决定状态。在合照 V2 上分别提交 `ALLOW` 和 `DENY` 后，两项可独立读回。新版本或新的名单修订需要重新确认。 | [#32](https://github.com/Jdeciderz23/frame-and-say/issues/32) · [两身份 HTTP 实测](design/consent-validation.md#两身份-http-复现) · [关闭、无权和过期的页面实测](design/consent-validation.md#移动页面联调) · [授权边界测试](../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) |
| [US-08 · UC-15 获得符合用途的推荐组合](11-srs.md#uc-15) | 每个候选都经授权服务核对发起人和当前版本。服务按版本、当前名单修订、出镜者和请求用途读取决定，缺失按待确认处理，再由资格规则汇总。同一人对同一版本允许群内、拒绝公开时，两种用途读到各自的决定。算法按返回资格过滤，再按评分选片。 | [#35](https://github.com/Jdeciderz23/frame-and-say/issues/35) · [顺序图源](../models/recommendation-sequence.mmd) · [授权读取](../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) · [用途隔离、名单修订和换版测试](../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) · [四候选过滤与排序测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java) |
| [US-09 · UC-20 对新版本重新确认](11-srs.md#uc-20) | 换版后旧决定退出当前资格计算。V1 的公开允许保存在原版本，V2 两用途从待确认开始，仅提交群内允许后公开仍待确认。 | [#40](https://github.com/Jdeciderz23/frame-and-say/issues/40) · [Mermaid 状态图](../models/consent-state.mmd) · [新版本两身份验收](design/version-consent-validation.md) |
| [US-22 · UC-21 确认最终清单](11-srs.md#uc-21) | 发起人确认本次用途、精确版本和名单修订。推荐组合与正式清单在类图上对应两个领域类。 | [#41](https://github.com/Jdeciderz23/frame-and-say/issues/41) · [清单与导出集成测试](../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) |
| [US-10 · UC-22 导出经过复核的照片](11-srs.md#uc-22) | 互查两个时刻：初检拒绝时尚未读取原图，打包期间许可撤回时在发送前拒绝整单。 | [#42](https://github.com/Jdeciderz23/frame-and-say/issues/42) · [双重复核顺序图和证据](../models/export-review-sequence.md) |

| 模型 | 课堂查看 | 可编辑源文件与说明 |
|---|---|---|
| 相册分析类图 | [查看领域类、职责和多重性](../models/previews/album-analysis.png) | [类图源文件](../models/album-analysis.mmd) |
| 本人分享决定状态图 | [查看正常迁移、异常与失效](../models/previews/consent-state.png) | [状态图源文件](../models/consent-state.mmd) |
| UC-15 获得符合用途的推荐组合 | [查看四选二与候选不足分支](../models/previews/recommendation-sequence.png) | [顺序图源文件](../models/recommendation-sequence.mmd) · [场景与追溯](../models/recommendation-sequence.md) |
| UC-22 导出经过复核的照片 | [查看整单初检、打包及发送前复核](../models/previews/export-review-sequence.png) | [顺序图源文件](../models/export-review-sequence.mmd) · [场景与追溯](../models/export-review-sequence.md) |

**类图读法**

- 从账号进入活动。一个用户账号可在多个活动中分别担任不同角色。活动邀请将领取者加入指定活动。管理员暂停账号时留下账号处置记录，照片访问权限仍由活动成员关系决定。
- 沿照片核对出镜者。照片由活动收录，可追溯原上传者，早期照片允许缺少此记录。每张照片至少有一个版本。成员针对出镜名单修订提出名单纠错建议，发起人核实后更新正式名单。首次确认空名单也会产生新修订。每个出镜条目可分别记录群内和公开两个用途的分享决定。
- 从推荐走到交付。用途资格汇总当前修订的决定，推荐组合据此筛选，再参考个人评分选片。发起人另行确认最终清单，固定交付版本、修订和用途。原上传者可提出照片删除申请。发起人批准后，该照片退出后续交付，包含它的旧清单整单失效。[名单与用途资格规则](../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java) · [撤回与整单交付验收](design/consent-delivery-validation.md)

**复核记录（2026-11-29）。** 评分、授权和推荐共 26 项测试通过。其中 `purposesAreIndependentAndRevocationChangesEligibility` 和 `rosterChangeRequiresRefreshAndNewExplicitDecisions` 通过授权服务复核用途隔离和名单修订。另在 #79 的提交 `140e413` 复跑四候选契约测试，输入已含资格。待确认的 V3 和高分被拒的 V4 均被排除，两次调用均按 V1、V2 返回。推荐 HTTP 入口在契约中标为 `planned`。分享决定的关闭、拒绝越权提交和过期恢复见[两身份验收](design/consent-validation.md)。[推荐契约](api/recommendation-dto.md) · [四候选场景 PR #79](https://github.com/Jdeciderz23/frame-and-say/pull/79)

**复测记录（2026-12-05）。** US-05 和 US-06 在新版观片复现评分、分用途授权、取消和过期恢复。US-08 由推荐接口读取实际活动数据，US-18 至 US-20 通过同一四候选活动核对解释、缺口和重算。[新版观片复测](design/dark-photo-viewer-validation.md#dark-viewer-branch-check) · [推荐接口联调](api/recommendation-dto.md#recommendation-http-check)

US-15 对应类图中的「活动成员」及其在活动内的角色。UC-07 实测同一活动的发起人与参与者读回相同成员名单，非成员读取返回 `403`。 [#27](https://github.com/Jdeciderz23/frame-and-say/issues/27) · [成员与角色验收](design/event-members-validation.md)

## 首批故事的完整使用路径

原故事可包含多个操作。下表保留十条原始叙事与拆分后用例的联系；上表的每张卡负责一项可验收的交付。

| 原故事 | 共同实现该目标的用例 |
|---|---|
| US-01 | UC-02、UC-03 |
| US-02 | UC-05、UC-06、UC-07 |
| US-03 | UC-08、UC-09 |
| US-04 | UC-10 |
| US-05 | UC-11 |
| US-06 | UC-12、UC-13 |
| US-07 | UC-14 |
| US-08 | UC-15、UC-16、UC-17、UC-18 |
| US-09 | UC-19、UC-20 |
| US-10 | UC-21、UC-22 |

[原始故事叙事](09-user-stories.md) · [用例图](12-use-case-diagram.md) · [项目里程碑](https://github.com/Jdeciderz23/frame-and-say/milestones)

## 分享撤回与交付复核

| 需求与用例 | 验收证据 |
|---|---|
| [US-17 · UC-13 改变本人的分享决定](11-srs.md#uc-13) | [#33](https://github.com/Jdeciderz23/frame-and-say/issues/33) · [撤回后重算候选、拒绝旧清单并重新确认实测](design/consent-delivery-validation.md#33-撤回本人当前用途的决定) |
| [NFR-03 · UC-09、UC-12、UC-22](11-srs.md#nfr-03) | [#47](https://github.com/Jdeciderz23/frame-and-say/issues/47) · [活动隔离、代签和整单复核实测](design/consent-delivery-validation.md#47-隔离活动与整单复核) |
