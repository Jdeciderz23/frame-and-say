# 授权判断与整单导出复核

发起人 A 确认了一份含两张照片的群内分享清单。出镜者 B 随后撤回第二张的群内许可，即使 B 仍允许公开发布，A 再下载这份清单也会得到 `409`，没有附件。若只交付第一张，A 需要另行确认一份单图清单。

对应 [UC-15 推荐选片](../11-srs.md#uc-15)、[UC-21 确认最终清单](../11-srs.md#uc-21)、[UC-22 导出经过复核的照片](../11-srs.md#uc-22) 和 [NFR-03 活动隔离](../11-srs.md#nfr-03)。[导出顺序图](../../models/export-review-sequence.md)的第 7、13 步分别对应打包前初检和发送前复核。

## 从单张照片判断分享资格

[ConsentService](../../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) 读取当前版本及正式出镜名单。每条决定按 `(photoVersionId, subjectRevision, userId, purpose)` 定位。写入时从会话或受信任的开发身份取得本人 ID，校验活动成员资格，锁定照片后核对版本与修订。只有当前名单内的本人可以写入 `ALLOW` 或 `DENY`，首次插入，此后更新。缺少决定按 `PENDING` 处理。评分不参与授权。

[Publications.evaluate](../../backend/src/main/java/com/groupphoto/consensus/authorization/Publications.java) 只接收名单确认标志和该用途下所有出镜者的状态，返回 `Eligibility(eligible, reason)`。按下表顺序判断，遇到首个匹配条件即停止。

| 判断条件 | 单图结果 | 对已确认清单的影响 |
|---|---|---|
| 照片已删除、版本已被替换或名单修订不匹配 | 交付服务在资格计算前拦截 | 整单失效，不换图、不沿用旧许可 |
| 名单未核实，即使暂时为空 | `false / ROSTER_UNCONFIRMED` | 整单失效 |
| 任一出镜者拒绝本次用途，即使另有人尚未决定 | `false / CONSENT_DENIED` | 整单失效 |
| 无人拒绝，但有人缺少本用途的决定 | `false / CONSENT_PENDING` | 整单失效。仅允许公开发布不能代替群内允许 |
| 名单已确认且全部允许本用途，或已明确确认无人出镜 | `true / ELIGIBLE` | 本项通过，其他条目也须通过 |

[保存名单](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoService.java)时，首次确认或成员集合改变会递增修订号。重复保存同一已确认集合不增加修订号。换版后使用新的版本 ID，即使出镜人相同也需重新核对。

撤回许可后，原清单在该用途下暂时无法下载。如果版本和名单修订均未改变，出镜者恢复许可且所有条目再次合格，原清单可以通过复核。若清单内的照片已经换版或名单修订改变，即使重新取得许可，也要另行确认清单。

## 推荐、确认与下载的交接

1. **生成推荐。** [RecommendationService](../../backend/src/main/java/com/groupphoto/consensus/recommendation/RecommendationService.java) 按活动和用途调用 `recommendationEligibility`，取得当前各照片的 ID、版本、修订和资格。只有合格候选进入选片。成员读取已保存的推荐时，服务比较当前资格指纹，发生变化则标记 `stale=true`，不会自动重算。
2. **确认清单。** 发起人向 `POST /api/events/{eventId}/confirmed-selections` 提交用途和 1–100 项 `{photoId, photoVersionId, subjectRevision}`。同一照片重复出现返回 `400`。[PhotoExportService.confirm](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportService.java) 在同一事务内逐项验证，将清单和带顺序的条目分别写入 `confirmed_selections`、`confirmed_selection_items`，成功返回 `201` 和含 `selectionId` 的清单。
3. **查看清单。** `listForReview` 在只读 `REPEATABLE_READ` 事务中查询。发起人可核对原清单。普通成员仅看到当前仍符合用途且修订匹配的版本，无可见条目的清单不返回。页面上能看到某张照片不代表有下载权。
4. **请求下载。** [PhotoExportController.download](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportController.java) 从身份上下文取得操作者，调用 `prepare(eventId, selectionId, actor)`。服务先验证本活动发起人身份，再按活动和清单 ID 读取保存的用途与条目。追加查询参数不能覆盖清单用途。每次下载都重新检查全部条目。

## 两次复核的事务边界

| 阶段 | 执行与结果 |
|---|---|
| 打包前，事务一 | `validate` 按照片 ID 排序，逐项调用 `ConsentService.requireEligibleForDelivery`，核对发起人、当前版本、名单修订和全部决定。成功后返回以版本 ID 为键的版本信息，提交并释放锁。 |
| 暂存，事务外 | 创建临时 ZIP，按清单的 `sort_order` 读取指定版本原图，条目名为版本 ID 加 `.jpg` 或 `.png`。此时不设置附件头，也不向客户端写文件。 |
| 发送前，事务二 | 暂存完成后重新调用 `validate`，读取打包期间已提交的变化。任一条目失效即拒绝整单，清理临时包。全部通过才返回 `PreparedArchive`。 |
| 发送与释放 | 控制器设置附件头，将临时包复制到响应流。使用 try-with-resources 关闭归档并尝试删除临时文件。最终复核完成后不再持有照片锁，已发送的字节无法撤回。 |

确认与两次复核使用 `READ_COMMITTED`。`requireEligibleForDelivery` 和 [PhotoCatalog.lockCurrentVersion](../../backend/src/main/java/com/groupphoto/consensus/photo/PhotoCatalog.java) 均要求调用方已有事务。后者在 `photos` 上按活动和照片 ID 执行 `SELECT … FOR UPDATE`，再检查当前版本。授权写入、名单更新、换版和删除共用照片行锁。重叠清单按相同顺序加锁，降低交叉等待风险。打包不占用行锁，B 可以在此期间撤回，因此发送前必须再查一次。

## 下载响应与恢复

`GET /api/events/{eventId}/confirmed-selections/{selectionId}/export` 的[接口契约](../api/openapi.yaml)和[实测响应样例](https://github.com/Jdeciderz23/frame-and-say/issues/116#issuecomment-7958423000)供页面联调使用。

| HTTP | 条件 | 客户端处理 |
|---|---|---|
| 200 | 两次复核通过 | 核对 `application/zip` 和附件头，保存 `photos-{selectionId}.zip`。响应带 `Cache-Control: no-store` |
| 401 / 403 | 未登录 / 无本活动发起人权限 | 分别引导登录、提示无权下载 |
| 404 | 该活动下找不到指定清单 | 刷新清单列表 |
| 409 | 已有清单为空，或复核时任一条目缺失、冲突或不再合格 | 提示重新确认，禁止自动跳过条目 |
| 503 | 暂存阶段读取原图或创建、写入 ZIP 发生 I/O 故障 | 保留选择，允许手动重试 |

上述失败均发生在写附件前。暂存阶段遇到 I/O 异常或运行时异常，服务尝试删除已创建的文件，清理异常附加到原异常。若发送过程中网络中断，客户端应丢弃不完整的文件，再次请求时重新复核。

## 验收依据

2026 年 12 月 23 日在 [a6211a7](https://github.com/Jdeciderz23/frame-and-say/commit/a6211a7011dd836ee3ac8f00194ae639e3924c82) 上验证。以下两组证据分别覆盖登录后的真实请求和可重复控制的打包时序。

**本地 OIDC 双会话。** 按 [Keycloak 登录环境](oidc-login-validation.md)启用 OIDC、关闭开发身份，使用 Java 21、H2、Vite 和两个独立的无头 Chrome 会话。A、B 通过登录页完成认证，随后用各自会话经 Vite 请求 API。照片使用仓库合成夹具，步骤可对照[双账号流程](../api/local-walkthrough.md)。

| 操作 | 实测结果 |
|---|---|
| A 创建活动并邀请 B，上传两张照片并确认 B 出镜。B 分别允许群内分享，A 请求推荐两张，B 只读查看 | 两人看到相同的推荐版本和顺序，初始未过期 |
| A 确认并下载，解压逐项比较。匿名、B、A 使用不存在的清单分别请求 | A 获得两张指定版本原图，顺序和字节一致。其余依次为 401、403、404，均无附件 |
| 暂时移开第二张合成原图，请求后恢复原图并重试 | 首次 503，无附件，恢复后 200，仍为两张完整原图 |
| B 允许第二张公开发布，再将其群内决定改为拒绝。A 重试原清单并尝试追加 `?purpose=PUBLIC_POST` | 两次均为 409，无附件。推荐标记已过期，A 仍看到原两项，B 只看到一项 |
| A 仅确认剩余一张，下载新清单，再请求原清单 | 新清单 200，只有对应原图，旧清单仍为 409 |

**集成测试。** 在后端目录用 Maven Wrapper 运行 `./mvnw.cmd -B -o verify`（使用本机依赖缓存），179 项通过，失败、错误、跳过均为 0。其中 [ReviewedPhotoExportIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) 的 7 项全部通过。其中两项分别验证以下行为。

- **用途隔离**　`deliversOnlyExactReviewedFilesThenRejectsTheWholeZipAfterRevocation` 先让两张照片都获得群内分享和公开发布许可，再仅撤回第二张的群内许可。给原群内清单的下载请求追加 `?purpose=PUBLIC_POST` 仍返回 `409`，没有附件。
- **打包期间撤回**　`rechecksAllVersionsAfterPreparingTheZip` 使用测试桩在打开第二张原图时撤回第一张的群内许可。发送前复核返回 `409` 和问题详情，响应不带附件头。

网页下载按钮与错误提示仍需在 [#115](https://github.com/Jdeciderz23/frame-and-say/issues/115) 接入后联合验收。
