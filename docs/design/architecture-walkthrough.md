# 第 6 课 · 一张合照从入选到撤回

**试讲目标**　用同一场合成活动回答三个问题。后端为什么一起部署？同一张照片改版后，谁的授权有效？推荐已经生成，为什么还要拦下下载？

准备两个独立浏览器会话和[合成照片](../../scripts/fixtures/dark-photo-viewer/group-v2.png)。发起人 A 的活动默认目标为 3 张，本次只选 1 张。正式登录参照主线的[双账号验收](oidc-login-validation.md)。推荐演示固定在 [#96 的 `48c7b6a`](https://github.com/Jdeciderz23/frame-and-say/pull/96/commits/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9)，用开发身份分别扮演 A、B。两套环境各自创建活动，不跨库复用标识。完整联调待分支同步。

## 00:00–02:00　架构与决策 · 靳岱泽

今天跟着一张合照走。发起人想从活动里选一张发到群里，照片上的同学起初同意，后来改了主意。假设这时文件已经打包，系统还能不能拦住下载？先看这张图，找出最后作决定的地方。

浏览器负责展示和收集操作。请求经过同源代理到后端，后端核对身份和活动关系。数据库保存版本、名单和决定，私有目录保存原图和缩略图。成员能在相册看见照片，下载原图仍然要经过交付检查。

五个人分工，可以在一个应用里划清写入职责。比如创建活动时，活动模块写活动，成员模块写发起人的关系。两步共用事务，任何一步失败都会回滚。拆成独立服务后，可以单独扩容图片处理，但还要处理跨服务失败和补偿。现阶段我们保留一个后端，接受共同部署的代价。接下来请看数据库怎样记录这张合照。

> 指图　沿[系统架构](../03-architecture.md#系统架构)找到私有目录，再用[模块图](../03-architecture.md#模块和调用方向)指出活动与成员的调用方向。打开 [ADR 001](../adr/001-modular-monolith.md) 的事务一行。

## 02:00–04:00　照片、版本与三范式 · 周力扬

先分清照片和版本。原片和修过的图可以属于同一张照片，但像素内容已经变化，必须有两个版本号。旧版上点过的同意，不能直接沿用到新版。同一个版本也可能漏标了人。发起人改正名单时，名单修订号增加，旧页面提交的决定就会被拒绝。

看图里的三组键。一个活动和一个账号确定一条成员关系，角色写在这里。照片版本和评分人确定一条评分。授权决定还要加上名单修订号和用途，所以同一个人可以同意群内分享，同时拒绝公开发布。

这样拆表，是为了让每个事实只依赖它自己的键。活动名称留在活动表，改一次就够了。成员关系不重复保存活动名称，也不需要在每条授权记录里维护成员显示名。推荐则保留生成时的目标和入选顺序，让其他成员能看到发起人当时选出的结果。

> 指图　打开[实体关系](../03-architecture.md#数据实体与授权接口)，沿照片找到版本、名单和授权。再用 [#106 的三范式说明](https://github.com/Jdeciderz23/frame-and-say/blob/725919a069e487c6f607213740a325634ae8886c/docs/03-architecture.md#三范式核对与推荐快照)核对键和历史快照。

## 04:00–06:00　登录、入组与分享决定 · 郭炫君、王子轩

现在从邀请链接进入。成员先去身份提供方登录，回调后，后端根据签发者和用户标识找到应用账号，建立会话。页面回到原来的邀请。此时系统知道他是谁，但他还没有加入活动。试着读成员名单，会被拒绝。接受邀请以后，他才能进入相册。

切到发起人一侧，上传合照，把刚加入的成员列为唯一出镜者。再切到成员一侧，给照片评零分，表示一般。刷新还能看到这次评分。如果从来没评过，数据库里就没有这条记录。

接着打开分享决定。群内选同意，公开选拒绝，再分别读回来。评分表达偏好，分享决定控制用途。若保存时发起人已经改了名单，页面要先刷新，再让本人重新确认。如果登录中断，就从原来的邀请或相册继续。下面看这两种用途怎样影响选片。

> 操作　郭炫君指[会话、成员与授权契约](../api/authorization-boundaries.md)，王子轩用步骤 1–4 展示回跳、评分与用途切换。保留已准备好的合照供下一段使用。

## 06:00–08:00　同一份推荐与整单失效 · 唐独彪、靳岱泽

活动目标是三张，这一次只选一张。发起人选「活动群内分享」，生成推荐。成员刷新相册页，在「入选理由」里也能看到目标一张、入选一张。对照两边的版本号，就能确认成员读的是刚生成的结果。若改成公开发布，这张照片会因为授权不足被排除，页面只给出汇总原因。

回到群内用途，发起人另行确认清单，再打开入选照片。现在让成员把群内决定改成拒绝，返回列表。成员端提示旧推荐可能失效。两边重新查询都能读到失效标记。发起人页面如果还显示完整，请看网络请求，再手动重算。这时入选数变成零。

最后用发起人的身份调用导出接口，尝试下载刚才确认的旧清单。服务端返回冲突，没有发出附件。即使打包期间才有人撤回，发送之前还会逐项复核。只要有一项过不了，整包都会被拦下。开头的问题就有了答案，决定能否交付的是发送前最后一次复核。

> 操作　按步骤 5–7 切换两个窗口。先展示旧结果，再重算。若时间紧，保留撤回、双方读取和旧清单导出，省略公开用途的对照操作。

## 同一场活动的验收路径

下表以 `E` 代指 `/api/events/{eventId}`，以 `P` 代指 `E/photos/{photoId}`。字段与响应见[主线 OpenAPI](../api/openapi.yaml)和[推荐分支 OpenAPI](https://github.com/Jdeciderz23/frame-and-say/blob/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9/docs/api/openapi.yaml)。

| 步骤与页面 | 请求与应见结果 | 关键表与测试 |
|---|---|---|
| 1　A 在「我的活动」创建活动并发邀请 | `POST /api/events`、`POST E/invitations` 分别返回 201 | `events`、`event_members`、`event_invitations` · [活动与邀请](../../backend/src/test/java/com/groupphoto/consensus/EventMembershipIntegrationTest.java) |
| 2　B 从邀请页登录并接受 | `GET /api/auth/session` 识别账号。领取前 `GET E/members` 为 403，`POST /api/invitations/accept` 成功后可进入相册 | `oidc_accounts`、`event_invitations`、`event_members` · [身份映射](../../backend/src/test/java/com/groupphoto/consensus/identity/AccountDirectoryIntegrationTest.java) · [回跳](../../frontend/src/api/browserSession.test.ts) |
| 3　A 上传并核对出镜名单 | `POST E/photos` 后 `PUT P/versions/{photoVersionId}/subjects`，只列 B，记下新修订号 | `photos`、`photo_versions`、`photo_subjects` · [照片与名单](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoWorkflowIntegrationTest.java) |
| 4　B 在观片页评 0，分用途保存 | `PUT P/preferences/me` 和两次 `PUT P/consents/me` 返回 204。群内为 `ALLOW`，公开为 `DENY`。旧修订返回 409 | `photo_preferences`、`photo_consents` · [授权边界](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) |
| 5　A 生成，B 只读 | A 对 `E/selections` 发 POST，传 `count=1` 与 `INTERNAL_SHARE`。若 B 先打开「入选理由」看到尚未生成（404），等 A 生成后刷新相册页，或将用途切到「公开发布」再切回「活动群内分享」。核对 `GET E/selections?purpose=INTERNAL_SHARE` 返回 200，目标、版本和顺序与 A 一致 | `recommendation_results`、`recommendation_selected_versions`、`recommendation_reasons` · [生成、并发与只读](https://github.com/Jdeciderz23/frame-and-say/blob/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9/backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java) |
| 6　A 确认清单，B 撤回 | A 用 `POST E/confirmed-selections` 固定用途、版本及修订号，保存 `selectionId`。B 在群内用途改为 `DENY`，返回列表。双方重读步骤 5 的 GET，预期 `stale=true` | `confirmed_selections`、`confirmed_selection_items`、`photo_consents` · [成员端刷新](https://github.com/Jdeciderz23/frame-and-say/blob/48c7b6a35e0af2cf90ac7bcc15be83b226c364e9/frontend/src/components/PhotoRecommendation.vue) · [授权与交付](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) |
| 7　A 重算并通过 API 导出旧清单 | 重算为 0/1。演示版本的「已确认清单」页面没有下载按钮。在 API 客户端使用 A 的联调 Bearer 令牌，将步骤 6 保存的旧 `selectionId` 代入 `GET E/confirmed-selections/{selectionId}/export`。核对响应为 409，无 ZIP 附件。多条目时任何一项失效都要整单拒绝 | 读取清单及明细、当前版本、名单与授权 · [打包中撤回](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) · [复核顺序](../../models/export-review-sequence.md) |

## 12 月 17 日交叉核对

- **王子轩 [#100](https://github.com/Jdeciderz23/frame-and-say/issues/100)**　[#93 评审](https://github.com/Jdeciderz23/frame-and-say/pull/93#pullrequestreview-6208902896)涉及本人修改授权后的失效提示、异步评分焦点和缩略图重试对比度。另在 #96 用两个独立 Chrome 会话（375 × 667）复现跨账号撤回。A 停在入选照片，B 撤回后返回，B 发起一次同用途 GET 并显示提示。A 再返回时没有 GET，仍显示「选 1 张 · 完整」。手动重算才变为 0/1。两边直接查询均返回失效，旧清单返回 409 且无附件。发起人页面的自动提示仍待验收。
- **郭炫君 [#101](https://github.com/Jdeciderz23/frame-and-say/issues/101#issuecomment-7793825984)**　登录与接口验收已随 [#98](https://github.com/Jdeciderz23/frame-and-say/pull/98)、[#104](https://github.com/Jdeciderz23/frame-and-say/pull/104) 合入。`7713a6b` 的后端全套 171 项通过。核对[提供方离线后重试](../../backend/src/test/java/com/groupphoto/consensus/identity/OidcProviderAvailabilityTest.java)、邀请和相册回跳、显示名与稳定账号映射。真实 Keycloak 双账号证据见[接口验收](../api/authorization-boundaries.md)。
- **唐独彪 [#102](https://github.com/Jdeciderz23/frame-and-say/issues/102#issuecomment-7726935667)**　#96 的 `48c7b6a` 用 H2 和开发身份走查。生成响应与 B 读取的结果相同，活动目标 3 和本次目标 1 各自保留。前端 51 项及构建、后端选跑 22 项通过。用 `git merge-tree` 对照 `7713a6b`，#93 与 #96 均在 `AlbumView.vue` 和 `docs/api/openapi.yaml` 冲突。先在 #93 保留登录回跳、会话写请求和观片入口，再由 #96 同步，复跑两种用途。
- **周力扬 [#103](https://github.com/Jdeciderz23/frame-and-say/issues/103)**　[ER 与迁移设计 #106](https://github.com/Jdeciderz23/frame-and-say/pull/106) 需按已合入的 V10 核对。独立临时测试以真实 V10 文件替换 #96 测试中的占位迁移，搭配 V11。H2 空库初始化及 V9 升级、校验和旧活动、成员、照片、版本读回通过。合并后需在 MySQL 再验。[真机记录](https://github.com/Jdeciderz23/frame-and-say/issues/74#issuecomment-7588321875)显示 320 px 缩略图加载至解码的中位数为 33 ms，640 px 仅作离线清晰度对照。

## 下轮详细设计与记录

1. A 从照片返回、窗口重新获得焦点或切换用途时，何时重读推荐？如何防止旧响应覆盖新用途？
2. 只改评分会保留旧推荐。页面怎样区分生成时的分数与当前评分，何时提醒重算？
3. 是否需要受保护的 640 px 预览？用相同设备、网络和图片测量解码耗时，并复核成员权限。

[任务 #99](https://github.com/Jdeciderz23/frame-and-say/issues/99) 记录实际试讲日期、四段用时和未通过的操作。课后按实际点评关联修改提交和签字记录。以上为讲稿和技术走查。
