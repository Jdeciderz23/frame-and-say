# 活动成员与角色验收

在「我的活动」的活动卡片点「查看成员」，可以核对本活动的显示名和角色。界面读取现有成员接口，在本活动中分别标示「发起人」和「参与者」。 [#27](https://github.com/Jdeciderz23/frame-and-say/issues/27) · [UC-07](../11-srs.md#uc-07)

## 环境与身份

2026 年 12 月 3 日（北京时间）在主线 `08cb434` 上应用本次改动后验收。Windows、PowerShell、Java 21.0.10、Node 24.13.0、Vite 和 Spring Boot demo（内存 H2）。移动页面使用 Chrome 158.0.8127.37，视口 375×667 CSS 像素，DPR 2。 [Windows 本地启动](../windows-local-development.md#powershell-启动)

A 为 `organizer`，B 为 `participant`。A 用 `POST /api/events` 创建主活动 E 和只含 A 的对照活动，随后在 E 用 `POST /api/events/{eventId}/members` 提交 `{"userId":"participant"}`。B 创建另一活动，其在该活动的角色为发起人。C 是三身份集成测试配置的另一活动成员，Bearer 身份只在测试中提供。

## 两身份 HTTP 与三身份集成验证

请求路径为 `GET /api/events/{eventId}/members`。以对应身份的 Bearer 令牌读取列表。 [接口契约](../api/openapi.yaml)

| 前提与操作 | 预期 | 实测 |
|---|---|---|
| A、B 分别读取主活动 E 的成员。 | 两人看到相同名单，A 是发起人，B 是参与者。 | 均返回 `200`。两条记录的 `displayName / role` 分别为 `organizer / ORGANIZER`、`participant / PARTICIPANT`。 |
| B 读取 A 的对照活动，再读取自己创建的活动。 | 对照活动的名单受成员权限保护。B 在自己创建的活动中是发起人。 | 对照活动返回 `403`，响应没有成员列表。B 的活动返回 `200`，只含 `participant / ORGANIZER`。 |
| C 在集成测试中创建自己的活动并分别读取该活动和 E。 | C 可读自己所属的活动。无权读取 E 的成员名单。 | 本活动返回 `200`，只含 C。读取 E 返回 `403` 和错误对象，响应没有成员字段。 |

三身份用例 `listsDisplayNamesAndRolesOnlyForMembersOfTheRequestedEvent` 使用现有认证过滤链、成员服务和 H2。只为 C 接入测试身份，A、B 沿用联调身份实现。 [集成测试](../../backend/src/test/java/com/groupphoto/consensus/EventMembershipIntegrationTest.java)

## 移动页面复现

| 操作 | 实测 |
|---|---|
| A 和 B 分别进入「我的活动」，在主活动卡片点击「查看成员」。 | 打开前无成员查询。展开后看到两条正确的姓名与角色，页面宽度为 375 px。按钮可聚焦，按 Enter 可展开，收起后成员区域移除。 |
| B 展开主活动后，切换到自己创建的活动。 | 页面只显示所选活动的成员，B 的角色从「参与者」变为「发起人」。延迟主活动的读取时，切换会中止旧请求。断开联调身份后，成员区域移除。 |
| 临时让主活动的成员 GET 返回一次 `503`，然后点「重试成员列表」。 | 错误时显示提示。重试通过真实接口拉取当前活动名单，返回 `200` 后恢复列表。 |
| 在 A 的独占活动卡片展开成员时，仅将该次请求改用 B 的联调身份，复现权限变化后的反馈。 | 服务端返回 `403`，页面显示权限提示，成员行数为 0。B 正常登录时也不会在活动列表看到这张卡片。 |

## 自动化复验

本轮用锁文件安装前端依赖，`pnpm.cmd --dir frontend test` 的 44 项及 `pnpm.cmd --dir frontend build` 通过。后端在独立构建目录执行 Maven Wrapper `-B verify`，158 项和打包通过，其中成员集成测试共 18 项。

按 Windows 构建指南进入 `backend`，可单独运行三身份用例。 [Windows 构建与测试](../windows-local-development.md#构建与测试)

```powershell
.\mvnw.cmd '-Dmaven.repo.local=../.cache/m2' -B '-Dtest=EventMembershipIntegrationTest#listsDisplayNamesAndRolesOnlyForMembersOfTheRequestedEvent' test
```
