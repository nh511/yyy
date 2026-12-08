# Bootstrap 检查证据

日期：2026-12-04，Asia/Shanghai。工作目录 D:\vibe coding\yyy，无源码提交。范围仅环境只读检查、定制文档和静态一致性。

## 环境与仓库
| 命令/检查 | 结果 |
| --- | --- |
| Get-ChildItem -Force（写入前） | 含隐藏项 0 项 |
| 检查 D:\AGENTS.md、D:\vibe coding\AGENTS.md、当前 AGENTS | 写入前均无 |
| git status --short --branch | fatal: not a git repository；随后同批 skill 读取成功，整批退出码不能作为 git 子命令成功证据 |
| git --version | 2.56.0.windows.4 |
| node --version | v24.20.0 |
| npm.cmd --version | 11.19.0 |
| python --version | 3.14.7 |
| PowerShell 版本 | 5.1.22621.7649 |
| Get-Command java/javac/mvn/mysql/docker | 未在 PATH 找到，不断言未安装 |
| git -c credential.interactive=never -c http.connectTimeout=10 -c http.timeout=20 ls-remote --symref https://github.com/nh511/yyy.git HEAD refs/heads/* | 本轮退出 0，无 refs；不证明写权限、同步或完全空仓库 |

工具版本批次整体退出 0。前轮远端超时，本轮重新查询成功。MinIO/浏览器未测，不标可用。

## 编辑记录
- 通过 apply_patch 创建，不覆盖用户文件，不运行脚手架生成器。
- 第一次管道调用 UTF-8 参数错误，退出 1、无写入；改直接参数成功。
- 后续一次较大补丁末行解析错误，退出 1、无写入；拆批后成功。
- 未初始化 Git，不能有效执行 git diff --check；本轮以文档内容/链接/范围检查作静态门禁，不冒充 Git 验证。

## 静态门禁
已执行 PowerShell 只读内联校验，工作目录为项目根，退出码 0，无静态校验失败或修复。结果：
- 7 个指定根文档、3 个指定 docs 目录均存在。
- 总计 15 个文件，全部 Markdown，无源码、可执行脚手架或 .git。
- 严格 UTF-8 解码、无替换字符和行尾空白通过。
- 30 处相对链接/计划锚点均能定位。
- T001—T012 共 12 个任务均 TODO，计划存在同编号章节；状态卡计数与任务表一致。
- 人工核对：每任务有目标/非目标、输入依赖、交付范围、验证环境、消费者与停止点；高影响未决项有负责人和最晚确认点；T001 有独立 A1—A8，不把工具安装当完成。

可重新执行的文件清单与计数检查：

```powershell
Get-ChildItem -Recurse -Force -File | Select-Object FullName
(Get-ChildItem -Recurse -Force -File).Count
(Select-String -Path TASK_STATUS.md -Pattern '^\| T\d{3} \|.*\| TODO \|').Count
Test-Path -LiteralPath .git
```

本轮进一步的内联检查使用严格 UTF8Encoding 解码全部文件，逐一解析 Markdown 相对链接并 Test-Path，核对 #t001 等锚点与计划二级标题，再核对任务编号连续性。该校验只验证文档结构，不证明任何产品功能。

## 未验证
工具服务实际运行、任何业务构建/测试、浏览器、真实模型、质量/性能/费用、人工实验、干净 checkout 和目标机完整验收均未执行。没有安装、启动服务、调用模型、提交、推送、发布。
