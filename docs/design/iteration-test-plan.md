# 两轮迭代与测试计划

首轮交付一个可以从头演示的用户场景。A 在网页确认两张合照，下载原图。B 撤回其中一张的群内许可后，A 再次下载旧清单时整单被拒。第二轮在全新部署中复现邀请、入组、重启、换版和重新交付。

[详细设计](detailed-design.md) · [验收风险](../07-risk-register.md) · [需求追溯](../13-traceability.md) · [运行与构建](../../README.md)

## 共用数据与验收规则

使用两个隔离的浏览器会话。A 发起活动，默认目标 3 张。B 通过邀请加入。A 上传四个独立照片版本，确认每张仅 B 出镜。使用[合成图](../../scripts/fixtures/dark-photo-viewer/)即可，重复上传的测试图用不同的照片和版本 ID 区分。X 用 `group-v1.png`，Y 用 `landscape.png`，换版时 X 使用 `group-v2.png`。

| 条目 | A、B 评分 | B 的群内决定 | 检查点 |
|---|---|---|---|
| X、Y | 分别为 (+1, 0)、(0, +1) | 都允许，公开都拒绝 | 只在群内入选，最低效用 1，总效用 2 |
| Z | 都未评 | 待确认 | 不放行 |
| W | (+1, +1) | 拒绝 | 高分仍排除，不披露拒绝者 |

每轮按表中编号登记一次，关联提交、环境、身份方式、预期、实测和脱敏证据。自动化用例与人工验收分别记录。每轮完成后由靳岱泽汇总，所属模块负责人复核失败场景和修订提交。

## 第一轮　从推荐到网页交付

**里程碑**　[偏好与分享确认](https://github.com/Jdeciderz23/frame-and-say/milestone/2) → [公平选片与交付](https://github.com/Jdeciderz23/frame-and-say/milestone/3)。覆盖 UC-15 至 UC-18、UC-21 和 UC-22。复用已合入的选片和确认接口，新增范围是发起人下载、错误恢复和移动端操作。

**环境**　开发回归用 Java 21、Node 24、pnpm 11.25.0、Vite 与 H2。联调另用[本地 OIDC 测试应用](oidc-login-validation.md)的两个会话。分别在 375 和 390 CSS px 核对下载按钮与提示。使用开发身份时明确记录，正式会话单列。

| 编号 · 负责人 | 操作 | 用户可核对的通过条件 |
|---|---|---|
| A1 · 唐独彪 | B 在生成前读取。A 按群内目标 3 生成，B 查看理由 | 先 404，后读到同一顺序与指标。选 2、缺 1、授权受限 2。B 不能生成，直接 POST 为 403 |
| A2 · 唐独彪、靳岱泽 | 临时目标改为 2 再算，并对照重算前已保存的另一份清单 | 同一组合完整，默认目标仍为 3，历史清单 ID、内容、顺序不变。重算不新增清单 |
| A3 · 靳岱泽、郭炫君 | A 勾选两张群内版本并确认，按返回的清单 ID 下载 | 确认 201，导出 200。ZIP 仅有这两个版本，顺序按确认请求，文件逐字节等于原图 |
| A4 · 郭炫君 | 匿名和 B 请求导出。B 撤回一张，双方返回列表，A 下载原清单。另在打包中撤回 | 匿名 401、B 403。双方识别失效。许可仍被拒绝时，A 重算前后旧清单均为 409。所有失败均无附件，打包中撤回同样拦截 |
| A5 · 王子轩 | 网页下载、重复点击、切换活动、断网、文件读取失败、恢复重试 | 仅 A 有入口。成功一次只触发一个下载，迟到响应丢弃。409 提示重新确认，503 可重试。错误体不保存，窄屏提示完整 |
| A6 · 郭炫君、周力扬 | 在两个独立 OIDC 会话复走 A3、A4 的权限与撤回路径 | 成功和失败与原身份一致。过期后恢复到对应活动，重新核对清单，证据不含凭据 |

**单元与集成**　单元层覆盖 [资格过滤](../../backend/src/test/java/com/groupphoto/consensus/recommendation/CandidateFilterTest.java)、[公平排序](../../backend/src/test/java/com/groupphoto/consensus/recommendation/FairSelectorTest.java)、[发起人刷新](../../frontend/src/components/usePhotoRecommendation.test.ts)和[成员只读](../../frontend/src/components/useMemberRecommendation.test.ts)。集成层运行[推荐快照与并发](../../backend/src/test/java/com/groupphoto/consensus/recommendation/RecommendationIntegrationTest.java)、[授权边界](../../backend/src/test/java/com/groupphoto/consensus/authorization/AuthorizationBoundaryIntegrationTest.java)和[整单导出](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java)。网页接入时在[清单请求测试](../../frontend/src/api/confirmedSelections.test.ts)补附件类型、失败和取消断言。

**风险与回顾**　若网页入口尚未交付，先用接口展示 A3、A4，A5 保留待验。弱网和大清单需观察移动端内存、重复点击及下载完整性。任何越权、错版、撤回后仍交付都阻止本轮通过。回顾时对比浏览器请求、服务端响应和 ZIP 内容，给每个差异指定复测人和回归编号。

## 第二轮　从全新环境到换版交付

**里程碑**　[活动相册](https://github.com/Jdeciderz23/frame-and-say/milestone/1) → [公平选片与交付](https://github.com/Jdeciderz23/frame-and-say/milestone/3)。从干净检出和独立 Compose 项目开始，使用 Nginx、Spring Boot、MySQL 8.4 和私有图片卷。沿用同一组合成数据，在独立活动中重新生成标识。保留第一轮全部回归。

| 编号 · 负责人 | 操作 | 用户可核对的通过条件 |
|---|---|---|
| B1 · 周力扬、郭炫君 | 全新启动，经代理检查健康。从 A 创建活动到 B 接受邀请 | 就绪及代理健康通过，B 入组前不能查看成员，领取后可进入正确活动 |
| B2 · 唐独彪、靳岱泽 | 按 A1–A3 形成有效清单，记录活动、用途、顺序和原图。保留数据卷重启数据库与后端 | 重启后可读回原清单和推荐，下载仍为 200，版本、顺序、原图一致。另验已撤回清单重启后仍为 409 |
| B3 · 周力扬、郭炫君 | A 为 X 上传新版，重新核实名单。在许可前尝试确认，再取得 B 的新决定 | 未确认不能交付。旧清单在换版后及新版获准后均为 409，新版不承接旧决定 |
| B4 · 王子轩、靳岱泽 | A 刷新并另行确认 X 新版和 Y，再从网页下载 | 新 ID，ZIP 仅含 X 新版与原 Y，旧 X 不出现。B 仍无导出权限 |
| B5 · 全员，靳岱泽汇总 | 在同一候选提交复跑第一轮、构建和 CI，按记录从头复演 | 汇总版本、通过与失败、覆盖率、未解决风险及回退版本。阻塞项未解决时保留候选状态 |

**单元与集成**　复跑[本地存储](../../backend/src/test/java/com/groupphoto/consensus/photo/LocalPhotoStorageTest.java)、[版本隔离](../../backend/src/test/java/com/groupphoto/consensus/photo/PhotoVersionIntegrationTest.java)、[活动邀请](../../backend/src/test/java/com/groupphoto/consensus/EventMembershipIntegrationTest.java)、推荐迁移与整单导出。对照 [Compose CI](../../.github/workflows/ci.yml) 验证持久化。网页重试测试需同时检查旧请求不会覆盖新活动。

**风险与回顾**　重启前保留两个卷，记录镜像和迁移版本。若数据或文件缺失，停止交付，先核对挂载、活动归属及迁移日志，在隔离环境用上一个已验证版本复现。回顾时由另一名成员按记录独立复跑 B1–B4，逐项核对恢复前后的清单和附件。

## 复跑与统计

在仓库根目录执行 `./scripts/check.sh` 完成前端测试、构建与后端验证。后端覆盖率单独采集，使用一次性 Maven 参数，无需修改项目依赖。

```sh
./scripts/maven.sh -B -Djacoco.append=false \
  org.jacoco:jacoco-maven-plugin:0.8.14:prepare-agent test \
  org.jacoco:jacoco-maven-plugin:0.8.14:report
```

在干净检出的仓库根目录，用新终端整段执行。先确认 15173、18080、13306 三个回环端口空闲。若有占用，替换下方相应端口。独立项目名隔离容器和数据卷，导出脚本和 Compose 共用同一组端口。

```sh
(
set -eu
./scripts/init-env.sh
export COMPOSE_PROJECT_NAME="frame-say-r2-$(date +%s)-$$"
export FRONTEND_PORT=15173 BACKEND_PORT=18080 DB_PORT=13306
state_dir=$(mktemp -d)
echo "复验项目 ${COMPOSE_PROJECT_NAME}，记录目录 ${state_dir}"
docker compose --profile app up -d --build --wait --wait-timeout 180
node --env-file=.env scripts/smoke-reviewed-export.mjs create "$state_dir/export.json"
docker compose --profile app stop backend mysql
docker compose --profile app up -d --wait --wait-timeout 150
node --env-file=.env scripts/smoke-reviewed-export.mjs verify "$state_dir/export.json"
docker compose --profile app down
)
```

[导出冒烟脚本](../../scripts/smoke-reviewed-export.mjs)用两场独立活动验证接口。按日志中的场景编号记录结果，保留被测提交和 CI 链接。

| 阶段 | 核对内容 |
|---|---|
| `create` · B1、A1–A4 | 通过邀请入组。第一场核对四候选、目标调整、成员只读与有序 ZIP。第二场只撤回群内许可，核对匿名 401、成员 403、撤回后原清单 409 和重算前后的结果 |
| `verify` · B2 | 重启后读回推荐和清单。有效清单 200，逐项比较文件名、顺序与原图字节。已撤回的清单仍返回 409 |
| `verify` · B3、B4 接口 | X 换版后重新核对名单。新许可从待确认开始，获准前后旧清单均返回 409。另行确认后仅交付新版 X 和原 Y，成员仍无法下载 |

`verify` 会上传新版，每次复验均从 `create` 开始。最后的 `down` 保留卷。若中途停止，请用输出的项目名运行 `docker compose -p <项目名> --profile app down`，避免操作默认项目。

B1–B4 还需一次独立的网页验收。沿用上面的隔离设置，在启动后通过网页邀请入组并生成有效清单。保持许可，重启后核对下载，再执行换版与重新确认，完成后才停止该项目。

- **场景覆盖**　第一轮分母 6，第二轮新增分母 5，第一轮回归另列。执行率为已完成全部核对的编号数除以计划数，通过率为全部断言通过的编号数除以计划数。部分执行和阻塞留在分母，多次重试只计一次，保留失败历史。
- **代码覆盖**　读取 `backend/target/site/jacoco/jacoco.xml` 根节点的 LINE、BRANCH，各按 `covered / (covered + missed)` 计算。前端单列通过、失败、跳过。未采集代码覆盖率时标注未采集。测试项数不等于代码覆盖率。
- **验收**　每轮用户场景逐项通过，相关 CI 全绿，验收人核对证据后再放行。临时验证不能代替用户签认。

## 基线实测与剩余验证

[主线 `a6211a7`](https://github.com/Jdeciderz23/frame-and-say/commit/a6211a7011dd836ee3ac8f00194ae639e3924c82) 的本地验证使用 JDK 25 编译至 Java 21、Node 24.24.0、pnpm 11.25.0。后端 179 项、前端 76 项通过，前后端构建成功。JaCoCo 后端行覆盖 1184/1247（94.95%），分支覆盖 340/400（85.00%）。前端代码覆盖率未采集。[主线三项 CI](https://github.com/Jdeciderz23/frame-and-say/actions/runs/50250026814) 通过。

- [#36](https://github.com/Jdeciderz23/frame-and-say/issues/36#issuecomment-7832567974)、[#37](https://github.com/Jdeciderz23/frame-and-say/issues/37#issuecomment-7832571264)、[#38](https://github.com/Jdeciderz23/frame-and-say/issues/38#issuecomment-7832575062) 的四候选断言与主线测试一致。A 在 375 px、B 在 390 px 的两个 Chrome 会话完成生成、重算、只读、确认与撤回。导出和越权通过 HTTP 验证。A2 中已有清单不变由推荐集成测试单独验证。B 撤回后，A 返回时隐藏结果，B 看到历史记录。旧清单整单拒绝。打包中撤回由集成测试覆盖。
- A1–A4 的开发身份检查使用临时同源代理和文件型 H2。另行取得许可并确认两张后，重启后端，清单和 ZIP 原图保持一致。X 换版后旧单仍被拒，新版待确认时无法保存，取得许可并新建清单后可下载正确两张。
- [OIDC 双会话实测](consent-export.md#验收依据)覆盖 A 下载、B 受限、撤回后拒绝、文件读取失败 503 与恢复重试 200。另由[导出集成测试](../../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java)验证用途隔离。两张照片均允许公开发布时，只撤回一张的群内许可，给原群内清单追加 `?purpose=PUBLIC_POST` 仍返回 409。A6 尚需验证会话过期后的活动恢复。
- 首轮技术验证已完整覆盖 A1–A4（4/6）。A5 待验，A6 部分执行，均未计入通过数。第二轮的独立 Compose 接口检查与网页验收分开记录。B4 仍需网页下载证据，B5 仍需在同一候选提交上完成两轮回归。
- [网页交互方案](https://github.com/Jdeciderz23/frame-and-say/issues/115#issuecomment-7941579207) 待实现与联调。[MySQL 迁移记录](https://github.com/Jdeciderz23/frame-and-say/issues/103#issuecomment-7832581548) 与 [Compose 重启检查](https://github.com/Jdeciderz23/frame-and-say/actions/runs/50250026814/job/154982884636) 单列，文件型 H2 结果仅用于本机复现。
