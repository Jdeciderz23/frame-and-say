# 项目文档

运行与测试见[项目 README](../README.md)。开发协作见[模块维护者](04-team-responsibilities.md)和[协作指南](../CONTRIBUTING.md)。

## 需求与分析

| 资料 | 用途 |
|---|---|
| [项目范围](00-project-brief.md) · [角色与用例](02-users-and-use-cases.md) | 了解产品边界、用户角色和使用场景 |
| [需求规格 SRS v1.0](11-srs.md) · [用例图](12-use-case-diagram.md) | 核对角色、功能、质量约束和验收条件 |
| [用户故事清单](09-user-stories.md) · [需求追溯矩阵](13-traceability.md) | 从需求和用例定位模型、验收条件与测试记录 |
| [分析模型源文件](../models/) · [模型预览](../models/previews/) | [相册类图](../models/album-analysis.mmd)、[分享决定状态图](../models/consent-state.mmd)、[UC-15 推荐顺序图](../models/recommendation-sequence.md)、[UC-22 导出复核顺序图](../models/export-review-sequence.md) |
| [调研报告](10-research-report.md) · [调研计划](01-research-plan.md) | 查阅公开证据、适用人群和待验证的问题 |

## 系统设计与接口

| 资料 | 用途 |
|---|---|
| [系统架构](03-architecture.md#系统架构) · [模块调用](03-architecture.md#模块和调用方向) · [ADR 001](adr/001-modular-monolith.md) | 了解照片从上传到导出的处理流程，以及后端采用模块化单体的理由 |
| [推荐、确认与导出详细设计](design/detailed-design.md) · [授权与导出](design/consent-export.md) · [推荐选片](design/recommendation-selection.md) · [部署图](../models/previews/deployment.png) | 沿 UC-15、UC-21、UC-22 核对资格、快照、整单复核与部署路径 |
| [数据库 ER 图](03-architecture.md#数据实体与授权接口) · [数据约束](03-architecture.md#键与应用约束) | 核对表间关系、主外键、三范式与迁移路径 |
| [深色观片](design/dark-photo-viewer.md) · [交互与接口对照表](design/dark-photo-viewer-validation.md#观片页交互与接口对照表) | 核对手机端的照片浏览、评分、授权和异常恢复 |
| [API 契约](api/openapi.yaml) · [本地联调](api/local-walkthrough.md) | 区分现有接口与规划项，以合成数据验证行为 |
| [身份与邀请方案](api/identity-invitations.md) · [成员与授权边界](api/authorization-boundaries.md) | 查阅登录流程、活动权限和名单修订规则 |
| [推荐输入输出契约](api/recommendation-dto.md) | 查阅候选过滤、公平选片算法、汇总原因码与待确认的效用规则 |

## 测试与验收

| 资料 | 用途 |
|---|---|
| [两轮迭代与测试计划](design/iteration-test-plan.md) | 核对网页交付、重启和换版的负责人、数据、验收条件与覆盖率口径 |
| [后端基础验证](api/backend-baseline.md) · [图片上传与持久化验证](api/photo-storage-validation.md) | 复现健康检查、数据库连接和图片存储测试 |
| [核心用例与实测](13-traceability.md#核心用例的分析模型与实测) · [双账号联调](api/local-walkthrough.md#从入组到导出的双账号验收) | 对照模型和测试，从邀请入组复现到撤回授权后旧清单失效 |
| [技术风险](07-risk-register.md) · [工程验证记录](verification-log.md) | 查阅待验证的风险和已有测试结果 |
