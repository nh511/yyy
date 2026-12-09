# 当前项目状态

- 更新：2026-12-09，Asia/Shanghai。
- 阶段：P2。G1 与 G2 本地门禁已通过；真实模型和 G3 未验收。
- 活动业务任务：T006「模型服务与视觉能力调查」，DONE；Q08 未确认。
- 计数：6 TODO，0 IN_PROGRESS，0 REVIEW，6 DONE，0 BLOCKED。
- 活动检查点：[T006](docs/sessions/2026-12-09-T006.md)。
- 范围：[PROJECT_BRIEF.md](PROJECT_BRIEF.md)；任务权威表：[TASK_STATUS.md](TASK_STATUS.md)；门禁：[DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)。
- 首切片：[T001 契约](docs/contracts/T001-account-slice.md)。
- 本机入口：`http://127.0.0.1:5173/login`。运行中的进程和端口须复核。
- 下一动作：等待用户确认 Q08；保持 MOCK，不调用真实模型，不启动 T007。
- Git：本轮启动时本机 T005 HEAD 为 `7880de2f74f3ed372b29f2b91c54526eb03bbd7d`；最终只读复核 `origin/master` 为 `8da3e69d29ff8db3ce6205a3bc2b2699423e925c`，T006 本地提交与推送回执见活动检查点。
- 证据：[T001 本地验证](docs/evidence/T001-2026-12-07.md)；[启动与复现](ENVIRONMENT_HANDOFF.md#t001-本地运行与验证)。
- MinIO 已安装并实测；开发服务已恢复回环监听。证据：[T002](docs/evidence/T002-2026-12-09.md)、[T003](docs/evidence/T003-2026-12-09.md)、[T004](docs/evidence/T004-2026-12-09.md)、[T006 调查](docs/evidence/T006-2026-12-09.md)。真实模型、实验和产品发布均未开始。
