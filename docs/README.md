# 项目文档

运行与测试见[项目 README](../README.md)。分支、评审、合并和需求基线变更见[协作指南](../CONTRIBUTING.md)。

| 资料 | 用途 |
|---|---|
| [项目范围](00-project-brief.md) · [任务索引](08-issue-backlog.md) | 了解产品边界，按里程碑跟踪工作 |
| [需求规格](11-srs.md) · [用例图](12-use-case-diagram.md) | 核对角色、功能、质量约束和验收条件 |
| [需求追溯矩阵](13-traceability.md) | 从需求或用例定位分析模型元素、故事 Issue 和负责人 |
| [第 5 课讲稿与四条验收路径](design/analysis-walkthrough.md) | 8 分钟讲解评分、按用途授权、推荐和导出，按图回查测试 |
| [分析模型源文件](../models/) · [课堂投屏预览](../models/previews/) | [相册类图](../models/album-analysis.mmd)、[分享决定状态图](../models/consent-state.mmd)、[UC-15 推荐顺序图](../models/recommendation-sequence.md)、[UC-22 导出复核顺序图](../models/export-review-sequence.md) |
| [调研报告](10-research-report.md) · [调研计划](01-research-plan.md) | 查阅公开证据、适用人群和待验证的问题 |
| [用户故事清单](09-user-stories.md) · [角色与用例](02-users-and-use-cases.md) | 24 条功能用户故事与 4 条非功能需求，逐条列出用户场景、Given/When/Then 验收标准、后续用例及负责人 |
| [系统架构](03-architecture.md#系统架构) · [模块调用](03-architecture.md#模块和调用方向) · [数据设计](03-architecture.md#数据实体与授权接口) | 了解合照如何从上传、授权、推荐到导出，以及[后端为何采用模块化单体](adr/001-modular-monolith.md) |
| [第 6 课走查](design/architecture-walkthrough.md) · [模块维护者](04-team-responsibilities.md) | 以同一场活动串起 ER 图、登录、推荐与交付，核对接口和各分支证据 |
| [移动端设计方向 · 深色观片](design/dark-photo-viewer.md) | 查看三张参考图、现有接口边界与手机验收路径。分工见 [11 月 30 日至 12 月 6 日周计划](https://github.com/Jdeciderz23/frame-and-say/issues/75) |
| [API 契约](api/openapi.yaml) · [本地联调](api/local-walkthrough.md) | 区分现有接口与规划项，以合成数据验证行为 |
| [后端基础验证](api/backend-baseline.md) · [成员与授权边界](api/authorization-boundaries.md) | 核对健康探针、数据库配置、成员权限与授权修订 |
| [图片上传与持久化验证](api/photo-storage-validation.md) · [身份与邀请方案](api/identity-invitations.md) | 复现图片存储检查，查阅活动邀请的实现边界与正式登录方案 |
| [推荐输入输出契约](api/recommendation-dto.md) | 查阅候选过滤、公平选片算法、汇总原因码与待确认的效用规则 |
| [技术风险](07-risk-register.md) · [工程验证记录](verification-log.md) | 查阅待验证的风险和已有测试结果 |
