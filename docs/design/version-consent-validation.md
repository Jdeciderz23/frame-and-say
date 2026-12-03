# 新版本按用途授权验收

以同一张合照的两个版本核对 US-09。V1 的公开允许归属 V1，V2 对两个用途从待确认开始。 [#40](https://github.com/Jdeciderz23/frame-and-say/issues/40) · [UC-20](../11-srs.md#uc-20) · [授权状态图](../../models/consent-state.mmd)

## 环境与数据

2026 年 12 月 3 日（北京时间）基于主线 `08cb434` 验收。Windows、PowerShell、Java 21.0.10、Spring Boot demo（内存 H2）、Node 24.13.0。HTTP 请求通过 Vite 的 `127.0.0.1:5173`，移动页面使用无头 Chrome 158.0.8127.37，375×667 CSS 像素、DPR 2。

按 [Windows 本地启动](../windows-local-development.md#powershell-启动) 准备演示身份与服务，再用 [#74 合成夹具](dark-photo-viewer-validation.md#合成活动夹具) 创建活动。重跑时使用新的状态文件名。

```powershell
node --env-file=.env scripts/seed-dark-photo-viewer.mjs .cache/consent-40.json
```

A 是 `organizer`，B 是 `participant`。脚本先由 A 上传 V1 并确认名单仅含 B，再由 B 提交 V1 公开允许。随后 A 上传合照 V2 并确认同一名单。状态文件中的 `oldVersion`、`currentVersion` 共享 `photoId`，各有自己的版本 ID 和名单修订 1。

## 两身份 HTTP 复现

从状态文件读取 `eventId`、`photoId` 和版本 ID。设 `E = /api/events/{eventId}`、`P = E/photos/{photoId}`，请求使用对应身份的联调 Bearer 令牌。本人读取为 `GET P/consents/me?photoVersionId={版本ID}&purpose={用途}`，提交为 `PUT P/consents/me`。 [接口契约](../api/openapi.yaml)

```json
{
  "photoVersionId": "<合照 V2 的 photoVersionId>",
  "subjectRevision": 1,
  "purpose": "INTERNAL_SHARE",
  "decision": "ALLOW"
}
```

| 操作 | 预期 | 实测 |
|---|---|---|
| B 读取新确认的 V2 两个用途。 | 两项待确认，均可由出镜者 B 决定。 | GET 均为 `200`，返回 V2、修订 1、`canDecide=true`，状态都是 `PENDING`。 |
| B 仅提交 V2 群内允许，再分别读回群内和公开。A 分别请求 `GET E/consent-progress?purpose={用途}` 核对 V2。 | 群内允许，公开保持待确认。当前 V2 仅具备群内分享资格。 | PUT 为 `204`。本人 GET 为 `200`，分别读回 `ALLOW / PENDING`。A 读取的资格为 `true / false`。 |
| B 读取 V1 缩略图，再用 V1 ID 读取本人公开授权，并尝试将 V1 改为公开拒绝。 | 历史图可供成员查看。V1 的历史许可继续归属于原记录，过期决定请求被拒绝。 | 缩略图 `200`，V1 授权 GET 和 PUT 均为 `409`。独立集成测试按版本、修订、本人和用途核对，V1 公开仍为 `ALLOW`，V2 只有群内决定记录。 |

## 手机页面实测

1. 以 B 打开合照 V2 详情，确认版本选择器显示 V2 为当前版本。查看 V2 图片，两用途均待确认。
2. 选择群内同意并点「确认授权决定」。切至公开，仍显示待确认。刷新后停在 V2，读回群内已同意、公开待确认。
3. 将版本选择器切到 V1，核对旧缩略图和地址中的 V1 ID。实测授权表单只在当前 V2 提供，刷新历史地址仍停在 V1。
4. 切回 V2，实测读回群内已同意、公开待确认。浏览器记录合计一次授权 PUT，提交体对应上面的 V2 群内允许。

## 自动化复验

[真实版本上传集成测试](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoVersionIntegrationTest.java) 中的 `requiresNewDecisionsForEachPurposeAfterAnActualVersionUpload` 从上传 V1 并保存公开允许开始，经 multipart 上传 V2、确认名单、只保存 V2 群内允许，最后核对两版本的持久化记录。可以在仓库根目录执行以下命令单独复验。

```powershell
$env:MAVEN_USER_HOME = Join-Path $PWD '.cache/maven'
Push-Location backend
try {
    .\mvnw.cmd '-Dmaven.repo.local=../.cache/m2' -B '-Dtest=PhotoVersionIntegrationTest#requiresNewDecisionsForEachPurposeAfterAnActualVersionUpload' test
} finally {
    Pop-Location
}
```

本轮在独立构建目录使用 Maven Wrapper `-B verify`，后端 158 项及打包通过。前端 `pnpm.cmd --dir frontend test` 的 41 项和 `pnpm.cmd --dir frontend build` 通过。
