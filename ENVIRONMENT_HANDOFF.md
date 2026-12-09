# 环境交接

## 2026-12-04 检查基线
以下是命令观察，不是未来保证；恢复时重新核实。

| 项目 | 观察 |
| --- | --- |
| 工作目录 | D:\vibe coding\yyy；落盘前含隐藏项 0 项 |
| 本地 Git | git status 报非 Git 仓库，未 init/clone |
| 远程目标 | https://github.com/nh511/yyy.git |
| 远端查询 | 本轮 ls-remote 退出 0、无 refs；未证明写权限/同步/完全空仓库 |
| Git | 2.56.0.windows.4 |
| Node/npm | 24.20.0 / 11.19.0，通过 npm.cmd |
| Python | 3.14.7，可选工具，非业务必需 |
| PowerShell | 5.1.22621.7649 |
| Java/Javac/Maven/MySQL/Docker | 未在 PATH 找到，不能断言未安装 |
| MinIO、浏览器、Playwright | 未验证安装和版本，未启动 |
| 业务代码/依赖 | 不存在，未安装/构建 |

## 只读复核
从项目目录执行，每条分别看结果及退出码。

```powershell
Get-ChildItem -Force
git status --short --branch
git rev-parse --show-toplevel
git log -1 --oneline
git remote -v
git --version
node --version
npm.cmd --version
Get-Command java,javac,mvn,mysql,docker,minio -ErrorAction SilentlyContinue
```

上表的无 `.git` 是 bootstrap 历史。恢复时重新检查现有仓库，不重复初始化，不用克隆覆盖当前目录。

```powershell
$env:GIT_TERMINAL_PROMPT='0'
$env:GCM_INTERACTIVE='Never'
git -c credential.interactive=never -c http.connectTimeout=10 -c http.timeout=20 ls-remote --symref https://github.com/nh511/yyy.git HEAD 'refs/heads/*'
```

历史检查曾超时，也曾成功但未返回引用。每次同步前重新查询，不把旧结果当成实时状态。不要把凭据写进 URL 或日志。

## GitHub 同步

正式远程为 `https://github.com/nh511/yyy.git`；已核实的本地分支为 `master`。推送前复核 `origin` 的读取和推送地址及目标分支。首推时检查仓库可见性是否符合预期；无法确认时停下，不擅自变更可见性。

- T001 已有独立基线提交。按 [T001 回填提示词](docs/contracts/T001-account-slice.md#t001-github-回填提示词) 审阅并只推送该提交，不碰暂存区或 T002 修改。
- 后续任务通过验收后，审阅暂存差异、运行 `git diff --cached --check`，创建独立提交。用显式目标分支的普通 push，只同步已审核的提交；禁止强推、推送全部分支/标签或覆盖未知历史。
- 用 `git ls-remote origin refs/heads/master`（或已确认的目标分支）核对远端提交。记录本地 SHA、远端 SHA、分支及结果。推送失败保留本地提交和工作区，记录阻挡；不把本地验收、同步和发布混为一谈。

## 安装与运行前
- T001 提 Q01—Q04：版本/安装、认证会话/安全/监听、用户名密码、API/表/迁移，批准后才安装编码。
- T002 批准 MinIO 版本/许可证/部署、数据目录、凭据、桶权限、授权下载与端口，不默认匿名桶或所有网卡监听。
- 不因 Docker 未找到自行换架构，不改全局 PATH/服务/执行策略；安装和持久服务注册先获许可。
- PowerShell 曾拦截 npm.ps1；npm.cmd 可用，优先使用，不运行 Set-ExecutionPolicy 规避。
- 浏览器/测试工具先核实，不将缺失工具的验证项写成通过。

## T001 本地运行与验证

2026-12-07 实测：Windows PowerShell 7.6.9、Microsoft OpenJDK 21.0.13.1、Maven Wrapper 3.3.4 / Maven 3.9.12、Spring Boot 3.5.16、MySQL Community 8.4.9、Node.js 24.20.0 / npm 11.19.0、Vue 3.5.47、Vite 8.4.1、Playwright 1.65.2。前端版本由 lockfile 锁定；浏览器使用本机安装的 Chrome 和 Edge。

JDK 和 MySQL 来自 Microsoft / Oracle 的 Windows x64 ZIP，分别解压为 `.local/tools/jdk-21.0.13.1+2/`、`.local/tools/mysql-8.4.9-winx64/`。无管理员权限，未注册 Windows 服务；不改全局 PATH、执行策略或防火墙。Maven Wrapper 从 Maven Central 取得 Maven。项目测试的目录和凭据只用于当前 Windows 用户，不应迁移给其他账号。

从项目根目录执行，每个服务可在独立 PowerShell 中运行：

```powershell
# 启动真实 MySQL；首次创建独立开发库与测试库，后续不重置数据
& .\scripts\mysql-local.ps1 Start

# 后端构建、单测、真实 MySQL 集成测试
& .\scripts\java-env.ps1
& .\scripts\db-env.ps1 -TestDb
Push-Location backend
.\mvnw.cmd -B -ntp verify
Pop-Location

# 后端开发启动；Flyway 执行并校验 V1/V2
& .\scripts\db-env.ps1
& "$env:JAVA_HOME\bin\java.exe" -jar backend/target/accounts-0.1.0.jar
```

另开 PowerShell，从项目根执行：

```powershell
Set-Location frontend
npm.cmd ci --no-audit --no-fund
npm.cmd run build
npm.cmd run dev
```

- 本地入口 `http://127.0.0.1:5173/login`，健康检查 `http://127.0.0.1:5173/api/health`。Vite、后端、MySQL 分别只监听 `127.0.0.1:5173`、`:8080`、`:3307`，禁用 MySQL X 端口。使用 `127.0.0.1`，不要改成域名或公网绑定。
- 浏览器验证：后端启动前改用 `& .\scripts\db-env.ps1 -TestDb`，保留端口 8080，在 `frontend` 运行 `npm.cmd run test:e2e`。测试完后停止该后端并用开发库重启。可用浏览器见[证据](docs/evidence/T001-2026-12-07.md)。
- 重启和敏感信息检查：构建后端和前端后，在项目根运行 `& .\scripts\verify-persistence.ps1`。临时测试后端使用回环 8081；脚本会关闭并重启项目 MySQL，运行前确保没有其他人在使用该实例。
- 停止前后端：前台终端按 Ctrl+C；如后台启动，只停止确认属于项目的进程。MySQL 以 `& .\scripts\mysql-local.ps1 Stop` 正常关闭，不依赖 Windows 服务。数据目录 `.local/mysql-instance/` 不应作为缓存清理；凭据用当前用户的 Windows DPAPI 加密保存在 `.local/mysql-credentials.clixml`，通过进程环境提供给应用，不上传、不记录值。启动不就绪先查 `.local/mysql-server.log` 和后端本机日志。
- 现场风险：Flyway 对 MySQL 8.4 报版本支持提示，本机 V1/V2 首次迁移、后续校验与重启皆已实测通过；升级依赖前须重跑。PowerShell 进程内的 JDK 临时目录设置使 Windows Selector 可用，未修改系统设置。

## 后续环境项
T002 本机 MinIO Server RELEASE.2025-09-07T16-13-09Z、mc RELEASE.2025-08-13T08-35-41Z，Windows x64 官方 GitHub release 资产已校验，在 `.local/tools/minio/`，数据 `.local/minio-instance/`。社区项目已归档，无安全维护；仅当前回环验收使用。用 PowerShell 7，从根目录运行 `scripts/minio-local.ps1 Start`、首次 `scripts/minio-local.ps1 Provision`、`scripts/t002-start-backend.ps1`；Vite 启动同 T001。凭据 DPAPI 文件 `.local/minio-credentials.clixml`，不进 Git。独立测试模式用 `scripts/t002-start-backend.ps1 -Test`（先停止开发后端），故障验收使用 `scripts/t002-storage-fault-check.ps1`；会停止/恢复项目 MinIO 和测试后端，仅在无人使用实例时运行。结束后 `scripts/t002-start-backend.ps1 -Stop -Test` 并恢复开发后端。T002 与 G1 已通过，最终命令与限制见证据。

模型模式/地址/凭据注入须明确；样例只有占位值，真实 Key 不进 Git/前端/日志。无 Key 显式模拟，真实启用前批准服务/政策/预算。

MySQL/MinIO 是持久数据，不可当缓存清理，禁止移动或删除未知数据目录。测试用独立实例/前缀。迁机不携带明文凭据/私人素材进文档。备份恢复落定后补手册；备份若改变删除语义先确认。
