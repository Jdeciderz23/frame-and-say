# 分享撤回与交付边界验收

本记录覆盖本人撤回群内许可，以及跨活动访问、代签和失效清单的服务端边界。 [#33](https://github.com/Jdeciderz23/frame-and-say/issues/33) · [#47](https://github.com/Jdeciderz23/frame-and-say/issues/47)

## 环境与合成数据

2026 年 12 月 3 日（北京时间），基于主线 `08cb434`。Windows、PowerShell、Java 21.0.10、Node 24.13.0，使用 Spring Boot demo、内存 H2 和本机 Vite 代理 `127.0.0.1:5173`。浏览器使用 Chrome 158.0.8127.37、375×667 CSS 像素、DPR 2。 [Windows 本地启动](../windows-local-development.md#powershell-启动)

A 为 `organizer`，B 为 `participant`。A 创建活动 E 并通过联调成员接口加入 B，B 另建活动 F。以下使用 [#74 的合成图](../../scripts/fixtures/dark-photo-viewer)，以风景图作保留项 K、合照作待测项 V。A 在 E 上传图片并以版本的修订 0 确认名单 `["participant"]`，两张当前图均进入修订 1。接口请求带对应身份的联调 Bearer 令牌。 [接口契约](../api/openapi.yaml)

约定 `E = /api/events/{eventId}`，`P = E/photos/{photoId}`。名单更新为 `PUT P/versions/{photoVersionId}/subjects`，请求体为当前 `subjectRevision` 和核实后的 `userIds`。本人授权为 `PUT P/consents/me`，填写 `photoVersionId`、`subjectRevision`、`purpose` 和 `decision`。确认与下载分别调用 `POST E/confirmed-selections` 和 `GET E/confirmed-selections/{selectionId}/export`。

## #33 撤回本人当前用途的决定

| 操作 | 预期 | 实测 |
|---|---|---|
| B 先为 K、V 允许群内分享，另为 V 允许公开。A 在相册的「分享确认进度」选择 K、V 并确认清单。 | 两张可选，清单固定群内用途、版本与修订。 | A 确认返回 `201`，两项均记为当前版本、修订 1。撤回操作前尚未下载此清单。 |
| B 在合照 V 的群内用途选择拒绝并确认，再切到公开用途。A 刷新相册重新选择。 | 群内撤回生效，公开仍允许。重新读取的群内可选集合只含 K。 | PUT 返回 `204`，两用途读回 `DENY / ALLOW`。A 刷新后 V 显示「需处理」，可选项从两张变为一张。 `GET E/consent-progress?purpose={用途}` 返回的资格一致。 |
| A 请求旧清单的 ZIP，再确认仅包含 K 的新清单并下载。 | 旧清单整单冲突，重新确认后才交付仍合格的 K。 | 旧清单返回 `409` 和 Problem Detail JSON，附件头为空。新清单返回 `201`，新 ZIP 返回 `200`，解压仅含 K 的原图，字节与上传文件一致。再次请求旧清单仍为 `409`。 |

集成测试 `revocationRemovesTheCandidateAndRequiresANewConfirmedSelectionBeforeDelivery` 使用授权服务实时读取同一批版本的资格，再交给 `FairSelector.select`。目标两张，K 在两人的评分均为 0，V 均为 +1。撤回前算法返回 V、K，撤回后仅返回 K，并报告一张需要授权及一张缺口。本次验收在浏览器中通过清单确认入口复验候选变化。后续新增的推荐 HTTP 端点可按[双账号验收步骤](../api/local-walkthrough.md#从入组到导出的双账号验收)复测。 [集成测试](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) · [推荐输入输出契约](../api/recommendation-dto.md)

## #47 隔离活动与整单复核

| 场景和操作 | 预期 | 实测 |
|---|---|---|
| B 在 F 上传合成图，A 带自己的令牌请求其缩略图，再用属于 E 的路径访问该照片 ID 和版本 ID。 | 跨活动访问和不匹配的资源路径被拒绝。 | 非成员请求为 `403`，绑定错误的路径为 `404`。两次均返回 Problem Detail JSON。 |
| E 的正式名单中只有 B，A 用自己的令牌尝试为 V 提交群内允许。 | 只有当前名单中的本人可以提交。 | A 的 PUT 为 `403`，B 两用途仍为 `PENDING`。授权边界测试进一步断言没有增加授权记录。 |
| 混合清单包含一项 **待确认**。先以修订 1 的全员同意确认 K 和 V，再由 A 给 V 增补一位出镜者。 | 当前修订需重新确认，原清单整单失效。 | B 在修订 2 读回 `PENDING`。旧清单导出和以修订 2 重新确认该组合均返回 `409`。 |
| 混合清单包含一项 **已拒绝**。复用 #33 的旧清单，B 撤回 V 的群内允许。 | 仍合格的 K 留在原清单中，也须整单拒绝交付。 | GET 返回 `409`。V 的公开允许和请求中的公开用途参数均无法替代已确认的群内用途。 |
| 混合清单包含一项 **版本失效**。先确认 K 加 V1，再上传 V2，确认名单并保存 V2 群内允许。 | 旧清单绑定的 V1 失效，V2 的许可属于新版本。 | 旧清单 GET 返回 `409`。当前资格列表包含已允许的 V2，已无 V1。 |

三类失效实际都返回 Problem Detail JSON，附件头为空。集成测试对每类清单断言，初次校验失败时原图存储的 `openOriginal` 调用次数为 0。复用 `rechecksAllVersionsAfterPreparingTheZip` 在读取原图、准备 ZIP 期间更新许可，最终仍整单返回 `409`。 [整单导出集成测试](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) · [授权边界测试](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) · [受保护缩略图测试](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoStorageBoundaryIntegrationTest.java)

## 自动化复验

按 [Windows 构建指南](../windows-local-development.md#构建与测试) 准备 Java 和 Maven 缓存，在 `backend` 运行以下定向用例。

```powershell
.\mvnw.cmd '-Dmaven.repo.local=../.cache/m2' -B '-Dtest=ReviewedPhotoExportIntegrationTest,AuthorizationBoundaryIntegrationTest,PhotoStorageBoundaryIntegrationTest' test
```

本轮在独立构建目录执行 Maven Wrapper `-B verify`，后端 158 项及打包通过，其中整单导出集成测试 7 项。前端 41 项和类型检查、生产构建通过。复跑 `scripts/smoke-reviewed-export.mjs create`，验证 ZIP 仅含确切原图，撤回后整单拒绝。
