# 任务状态表

更新：2026-12-09。本表是唯一任务状态来源。TODO 未启动；IN_PROGRESS 执行中；REVIEW 有剩余验收；DONE 全验收有证据；BLOCKED 已启动且被明确条件阻挡。没有启动的任务不因预期依赖标 BLOCKED。

| ID | 任务 | 状态 | 依赖 | 验收入口 | 证据 | 剩余项 |
| --- | --- | --- | --- | --- | --- | --- |
| T001 | 注册、登录和受保护页面 | DONE | Q01—Q04 已确认；真实 MySQL 8.4.9 | [契约](docs/contracts/T001-account-slice.md) | [A1—A8 本地证据](docs/evidence/T001-2026-12-07.md) | 本地验收无缺项；已只读确认 GitHub `master` 包含 `4be08c1` |
| T002 | 授权图片上传与持久预览 | DONE | T001、Q05 | [计划](DEVELOPMENT_PLAN.md#t002) | [本地证据](docs/evidence/T002-2026-12-09.md) | 本地 T002 与 G1 验收通过；已建立独立提交并推送 `master`，不启动 T003 |
| T003 | 显式模拟生成到舞台阅读 | DONE | T002、Q06 已确认 | [契约](docs/contracts/T003-mock-stage.md) | [本地证据](docs/evidence/T003-2026-12-09.md) | 本地验收通过；实现提交已同步 GitHub `master`，停在 T003 |
| T004 | 恢复、重生成、历史与完整删除 | DONE | T003、Q06/Q07 已确认 | [契约](docs/contracts/T004-lifecycle.md) | [本机验收](docs/evidence/T004-2026-12-09.md) | 任务验收无缺项；发布核对见 [检查点](docs/sessions/2026-12-09-T004.md)；不启动 T005 |
| T005 | 结构化规划、检查与局部修正 | DONE | T003/T004、Q09 已确认 | [计划](DEVELOPMENT_PLAN.md#t005) | [本地验收与 G2 证据](docs/evidence/T005-2026-12-09.md) | 本地验收无缺项；真实模型不在范围 |
| T006 | 模型服务与视觉能力调查 | DONE | T005 基线；Q08 仍待确认 | [计划](DEVELOPMENT_PLAN.md#t006) | [调查证据](docs/evidence/T006-2026-12-09.md) | 无；真实服务/调用授权不在本任务 |
| T007 | DeepSeek 真实文本与检查 | TODO | T005/T006、Q08/Q09、凭据预算 | [计划](DEVELOPMENT_PLAN.md#t007) | 无，未执行 | 无 Key，不真实调用 |
| T008 | 真实图片理解与特征卡 | TODO | T002/T006、Q08、凭据预算 | [计划](DEVELOPMENT_PLAN.md#t008) | 无，未执行 | 服务未选定 |
| T009 | 参考角色图、背景与事件图 | TODO | T003/T006/T008、Q08、凭据预算 | [计划](DEVELOPMENT_PLAN.md#t009) | 无，未执行 | 视觉能力未实测 |
| T010 | 真实闭环与性能成本试验 | TODO | T004/T007/T008/T009 | [计划](DEVELOPMENT_PLAN.md#t010) | 无，未执行 | 端到端数据/阈值 |
| T011 | 对照实验与盲评 | TODO | T010、Q10、素材/预算/评价者 | [计划](DEVELOPMENT_PLAN.md#t011) | 无，未执行 | 正式实验未进行 |
| T012 | 最终兼容、安全与部署验收 | TODO | T001—T011 | [计划](DEVELOPMENT_PLAN.md#t012) | 无，未执行 | 全部目标验收 |

bootstrap 文档是本轮交付，不计业务 DONE。脚手架或文档创建不得将业务任务标 DONE。
