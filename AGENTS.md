# 项目协作规则

## 恢复顺序
1. 复核目录、`git status --short --branch`、提交及用户修改；尚未初始化 Git 时如实记录，不自动初始化或克隆。
2. 阅读 [PROJECT_STATE.md](PROJECT_STATE.md) 和活动检查点。
3. 阅读 [TASK_STATUS.md](TASK_STATUS.md) 选定任务、[DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) 对应验收和直接相关契约。
4. 按需定位源文件，不一次性读取整个仓库或历史日志。

## 授权与边界
- 当前只授权 bootstrap 文档创建，不自动开始实现任务，不安装工具。
- 不提交、不推送、不发布。远程目标 `https://github.com/nh511/yyy.git` 不代表本地已经关联。
- 不覆盖用户文件，不回退无关修改，不修改全局配置或执行策略。
- 未批准时不建立付费调用、不发送素材、不索取或写入真实密钥。
- 产品行为、持久化、安全、公共接口和架构选择未定时先确认，不以“实现细节”为由自行固定。
- 不启动子代理，除非用户另行明确授权。

## 固定要求
- Vue 3、Spring Boot、MySQL、本机 MinIO；Windows Chrome/Edge 桌面验收，不面向公网或局域网手机使用。
- 多账号注册登录和隔离，密码只存安全哈希；无邮箱验证、找回密码、管理员后台。
- DeepSeek 负责剧本与质量检查，图片服务未选定，不假定一家服务覆盖全部能力。
- 无凭据使用显式模拟模式，模拟通过不等于真实 AI 通过，不允许静默伪装成功。
- 完整范围见 [需求](PROJECT_BRIEF.md)，数据/任务红线见 [契约](docs/contracts/generation-and-data.md)。

## 执行与验证
- 每次一个有验收和停止点的垂直切片，包含必要直接集成和测试，不自动执行下一任务。
- 开始时 IN_PROGRESS，全部验收有证据才 DONE，否则 REVIEW/BLOCKED 并写明缺项。
- 接口变更同步消费者和测试；不降低断言掩盖失败。
- 先静态/单元，再真实依赖集成、浏览器及阶段门禁；具体命令在工具落定后记录，不宣称尚不存在的命令可用。
- 同一失败最多三次修复，跨会话累计；记录首错、根因、修复和命令退出码。外部阻挡单列。
- 区分设计、实现、本地验证、提交、推送、干净环境验证和用户验收。
- 实现 Web 后启动必要开发服务并给地址；监听范围须先确认。文档阶段不开服务。
- 更新状态、证据和检查点后停在任务边界。

## 文档所有权
- PROJECT_BRIEF 管目标；DEVELOPMENT_PLAN 管任务验收/门禁；TASK_STATUS 是唯一任务状态表。
- PROJECT_STATE 是短状态卡；DECISIONS 管决策；docs/contracts 管持久行为；docs/sessions 管交接；docs/evidence 管验证；ENVIRONMENT_HANDOFF 管环境。
- 文档中文，日期按 Asia/Shanghai；可变事实注明日期且需复核。
- Git、日志、证据不留密钥、密码、私人原图或未经授权素材。
