# 契约导航

只有明确标为已确认的行为可以作为稳定约束。以下是需求级契约，不是已实现接口。

| 文档 | 所有权/状态 | 消费者 |
| --- | --- | --- |
| [acceptance.md](acceptance.md) | 已确认验收层，部分量化待测 | 全部任务/最终验收 |
| [generation-and-data.md](generation-and-data.md) | 已确认生成、隔离与生命周期红线；接口未定 | T002—T012 |
| [T001-account-slice.md](T001-account-slice.md) | 首切片验收；安全/API/表结构方案待批准 | T001、T002 |
| [T002-upload-storage.md](T002-upload-storage.md) | Q05 已确认；T002/G1 已通过 | T002、T003、T008 |
| [T003-mock-stage.md](T003-mock-stage.md) | T003 首版模拟生成基线 | T003、T004 |
| [T004-lifecycle.md](T004-lifecycle.md) | Q07 已确认；T004 本机验收通过 | T004、T010、T012 |
| [T005-quality.md](T005-quality.md) | **CONFIRMED**；Q09 已确认 | T005、T007、T010 |

后续按任务新增最小必要的认证 API/数据表、上传存储、剧本状态、任务幂等/删除、模型适配与实验协议，不在 bootstrap 虚构路由或表结构。

契约变更应标日期、确认状态、输入输出、所有权、不变量、错误、兼容和验证；消费者与测试同时更新。跨账号、保留、费用、公开接口变化先确认。
