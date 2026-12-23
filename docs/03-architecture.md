# 照有商量 · 架构设计

照有商量让活动成员一起选合照。**评分表达个人喜好，授权决定照片能用在哪里。** 系统先核对出镜人的意愿，再从符合条件的照片中选出兼顾大家偏好的组合。

## 系统架构

![系统架构。浏览器经同源入口访问后端，后端处理活动、照片、授权、推荐和交付，分别读写 MySQL 和私有图片目录。](design/assets/system-architecture.svg)

[放大查看系统架构图](design/assets/system-architecture.svg)

浏览器通过同一个入口访问相册和业务接口。实线表示业务请求和数据读写，虚线表示可选的登录流程。启用 OIDC 时，浏览器跳转到身份提供方登录，后端处理回调并建立会话。即使只看缩略图，后端也会先检查成员权限。

## 模块和调用方向

后端按业务划分模块，统一部署在一个 Spring Boot 应用中。创建活动和登记发起人可以在同一个数据库事务中完成。推荐和导出也能共用一套授权规则。

![模块调用图。活动和照片管理调用成员模块，评分与授权查询照片目录，推荐和导出调用授权模块。](design/assets/module-calls.svg)

箭头指向被调用的模块。图中省略了各模块重复的成员身份与角色检查。[放大查看模块图](design/assets/module-calls.svg) · [为什么采用模块化单体](adr/001-modular-monolith.md)

## 照片授权

小林出现在一张合照里。他给了高分，同意发到群里，但拒绝公开发布。即使所有人都喜欢这张照片，系统也会把它排除在公开发布的候选之外。

- **确认名单。** 发起人核对照片上的人，成员可以报告错漏。即使无人出镜，发起人也要明确确认空名单。
- **按用途决定。** 群内分享和公开发布分别征求同意。只有名单上的每个人都明确同意，照片才可用于相应用途。分享进度不公开个人决定。
- **变更后重新确认。** 增删出镜人后，新名单上的人需要重新决定。照片换版后，名单、评分和授权都从头开始。

## 推荐与交付

1. **生成推荐。** 发起人选择用途和张数。系统先排除授权不完整的照片，再逐张选片，优先照顾对已选照片满意度最低的成员。成员可以查看结果和汇总理由。
2. **确认清单。** 发起人选定要交付的照片，系统记下用途、照片版本和当时的出镜名单修订号。重新推荐不会改变清单。普通成员只能看到清单中仍符合条件的照片。
3. **导出原图。** 发起人通过后端接口导出 ZIP。系统在打包前和发送前各检查一次整份清单。只要其中一张照片有授权撤回、名单变更、换版或删除获批，整个压缩包都不会发出。[撤回与交付验收](design/consent-delivery-validation.md)

## 数据实体与授权接口

一张照片可以有多个版本。每个版本单独保存评分和名单，每份授权还对应具体的名单修订和用途。MySQL 保存业务记录，私有目录保存原图和缩略图。本地演示可使用内存数据库 H2。

<details>
<summary>数据库 ER 图与表结构（Flyway V1–V11）</summary>

图中 `FK` 表示数据库外键，`应用` 表示后端按标识核对的关系。外键用实线表示父表主键参与子表主键，用虚线表示其余情况。应用关联统一用虚线。图中的 `_V10`、`_V11` 标记建表版本，实际表名见 [Flyway 迁移脚本](../backend/src/main/resources/db/migration/)。

```mermaid
erDiagram
  events ||--o{ event_members : "FK 活动成员"
  events ||..o{ photos : "FK 活动照片"
  events |o..o| event_creation_requests : "应用 创建重放"
  event_members |o..o{ photos : "应用 上传成员"
  photos ||..o{ photo_versions : "FK 同活动版本"
  photos ||--o| photo_deletion_requests : "FK 同活动删除申请"
  photo_versions ||--o{ photo_subjects : "FK 同活动版本"
  event_members ||..o{ photo_subjects : "FK 同活动出镜成员"
  photo_versions ||--o{ photo_preferences : "FK 同活动版本"
  event_members ||..o{ photo_preferences : "FK 同活动评分成员"
  photo_subjects ||--o{ photo_consents : "FK 精确出镜条目"
  events ||..o{ confirmed_selections : "FK 活动清单"
  confirmed_selections ||--o{ confirmed_selection_items : "FK 清单条目"
  photo_versions |o..o{ confirmed_selection_items : "应用 复核版本"
  photo_versions ||--o{ photo_subject_corrections : "FK 同活动版本"
  event_members ||..o{ photo_subject_corrections : "FK 同活动报告人"
  event_members ||..o{ photo_subject_corrections : "FK 同活动被报告人"
  event_members ||..o{ event_invitations : "FK 创建成员"
  event_members |o..o{ event_invitations : "FK 领取成员"
  oidc_accounts_V10 |o..o{ event_members : "应用 正式账号"
  oidc_accounts_V10 |o..o| account_suspensions : "应用 暂停目标"
  events ||--o{ recommendation_results_V11 : "FK 活动推荐"
  recommendation_results_V11 ||--o{ recommendation_selected_versions_V11 : "FK 推荐版本条目"
  recommendation_results_V11 ||--o{ recommendation_reasons_V11 : "FK 推荐原因汇总"
  photo_versions |o..o{ recommendation_selected_versions_V11 : "应用 推荐版本"
  events {
    varchar id PK
    varchar name
    integer desired_photo_count
  }
  event_members {
    varchar event_id PK, FK
    varchar user_id PK
    varchar role
  }
  photos {
    varchar id PK
    varchar event_id FK
    varchar uploader_id "旧照片可为空"
    timestamp deleted_at
  }
  photo_versions {
    varchar id PK
    varchar photo_id FK
    varchar event_id FK
    integer version_number
    varchar media_type
    bigint subject_revision
    boolean roster_confirmed
  }
  photo_subjects {
    varchar photo_version_id PK, FK
    bigint subject_revision PK
    varchar user_id PK, FK
    varchar event_id FK
  }
  photo_preferences {
    varchar photo_version_id PK, FK
    varchar user_id PK, FK
    varchar event_id FK
    smallint preference_value
  }
  photo_consents {
    varchar photo_version_id PK, FK
    bigint subject_revision PK, FK
    varchar user_id PK, FK
    varchar purpose PK
    varchar decision
  }
  confirmed_selections {
    varchar id PK
    varchar event_id FK
    varchar purpose
  }
  confirmed_selection_items {
    varchar selection_id PK, FK
    integer sort_order PK
    varchar photo_id
    varchar photo_version_id
    bigint subject_revision
  }
  event_creation_requests {
    varchar actor_id PK
    varchar request_key PK
    varchar event_id
    varchar name
    integer desired_photo_count
  }
  photo_deletion_requests {
    varchar photo_id PK, FK
    varchar event_id FK
    varchar requested_by
    timestamp requested_at
    varchar processed_by
    timestamp processed_at
  }
  photo_subject_corrections {
    varchar photo_version_id PK, FK
    bigint subject_revision PK
    varchar reporter_id PK, FK
    varchar user_id PK, FK
    varchar event_id FK
    boolean include_subject
  }
  event_invitations {
    varchar id PK
    varchar event_id FK
    varchar created_by FK
    char token_digest UK
    timestamp expires_at
    boolean revoked
    varchar accepted_by FK
  }
  account_suspensions {
    varchar target_user_id PK
    varchar actor_user_id
    varchar action
    varchar result
    timestamp occurred_at
  }
  oidc_accounts_V10 {
    varchar user_id PK
    char identity_digest UK
    varchar display_name
  }
  recommendation_results_V11 {
    varchar event_id PK, FK
    varchar purpose PK
    integer requested_count
    boolean complete
    integer eligible_photo_count
    double minimum_member_utility
    double total_member_utility
    varchar eligibility_fingerprint
  }
  recommendation_selected_versions_V11 {
    varchar event_id PK, FK
    varchar purpose PK, FK
    integer sort_order PK
    varchar photo_version_id
  }
  recommendation_reasons_V11 {
    varchar event_id PK, FK
    varchar purpose PK, FK
    varchar reason_code PK
    integer photo_count
  }
```

### 键与应用约束

| 写入模块 | 数据表 | 约束与行为 |
|---|---|---|
| 身份 | `oidc_accounts`、`account_suspensions` | 登录服务的签发者和用户标识共同确定内部账号。管理员暂停账号后，后端拒绝该账号访问受保护的资源。 |
| 活动 | `events`、`event_creation_requests` | 操作者与请求键共同去重。使用同一键和相同参数重试会返回原活动。请求中的活动 ID 由应用核对。 |
| 成员 | `event_members`、`event_invitations` | 每人每场活动只有一个角色。邀请令牌摘要唯一，领取邀请和加入活动同时生效。 |
| 照片 | `photos`、`photo_versions`、`photo_subjects` | 上传时创建首版，版本号在照片内唯一。出镜条目按版本、名单修订和成员去重。确认空名单时没有出镜条目。 |
| 照片 | `photo_subject_corrections`、`photo_deletion_requests` | 纠错建议与正式名单分开保存。原上传者可申请删除，每张照片最多一份申请。发起人批准后，所有版本停止对外提供，内部文件和审核记录保留。 |
| 偏好 | `photo_preferences` | 每人每版一条评分，可选 −1、0、1。未评分没有记录，选「一般」则保存 0。 |
| 授权 | `photo_consents` | 每条决定引用具体的出镜条目，并按用途区分允许和拒绝。缺少决定时视为待确认。 |
| 推荐 | `recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons` | 每场活动、每种用途保留最近一次结果。入选顺序和原因统计关联该结果，版本 ID 由应用核对。 |
| 交付 | `confirmed_selections`、`confirmed_selection_items` | 条目按清单和顺序编号，同一张照片只能出现一次。每项保留照片、版本和名单修订，导出时逐项复核。 |

</details>

<details>
<summary>评分、授权和推荐结果怎样保存</summary>

### 三范式核对与推荐快照

小林给第 1 版合照评了 0 分，允许群内分享，拒绝公开发布。数据库保存一条评分和两条授权。名单变化后，评分仍然有效，授权需要重做。上传第 2 版后，旧版仍可查看，新评分和授权只能提交到当前版本。

- **第一范式。** 每条评分或授权记录只保存一个决定，不把多个用途合写在一个字段里。
- **第二范式。** 评分值取决于版本和成员，授权决定还取决于名单修订和用途。这两个业务值都依赖各自的完整主键。
- **第三范式。** 成员姓名和照片属性各自维护，评分和授权无需重复保存这些信息。

部分表额外保留活动 ID，方便数据库通过复合外键保证版本和成员属于同一场活动。它在版本表中可由照片推得，在名单、评分和纠错表中可由主键的一部分推得，因此这些表没有严格遵循全部范式。清单同时保留照片 ID 和版本 ID，既能防止重复选片，也能核对当时确认的版本。

**推荐快照。** 例如，活动默认选 3 张，符合条件的只有 2 张。按默认目标生成时会显示缺 1 张。发起人临时改选 2 张，结果就变为已选满。系统保存本次目标、入选顺序和汇总理由，活动默认目标仍为 3 张。

选片时，系统逐张尝试加入候选照片，计算每位成员对入选照片的评分总和。每轮选取能让全组最低分最高的那张。未评分按 0 计算，并列时先比较全组总分，再按版本 ID 排序。成员查看结果时，若候选版本、名单修订或用途资格变化，后端返回 `stale: true`。仅修改评分不会触发此标记。[推荐算法与接口示例](api/recommendation-dto.md#recommendation-contract-examples)

</details>

<details>
<summary>接口、图片存储与授权示例</summary>

### API 与持久化约定

- [OpenAPI](api/openapi.yaml) 用 `implemented` 标明已实现的接口，用 `planned` 标明规划项。[前端请求](../frontend/src/api/)和[后端业务模块](../backend/src/main/java/com/groupphoto/consensus/)共用这份约定。
- 采用 [OIDC 登录](api/identity-invitations.md)时，浏览器以会话识别用户，写请求携带 `X-CSRF-TOKEN`。开发环境也可用测试令牌模拟不同成员。[登录与成员权限](api/authorization-boundaries.md)
- 业务错误返回 `application/problem+json`。身份无效返回 `401`，权限不足返回 `403`，资源不存在或不属于指定活动返回 `404`，照片版本或名单修订过期返回 `409`。
- 上传支持 JPEG 和 PNG，单个文件最多 8 MiB，整个请求最多 9 MiB。服务端校验格式、尺寸和像素数，先保存原图和缩略图，再写入版本记录。如果写库失败，后端会尝试清理文件并记录清理异常。[存储验证](api/photo-storage-validation.md)
- 确认清单和导出时，后端使用与名单、授权写入相同的照片行锁核对状态。导出接口先把 ZIP 写入临时文件，复核通过后才发送，随后清理文件。[导出复核顺序图](../models/export-review-sequence.md)

### 接口走查

| 操作 | 接口 | 谁可以操作 |
|---|---|---|
| 创建活动、查看成员 | `createEvent`、`listEventMembers` | 已登录用户可创建活动，活动成员可查名册 |
| 核实名单 | `confirmPhotoSubjects` | 仅发起人可确认正式名单 |
| 评分 | `setMyPreference` | 活动成员只能修改自己的评分 |
| 分享决定 | `getMyPublicationConsent`、`setMyPublicationConsent` | 成员可查本人状态，仅当前名单中的本人可提交决定 |
| 推荐 | `selectPhotos`、`readSelectionSummary` | 发起人生成，活动成员查看 |
| 确认与导出 | `confirmSelectionForExport`、`exportConfirmedPhotos` | 仅发起人可确认清单和导出原图 |

假设小林在当前照片的第 2 次名单修订中。将下方标识替换为实际 ID，用小林的身份提交群内分享决定。

```http
PUT /api/events/{eventId}/photos/{photoId}/consents/me
Content-Type: application/json

{
  "photoVersionId": "{photoVersionId}",
  "subjectRevision": 2,
  "purpose": "INTERNAL_SHARE",
  "decision": "ALLOW"
}
```

保存成功返回 `204`。重复确认同一份名单不会增加修订号。发起人增删出镜成员后，再提交修订 2 会返回 `409`。此时应刷新名单，由本人重新决定。查询 `PUBLIC_POST` 时只会得到公开发布的决定。[授权请求与错误恢复](api/authorization-boundaries.md#登录失败与名单过期后的恢复) · [从入组到导出的双账号验收](api/local-walkthrough.md#从入组到导出的双账号验收)

</details>

<details>
<summary>数据库升级与验证范围</summary>

### 迁移升级核对

| 版本 | 主要变化 |
|---|---|
| V1–V9 | 包含活动、相册、授权和清单等基础表。升级测试从 `9b0c701` 的 V9 开始。 |
| [V10](https://github.com/Jdeciderz23/frame-and-say/pull/98) | 新增 `oidc_accounts`，保存登录身份与内部账号的对应关系。原有账号和活动无需回填。 |
| [V11](https://github.com/Jdeciderz23/frame-and-say/pull/96) | 新增推荐结果、入选版本和汇总原因三张表。 |

已有 V9 数据库按顺序应用 V10、V11，也可以在包含两份脚本的同一次发布中依序升级。新数据库从 V1 开始初始化。 [Flyway 的乱序迁移设置](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-out-of-order-setting)

#### H2 文件库初验

**2026 年 12 月 17 日复测**　在 Windows、Java 21、Flyway 11.7.2 环境下，使用 H2 2.3.232 文件库及 `MODE=MySQL`。保留 `9b0c701` 演示应用中的 V1–V9 脚本，通过 Flyway 的 `filesystem:` 路径加载 `a272e20` 和 `48c7b6a` 的 V10、V11 脚本。

| 场景 | 实测结果 |
|---|---|
| 已有数据升级 | 先在 V9 通过 API 创建目标为 3 的活动、成员、照片和首版。保留数据库文件和私有图片目录，依次加入 V10、V11 并重启。每步均通过就绪探针，活动列表、照片列表和版本历史响应保持一致，缩略图响应及磁盘原图的 SHA-256 与升级前一致，匿名读取缩略图仍返回 `401`。V1–V9 的已安装校验和保持一致，新表存在。 |
| 空库初始化 | 同时提供 V10、V11 后，以全新的 H2 文件启动。Flyway 依序成功安装 V1–V11，新增四张表存在，就绪探针正常，活动列表为空。 |

V11 的集成测试还验证了非法用途和不存在的活动会被拒绝，删除主表记录会级联删除入选条目与推荐原因。[集成测试断言](https://github.com/Jdeciderz23/frame-and-say/blob/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9/backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java#L341-L365) · [迁移核对记录](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7726935667)

#### MySQL 8.4.13 主线复验

唐独彪（`toepyue`）在 macOS 27.2.1 aarch64 上使用 Docker 29.9.3、MySQL 8.4.13 容器及持久化数据卷。后端从各主线提交打包，使用 Java 21.0.2、Spring Boot 3.5.16 的 `local` profile 和 Flyway 11.7.2，并在升级时保留私有图片目录。 [#103 的实测原文](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548)

| 场景 | 主线提交 | 实测结果 |
|---|---|---|
| 空库初始化 | `c9e146b` | Flyway 依序成功安装 V1–V11，创建 18 张业务表。readiness 为 `UP`，`GET /api/events` 返回空数组。 |
| 已有库逐步升级 | `9b0c701` → `bc31b57` → `c9e146b` | V9 预先写入活动、成员、两张照片共三个版本、名单、评分、授权及最终清单。两次升级后的 readiness 均为 `UP`，V1–V9 校验和保持一致。旧活动、照片、版本历史、评分、授权和已确认清单可读。三个版本的缩略图和磁盘原图 SHA-256 均一致，匿名读缩略图为 `401`。 |
| 已有库单次发布直接升级 | `9b0c701` → `c9e146b` | 单次启动按序执行 V10、V11。readiness 为 `UP`，V1–V9 校验和、旧活动和照片、原图和缩略图 SHA-256 及匿名 `401` 与 V9 基线一致。 |
| V11 重启后验证 | `c9e146b` | 在旧活动生成、重算并由成员读回推荐。重启 MySQL 容器及后端后，旧数据与推荐快照仍可读。撤回授权后推荐标记 `stale: true`，旧清单导出返回 `409`。 |

在真实 MySQL 上另核对了 V11 的重复主键、非法用途、孤立外键及父行删除级联。全栈容器的启动、代理访问与卷持久化步骤见 [Compose 部署与启动验证](compose-deployment.md)。

</details>
