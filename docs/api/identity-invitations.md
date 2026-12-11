# 正式身份与活动邀请

对应 [#11](https://github.com/Jdeciderz23/frame-and-say/issues/11)、[#21](https://github.com/Jdeciderz23/frame-and-say/issues/21) 和 [#25／#26 的活动邀请](../design/invitation-validation.md)。项目支持 OIDC 浏览器登录及受环境限制的合成联调身份。

## 登录和应用会话

Spring Security OAuth2 Login 处理 OIDC 授权码、PKCE S256、回调与身份验证。服务端把已验证的 `issuer + subject` 组合摘要映射为唯一的项目内部用户 ID。本地联调使用下文的 Keycloak，部署环境的提供方由 D-06 跟踪。

应用启动后按需发现提供方。发现成功后复用客户端配置。初次发现失败时，应用仍可提供健康检查，页面提示重试；重新发起登录会再次尝试发现。登录成功后返回首次发起登录的活动或邀请地址。

浏览器通过 HttpOnly、SameSite=Lax 的服务端会话 Cookie 访问应用。HTTPS 部署使用默认的 Secure Cookie。浏览器写请求须携带 `GET /api/auth/session` 返回的 CSRF 凭据。退出销毁应用会话，授权客户端信息随该会话结束。再次发起登录时要求提供方重新验证身份。

显式 Bearer 请求继续走独立的无状态联调身份校验。成员、名单、授权及账号暂停继续按同一内部身份判定。[两账号验证](../design/oidc-login-validation.md)

## #21 本地测试应用

组长为本地联调准备了 Keycloak 26.8.2 的独立 realm 和两个合成账号。测试应用 `frame-web` 使用授权码、PKCE S256 和服务端客户端密钥。后端注册名为 `frame`。[测试 realm](../../scripts/fixtures/oidc/frame-test-realm.json) · [Keycloak 启动说明](https://www.keycloak.org/getting-started/getting-started-zip)

| 测试条件 | 本地约定 |
|---|---|
| 提供方 | issuer 为 `http://127.0.0.1:8180/realms/frame-test`，发现文档在该地址下的 `/.well-known/openid-configuration`。 |
| 测试应用注册 | realm 导入时注册 `frame-web`。允许的回调为 `http://127.0.0.1:8080/login/oauth2/code/frame`，由后端处理。项目侧登录入口约定为 `/oauth2/authorization/frame`。 |
| 账号与密钥 | 合成账号 `fixture-a`、`fixture-b` 各有独立密码。密码和客户端密钥从本地环境注入，后端与提供方使用同一客户端密钥。 |
| 应用会话 | 本机默认闲置 15 分钟，专测到期可设置 `APP_SESSION_TIMEOUT=2m`。应用会话到期后访问受保护接口返回 401。 |

在安装 JDK 25 的机器上解压一份新 Keycloak。以下命令在项目根目录运行，先将 `KC_DIR` 指向该解压目录。保留本次生成的环境变量供应用联调，已有同名 realm 会被启动导入跳过。

```sh
export FRAME_OIDC_CLIENT_SECRET="$(openssl rand -hex 32)"
export FRAME_OIDC_PASSWORD_A="$(openssl rand -hex 20)"
export FRAME_OIDC_PASSWORD_B="$(openssl rand -hex 20)"
mkdir -p "$KC_DIR/data/import"
cp scripts/fixtures/oidc/frame-test-realm.json "$KC_DIR/data/import/"
"$KC_DIR/bin/kc.sh" start-dev --import-realm --http-host=127.0.0.1 --http-port=8180 --hostname=http://127.0.0.1:8180
```

应用启动使用同一客户端密钥。设置 `APP_OIDC_ENABLED=true` 并按[联调记录](../design/oidc-login-validation.md)完成应用回跳、内部账号映射、退出和闲置到期。自定义提供方时使用 `FRAME_OIDC_ISSUER`、`FRAME_OIDC_CLIENT_ID`、`FRAME_OIDC_REDIRECT_URI` 和 `FRAME_FRONTEND_ORIGIN` 配置已注册的地址。测试回调、前端和后端均使用同一个浏览器主机名 `127.0.0.1`。

12 月 9 日的提供方独立验证由临时接收器处理回调，逐次核对了签名、issuer、audience、nonce 和 UserInfo subject。该次验证及夹具见 [PR #97](https://github.com/Jdeciderz23/frame-and-say/pull/97)。

## 与现有身份边界衔接

1. 内部账号按 `issuer + subject` 独立映射，数据库保存唯一组合摘要与内部账号 ID。登录请求 `openid profile`，成员名册与出镜名单优先采用提供方给出的姓名，其次为用户名。缺少称呼时保留已保存的显示名，首次缺少称呼则使用「成员」加内部编号前八位。合成身份沿用原标签。
2. `CurrentActor` 从已验证的浏览器会话或联调 Bearer 凭据取得本人身份。成员关系仍限定活动内角色。
3. 已暂停账号的受保护访问由安全链检查，管理员按成员身份访问活动。[账号处置验收](../design/account-suspension-validation.md)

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
