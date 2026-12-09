# T003 显式模拟生成到舞台阅读

- 仅支持 `MOCK`，素材模板 `lantern-v1`。基于已验收上传的归属和格式/尺寸元数据，使用固定原创图文，不读原图内容、不推断主体、不调用模型。图片不替代示例立绘。
- `POST /api/generation`：`{uploadId,mode:"MOCK"}`，同图仅一个首版任务，首次 `202`，重复 `200`（同一任务，包括终态）。无效参数 `400`，不存在或非本人可用上传 `404`。
- `GET /api/generation`：本人任务数组，字段 `id,uploadId,mode,status,stage,completedStages,errorCode`；刷新从数据库恢复。沿用会话/CSRF、无缓存和同源。
- `GET /api/generation/{id}/story`：本人成功任务的 `mode,version,title,character,scenes`；未完成 `409`，其他账号或未知 `404`。场景包含 ID、标题、背景/立绘/可选事件图 ID 和有序旁白/对白。
- `GET /api/generation/{id}/assets/{key}`：仅本人已发布作品实际引用的本地示例图，缺失时舞台提示且仍能阅读。
- MySQL 按创建时间及任务 ID 排队；可空唯一执行槽保证同时最多一个任务 `RUNNING`。按 `ANALYSIS → FEATURE_CARD → PLAN → SCRIPT → QUALITY → VISUALS → READY` 事务记录 JSON 和推进；末阶段与发布同事务。状态 `QUEUED → RUNNING → SUCCEEDED | FAILED`；失败不公开半成品、不自动重试。
- 非正常中断可能留下执行槽并阻塞队列；不抢占，不实现重启恢复、取消、历史、删除或重生成。质量仅测模拟契约，不代表质量评价。不代表 G2 或真实模型通过。
