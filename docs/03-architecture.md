# 技术架构与模块边界

照有商量采用 Vue 3 + TypeScript 前端和 Spring Boot 3.5 模块化单体。前后端同仓库、独立构建，通过 `/api` 对接。Vite 用于本机开发，Compose 的应用配置使用 Nginx 转发。后端以 Java 21 为编译目标，推荐算法也使用 Java。

数据库迁移统一由 Flyway 执行。H2 用于开发演示和测试，MySQL 8.4 用于持久化。图片与缩略图写入服务端私有目录，数据库记录归属、版本和存储元数据。MinIO Compose 配置用于单独实验，实际接入需提供适配器及独立验证。

## 模块和调用方向

```mermaid
flowchart LR
  Web[Vue 应用] --> API["/api"]
  API --> Event[活动]
  API --> Membership[成员]
  API --> Photo[照片和版本]
  API --> Preference[偏好]
  API --> Consent[发布授权]
  API -. 待实现 .-> Selection[选片编排]
  Event --> Membership
  Photo --> Membership
  Preference --> Photo
  Consent --> Photo
  Consent --> Membership
  Photo --> Storage[私有文件存储]
  Selection -. 读取候选 .-> Photo
  Selection -. 读取评价 .-> Preference
  Selection -. 读取授权结论 .-> Consent
  Selection -. 提供不可变输入 .-> Algorithm[纯 Java 算法]
```

活动用例在创建活动的同一事务内写入发起人成员关系。成员资格和角色判断集中在 `membership`，该模块维护成员数据，避免反向依赖活动用例。照片模块负责照片归属、不可变的媒体版本、出镜名单修订和文件流。偏好与授权以已校验的照片版本和名单快照作为输入。授权策略不回调照片服务，纯算法只处理由应用用例准备好的输入。

前端的 [views/](../frontend/src/views/) 组织活动、相册、领取邀请等路由页面，[components/](../frontend/src/components/) 承载照片换版、评分、分享决定、名单纠错及已确认清单等交互，[api/](../frontend/src/api/) 封装各业务请求与响应类型。后端直接在 `com.groupphoto.consensus` 下按 `identity`、`event`、`membership`、`photo`、`preference`、`authorization`、`recommendation` 分包，多个功能共用的契约改动由消费者参与评审。

## API 与持久化约定

- [OpenAPI](api/openapi.yaml) 中的 `implemented` 表示当前联调入口，`planned` 表示接口草案。
- 业务请求使用显式 Bearer 头，服务端确定当前联调身份。发起人可以创建和撤销活动邀请，已认证账号可以领取。账号暂停由服务端配置的管理员执行。正式登录提供方仍待选型。[活动邀请验收](design/invitation-validation.md) · [账号处置验收](design/account-suspension-validation.md)
- 业务错误使用 `application/problem+json`。未提供有效身份返回 `401`，活动成员或角色不足返回 `403`，资源不存在或不属于路径指定活动返回 `404`，名单修订过期返回 `409`。
- 每个表保持清楚的写入归属。合入后的 Flyway 文件保留，新增变更使用下一版迁移。写入同时校验活动、照片及媒体版本的归属，数据库外键和唯一约束负责守住基本一致性。
- 业务文件限定 JPEG/PNG，单文件最多 8 MiB，单次请求最多 9 MiB。服务端先核对格式、尺寸与像素上限，再解码和生成缩略图。成员通过受保护的接口读取缩略图。

| 数据 | 写入归属 | 关键规则 |
|---|---|---|
| 活动与创建请求 | 活动模块 | 创建活动与写入发起人成员关系同事务。携带相同请求键和相同参数重试时返回原活动 |
| 成员与活动邀请 | 成员模块 | 一个用户在同一活动只有一条成员记录，角色仅在活动内生效。领取有效邀请时记录领取者和成员关系 |
| 账号暂停 | 身份模块 | 按目标账号记录处置人、动作、结果与时间，暂停后拒绝受保护请求 |
| 照片、版本、出镜名单与纠错建议 | 照片模块 | 版本属于一张照片。成员报告纠错建议，发起人核实后更新正式名单，有效变更递增 `subjectRevision` |
| 照片删除申请 | 照片模块 | 原上传者申请，活动发起人批准。保留申请和处理记录，已批准照片退出相册和交付 |
| 偏好 | 偏好模块 | 当前用户和照片版本唯一，未评分独立于评分 `0` |
| 发布授权 | 授权模块 | 当前用户、照片版本、用途和名单修订唯一 |
| 已确认清单 | 照片交付模块 | 固定活动、用途、版本和名单修订。下载原图前复核，失效时整单拒绝 |

## 照片授权

首次上传后名单处于未确认状态。发起人提交名单时携带其看到的 `subjectRevision`，名单变化后使用新的修订号。明确确认空名单也会形成已确认的上下文。参与者提交授权时携带同一修订号，过期请求返回 `409` 并提示刷新。

授权用途采用 `INTERNAL_SHARE` 和 `PUBLIC_POST`。允许活动内查看缩略图属于成员访问权限。发布候选必须有已确认的名单，且名单内每个人都对该版本、用途和修订明确同意。拒绝或未确认时排除照片，不公开是谁拒绝。

交付接口在打包前、打包完成后各复核一次整张清单，通过与名单及授权写入相同的照片行锁取得一致的检查结果。ZIP 在临时文件中准备，复核成功后才向客户端发送，随后删除临时文件。拒绝、名单变化或新版本会使旧清单无法交付，客户端需要重新确认。

删除批准在同一照片行锁下标记不可访问并写入处置记录。相册、版本查询和分享进度随后排除整张照片，旧确认清单因版本不可用而拒绝交付。此流程保留内部文件和审核记录，文件保留期限由团队另行确定。

## 推荐开发起点

推荐模块负责选片和结果解释。应用层先校验访问范围，为每个可见照片版本取得授权结论，再把带有结论的候选版本、成员偏好和目标数量交给纯 Java 推荐模块。`CandidateFilter` 在过滤候选时一并统计排除原因，对当前用途已拒绝或待确认的版本计入 `AUTHORIZATION_REQUIRED`。候选不足时，过滤结果给出可用候选和数量缺口。对外只展示汇总原因和经确认的指标。输入输出与校验规则见[推荐输入输出契约](api/recommendation-dto.md)。

算法先在合格候选中选取能使最低成员效用最大的版本。并列时依次比较总效用和版本 ID，得到可重复的结果。测试使用合成评分与普通总分排序作对照。未评分的效用处理和公平指标仍按需求规格阶段性评审。[选片接口草案](api/openapi.yaml)

## 数据实体与授权接口

本节是数据库 ER 图的维护入口。主线使用 [Flyway V1–V9](../backend/src/main/resources/db/migration/)。图中带 `_V10`、`_V11` 的表对应尚待合入的迁移，后缀用于区分主线和候选结构。关系上的 `FK` 表示数据库外键，`应用` 表示按标识在应用层关联。连线样式表示父表主键是否构成子表主键的一部分，外键以关系标签为准。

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

| 关系 | 数据库约束 | 应用规则 |
|---|---|---|
| 活动与成员 | `event_members` 主键 `(event_id, user_id)`，`event_id` 外键指向活动，`role` 限发起人和参与者。 | 创建活动时同时写入发起人成员关系。版本、名单、评分和纠错都在活动范围内访问。 |
| 照片与版本 | `photos` 唯一键 `(id, event_id)`，`photo_versions` 唯一键 `(photo_id, version_number)` 及 `(id, event_id)`。版本以 `(photo_id, event_id)` 关联所属照片。数据库允许一张照片有零到多个版本。 | 上传同时创建首版，浏览默认读最新版本。上传者按 `(event_id, uploader_id)` 查成员，旧照片允许 `uploader_id` 为空。 |
| 版本与名单修订 | 当前修订保存在 `photo_versions.subject_revision`。`photo_subjects` 按 `(photo_version_id, subject_revision, user_id)` 去重，并以复合外键确认版本和成员同属一场活动。 | 名单按版本确认和递增修订。空名单也可确认，此时该修订没有出镜条目。应用按当前修订读取名单、处理纠错和校验写入。 |
| 成员与评分 | `photo_preferences` 主键 `(photo_version_id, user_id)`，复合外键校验版本与成员属于同一活动，评分限定为 `-1`、`0`、`1`。 | 成员只写本人的版本评分。`0` 是已评中性，缺少记录表示未评。 |
| 出镜条目与授权 | `photo_consents` 主键 `(photo_version_id, subject_revision, user_id, purpose)`，前三列外键指向精确出镜条目。用途限定为 `INTERNAL_SHARE` 或 `PUBLIC_POST`，决定限定为 `ALLOW` 或 `DENY`。 | 仅当前名单中的本人可提交决定。未写入表示待定，换版本、换修订和换用途均按各自的记录判定。 |
| 最终清单与条目 | `confirmed_selections` 按 `id` 标识清单并存活动与用途。条目主键 `(selection_id, sort_order)`，唯一键 `(selection_id, photo_id)`。照片、版本、修订为留存标识，条目只有 `selection_id` 外键。 | 确认时至少提交一项，记录复核过的精确版本与名单修订。导出在读取图片前和打包后复核，任一项的版本、名单、授权等条件失效时整单返回 `409`。 |
| V10 正式账号 | `oidc_accounts.user_id` 为内部账号主键，`identity_digest` 唯一。活动成员和暂停记录的用户 ID 继续独立保存。 | 以已验证的发行者和主体映射同一内部账号，保留演示环境已有的成员 ID。 |
| V11 推荐结果与条目 | 结果主键 `(event_id, purpose)`，两个子表分别按 `(event_id, purpose, sort_order)` 和 `(event_id, purpose, reason_code)` 标识行。两个子表均以 `(event_id, purpose)` 关联结果并随父行级联删除。 | 每个活动及用途保存最近一次生成的结果。版本 ID 为快照引用，读取时比较当前资格指纹以识别过期。 |

V4 的创建请求以操作者和请求键去重，并存原始输入以便重放检查。V6 的删除申请以 `photo_id` 为主键，数据库限制每张照片至多一条。V7 的纠错建议由版本、修订、报告人和被报告人共同标识。V8 的邀请令牌摘要唯一，创建者和可空的领取者分别以活动内成员复合外键校验。V9 的暂停记录以目标账号为主键，处置权限来自系统管理员配置。

### 三范式核对与推荐快照

以同一活动的成员 A 和同一照片的版本 V1、V2 为例。V1 的名单修订 1 中，A 可以评 `0`、群内分享选 `ALLOW`、公开发布选 `DENY`。评分和授权各行只保存一个值，满足第一范式。评分依赖 `(photo_version_id, user_id)` 整个键，授权决定依赖版本、名单修订、成员和用途整个键，满足第二范式对这两个业务值的要求。评分及授权决定无需复制成员姓名或照片属性，避免这些非键属性的传递依赖。V2 有自己的评分，V1 修订 2 下的授权也需重新判断或提交。

物理表有为一致性保留的冗余列。`photo_versions.event_id` 可通过所属照片推出，属于传递依赖。名单、评分和纠错表的 `event_id` 可由主键中的版本 ID 推出，属于部分依赖。这些列支持同活动复合外键，防止把其他活动的成员写进该版本。清单条目同时保留 `photo_id` 与 `photo_version_id`，以便约束同一清单每张照片只出现一次，并留下复核时的标识。幂等表保存的是创建时输入，活动目标数后来修改时，重放仍以该输入为准。

在 V11 中，`events.desired_photo_count` 是活动保存的默认目标，`recommendation_results.requested_count` 是本次生成实际传入的目标。比如活动默认目标为 3，某用途只有 2 张可选时，首次生成可记录请求 3、选 2、缺 1。发起人用临时目标 2 重算后，同一活动和用途的快照记录请求 2、选 2、已完整，活动默认仍为 3。生成时事务内保存有序版本、原因统计和资格指纹，成员读取这次实际结果。重算与最终清单的确认是两项独立写入。 [推荐契约与迁移 PR #96](https://github.com/Jdeciderz23/frame-and-say/pull/96)

### 迁移升级核对

| 版本 | 复核提交与状态 |
|---|---|
| V1–V9 | 主线 `9b0c701`，作为已安装数据库和旧版 API 的基线。 |
| V10 `oidc_accounts` | [PR #98](https://github.com/Jdeciderz23/frame-and-say/pull/98) `a272e20`，待合入。新建正式账号表，已有活动、照片和演示成员无需回填。 |
| V11 `recommendation_results` 及子表 | [PR #96](https://github.com/Jdeciderz23/frame-and-say/pull/96) `48c7b6a`，待合入。新建结果、所选版本和原因三张表。 |

已有库先应用 V10 再应用 V11，也可在同一发布中按版本顺序应用。全新库按 V1–V11 初始化。Flyway 默认关闭乱序迁移，发布前检查包内同时具备所需的前序版本与原有迁移文件。合入后以最终主线打包，再在项目的 MySQL 8.4 Compose 环境复验空库初始化和保留数据升级。 [Flyway 的乱序迁移设置](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-out-of-order-setting)

**2026-12-17 迁移复测**　Windows、Java 21、Flyway 11.7.2，使用 H2 2.3.232 文件库及 `MODE=MySQL`。以 `9b0c701` 的 `demo` 应用验证旧接口。保留包内的 `classpath:db/migration`，通过额外的 Flyway `filesystem:` 位置加入上表两份 PR 的原始 SQL。以下结果覆盖候选迁移与旧接口的兼容性。

| 场景 | 实测结果 |
|---|---|
| 已有数据升级 | 先在 V9 通过 API 创建目标为 3 的活动、成员、照片和首版。保留数据库文件和私有图片目录，依次加入 V10、V11 并重启。每步均通过就绪探针，活动列表、照片列表和版本历史响应保持一致，缩略图响应及磁盘原图的 SHA-256 与升级前一致，匿名读取缩略图仍返回 `401`。V1–V9 的已安装校验和保持一致，新表存在。 |
| 空库初始化 | 同时提供 V10、V11 后，以全新的 H2 文件启动。Flyway 依序成功安装 V1–V11，新增四张表存在，就绪探针正常，活动列表为空。 |

唐独彪在 #96 的集成验证另覆盖 V11 主键、用途限制、复合外键和级联删除。最终主线与 MySQL Compose 的组合结果待合入后复验。 [#102 迁移核对记录](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7726935667)

### 接口走查

| 操作与写入方 | 可验证的 API 示例与可见范围 |
|---|---|
| 活动／成员模块分别维护 events、event_members | `createEvent` 创建发起人成员关系，`listEventMembers` 仅供本活动成员 |
| 照片模块维护 photos、photo_versions、photo_subjects、photo_subject_corrections | 活动成员按照片版本及名单修订提交纠错，由发起人查看并核实。`confirmPhotoSubjects` 仅发起人可写正式名单，提交旧修订返回 409。 |
| 偏好模块维护 photo_preferences | `setMyPreference` 只写自己的版本评分，0 和缺少记录分别表示中性、未评 |
| 授权模块维护 photo_consents | `getMyPublicationConsent` 读取本人状态，`setMyPublicationConsent` 限当次名单中的本人；同一版本、用途和修订分别判定 |
| 推荐模块消费结论 | `selectPhotos` 为规划端点。发起人拟看可用与需处理的照片，公开解释仅给汇总。本人可见自己的具体决定，普通成员和管理员均无逐人决定清单 |

接口变更在 [#7](https://github.com/Jdeciderz23/frame-and-say/issues/7) 跟踪。可用两场活动、两名成员、两个用途和一次名单变更走查 US-04、06、07、09，再记录审阅人、问题、结论和对应 PR。

**接口走查样例（合成数据）**　以本活动成员 B 的令牌调用 `PUT /api/events/{E}/photos/{P}/consents/me`，其中 E、P 换成已创建的活动和照片 ID，V 换成实际版本 UUID。请求体为 `{"photoVersionId":"V","subjectRevision":2,"purpose":"INTERNAL_SHARE","decision":"ALLOW"}`。B 在修订 2 的名单中时预期返回 204。发起人随后修改名单，B 用修订 2 再次提交应返回 409。读取 `GET /api/events/{E}/photos/{P}/consents/me?photoVersionId=V&purpose=PUBLIC_POST` 只能取得当前用户在公开用途下的状态。逐步操作见[本机 API 联调](api/local-walkthrough.md)。
