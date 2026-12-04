# UC-22 导出经过复核的照片

发起人导出一份已经确认的最终清单。清单固定分享用途、每张照片的精确版本及当时的出镜名单修订。图中第 7 步是打包前初检，第 13 步是发送前复核，两次整单检查对应 BR-10。NFR-03 要求每次交付都受活动权限与最新授权约束。[US-10／UC-22](../docs/11-srs.md#uc-22) · [NFR-03](../docs/11-srs.md#nfr-03) · [#42 导出原图](https://github.com/Jdeciderz23/frame-and-say/issues/42)

![UC-22 打包前逐项初检与发送前整单复核](previews/export-review-sequence.png)

[可编辑的 Mermaid 顺序图](export-review-sequence.mmd)

## 用一份两张照片的清单走查

清单固定了用于群内分享的 V1 和 V2。发起人请求导出时，先核对其本活动权限。开始打包前，两个版本都须仍为当前版本、照片未删除、名单修订匹配，并且所列出镜者都允许本次用途。已确认的空名单按无人出镜处理；尚未确认的名单须先核实。[分享授权规则](../docs/api/authorization-boundaries.md)

| 需要互查的时刻 | 对发起人可观察的结果 |
|---|---|
| 两次复核均通过 | 下载的压缩包恰好含 V1、V2 的原图。发送完成后清理临时包。 |
| 开始打包前，V2 的群内许可已撤回 | 整单失效，返回 `409` 并提示重新确认清单，不读取原图。即使 V2 的公开许可仍有效，也须按清单固定的群内用途判断。 |
| 初检通过，准备压缩包期间 V2 许可撤回、名单有效变更、照片换版或删除获批 | 发送首个文件字节前再按最新状态核对整单。任一条目失效都会销毁临时包并返回 `409`，响应仅含错误说明。系统保留原清单中的条目和版本。若要只交付 V1 或改用新版，发起人须另行确认新清单。 |
| 请求时无导出权限，或在打包期间失去权限 | 拒绝交付，返回 `403`。初次核权失败即结束请求。发送前核权失败则销毁已准备的临时包。 |
| 读取原图或打包失败 | 返回 `503` 并清理临时文件。 |

已完成的 HTTP 与手机端验收覆盖撤回后旧清单整单拒绝、重新确认的清单仅交付仍合格的原图。[两身份验收记录](../docs/design/consent-delivery-validation.md) · [#33 撤回决定](https://github.com/Jdeciderz23/frame-and-say/issues/33) · [#47 隔离与交付](https://github.com/Jdeciderz23/frame-and-say/issues/47)

## 追溯

| 需求／规则 | 顺序图中的交互 | 现有实现或测试 |
|---|---|---|
| US-10 · UC-22 · BR-10 | 读取指定清单；按固定用途、精确版本和名单修订逐项初检 | [最终清单与导出服务](../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportService.java) · [导出资格核对](../backend/src/main/java/com/groupphoto/consensus/authorization/ConsentService.java) |
| US-10 · UC-22 | 初检通过才读取指定原图；最终复核通过才开始发送，并清理临时包 | [原图导出入口](../backend/src/main/java/com/groupphoto/consensus/photo/PhotoExportController.java) · [整单导出与精确原图测试](../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) |
| NFR-03 · BR-10 | 打包中撤回许可或删除获批，发送前阻止整包交付 | [打包时撤回与跨活动隔离测试](../backend/src/test/java/com/groupphoto/consensus/photo/ReviewedPhotoExportIntegrationTest.java) · [打包时批准删除测试](../backend/src/test/java/com/groupphoto/consensus/photo/PhotoDeletionIntegrationTest.java) |
