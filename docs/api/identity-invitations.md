# 正式身份与活动邀请

对应 [#11](https://github.com/Jdeciderz23/frame-and-say/issues/11)、[#21](https://github.com/Jdeciderz23/frame-and-say/issues/21) 和 [#25／#26 的活动邀请](../design/invitation-validation.md)。当前接口使用受环境限制的合成身份。正式登录另按 #21 验收。

## 建议采用的登录路径

建议由 Spring Security 的 OAuth2 Login 对接标准 OpenID Connect 提供方：浏览器从后端发起授权，后端处理回调并校验身份，再映射为项目内部用户 ID。本地联调用下文的 Keycloak。部署环境的提供方由 D-06 跟踪。授权码流程、PKCE 配置、回调地址、state/nonce 与账号绑定应一起验收。

浏览器端建议使用同源的服务端会话，Cookie 设置 HttpOnly、Secure 和合适的 SameSite。采用 Cookie 后，需要为写请求启用 CSRF 防护并实现注销与会话过期，不能直接沿用当前仅接受显式 Bearer 头时的无状态、关闭 CSRF 配置。外部提供方的令牌保存在服务端，前端无需保存长期访问凭据。

主线现有的 Bearer 身份边界已有集成测试。正式登录接入和应用会话验收由 #21 跟踪。

## #21 本地测试应用

组长为本地联调准备了 Keycloak 26.8.2 的独立 realm 和两个合成账号。测试应用 `frame-web` 使用授权码、PKCE S256 和服务端客户端密钥。后端注册名约定为 `frame`。协作方可按下面的值复现提供方，应用回调处理、内部账号映射和退出由 #21 接入。[测试 realm](../../scripts/fixtures/oidc/frame-test-realm.json) · [Keycloak 启动说明](https://www.keycloak.org/getting-started/getting-started-zip)

| 测试条件 | 本地约定 |
|---|---|
| 提供方 | issuer 为 `http://127.0.0.1:8180/realms/frame-test`，发现文档在该地址下的 `/.well-known/openid-configuration`。 |
| 测试应用注册 | realm 导入时注册 `frame-web`。允许的回调为 `http://127.0.0.1:8080/login/oauth2/code/frame`，由后端处理。项目侧登录入口约定为 `/oauth2/authorization/frame`。 |
| 账号与密钥 | 合成账号 `fixture-a`、`fixture-b` 各有独立密码。密码和客户端密钥从本地环境注入，后端与提供方使用同一客户端密钥。 |
| 应用会话 | 组长建议本机按闲置 15 分钟验收，专测到期时可缩短到 2 分钟，由身份负责人在 #21 确认。以应用服务端会话到期后访问受保护接口返回 401 为准。 |

在安装 JDK 25 的机器上解压一份新 Keycloak。以下命令在项目根目录运行，先将 `KC_DIR` 指向该解压目录。保留本次生成的环境变量供应用联调，已有同名 realm 会被启动导入跳过。

```sh
export FRAME_OIDC_CLIENT_SECRET="$(openssl rand -hex 32)"
export FRAME_OIDC_PASSWORD_A="$(openssl rand -hex 20)"
export FRAME_OIDC_PASSWORD_B="$(openssl rand -hex 20)"
mkdir -p "$KC_DIR/data/import"
cp scripts/fixtures/oidc/frame-test-realm.json "$KC_DIR/data/import/"
"$KC_DIR/bin/kc.sh" start-dev --import-realm --http-host=127.0.0.1 --http-port=8180 --hostname=http://127.0.0.1:8180
```

应用接通后，从有权访问的活动链接发起登录。用 A 首次、A 再次、B 首次三次登录比对内部账号，并核对 A 返回原活动、B 仅能访问自己加入的活动。分别在主动退出和闲置到期后，拿原会话重新读取受保护接口，预期均为 401。提供方级别可先独立核对签发者、签名、回调与两账号的 subject。项目端另记录活动返回、内部映射和会话实测。[身份任务 #21](https://github.com/Jdeciderz23/frame-and-say/issues/21) · [发现文档与端点](https://www.keycloak.org/securing-apps/oidc-layers)

12 月 9 日在独立本机实例导入上述 realm，Chrome 对 A、A、B 分别完成了一次授权码登录。在临时接收回调后，用 S256 校验值换取令牌，逐次核对签名、issuer、audience、nonce 和 UserInfo 的 subject。A 两次取得相同 subject，B 取得另一个 subject。本次回调由测试接收器处理，项目内部账号映射、活动返回、退出和闲置到期由应用接通后验证。

## 与现有身份边界衔接

1. 增加内部用户记录，以及外部 `issuer + subject` 到内部用户的唯一映射。显示名和邮箱不作为授权主键，也不凭同名或未核实邮箱自动合并账号。
2. 将 `CurrentActor` 扩展为从已验证的会话身份取得内部用户 ID，业务接口继续不接收“操作者 ID”。
3. 成员模块查询正式账号目录，替换当前依赖 `BootstrapActors.isProvisioned` 的合成账号检查。角色继续属于活动，登录提供方不能直接指定某活动的发起人身份。
4. 正式部署移除演示身份认证路径，保留隔离的测试夹具。当前新增的环境开关只用于限制演示能力，不能替代真实凭据管理。
5. 账号禁用时检查会话与访问状态，管理员的系统职责不自动授予活动照片访问权或代签能力，后续在 #44 验收。

## 活动邀请

发起人在「我的活动」管理一次性邀请。邀请绑定活动，新成员角色为参与者。领取账号从已认证身份取得。已有成员的原角色保持不变。

| 操作 | 接口 | 关键结果 |
|---|---|---|
| 创建邀请 | `POST /api/events/{eventId}/invitations` | 只向发起人返回一次随机邀请值；数据库保存摘要、活动、创建者、有效期和状态。 |
| 查询邀请 | `GET /api/events/{eventId}/invitations` | 发起人读取本活动的邀请状态。 |
| 撤销邀请 | `DELETE /api/events/{eventId}/invitations/{invitationId}` | 发起人可撤销本活动尚未使用的邀请；不能撤销其他活动的邀请。 |
| 接受邀请 | `POST /api/invitations/accept` | 已登录者提交邀请值，服务端确定本人身份；验证状态和有效期后添加为参与者。 |

邀请凭据使用 32 字节安全随机数，数据库存 SHA-256 摘要。当前有效期缺省为一小时，可通过 `APP_INVITATIONS_TTL` 按 ISO 8601 时长配置。团队的邀请期限和收件人绑定策略仍由 D-02 确认。第一位有效领取者在事务中占用邀请，同一账号重复领取返回原成员关系。

当前持有有效链接且已登录者可以领取。链接使用 URL 片段存放凭据，领取时通过请求体提交。已撤销、已过期及已由其他账号领取分别返回 `409`、`410` 和 `422`。

领取在邀请行锁下完成状态校验、成员写入和领取记录。[接口契约](openapi.yaml) · [验收步骤](../design/invitation-validation.md)

## 分阶段交付与验收

| 阶段 | 交付与负责人 |
|---|---|
| 本轮 #11 | `lzndXJ` 复核成员与授权边界，提供环境限制、联调约定及本方案。 |
| 正式身份 #21 | `lzndXJ` 验证提供方、账号映射、CurrentActor 适配、会话退出和过期；前端维护者协作登录入口。 |
| 创建及撤销邀请 #25 | `lzndXJ` 负责邀请状态与权限，活动维护者核对邀请入口。 |
| 接受邀请 #26 | `lzndXJ` 验证重复/并发/过期与角色固定；前端维护者协作接受结果和错误提示。 |

待评审的选择包括：身份提供方、会话有效期、邀请有效期、是否绑定收件账号，以及部署环境的回调和密钥管理。评审决定在 #7 / #11 留痕，正式功能在各自 Issue 中记录实现 PR 与实际验收结果。

## 技术参考

- [Spring Security OAuth2 / OIDC 支持](https://docs.spring.io/spring-security/reference/servlet/oauth2/)
- [Spring Boot 3.5 的 OAuth2 登录配置](https://docs.spring.io/spring-boot/3.5/reference/web/spring-security.html)
- [Spring Security CSRF 参考](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)
