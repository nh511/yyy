# T001 注册、登录和受保护页面

Q01—Q04 已确认；验收结果以任务表和证据为准。2026-12-09 更新：已有 T001 基线的远端回填按 Q11 执行。

## 一个可观察结果
用户在浏览器注册账号，登录进入显示当前身份的受保护页面；退出后页面及后端均拒绝未认证访问。第二账号有独立身份，不能通过请求参数冒充第一账号。用户信息真实保存在 MySQL，重启后仍存在。

## 前置决策门
1. 复核当前文件/Git/环境，不覆盖 bootstrap 文档；未初始化 Git 不自动 init/clone。
2. 提出 Q01—Q04 的短方案供用户确认：工具版本/安装，认证会话与 CSRF/CORS/监听，用户名密码/错误/限速，最小路由/请求响应/表和迁移。
3. 确认后把认证和账号契约落盘，给明确版本、命令、端口/绑定与依赖配置；需要安装时先获许可，不改全局策略。
4. 任何前置无法完成，写明精确阻挡与恢复步骤；不改用 mock/H2 并宣称真实 MySQL 验收通过。

## 输入、交付、范围
- 输入：PROJECT_BRIEF、D01/D02/D06/D12、Q01—Q04、真实 MySQL 测试实例。
- 输出：Vue 注册/登录/受保护页面与退出；Spring Boot 认证/授权和校验；MySQL 迁移；安全配置；自动化与浏览器证据；版本化启动/验证说明。
- 实际路径：`frontend/`、`backend/`、`scripts/`。连接配置通过运行时环境变量注入，不放真实凭据。
- 不做：上传、作品、生成、MinIO 集成、模型请求、管理员/找回/邮箱、公网部署；T001 的版本控制回填由独立 Git 收尾步骤完成，不把 T002 修改混入 T001。
- 上游：用户批准的需求/安全方案；下游：T002 通过统一已认证身份和归属检查使用，不接受客户端任意指定 owner。

## 实现契约

- 固定回环 `127.0.0.1`：Vite `5173`、Spring Boot `8080`、项目 MySQL `3307`。浏览器统一使用 `127.0.0.1:5173`，通过 `/api` 同源代理；服务不返回跨域许可，也拒绝非预期 Origin 的写入。
- Vue 路由 `/register`、`/login`、`/app`。页面刷新以 `GET /api/me` 判定身份；未登录不显示保护内容，跳到登录。
- 用户名先去首尾空白，限制 ASCII `[A-Za-z0-9_]{3,32}`，后统一小写，数据库唯一。密码原样保留、12—128 Unicode 码点；UTF-8 使用域分隔 SHA-256 加 Base64 预处理后交给 BCrypt 12，避免 BCrypt 72 字节截断。账号密码只存最终 BCrypt 哈希。
- `POST /api/auth/register` 返回 201，不自动登录；`POST /api/auth/login` 返回 200 并轮换会话；两者接受 JSON `{username,password}`。`GET /api/me` 返回 200；三者成功 body 仅 `{user:{id,username}}`。`id` 来自服务端已认证 principal，不读请求的用户标识；后续归属沿用该身份。
- `GET /api/auth/csrf` 以 `XSRF-TOKEN` Cookie 提供令牌（204）；注册、登录、退出携带同值 `X-XSRF-TOKEN`。登录和退出清掉之前的 CSRF Cookie，下次写入重新取得。`POST /api/auth/logout` 合法 CSRF 下返回 204，幂等；`GET /api/health` 返回 `{status:"UP"}`，不暴露内部诊断。
- 会话 Cookie `YYY_SESSION` 为 HttpOnly、SameSite=Lax、Path=/、无 Domain、Max-Age 或 Expires；本地 HTTP 不设置 Secure，不保证浏览器会话恢复功能会丢弃 Cookie。服务端 JDBC 数据始终强制执行空闲 30 分钟、登录起 8 小时和退出失效。
- 错误统一 JSON `{code,message}`：400 `INVALID_INPUT`，409 `USERNAME_TAKEN`，401 `INVALID_CREDENTIALS` 或 `UNAUTHENTICATED`，403 `FORBIDDEN`，429 `RATE_LIMITED`。同规范化用户名和服务端所见连接来源的固定 15 分钟窗口，前 5 次失败返回 401，后续返回 429；成功清除计数，进程重启不保留计数。
- Flyway 管理 `users(id,username,password_hash,created_at,updated_at)` 及 `SPRING_SESSION` / `SPRING_SESSION_ATTRIBUTES`；迁移失败不启动。不用 H2 或模拟替代。开发库 `yyy_dev`，自动测试库 `yyy_t001_test`。

## 独立验收
| ID | 必须证明 |
| --- | --- |
| A1 | 真实 MySQL 迁移可重复按批准方式执行，注册数据重启后保留；密码非明文且验证正确 |
| A2 | 有效注册/登录成功，重复用户名、无效输入、错误密码按批准规则拒绝；不泄露哈希/密钥 |
| A3 | 未登录无法获取受保护页面的数据；受保护 API 也拒绝，不只前端跳转 |
| A4 | 两账号切换身份正确，客户端伪造身份无效；无跨账号会话污染 |
| A5 | 刷新、过期、退出遵守批准会话契约；旧会话退出后不可继续使用 |
| A6 | 相应认证机制的 CSRF/CORS/凭据持久化与监听限制实际测试；敏感信息不入 URL/日志/前端包 |
| A7 | Chrome/Edge 桌面完成正反流程；登记视口并检查窄屏核心表单无溢出遮挡 |
| A8 | 有可复制的启动、迁移、测试、构建命令和结果；无模型网络调用；下游身份契约可被集成测试消费 |

## 验证梯度与证据
- 单元：批准的输入规则、密码验证与错误处理。
- 集成：真实 MySQL，注册/重复/登录/退出/会话/授权测试，数据库重启持久性；测试数据明确隔离。
- 浏览器：两账号、两桌面浏览器，正反例截图/结果，不保存密码或私人信息。可用 Playwright，但工具安装/浏览器可用性须先核实。
- 构建与运行：[实测命令](../../ENVIRONMENT_HANDOFF.md#t001-本地运行与验证)。[A1—A8 验证结果](../evidence/T001-2026-12-07.md)。
- 证据建议 `docs/evidence/T001-<日期>.md`，含源码基线（无 Git 则注明）、工具版本、命令/目录/退出码、用例数量、首错、修复计数、剩余项。
- 更新 TASK_STATUS/PROJECT_STATE，交接 `docs/sessions/<日期>-T001.md`。同一失败修复最多三次，跨会话累计。

## 停止边界
A1—A8 全有证据后标 DONE，给实际本地 URL 和下一任务建议，停止。未满足标 REVIEW 或明确外部阻挡时 BLOCKED；不得开始 T002。T001 远程回填时，先确认远端无未知历史，再审阅 T001 基线并普通推送，核对远端 ref；推送不等于用户验收或最终发布。即使只完成环境安装/脚手架，也不能标 DONE。

## T001 GitHub 回填提示词
```text
使用 $project-harness，仅收尾 T001 的 GitHub 同步。
项目目录：D:\vibe coding\yyy
GitHub 正式远程：https://github.com/nh511/yyy.git
T001 已通过 A1—A8，现有基线：4be08c1e254f27ba6cffcd8911efb135878c5cfe。

1. 复核本地 Git、T001 证据、AGENTS.md 和 Q11；核对 origin 的读取和推送地址、仓库可见性及远端引用。确认基线内容和完整历史不含真实凭据、本机数据、用户图片或构建产物。
2. 如果核实远端无引用且目标仍为 master，使用普通推送，只推该基线：
   git push origin 4be08c1e254f27ba6cffcd8911efb135878c5cfe:refs/heads/master
   不暂存、提交或转移任何当前修改，不重新提交 T001。若核实目标分支已包含 T001，不重复推送；其他分支、未知历史、可见性不明确、认证或网络问题则停下报告，不强推、不重写历史。
3. 用 git ls-remote origin refs/heads/master 核对远端目标，记录本地和远端 SHA、分支、结果及工作区状态。T001 保持 DONE，区分本地验收和远端同步。

不改业务代码，不接管 T002，不发布产品或修改仓库设置。
```
