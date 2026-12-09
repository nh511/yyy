# T002 授权图片上传与持久预览

状态：Q05 已确认，2026-12-09 T002 与 G1 本地验收通过。仅覆盖单张原图的上传、授权预览和存储一致性；不包含主体识别、模型调用、作品生成或完整作品删除。

## 运行与安全边界

- MinIO Server：`RELEASE.2025-09-07T16-13-09Z` Windows x64 原生二进制；本机 `127.0.0.1:9000` API、`127.0.0.1:9001` Console，不注册 Windows 服务、不修改全局 PATH。
- 持久对象数据在 `.local/minio-instance/`，MinIO root 与应用凭据在当前用户 DPAPI 保护的 `.local/minio-credentials.clixml`；均不进入 Git、前端、日志或证据。
- 开发桶 `yyy-uploads`、测试桶 `yyy-uploads-test` 必须私有；使用独立应用账号，不提供匿名 `GET`、`LIST`，浏览器不直接访问 MinIO。
- 后端通过 T001 的 `AccountIdentity.id` 取得归属；客户端不能提交 owner。所有读取查询同时检查 `owner_user_id`。
- 对象 key 由服务端随机 UUID 生成，不能由文件名或路径拼接。

## 输入限制与识别

- 允许 JPEG、PNG、WebP；最大实际文件大小 `10 * 1024 * 1024 = 10,485,760` 字节，含边界；空文件拒绝。
- 不信任扩展名、客户端 MIME 或 `Content-Length`。后端读取实际字节，识别文件签名并使用真实解码器完整解码。
- 客户端声明 MIME 若存在且不是实际识别格式对应的 MIME，则拒绝；缺失或 `application/octet-stream` 可由内容识别，但不能绕过解码。
- 宽度、高度均不得超过 `10,000`，总像素不得超过 `25,000,000`；零尺寸、异常头和解码异常均拒绝。
- 原始字节不压缩、不改写、不发送给模型；MySQL 只保存元数据和 SHA-256，不保存原图正文。

## 接口

- `POST /api/uploads`：登录用户携带 T001 CSRF 头，以 `multipart/form-data` 字段 `file` 上传；成功返回 `201` 和 `{upload:{id,filename,format,sizeBytes,width,height}}`。只允许一个文件。
- `GET /api/uploads`：只返回当前用户自己的 `READY` 记录，按创建时间倒序。
- `GET /api/uploads/{id}/content`：后端先检查当前用户归属与 `READY`，再从 MinIO 流式返回；未知、他人或匿名均不泄露对象存在性，返回 `404` 或 T001 的认证错误。
- 失败返回稳定 JSON `{code,message}`；输入错误为 `400 INVALID_IMAGE`，MinIO/一致性故障为 `503 STORAGE_UNAVAILABLE`，不返回堆栈或凭据。

## 持久化与失败补偿

1. 上传先落到 `.local/upload-tmp/`，完成字节、格式、解码和像素检查。
2. MySQL 写入 `PENDING` 元数据。
3. 写入私有 MinIO 对象。
4. 成功后将记录更新为 `READY`；只有 `READY` 对用户可见。
5. 对象写入后 MySQL 更新失败，仅在确认记录尚未 READY 后标为 CLEANUP_REQUIRED 并补偿删除对象；提交结果未知时不得误删 READY 原图。删除失败保留未完成记录并记录不含内容的错误摘要。
6. 应用启动时清理 `PENDING` 与 `CLEANUP_REQUIRED` 对应对象；清理失败保持可见状态并在下一次启动重试。
7. 临时文件在成功、拒绝和异常路径都删除；清理不能触及非本任务数据。

## 验收

真实 MySQL、真实 MinIO、Chrome 与 Edge 必须验证：三种格式、大小边界、空/伪装/损坏/危险像素拒绝；匿名和账号 B 不能读取账号 A；私有桶无匿名读；存储故障可见；部分写入可清理；刷新、后端重启、MinIO 重启后仍可预览；并回归 T001 认证流程。MinIO 不可用时 T002 只能标 `REVIEW` 或 `BLOCKED`，不能以 mock 代替真实通过。

## 任务完成与 GitHub 同步

T002 全部验收通过后，按以下顺序结束任务：

1. 更新本契约、`TASK_STATUS.md`、`PROJECT_STATE.md`、T002 证据和检查点，明确剩余限制。
2. 只读核对 `origin` 和目标分支；发现未知远端历史、分支冲突或权限问题先停止，不强推。
3. 只暂存 T002 源码、测试、脚本及必要的契约/证据/状态文件；排除 `.local/`、DPAPI 凭据、数据库、用户图片、依赖、构建产物和日志。
4. 审阅 `git diff --cached`，执行 `git diff --cached --check`，建立独立提交：`feat(t002): add authorized image upload and persistence`。
5. 使用普通 `git push origin <已验收的完整提交号>:refs/heads/master`（`master` 须先核实），再用 `git ls-remote origin refs/heads/master` 核对远端提交。
6. 记录本地提交号、远端提交号、分支、工作区状态和推送退出码。推送成功不等于用户验收或最终发布。

T002 仍为 `REVIEW` 或 `BLOCKED` 时，不提交或推送 T002，不启动 T003；另行批准的 `WIP` 仅限本地，不标 `DONE`。本次验收已通过后建立独立 T002 提交并普通推送；推送不等于最终产品验收或发布。

## T002 启动续作提示词

```text
使用 $project-harness，进入单任务模式。
项目目录：D:\vibe coding\yyy
GitHub 正式远程仓库：https://github.com/nh511/yyy.git
仅继续 T002「授权图片上传与持久预览」，当前状态 REVIEW。

1. 复核 Git 状态、HEAD、origin、远端引用、T001 基线和 T002 未提交修改。阅读 AGENTS.md、PROJECT_STATE.md、TASK_STATUS.md 的 T002、T002 契约、活动检查点及证据。保留用户修改和原失败计数。
2. 先补齐 T001 的 GitHub 同步。按 docs/contracts/T001-account-slice.md 的「T001 GitHub 回填提示词」核对并审阅已有提交。若远端无引用、可见性符合预期且目标核实为 master，只推 T001：
   git push origin 4be08c1e254f27ba6cffcd8911efb135878c5cfe:refs/heads/master
   不暂存 T002、不重做 T001、不新建 T001 提交。用 git ls-remote origin refs/heads/master 核对；若远端已确认包含该基线，跳过补推。远端历史不明或推送失败时保留全部本地修改，报告阻挡，不强推、不自动合并或重置。
3. 续作 T002，不重做已通过的功能：补齐对象写入成功但数据库提交失败的补偿及对象不存在性证据、图片解码单测和严格输入校验、存储故障的界面提示及最终故障脚本、真实 MySQL/MinIO 和 Chrome/Edge 集成及 G1 回归。不要复试已达到修复上限的失败路径；不能用 mock 替代真实依赖验收。
4. T002 与 G1 全部通过后标 DONE，更新契约、证据、状态和检查点。只暂存 T002 及必要项目文档；排除 .local、凭据、数据库、用户图片、依赖、构建产物、日志和截图。核对暂存清单及 git diff --cached，运行 git diff --cached --check，再建立独立 T002 提交。已存在对应提交时不重复创建。
5. 再次核对 origin、仓库可见性和目标分支，确认普通推送不会上传其他未经审核的提交；推送 T002 的确切提交到已核实的目标分支，随后用 git ls-remote 核对远端 SHA。失败时保留本地提交，分别记录本地验收和远端同步结果，不强推。
6. 若 T002 仍有验收缺项，标 REVIEW 或 BLOCKED，不提交或推送 T002。恢复开发服务，报告本地入口、验收结果、两项任务的本地/远端提交号及工作区状态。

不启动 T003，不部署、不创建 Release、不调用模型服务。结束时给出下一轮续作提示词。
```
