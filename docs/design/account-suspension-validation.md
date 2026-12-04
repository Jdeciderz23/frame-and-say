# 异常账号暂停与审计验收

对应 [#44](https://github.com/Jdeciderz23/frame-and-say/issues/44) 和 [UC-24](../11-srs.md#uc-24)。当前通过服务端配置 `APP_ADMIN_USER_IDS` 指定系统管理员，多个账号以逗号分隔，缺省为空。配置只授予账号处置权限。恢复账号及审计保留期按 D-09 确认。

## 环境与操作

2026 年 12 月 4 日（北京时间），Windows、Java 21、Spring Boot demo（H2）、合成照片。按 [Windows 本地启动](../windows-local-development.md#powershell-启动) 准备两枚合成身份令牌，在新的 demo 进程设置 `$env:APP_ADMIN_USER_IDS = 'organizer'`。M 使用 `organizer` 身份，B 使用普通系统账号 `participant` 创建活动 E 并上传合成照片。M 不加入 E。

| 步骤 | 预期 | 实测 |
|---|---|---|
| B 和 M 分别读取上传响应中的 `thumbnailUrl`。B 再尝试暂停自己的账号。 | B 能读图。M 不能读图，普通账号也不能调用管理操作。 | 读图分别为 `200` 和 `403`，B 调管理接口为 `403`。 |
| M 调用 `PUT /api/admin/accounts/participant/suspension`，再用 GET 查询相同地址，并重复 PUT。 | 管理员可以暂停普通账号，读回原操作人、对象、结果及时间。 | 三次响应均为 `200`，记录一致。操作者为 `organizer`、对象为 `participant`、动作为 `SUSPEND`、结果为 `SUSPENDED`。 |
| B 用暂停前的令牌请求活动列表和缩略图；M 再尝试读取缩略图。 | B 的受保护请求被拒，M 仍受活动访问规则约束。 | 三次均为 `403`。公开健康探针仍为 `200`。 |

[三身份集成测试](../../backend/src/test/java/com/groupphoto/consensus/photo/AccountModerationIntegrationTest.java) 以 A 为活动发起人，B 为活动普通成员，M 为独立且未入组的系统管理员。该测试同时覆盖未认证请求、伪造操作者头、普通账号读取审计被拒，以及同一活动的 A 在暂停后仍可读取照片。

## Compose 复验

在新建的测试 Compose 环境中，在项目 `.env` 设置 `APP_ADMIN_USER_IDS=organizer` 并启动 app profile。已有容器须先应用新的环境变量配置。执行 `node --env-file=.env scripts/smoke-account-suspension.mjs`，脚本会实际暂停合成账号 `participant`。CI 在其它业务验收完成后执行此步骤，核对普通账号不能处置、管理员可暂停并读回记录、照片访问边界保持有效。未设置管理员时 Compose 传入空名单。
