# 两身份按用途授权验收

对应 [#32](https://github.com/Jdeciderz23/frame-and-say/issues/32) 和 [UC-12](../11-srs.md#uc-12)。决定按本人、照片版本、出镜名单修订和用途保存。[状态图源文件](../../models/consent-state.mmd) · [状态图预览](../../models/previews/consent-state.png)

## 环境与前提

2026 年 12 月 3 日（北京时间）在主线 `08cb434` 上应用本次改动后验收。Windows、PowerShell、Java 21.0.10、Spring Boot demo（内存 H2）、Node 24.13.0、pnpm 11.25.0。HTTP 请求通过 Vite 的 `127.0.0.1:5173` 代理。页面使用无头 Chrome 158.0.8127.37，视口 375×667 CSS 像素，DPR 2。

按 [Windows 本地启动](../windows-local-development.md#powershell-启动) 准备本机 demo 和两枚测试令牌。在仓库根目录运行下方命令，为接口和页面分别建立一份 [#74 合成活动](dark-photo-viewer-validation.md#合成活动夹具)。重跑时使用新的状态文件名。

```powershell
node --env-file=.env scripts/seed-dark-photo-viewer.mjs .cache/consent-32-api.json
node --env-file=.env scripts/seed-dark-photo-viewer.mjs .cache/consent-32-ui.json
```

A 是 `organizer`，活动发起人。B 是 `participant`，已入组，也是合照 V2 修订 1 的唯一出镜者。夹具 JSON 给出 `eventId`、`currentVersion`（合照 V2）、`oldVersion`（合照 V1）和 `otherPhoto`（风景）。记录中的群内和公开分别对应 `INTERNAL_SHARE` 和 `PUBLIC_POST`，成对结果始终按此顺序列出。

## 两身份 HTTP 复现

以 `E = /api/events/{eventId}`、`P = E/photos/{photoId}` 代入夹具 ID，请求携带 A 或 B 的联调 Bearer 令牌。读取本人决定用 `GET P/consents/me?photoVersionId={photoVersionId}&purpose={purpose}`。写入用 `PUT P/consents/me`，请求体如下，替换版本 ID、修订、用途和选择后逐行操作。[接口契约](../api/openapi.yaml)

```json
{
  "photoVersionId": "<合照 V2 的 photoVersionId>",
  "subjectRevision": 1,
  "purpose": "INTERNAL_SHARE",
  "decision": "ALLOW"
}
```

| 前提与操作 | 预期 | 实测 |
|---|---|---|
| B 读取 V2 两个用途；先群内允许，读回公开；再公开拒绝。A 分别查询 `GET E/consent-progress?purpose={purpose}` 中的 V2。 | 两个状态独立，只有群内合格。 | GET 均为 `200`。从 `PENDING/PENDING` 到 `ALLOW/PENDING`，再到 `ALLOW/DENY`。两次 PUT 均为 `204`，两用途的 `eligible` 为 `true/false`。 |
| A 读取 V2 的本人决定，再用当前修订分别提交群内拒绝、公开允许。之后由 B 重读。A 同时读取 V2 的 `thumbnailUrl`。 | 发起人可观片，提交仅限名单中的本人，B 的结果保留。 | A 的本人 GET 为 `200`，两项均为 `PENDING`、`canDecide=false`；两次 PUT 均为 `403`，读图 `200`。B 仍为 `ALLOW/DENY`。 |
| B 用 `PUT P/preferences/me` 为 V2 保存 `{"photoVersionId":"<V2 ID>","value":0}`。A 用 `PUT P/versions/{V2 ID}/subjects` 提交 `{"subjectRevision":1,"userIds":["participant"]}`。 | 重复确认保留原修订和用途决定。 | 评分 PUT 为 `204`，名单 PUT 为 `200`，修订仍为 1，两个决定仍为 `ALLOW/DENY`。 |
| A 再以修订 1 提交名单 `["organizer","participant"]`。B 使用修订 1 尝试公开允许，再读取两项本人决定和评分。之后 B、A 先后用修订 2 分别为本人确认群内允许。 | 旧修订提交冲突；两项回到待确认，评分保留。名单内两人均给出当次允许后，群内合格。 | 名单变为修订 2，旧 PUT 为 `409`，重读为 `PENDING/PENDING`、`canDecide=true`，评分仍为 `0`。资格先为 `false/false`。B 提交 `204` 后 A 仍待确认，资格仍为 `false/false`。A 本人提交 `204` 后为 `true/false`。 |
| B 读写合照 V1 的授权；再把风景版本 ID 与合照照片 ID 混用读写。B 单独读取风景两个用途。 | 历史版不可提交，照片与版本的组合必须匹配。 | V1 的 GET 和 PUT 均为 `409`，混用 ID 均为 `404`。风景的本人状态仍为 `PENDING/PENDING`。 |
| A 用 `POST P/versions` 上传合成图（multipart 表单中的 `file` 可用 [group-v1.png](../../scripts/fixtures/dark-photo-viewer/group-v1.png)，`baseVersionId` 为 V2 ID）。B 读写 V3 及旧 V2。A 以修订 0 提交 V3 名单 `["participant"]`，B 重读两个用途。 | V3 使用同一照片 ID 和新版本 ID，名单确认后从待确认开始；V2 许可失效。 | 上传 `201`。V3 修订 0 为 `PENDING/PENDING`、`canDecide=false`，资格 `false/false`，PUT 为 `409`。V2 的 GET 和 PUT 均为 `409`。确认 V3 名单后修订为 1，B 的两项为 `PENDING/PENDING`、`canDecide=true`。风景状态不变。 |

代签还有两项已有覆盖。请求夹带 `userId` 或 `actorId` 为 `400`，有效版本和修订下，名单外的操作者提交为 `403`。本次接口实测使用 A、B 两个身份。管理员的约束通过代码核对，授权控制器只取认证身份，服务要求该身份是活动成员且出现在当前已确认名单中。[身份范围测试](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) · [授权服务](../../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java)

## 移动页面联调

使用单独的页面夹具。以 B 进入合照 V2 后点「分享决定」。在浏览器网络面板筛选 `/consents/me`，分别核对 GET 和 PUT 次数。需要触发版本或名单冲突时，保持面板打开，先选一项并保留选择，再以 A 在另一个会话发送上节的名单或版本请求。

| 场景与操作 | 预期反馈 | 实测 |
|---|---|---|
| 初次打开公开用途后选择同意，点「关闭分享决定」，重新打开。再分别保存群内同意、公开拒绝；选择改变公开状态时点「取消」或按 Esc。 | 三种关闭方式均丢弃未提交的选择，焦点回到入口。重开读取已保存状态。 | 关闭、取消和 Esc 各产生 0 次授权 PUT。关闭后首次仍待确认，取消或 Esc 后原决定保留。重开未预选单选项。 |
| B 选「一般」后刷新，再返回列表切到风景，最后切回合照。 | 评分 0 和两个授权独立保留；风景使用自己的状态。 | V2 刷新仍为评分 `0`、授权 `ALLOW/DENY`。风景为未评分、两项待确认。两张详情在授权展开时页面宽度均为 375 px。 |
| A 在名单外时打开 V2 的分享决定。 | 说明仅已确认名单中的本人有权决定。 | 显示该提示，页面没有选择项或确认按钮。另在 B 已成功读取后，仅将一次测试 PUT 切为 A 身份，服务返回 `403`，原选择和表单消失；重读后 B 的原决定保留。 |
| B 选公开同意后，A 给 V2 增加一位出镜者并保存。B 提交旧选择，再点「刷新照片和名单状态」。 | 提示过期，刷新读取修订 2，要求重新核对、选择和确认。 | 提交一次收到 `409`；刷新到修订 2、当前决定待确认，没有重发 PUT。B 主动重新选择拒绝并提交后，修订 2 上收到 `204`。 |
| B 再选公开同意，A 上传 V3；B 从显式定位 V2 的详情提交并刷新。之后 A 确认 V3 名单，B 关闭、重开面板。 | 引导到当前版本供核对，名单确认前限制提交；确认后由本人重新作决定。 | V2 的旧 PUT 为 `409`，刷新将地址和画面定位到 V3。名单确认前仅显示权限说明，确认后两项待确认。刷新和重开均为 0 次授权 PUT。 |

这三类反馈可用来核对 [#73 的深色观片](https://github.com/Jdeciderz23/frame-and-say/issues/73)。在深色观片的分享入口重跑关闭和取消无 PUT、无权提示及 `409` 刷新三组步骤，核对翻图后使用当前照片版本及其名单修订。

## 刷新重试与键盘回归

沿用上面的 Windows、H2 demo、两身份和 375×667、DPR 2 的 Chrome 158 环境。各场景从新的 #74 合成活动开始，用浏览器网络记录核对 `/consents/me` 写入次数。[PR #83 评审](https://github.com/Jdeciderz23/frame-and-say/pull/83#pullrequestreview-6164343534)

### 授权过期后刷新失败再重试

1. B 从地址明确包含 V2 的详情打开分享决定并选择同意。A 上传 V3、确认 V3 名单后，B 提交旧选择，核对返回 `409`。
2. 用 Playwright 对 `GET /api/events/{eventId}/photos` 注入一次失败。令 `photosUrl` 为该列表的完整 URL，在 B 点击「刷新照片和名单状态」前注册以下拦截。其余请求使用真实接口。

   ```javascript
   await page.route(photosUrl, route => route.fulfill({ status: 503 }), { times: 1 })
   ```

3. 出现列表错误后点「重试照片列表」，核对列表 `200`、地址和版本选择器均定位 V3，「分享决定」可打开且当前决定待确认。实测全程只有原先返回 `409` 的一次授权 PUT。
4. 用新的夹具从活动列表进入 V2，然后再次触发 `409` 和 `503`。在重试前用浏览器后退离开照片，再前进回到 V2 历史地址。实测重试后仍可留在 V2 浏览历史缩略图，当前版本的授权入口仅在选中 V3 时出现。全程仍只有一次授权 PUT。

### 键盘保存后按 Esc

1. B 用 Tab、方向键和空格在面板中选择当前用途和决定，再用 Tab 聚焦「确认授权决定」，按 Enter 提交。看到「授权已保存」后直接按 Esc。
2. 群内和公开各复跑一次。两次均收到 `204`，保存后的焦点落在「分享用途」，Esc 关闭面板并回焦到「分享决定」。每次仅产生原先保存的一次 PUT。
3. 另延迟一次保存响应，在收到响应前把焦点移到「返回照片列表」。实测保存完成后焦点仍在该按钮，授权 PUT 共一次。

## 回归与预览

- 前端 `pnpm.cmd --dir frontend test` 的 41 项全部通过，`pnpm.cmd --dir frontend build` 的类型检查和生产构建通过。
- 后端在独立构建目录执行 Maven Wrapper `-B verify`，157 项全部通过并成功打包。其中授权边界 13 项、照片流程 17 项、整单导出 6 项，覆盖用途资格过滤、名单与版本失效、ZIP 准备完成后的最终复核。[授权边界测试](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java) · [照片流程测试](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoWorkflowIntegrationTest.java) · [整单导出测试](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java)
- [分享决定状态图](../../models/previews/consent-state.png)用一条自环表示取消、重复确认相同名单或提交失败时保留当前决定。名单外的成员提交对应 `403`。若因网络中断未收到保存结果，重开面板可读回服务端记录。
- 旧版本、旧修订或名单尚未确认时提交，对应 `409`。沿「提示刷新核对」走查，确认页面读回当前版本、名单和本人的决定，再由本人重新选择。
