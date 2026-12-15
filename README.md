# 轮渡码头客运管理系统

单个 Vue 应用承载管理员（`/admin`）、售票员（`/seller`）与乘客（`/`）三端界面，由 Spring Boot 4.2.0 与 MySQL 8.4 后端统一托管。仓库使用独立的本地 MySQL `3307` 实例，不连接或修改系统 `3306`。完整文档见 [docs/README.md](docs/README.md)，接口契约见 [docs/api.md](docs/api.md)。

## v0.1.0 基线

- 发布提交：`main@cb0fd158b8c49bda344178d85457ef8f3a29f32d`。
- 附注标签：`v0.1.0`（tag object `36358c1695f25a3870416d44d7290657c481e1ea`）。
- 项目版本：`backend/pom.xml`、`frontend/package.json`、`frontend/package-lock.json` 均为 `0.1.0`。
- 阶段状态：阶段一至阶段三完成，Issue #52、#53、#54、#61 已关闭。

阶段三核心能力已进入基线：前后端统一的身份与手机号校验、按账号隔离并按关系分类的常用乘客（本人唯一且置顶）、双栏登录注册与密码强度提示、珠江口晨曦海港主题令牌和统一布局、订单倒计时与复制、售票检票连扫最近结果、管理端格式统一/KPI 饰条/宽表适配，以及 Edge `CHROME_PATH` 无头验收链路。

## 本地启动

前置环境：JDK 21、Node.js、MySQL 8.4；未在 `PATH` 中找到 MySQL 时设置 `FERRY_MYSQL_HOME` 指向安装根目录。首次部署需在本地环境中设置稳定随机值 `FERRY_REMEMBER_ME_KEY`，严禁把密钥写入仓库或输出到日志；仅一次性演示环境允许显式启用 `FERRY_DEMO_MODE=1`。

### 日常启动

完成首次准备与前端构建，并在当前进程设置有效的 `FERRY_REMEMBER_ME_KEY` 后，在仓库根目录执行：

```powershell
.\start.cmd
```

脚本启动仓库独立 MySQL `3307` 与后端 `8089`，不会连接或操作系统 `3306`；启动前需已有前端构建产物。仅一次性演示环境允许显式启用 `FERRY_DEMO_MODE=1`。

### 首次准备与演示数据

仓库数据目录位于 `temporary\mysql-local\data`。仅在数据目录尚未初始化时，用 MySQL 8.4 的 `mysqld --initialize-insecure` 初始化该目录；随后启动 `3307`，以 `utf8mb4` 客户端字符集导入根目录 `database.sql`，再执行 `demo-seed.cmd`。`database.sql` 含 `DROP DATABASE IF EXISTS ferry_system`，执行前必须确认目标端口为 `3307`。演示账号信息从 `database.sql` 与 `demo-seed.sql` 的本地演示数据读取，不复制到提交或日志。

### 停止服务

```powershell
pwsh -NoLogo -NoProfile -File .\stop.cmd
```

停服后应确认 `8089` 与 `3307` 均无监听。系统 `3306` 始终不在启停脚本的处理范围内。

## 开发与构建

- 日常前端修改：在 `frontend` 执行 `npm.cmd run dev`（开发端口 `5174`，代理到后端 `8089`）。
- 生产构建：在 `frontend` 执行 `npm.cmd run build`，产物输出到被 Git 忽略的 `backend/src/main/resources/static`；执行根目录 `start.cmd` 时会同步到 `backend/target/classes/static`。
- 手动后端编译：在 `backend` 执行 `.\mvnw.cmd -B -o compile` 与 `.\mvnw.cmd -B -o dependency:build-classpath -Dmdep.outputFile=target/cp.txt`，然后通过 `run.cmd` 启动；手动启动时需在当前进程将 `DB_PORT` 设为 `3307`。

## 验证与验收

本节是当前基线读数与标准验证命令的唯一正本；项目约束见本地 `AGENTS.md`。

### 标准命令

```powershell
Set-Location .\frontend
npm.cmd test -- --run
npm.cmd run build

Set-Location ..\backend
.\mvnw.cmd -B -o clean test
```

判据：前端单测与构建退出码均为 0，Vite 构建无警告；Maven 退出码为 0，日志包含 `Building ferry-backend 0.1.0`，并从 `backend/target/surefire-reports/TEST-*.xml` 重算所有套件的失败、错误、跳过均为 0。

### v0.1.0 验证基线

- 前端：Vitest 37 个文件、343 条用例通过；Vite 构建 0 警告，43 个 JS，raw `1,850,092 B`，gzip-6 `618,551 B`。
- 后端：Maven 45 个套件、311 条测试，0 失败、0 错误、0 跳过。
- 隔离回归：`verify` 目录 14 个回归入口全部通过；`prepare-defense.cmd` blob 前缀保持 `4fe12c254070`。
- 无头冒烟：1440×900 与 1366×768 双视口、22 次访问、84 条断言通过，console/page/HTTP 失败响应均为 0；停服后 8089 与 3307 均已释放。

### Edge 无头环境

浏览器验收使用本机 Microsoft Edge，不安装 Playwright 自带 Chromium。仅在当前进程设置 `CHROME_PATH`；部分 E2E 脚本保留的 `FERRY_CHROME` 仍可作为兼容别名，但本项目统一使用 `CHROME_PATH`：

```powershell
$edgeCandidates = @(
    'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
    'C:\Program Files\Microsoft\Edge\Application\msedge.exe'
)
$env:CHROME_PATH = $edgeCandidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $env:CHROME_PATH) { throw '未找到 Microsoft Edge' }
```

完成前端构建后，可用进程级 `FERRY_SKIP_COMPILE=1` 复用已有类与静态产物。启动隔离服务，按表内顺序运行脚本；无论成败都在 `finally` 中调用 `stop.cmd` 并确认端口释放：

```powershell
$env:FERRY_SKIP_COMPILE = '1'
.\start.cmd
try {
    & .\verify\verify-db.cmd
    & .\verify\verify-api-doc.cmd
    # 按下方清单继续执行 M0–M5 回归
}
finally {
    & .\stop.cmd
}
```

| 范围 | 接口/数据库回归 | 浏览器回归 |
|---|---|---|
| 数据库与契约 | `verify-db.cmd`、`verify-api-doc.cmd` | — |
| M0 | `verify-m0.cmd` | `verify-m0-browser.cmd` |
| M1B | `verify-m1b.cmd` | `verify-m1b-browser.cmd` |
| M2 | `verify-m2.cmd` | `verify-m2-browser.cmd` |
| M3 | `verify-m3.cmd` | `verify-m3-browser.cmd` |
| M4 | `verify-m4.cmd` | `verify-m4-browser.cmd` |
| M5 | `verify-m5.cmd` | `verify-m5-browser.cmd` |

修改 `docs/api.md` 时必须运行 `verify\verify-api-doc.cmd`。浏览器脚本会写入临时验收产物，可直接在 `temporary` 下重建；核心要求仍包括 0 横向/宽表裁切、0 console/page/HTTP 失败响应、截图前等待 `el-message` 与 `el-loading-mask` 消失。

### 其他检查

- 真实库集成测试默认跳过；在准备独立测试库并使用正确的本地凭据后，以进程级 `FERRY_IT_DB=1` 运行对应 `*IT` 测试。
- 演示库重建可使用 `seed\reset-demo-db.cmd`；并发脚本位于 `verify\concurrency_*.py` 与 `verify\fare_boundary_m3.py`。
- `prepare-defense.cmd` 的本地答辩准备流程见 [prepare-defense-README.md](prepare-defense-README.md)。

## 运行配置

| 变量 | 用途 | 说明 |
|---|---|---|
| `FERRY_REMEMBER_ME_KEY` | Remember Me 签名密钥 | 非演示环境必填；不得提交、打印或写入日志 |
| `FERRY_DEMO_MODE` | `1` 允许 `start.cmd` 使用内置演示密钥 | 仅限一次性本地演示 |
| `FERRY_MYSQL_HOME` | MySQL 8.4 安装根目录 | 未设置时按 `PATH` 与常见安装目录探测 |
| `FERRY_MYSQL_BIN` | MySQL 客户端完整路径 | 覆盖默认探测 |
| `DB_USERNAME` / `DB_PASSWORD` | 本地 MySQL 凭据 | 由本地环境提供，禁止输出明文 |
| `DB_PORT` | 手动后端连接的 MySQL 端口 | 一键脚本固定使用 `3307`；手动 `run.cmd` 需显式设为 `3307` |
| `MYSQL_DATA_DIR` | MySQL 数据目录覆盖 | 默认使用 `temporary\mysql-local\data`；启动前请确认该变量未指向其他数据目录 |
| `FERRY_SKIP_COMPILE` | `1` 时复用已有编译产物 | 仅用于已构建后的隔离验收 |
| `CHROME_PATH` | 本机 Edge 可执行文件路径 | 仅设进程级，用于无头验收 |
| `FERRY_BASE` | 验收访问地址 | 默认 `http://localhost:8089` |
| `FERRY_ARTIFACTS` | 验收日志与截图输出根目录 | 可由脚本指定到 `temporary` 下 |

## 相关文档

- [docs/README.md](docs/README.md)：接口、差异、ADR、术语与历史档案导航
- [docs/api.md](docs/api.md)：M0–M5 接口契约与响应示例
- [docs/deviations.md](docs/deviations.md)：27 条实现与需求口径差异
- [docs/reference/GLOSSARY.md](docs/reference/GLOSSARY.md)：业务术语与统计口径
- [docs/reference/数据库实践-需求.html](docs/reference/数据库实践-需求.html)：课程原始需求
- [docs/archive/PLAN.md](docs/archive/PLAN.md)：历史计划与稳定章节锚点
- [temporary/README.md](temporary/README.md)：本地目录结构与保留/清理边界
- [prepare-defense-README.md](prepare-defense-README.md)：本地答辩准备脚本说明
