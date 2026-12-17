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
- 浏览器启用 OIDC 时以服务端会话识别当前应用账号，写操作校验 CSRF 凭据。合成身份在开发环境以显式 Bearer 头联调。发起人可以创建和撤销邀请，已认证账号可以领取。账号暂停由服务端配置的管理员执行。部署环境的身份提供方按 D-06 确认。[登录验收](design/oidc-login-validation.md) · [活动邀请验收](design/invitation-validation.md) · [账号处置验收](design/account-suspension-validation.md)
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

下图对应 [Flyway V1–V9 迁移](../backend/src/main/resources/db/migration/)。实线连接有外键约束的表，其中多组复合外键同时校验活动归属。虚线标出应用按标识核对的关联。

```mermaid
erDiagram
  events ||--o{ event_members : contains
  events ||--o{ photos : contains
  events ||..o| event_creation_requests : created_with_key
  event_members |o..o{ photos : uploads
  photos {
    varchar uploader_id "V5，旧照片可为空"
    timestamp deleted_at "V6，删除获批时填写"
  }
  photos ||--|{ photo_versions : versions
  photos ||--o| photo_deletion_requests : deletion_request
  photo_versions ||--o{ photo_subjects : roster
  event_members ||--o{ photo_subjects : appears
  photo_versions ||--o{ photo_preferences : rated
  event_members ||--o{ photo_preferences : rates
  photo_subjects ||--o{ photo_consents : decides
  events ||--o{ confirmed_selections : confirms
  confirmed_selections ||--|{ confirmed_selection_items : fixes
  photo_versions |o..o{ confirmed_selection_items : reviewed_version
  confirmed_selection_items {
    integer sort_order
    varchar photo_id
    varchar photo_version_id
    bigint subject_revision
  }
  photo_versions ||--o{ photo_subject_corrections : receives
  event_members ||--o{ photo_subject_corrections : reports
  event_members ||--o{ photo_subject_corrections : concerns
  event_members ||--o{ event_invitations : creates
  event_members |o--o{ event_invitations : accepts
  account_suspensions {
    varchar target_user_id PK
    varchar actor_user_id
    varchar action
    varchar result
    timestamp occurred_at
  }
```

V3 的清单固定用途，每个条目保留照片、精确版本、名单修订与顺序。导出时用这些标识重新核实整单。V4 的创建请求以操作者和请求键去重。V5 起新上传的照片记录上传成员，旧照片可以缺少上传者。V6 每张照片最多有一条删除申请。

V7 把成员报告的纠错建议与正式出镜条目分表保存。V8 的邀请通过活动成员关联创建者及领取者，尚未领取时领取者为空。V9 的暂停记录以目标账号为主键，处置人来自系统管理员配置，管理权限独立于活动成员关系。

| 操作与写入方 | 可验证的 API 示例与可见范围 |
|---|---|
| 活动／成员模块分别维护 events、event_members | `createEvent` 创建发起人成员关系，`listEventMembers` 仅供本活动成员 |
| 照片模块维护 photos、photo_versions、photo_subjects、photo_subject_corrections | 活动成员按照片版本及名单修订提交纠错，由发起人查看并核实。`confirmPhotoSubjects` 仅发起人可写正式名单，提交旧修订返回 409。 |
| 偏好模块维护 photo_preferences | `setMyPreference` 只写自己的版本评分，0 和缺少记录分别表示中性、未评 |
| 授权模块维护 photo_consents | `getMyPublicationConsent` 读取本人状态，`setMyPublicationConsent` 限当次名单中的本人；同一版本、用途和修订分别判定 |
| 推荐模块消费结论 | `selectPhotos` 为规划端点。发起人拟看可用与需处理的照片，公开解释仅给汇总。本人可见自己的具体决定，普通成员和管理员均无逐人决定清单 |

接口变更在 [#7](https://github.com/Jdeciderz23/frame-and-say/issues/7) 跟踪。可用两场活动、两名成员、两个用途和一次名单变更走查 US-04、06、07、09，再记录审阅人、问题、结论和对应 PR。

**接口走查样例（合成数据）**　以本活动成员 B 的令牌调用 `PUT /api/events/{E}/photos/{P}/consents/me`，其中 E、P 换成已创建的活动和照片 ID，V 换成实际版本 UUID。请求体为 `{"photoVersionId":"V","subjectRevision":2,"purpose":"INTERNAL_SHARE","decision":"ALLOW"}`。B 在修订 2 的名单中时预期返回 204。发起人随后修改名单，B 用修订 2 再次提交应返回 409。读取 `GET /api/events/{E}/photos/{P}/consents/me?photoVersionId=V&purpose=PUBLIC_POST` 只能取得当前用户在公开用途下的状态。逐步操作见[本机 API 联调](api/local-walkthrough.md)。
