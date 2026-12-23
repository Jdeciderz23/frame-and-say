# 技术风险清单

概率和影响为启动估计。状态根据[工程验证记录](verification-log.md)及对应 Issue 更新。

| ID | 风险/概率·影响 | 触发信号 | 应对与验证 | 责任人/状态 |
|---|---|---|---|---|
| R-01 | 开发环境不一致。高·中 | 成员无法启动服务，或锁文件与本地工具版本不匹配 | 固定 Java 21、Node 24 与 pnpm 锁文件。按各平台步骤记录失败命令和环境 | 基础设施维护者。Windows 已复现 H2 启动及两端构建，CI 运行 MySQL Compose 并验证重启持久化。[Windows 构建指南](windows-local-development.md) · [工程验证](verification-log.md) |
| R-02 | 合并规则和协作文档失配。中·高 | 旧模板缺少 Code Owner，或把非必需检查写成必需项 | 以 GitHub 的主线规则为准，核对[协作指南](../CONTRIBUTING.md)及 PR 检查结果 | 活动维护者。主线保护已生效，各成员复现见 [#8](https://github.com/Jdeciderz23/frame-and-say/issues/8) |
| R-03 | MinIO镜像不可取得或环境不能运行Docker。高·中 | 拉取官方镜像失败/缺Docker | 通过 `PhotoStorage` 隔离存储，默认使用私有本地目录。可选storage overlay只接受核验过的镜像。真实MinIO联调另记 | 基础设施维护者。待环境确认 |
| R-04 | 高分照片缺少许可，或撤回后仍能交付。中·高 | 被拒或待确认的版本入选，撤回后旧清单仍能下载 | 推荐先核对用途资格。确认固定版本和修订，打包前、发送前分别复核，任一条目失效整单拒绝 | 授权、推荐和前端维护者。生成与成员读取已接入，四候选、跨账号撤回和旧清单 409 已验证。网页下载与错误恢复待验。[推荐契约](api/recommendation-dto.md#recommendation-http-check) · [迭代验收](design/iteration-test-plan.md) |
| R-05 | 换版或修改名单后沿用旧授权。中·高 | 新版本显示旧决定，或旧清单导出已失效的版本 | 按照片版本、名单修订和用途保存决定，最终清单固定版本与修订 | 身份、照片维护者。实际上传新版本后两用途均待确认。已验收名单变更与换版导致旧清单整单冲突。[换版验收](design/version-consent-validation.md) · [导出验收](design/consent-delivery-validation.md) |
| R-06 | 贪心策略不能改善少数人体验。中·中 | 总分较高但某位成员的效用偏低 | 在固定的合成评分上，与普通总分排序比较最低成员效用和总效用 | 推荐维护者。偏好分歧案例中，最低效用从 0 升至 1，总效用从 4 降至 3。真实用户对取舍的接受程度仍待验证。[公平选片对照测试](../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java) |
| R-07 | 上传文件伪装、超限或解码资源耗尽。中·高 | 文件伪装成图片、像素超限或写文件失败 | 解码前校验格式、尺寸及总像素，限制文件与请求大小，写入失败后清理 | 基础设施维护者。像素边界、8 MiB 文件与 9 MiB 请求边界、私有文件写入失败和缩略图缺失均已验收。MinIO 见 R-03。[图片验收记录](api/photo-storage-validation.md) · [解码边界测试](../backend/src/test/java/com/groupphoto/consensus/photo/PhotoImageProcessorTest.java) |
| R-08 | 身份来源或角色判断出错，导致越权。高·高 | 客户端指定操作者，或系统管理员越过活动权限读图 | 服务端从认证上下文取得账号，分别检查系统处置权限和活动成员权限 | 身份维护者。合成身份已验证领取邀请、暂停生效及跨活动读图被拒。正式登录见 R-09。[成员与授权边界](api/authorization-boundaries.md) · [账号处置验收](design/account-suspension-validation.md) |
| R-09 | 第三方登录供应方不可用或索取过多权限，中·高 | 回调失败、账号重复绑定、授权范围超过登录所需 | 使用测试账户走查登录、撤销与重新绑定，确认最少必要字段 | 身份模块维护者，方案待验证 |
| R-10 | 模块接口和并行迁移冲突。高·中 | 调用方对字段理解不同，或多条分支使用同一迁移号 | 共享契约由调用方一起评审。按合并顺序检查新迁移编号，先同步主线再运行 CI | 全体，活动维护者跟踪。纠错、邀请和账号暂停已按 V7、V8、V9 合入，后续 PR 延续此检查。[数据库迁移](../backend/src/main/resources/db/migration/) |
| R-11 | 真实照片/访谈信息或密钥泄露。中·高 | `.env`、真实照片或访谈实名出现在提交或 PR | 公开仓库仅使用合成样例和去标识化纪要，环境变量只提交示例，真实数据留在团队限制访问的位置 | 全体，推荐维护者 汇总。持续检查 |
