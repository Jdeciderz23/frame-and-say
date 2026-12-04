# 出镜名单纠错验收

对应 [#30](https://github.com/Jdeciderz23/frame-and-say/issues/30) 和 [UC-10](../11-srs.md#uc-10)。

## 环境与前提

2026 年 12 月 4 日（北京时间），在主线 `0454e2c` 上应用本次改动。Windows、Java 21、Spring Boot demo（H2）、Vite、Chrome（375×667，DPR 2）。使用两枚本地合成身份令牌，A 是 `organizer`，B 是已入组的 `participant`。

按 [Windows 本地启动](../windows-local-development.md#powershell-启动) 启动服务。执行 `node --env-file=.env scripts/seed-dark-photo-viewer.mjs .cache/subjects-30.json`，从夹具取得 `eventId` 和 `currentVersion`。令 `P` 为 `/api/events/{eventId}/photos/{photoId}`，`V` 为 `P/versions/{photoVersionId}`。A 先用 `PUT V/subjects` 将修订 1 的名单改为 `["organizer"]`，得到修订 2。然后 A 用 `PUT P/consents/me` 在修订 2 保存 `PUBLIC_POST=ALLOW`。

## 复现步骤与实际结果

| 操作 | 预期 | 实测 |
|---|---|---|
| B 打开合照 V2，点「报告名单错误」，选 `participant` 和「漏标，建议加入」，提交。 | 向 A 提交建议，正式名单保持原样。 | `PUT V/subject-corrections/participant` 返回 `204`，页面提示「已提交给发起人核对」。A 读回正式名单仍为修订 2，只有 `organizer`。 |
| B 请求 `GET V/subject-corrections`，再尝试 `PUT V/subjects`。 | B 可以提议，只有发起人能读取建议或保存正式名单。 | 两个请求均为 `403`。B 页面没有保存正式名单的入口。 |
| A 打开同一版本，点「核对出镜名单」。核实合照后勾选 B，点「保存正式名单」。 | 可见建议及提交人，由 A 选择是否更新。有效修改递增修订。 | A 看到 `participant 建议加入 participant`，B 初始未勾选。保存后读回修订 3，包含 A 和 B，修订 2 的建议退出当前列表。 |
| A 再用修订 2 提交旧名单与原公开决定，然后读取当前公开决定。 | 旧提交冲突，原许可失效。 | 两个旧 PUT 均为 `409`。用当前版本读回 `subjectRevision=3`、`decision=PENDING`。 |
| B 在原页面重复提交修订 2 的建议，随后点「刷新照片和名单」。 | 提示过期，刷新后重新核对。 | PUT 为 `409`，页面提示名单或版本已变更。刷新后返回纠错入口，可按当前上下文重新操作。两个身份的详情页均无整页横向滚动。 |

回归测试见 [PhotoWorkflowIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoWorkflowIntegrationTest.java) 中的 `letsTheOrganizerReviewAMembersCorrectionWithoutDelegatingRosterWrites`。该用例还覆盖相同建议重复提交及拒绝活动外目标。

## 名单读取时序复验

- B 保持相册列表停在修订 1。A 将同版照片的名单更新到修订 2，B 再从列表进入该照片。版本详情读到修订 2。B 首次提交纠错使用修订 2，返回 `204`。
- A 打开一张刚上传、名单修订为 0 的照片。版本历史仍保留修订 0 时，A 勾选出镜成员并保存，响应为修订 1。同一页面立即取消「出镜名单尚未确认」提示，全程无需重新读取版本历史。
