# 概要设计规约 · 架构与模块边界

照有商量采用 Vue 3 + TypeScript 前端和 Spring Boot 3.5 模块化单体。五名成员按业务模块分工，后端编译目标为 Java 21。推荐算法和交付复核与业务代码一起部署。[ADR 001 · 后端部署边界](adr/001-modular-monolith.md) · [模块维护者](04-team-responsibilities.md) · [第 6 课走查](design/architecture-walkthrough.md)

本轮设计以[同一场活动的七步验收](design/architecture-walkthrough.md#同一场活动的验收路径)串起四份分工。王子轩负责[观片和失败恢复](https://github.com/Jdeciderz23/frame-and-say/issues/100)，郭炫君核对[登录与授权](api/authorization-boundaries.md)，唐独彪验证[成员读取推荐](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7726935667)，周力扬维护[ER 图与迁移验收](https://github.com/Jdeciderz23/frame-and-say/pull/106)。下方原有 ER 图覆盖 V1–V9，身份映射已随 V10 合入，推荐表见 #96 的 V11。

## 系统架构

实线表示业务请求和持久化路径。虚线表示启用 OIDC 后的登录流程。浏览器随重定向访问身份提供方，应用后端处理授权码回调、换取令牌并用提供方公钥验签。图片读写经过后端的活动权限检查。

```mermaid
flowchart LR
  Browser["浏览器 · Vue 3"]
  Proxy["Vite / Nginx"]
  App["Spring Boot<br/>业务模块与会话"]
  IdP["OIDC 提供方<br/>本地 Keycloak"]
  DB[("MySQL 8.4<br/>业务记录与版本元数据")]
  Files["私有图片目录<br/>原图与缩略图"]

  Browser -->|同源请求| Proxy
  Proxy -->|/api| App
  Browser -. 授权登录 .-> IdP
  Browser -. 授权码回调 .-> App
  App -. 服务发现、换取令牌和获取公钥 .-> IdP
  App -->|JDBC 事务| DB
  App -->|受控文件读写| Files
```

本机由 Vite 转发业务请求，Compose 使用 Nginx。开发演示和自动化测试可用 H2，持久化环境用 MySQL，表结构随 Flyway 迁移。文件保存到服务端私有目录，MinIO 目前有单独的 Compose 实验配置。[存储实测](api/photo-storage-validation.md) · [登录回调约定](api/identity-invitations.md)

## 模块和调用方向

```mermaid
flowchart TB
  Entry["控制器 · 取得当前身份"]
  Event["活动"]
  Member["成员与角色"]
  Media["照片、版本与名单"]
  Pref["个人评分"]
  Consent["授权与资格"]
  Delivery["清单与导出"]
  Store["私有文件存储"]
  Plan["推荐编排"]
  Rules["纯 Java 选片规则"]

  Entry --> Event
  Entry --> Media
  Entry --> Pref
  Entry --> Consent
  Entry --> Delivery
  Entry -. 分支接入 .-> Plan
  Event --> Member
  Media --> Member
  Media --> Store
  Pref --> Member
  Pref -->|锁定版本| Media
  Consent --> Member
  Consent -->|核对版本和修订| Media
  Delivery -->|两次复核| Consent
  Delivery --> Store
  Plan -. 活动范围 .-> Member
  Plan -. 候选资格 .-> Consent
  Plan -. 评分与带资格结论的候选 .-> Rules
```

箭头表示调用方使用的能力。照片目录查询由 `PhotoCatalog` 提供，授权模块读取版本和名单，照片交付模块调用授权服务复核。推荐编排在 #96 分支读取成员、资格和评分，纯算法只接收整理好的输入。各模块的写入归属见下表。

前端的 [views/](../frontend/src/views/) 组织活动、相册和领取邀请等路由页面，[components/](../frontend/src/components/) 承载照片换版、评分、分享决定、名单纠错及已确认清单等交互，[api/](../frontend/src/api/) 封装业务请求与响应类型。后端按 [业务包](../backend/src/main/java/com/groupphoto/consensus/) 组织代码。一次接口变更由接口提供者和调用方共同核对。

## API 与持久化约定

- [OpenAPI](api/openapi.yaml) 中的 `implemented` 表示当前联调入口，`planned` 表示接口草案。
- 启用 OIDC 后，浏览器使用服务端会话，写请求携带 `X-CSRF-TOKEN`。后端按签发者与 subject 映射内部账号，活动内角色由成员关系确定。开发环境可用显式 Bearer 头联调合成身份。发起人可以创建和撤销邀请，已认证账号可以领取。管理员可暂停账号。部署环境的身份提供方按 D-06 确认。[登录验收](design/oidc-login-validation.md) · [身份与授权边界](api/authorization-boundaries.md) · [活动邀请验收](design/invitation-validation.md) · [账号处置验收](design/account-suspension-validation.md)
- 业务错误使用 `application/problem+json`。未提供有效身份返回 `401`，活动成员或角色不足返回 `403`，资源不存在或不属于路径指定活动返回 `404`，名单修订过期返回 `409`。
- 每个表保持清楚的写入归属。合入后的 Flyway 文件保留，新增变更使用下一版迁移。写入同时校验活动、照片及媒体版本的归属，数据库外键和唯一约束负责守住基本一致性。
- 业务文件限定 JPEG/PNG，单文件最多 8 MiB，单次请求最多 9 MiB。服务端先核对格式、尺寸与像素上限，再解码和生成缩略图。成员通过受保护的接口读取缩略图。

| 数据 | 写入归属 | 关键规则 |
|---|---|---|
| `events`、`event_creation_requests` | 活动 | 创建活动与调用成员模块写入发起人关系共用事务。同一人以相同请求键和参数重试时返回原活动。 |
| `event_members`、`event_invitations` | 成员 | 每人每个活动仅一条成员记录。领取邀请时在同一事务写入领取者和成员关系。 |
| `account_suspensions`、 `oidc_accounts` | 身份 | 暂停后拒绝受保护请求。显示名供名册辨认，稳定账号标识供成员和授权校验。 |
| `photos`、`photo_versions`、`photo_subjects` | 照片 | 同一照片可有多个版本。发起人核实正式名单，有效变更递增 `subjectRevision`。 |
| `photo_subject_corrections`、`photo_deletion_requests` | 照片 | 成员可报告名单错误。原上传者可申请删除，发起人批准后该照片退出相册和交付。 |
| `photo_preferences` | 偏好 | 每人每版保留一条评分。未评分时没有记录，明确选「一般」时保存 `0`。 |
| `photo_consents` | 授权 | 按本人、照片版本、用途和名单修订保存决定。 |
| 分支 V11 的 `recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons` | 推荐编排 | 按活动和用途保存最近一次生成的目标、入选顺序与汇总原因。成员读取时比较当前资格。 |
| `confirmed_selections`、`confirmed_selection_items` | 照片交付 | 另行确认用途、版本和名单修订。导出时任一条目失效即整单拒绝。 |

数据库事务覆盖业务表。上传会先写私有原图与缩略图，再提交版本元数据。元数据写入失败时按存储键尝试删除文件。若清理也失败，保留异常供排查。[照片存储实现](../backend/src/main/java/com/groupphoto/consensus/photo/PhotoService.java)

## 照片授权

首次上传后名单处于未确认状态。发起人提交名单时携带其看到的 `subjectRevision`，名单变化后使用新的修订号。明确确认空名单也会形成已确认的上下文。参与者提交授权时携带同一修订号，过期请求返回 `409` 并提示刷新。

授权用途采用 `INTERNAL_SHARE` 和 `PUBLIC_POST`。允许活动内查看缩略图属于成员访问权限。发布候选必须有已确认的名单，且名单内每个人都对该版本、用途和修订明确同意。拒绝或未确认时排除照片，不公开是谁拒绝。

交付接口在打包前、打包完成后各复核一次整张清单，通过与名单及授权写入相同的照片行锁取得一致的检查结果。ZIP 在临时文件中准备，复核成功后才向客户端发送，随后删除临时文件。拒绝、名单变化或新版本会使旧清单无法交付，客户端需要重新确认。

删除批准在同一照片行锁下标记不可访问并写入处置记录。相册、版本查询和分享进度随后排除整张照片，旧确认清单因版本不可用而拒绝交付。此流程保留内部文件和审核记录，文件保留期限由团队另行确定。

## 推荐与成员只读

主线 `7713a6b` 已包含授权判定和纯算法。#96 的 `48c7b6a` 包含发起人生成与成员读取。生成时锁定活动行，在一个事务内更新结果及两张明细表。成员按用途读取最近一次生成的结果，服务比较版本、名单修订及授权资格的指纹。资格变化时返回 `stale: true`，仅改评分不会触发该标记。重新生成按本次目标计算，活动默认目标与已确认清单各自独立。[推荐分支契约](https://github.com/Jdeciderz23/frame-and-say/blob/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9/docs/api/recommendation-dto.md)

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
