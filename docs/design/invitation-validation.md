# 活动邀请验收

对应 [#25 · UC-05](https://github.com/Jdeciderz23/frame-and-say/issues/25) 与 [#26 · UC-06](https://github.com/Jdeciderz23/frame-and-say/issues/26)。接口及凭据的生命周期见[身份与邀请](../api/identity-invitations.md)。

## 环境

2026 年 12 月 4 日（北京时间），Windows、Java 21、Spring Boot demo（H2）、Vite、Chrome（375×667，DPR 2）。A 使用 `organizer` 创建测试活动 E，C 使用尚未入组的 `participant`。接口集成测试另外使用独立合成账号 D。

按 [Windows 本地启动](../windows-local-development.md#powershell-启动) 配置两枚联调令牌。过期场景重启 demo 前，在运行后端的 PowerShell 执行 `$env:APP_INVITATIONS_TTL = 'PT20S'`。使用空活动，避免已有的成员关系干扰结果。

## 步骤和实际结果

| 操作 | 预期 | 实测 |
|---|---|---|
| A 在「我的活动」进入 E 的「管理邀请」，点「生成邀请」，复制链接后撤销。C 打开原链接并接受。 | A 看到已撤销，C 无法加入，E 仍只有 A。 | 生成 `201`，撤销 `200 / REVOKED`，C 领取 `409`，页面提示已撤销。成员列表仅有 A。 |
| A 给 E 生成新链接。C 接受，重新打开同一链接再接受，点「打开活动相册」。 | 两次返回同一活动，E 中只有一条 C 的参与者关系。 | 两次 `200`，相册链接定位 E。成员列表包含 A（`ORGANIZER`）及唯一的 C（`PARTICIPANT`）。 |
| A 在另一个空活动生成短期链接，超过响应中的 `expiresAt` 后让普通账号接受。 | 明确提示已过期，未加入活动。 | 接受为 `410`，页面显示「邀请已过期，请向活动发起人索取新链接」。成员列表仍只有发起人。 |
| 接口测试用已过期的 E 邀请尝试加入 D，用 C 已领取的邀请再次尝试加入 D。并发测试用两个账号同时领取一份有效邀请。 | D 未加入 E，并发时最多一个账号领取成功。 | D 两次分别为 `410` 和 `422`。最终成员列表没有 D。并发结果为一次 `200`、一次 `422`，只有一条新增成员关系。 |

复验时可用浏览器网络面板核对 `POST /api/events/{eventId}/invitations`、`DELETE /api/events/{eventId}/invitations/{invitationId}`、`POST /api/invitations/accept`，最后用 A 调用 `GET /api/events/{eventId}/members`。自动化覆盖同账号重试、跨活动撤销与请求中伪造角色，见 [EventMembershipIntegrationTest](../../backend/src/test/java/com/groupphoto/consensus/EventMembershipIntegrationTest.java)。

## 邀请编号与 Compose 有效期

- A 在同一分钟内生成两个邀请，记录生成提示里的编号后收起并重开「管理邀请」。两条邀请显示相同的截止分钟和各自的编号。A 按编号撤销第一条后，该链接领取返回 `409`，第二条仍可领取并返回 `200`。在 375×667 的页面上复验通过。
- 用 Compose 启动时可在项目 `.env` 写入 `APP_INVITATIONS_TTL=PT20S`，然后重建后端容器以应用配置。新邀请的 `expiresAt` 距创建约 20 秒。默认值为 `PT1H`。CI 通过 Nginx 访问后端，运行 [有效期检查](../../scripts/smoke-invitation-lifetime.mjs)。
