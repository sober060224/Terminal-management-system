# 轮渡码头客运管理系统

单个 Vue 应用承载管理员（`/admin`）、售票员（`/seller`）与乘客（`/`）三端界面，由 Spring Boot 4.2.0 与 MySQL 8 后端统一托管。Windows 一键脚本固定使用仓库内独立的 MySQL `3307` 实例，不改动系统 `3306` 数据库；完整接口与口径说明见 [文档导航](docs/README.md) 与 [接口契约](docs/api.md)。

## 快速开始

1. 提前准备好 **JDK 21** 与 **MySQL 8**（将 MySQL 的 `bin` 目录加入 `PATH`，或通过 `FERRY_MYSQL_HOME` 指定安装根目录）。
2. 在终端设置 Remember Me 签名密钥 `FERRY_REMEMBER_ME_KEY`（任意稳定随机值；未设置时 `start.cmd` 与后端均会拒绝启动）。仅临时演示机可设 `FERRY_DEMO_MODE=1` 复用内置开发密钥。
3. **首次运行**需先初始化仓库内自建 MySQL 数据目录（只做一次），随后双击或在终端执行 `start.cmd` 启动 MySQL（`3307`）与后端（`8089`）。
4. 待 `3307` 端口就绪后导入 `database.sql`（必须带 `--default-character-set=utf8mb4`，避免 Windows 客户端默认 GBK 写坏中文枚举；`root` 空密码时去掉 `-p`）。
5. 按需执行 `demo-seed.cmd` 填充幂等演示数据（相对当天生成 17 天常规班次、8 天整点靶子网格与预置订单，可重复执行）。
6. 首次因尚未建库导致后端退出时，再运行一次 `start.cmd`；浏览器访问 `http://localhost:8089` 即可使用，停止服务执行 `stop.cmd`。

```powershell
# 第 2 步：设置签名密钥（一次性写入用户环境变量）
setx FERRY_REMEMBER_ME_KEY "<稳定随机值>"

# 第 3 步：首次初始化自建 MySQL 数据目录
& "<mysqld 完整路径>" --initialize-insecure --datadir="<仓库路径>\temporary\mysql-local\data" --console
```

```cmd
REM 第 4–5 步：建库并可选填充演示数据
mysql -u root -p -P 3307 --default-character-set=utf8mb4 < database.sql
demo-seed.cmd
```

> **注意**：`database.sql` 第 5 行包含无条件 `DROP DATABASE IF EXISTS ferry_system;`，导入会清空并重建同名库，请确认端口为 `3307`。若 `3306` 上另有系统 MySQL，`start.cmd` 仅告警且绝不连接。答辩前一键环境准备见 [prepare-defense-README.md](prepare-defense-README.md)。

> **存量库结构升级提示**：PR #71（航线票价标准）与 PR #73（船舶定位港）在 `database.sql` 中新增了 `route_fare` 表与 `ship.home_port` 列，但 `database.sql` 是清库重建脚本。若已有本地库拉取新代码后 `start.cmd` 报 `Schema validation: missing table [route_fare]`，运行 `seed\migrate-db.cmd` 即可原地升级（补建表、补列并回填，不清数据，可重复执行）。

> **存量库索引提示**：PR #56 已从 `database.sql` 移除被 `user.username UNIQUE` 覆盖的冗余二级索引 `idx_username`；若本地库建于该变更之前且暂未重导 `database.sql` 或运行 `seed\reset-demo-db.cmd`，可手动执行一次 `ALTER TABLE user DROP INDEX idx_username;` 对齐。

默认演示账号：管理员 `admin` / `admin123` · 售票员 `seller1` / `seller123` · 预置乘客账号密码 `123456`（见 `database.sql` 与 `demo-seed.sql`）。

## 已实现的功能

- 账号与三端权限分流：统一登录入口按角色跳转 `/admin`、`/seller`、`/`，内置 Session + CSRF 鉴权、可选 Remember Me、个人中心改密，以及管理员禁用账号后会话即时失效
- 航线、船舶与班次管理：完整 CRUD 与逻辑删除守卫、同船时段重叠校验、批量生成班次、自动生成座位、取消班次自动全额退票，以及定时推进班次状态
- 选座购票与并发控制：基于班次悲观锁与固定锁顺序（`schedule → orders → ticket → seat`）的 15 分钟锁座下单、同班次身份证判重、模拟支付与售票员代买代退
- 退票与改签：按单票所属班次距发船时间实时计算三档手续费，支持一单多票部分退票，以及同航线多退少补改签与 `changed_from_ticket_id` 链表留痕
- 检票核验：支持按票号单票核验或按订单号整单放行、五类失败原因落库、数据库触发器防重复检票，以及检票记录查询与乘客船票页
- 统计报表与导出：管理端营收、客流、上座率（低于 `50%` 标红）与售票员业绩图表，以及零依赖 UTF-8 with BOM CSV 导出（含公式注入防护）
- 数据库约束与隔离运行：单脚本交付 8 表 / 3 视图 / 2 触发器 / 1 存储过程 / 500 座位；本地数据库与验收产物统一落在 `temporary/`，不污染仓库外目录

## 仓库结构

- `backend/`：Spring Boot 4.2.0 后端服务（包名 `com.gdou.ferry`，默认端口 `8089`）
- `frontend/`：Vue 3 前端应用（开发端口 `5174`，构建产物输出至 `backend/src/main/resources/static/`）
- `database.sql`：完整建库脚本与基础演示数据（含表、视图、触发器与存储过程）
- `start.cmd` / `stop.cmd` / `stop.ps1`：Windows 一键启停后端（`8089`）与自建 MySQL（`3307`），不碰系统 `3306`
- `mysql-bin.ps1`：Windows 下定位 `mysqld.exe` / `mysql.exe` 的辅助脚本
- `demo-seed.cmd` / `demo-seed.sql`：幂等演示数据脚本（使用 `INSERT IGNORE`，过期后可重跑续期）
- `prepare-defense.cmd` / [prepare-defense-README.md](prepare-defense-README.md)：答辩前一键准备脚本与使用说明
- `seed/`：演示库重置脚本与数据库对象自检 SQL
- `verify/`：数据库、接口契约、M0–M5 端到端与并发验收脚本
- `docs/`：文档导航、接口契约、口径差异、ADR、参考资料与归档计划（见 [docs/README.md](docs/README.md)）
- `temporary/`：本地自建 MySQL 数据目录与验收日志/截图，不进版本库（见 [temporary/README.md](temporary/README.md)）

## 开发与构建

手动开发需要 **JDK 21** 与 **Node.js**（前端依赖以 `package-lock.json` 为准）。

手动编译并启动后端（`run.cmd` 直接以 `java` 启动，手动执行时 `DB_PORT` 默认 `3306`，连接自建库需显式设为 `3307`；`~/.m2` 已预热可加 `-o`）：

```powershell
$env:FERRY_REMEMBER_ME_KEY = '<稳定随机值>'
$env:DB_PORT = '3307'
Set-Location backend
.\mvnw.cmd -B compile
.\mvnw.cmd -B dependency:build-classpath -Dmdep.outputFile=target/cp.txt
.\run.cmd
```

启动前端开发服务器（端口 `5174`，Vite 将 `/api` 代理至 `http://localhost:8089`）：

```bash
cd frontend
npm ci
npm run dev
```

构建生产前端资源（输出至 `backend/src/main/resources/static/`，由后端直接托管）：

```bash
cd frontend
npm run build
```

> **顺序**：构建产物要进 `target\classes\static` 才会被 `run.cmd` 托管（`-cp target/classes`）。`start.cmd` 每次启动都会镜像一次，按上文手动编译时则在 `npm run build` **之后**再执行一次 `.\mvnw.cmd -B compile`，否则 8089 上仍是上一次的旧页面。

## 测试与验收

离线单元测试（无需启动 MySQL 或后端）：

```bash
cd frontend && npm run test
cd backend && mvnw.cmd -B test
```

真实库集成测试（默认跳过，需设置 `FERRY_IT_DB=1`、与后端一致的 `DB_PORT` / `DB_PASSWORD` 及 `FERRY_REMEMBER_ME_KEY`）：

```cmd
set FERRY_IT_DB=1
cd backend && mvnw.cmd -B test -Dtest=ConcurrentCheckInIT,ConcurrentRefundIT,SeatOwnershipIT
```

<details>
<summary>展开全部端到端与并发验收脚本（M0–M5）</summary>

需后端已在 `8089` 运行、`database.sql` 已导入且 `python`（3.8+）在 `PATH` 上。浏览器脚本访问后端托管的构建产物，执行前请先 `cd frontend && npm run build`；未设置 `FERRY_CHROME` 时使用 Playwright 自带 Chromium（首次执行 `cd frontend && npx playwright install chromium`）。

```cmd
verify\verify-db.cmd                          & REM 建库并校验 8表/3视图/2触发器/1存储过程/500座位
seed\reset-demo-db.cmd                        & REM 重置演示库至 database.sql + 演示数据基线
verify\verify-api-doc.cmd                     & REM 核对 docs/api.md 响应示例与实测响应
verify\verify-m0.cmd                          & REM M0 接口：CSRF / 注册 / 登录 / 鉴权 / 登出
verify\verify-m0-browser.cmd                  & REM M0 浏览器：三角色落点与登出切换
verify\verify-m1b.cmd                         & REM M1b 接口：用户管理、个人中心、改密与会话失效
verify\verify-m1b-browser.cmd                 & REM M1b 浏览器：用户管理与三端个人中心
verify\verify-m2.cmd                          & REM M2 接口：航线/船舶/班次 CRUD、冲突校验与取消退票
verify\verify-m2-browser.cmd                  & REM M2 浏览器：管理端基础数据三页交互
verify\verify-m3.cmd                          & REM M3 接口：退改签规则、部分退票、并发与视图收入
verify\verify-m3-browser.cmd                  & REM M3 浏览器：真实下单 fixture 退票与改签
verify\verify-m4.cmd                          & REM M4 接口：单票/整单检票、失败落库与并发防重
verify\verify-m4-browser.cmd                  & REM M4 浏览器：售票端检票与乘客端船票页
verify\verify-m5.cmd                          & REM M5 接口：统计报表 SQL 对账与 CSV 导出
verify\verify-m5-browser.cmd                  & REM M5 浏览器：管理端报表图表、上座率标红与导出
python verify\concurrency_m3.py               & REM 并发演示：50 线程抢同一座位（1 成功 / 49 个 409）
python verify\concurrency_cross_schedule_m3.py & REM 跨班次并发：同单两票改签后并发退票总额核对
```

</details>

## 运行配置

`start.cmd` 默认监听后端 `8089` 与自建 MySQL `3307`，并将数据库端口写入 `temporary\ferry-db.port` 供种子与验收脚本复用。常用环境变量如下：

| 变量 | 用途 | 默认值 / 说明 |
|---|---|---|
| `FERRY_REMEMBER_ME_KEY` | Remember Me 签名密钥 | 必填；未设时拒绝启动 |
| `FERRY_DEMO_MODE` | 设为 `1` 允许 `start.cmd` 复用内置开发密钥 | 未设（仅限临时演示机） |
| `FERRY_MYSQL_HOME` | MySQL 安装根目录（查找 `bin\mysqld.exe`） | `start.cmd` 查该变量 → `PATH` → 常见目录 → `mysql-bin.ps1`；`mysql-bin.ps1` 查该变量 → `PATH` → Windows 服务 → 常见目录 |
| `FERRY_MYSQL_BIN` | `mysql` 客户端完整路径 | `PATH` 中的 `mysql` |
| `FERRY_SKIP_COMPILE` | 设为 `1` 时 `start.cmd` 跳过重编译 | 未设 |
| `DB_PORT` | MySQL 端口 | `start.cmd` 固定 `3307`；脚本按环境变量 → `ferry-db.port` → `3307`；手动 `run.cmd` 默认 `3306` |
| `DB_USERNAME` | MySQL 用户名 | `root` |
| `DB_PASSWORD` | MySQL 密码 | 空（脚本通过 `MYSQL_PWD` 传递） |
| `FERRY_IT_DB` | 设为 `1` 启用 3 个真实库集成测试 | 未设（跳过） |
| `FERRY_CHROME` | 浏览器可执行文件完整路径 | 未设时回退 `CHROME_PATH`，否则使用 Playwright 自带 Chromium |
| `FERRY_BASE` | 验收脚本访问的后端地址 | `http://localhost:8089` |
| `MYSQL_DATA_DIR` | 自建 MySQL `3307` 数据目录（`start.cmd`、`stop.ps1`） | `<仓库路径>\temporary\mysql-local\data` |
| `FERRY_ALLOW_3306` | `verify\verify-db.cmd` 与 `seed\reset-demo-db.cmd` 访问 `3306` 的第一道门禁开关 | 未设（须与 `FERRY_VERIFY_DB_OK=1` 同设才允许 `3306`） |
| `FERRY_VERIFY_DB_OK` | `verify\verify-db.cmd` 与 `seed\reset-demo-db.cmd` 在 `3306` 建删/重置库的第二道门禁开关 | 未设（拒绝 `3306`） |
| `FERRY_STOP_FORCE` | 设为 `1` 时 `stop.ps1` 跳过 `java.exe` 归属校验直接停止 `8089` 监听进程 | 未设（默认校验归属） |
| `DB_HOST` | `seed\defense-seed.ps1` 目标主机守卫校验值 | 仅允许 `127.0.0.1`（传入其他值退出码 `2`） |
| `DB_PASSWORD_ALLOW_EMPTY` | 设为 `1` 时允许 `seed\defense-seed.ps1` 在 `DB_PASSWORD` 为空时继续连接 | 未设（空密码时退出码 `2`） |

### 验收脚本与夹具环境变量

| 变量 | 用途 | 默认值 / 说明 |
|---|---|---|
| `DB_USER` | `verify\m3_teardown.py` 数据库用户名回退项 | `root`（优先级 `DB_USERNAME` → `DB_USER` → `root`） |
| `FERRY_DB` | 验收与夹具脚本连接的目标库名（`fare_boundary_m3.py`、`m3_teardown.py`、`m4_fixture.py`、`m5_fixture.py`、`verify_m4.py`） | `ferry_system` |
| `FERRY_ARTIFACTS` | 验收与重置脚本日志及截图输出根目录（`seed\reset-demo-db.cmd`、`verify\*.cmd`、`frontend\e2e\m2`–`m5-browser.mjs`） | 各脚本默认落在 `temporary\dbpractice-*` |
| `FERRY_FIXTURE` | M3–M5 浏览器脚本读取的夹具 JSON 路径 | 由对应 `verify\verify-m*-browser.cmd` 自动注入 |
| `FERRY_PAST_SCHEDULE_ID` | `verify\verify_m3.py` 校验已发船班次所用的班次 ID | 未设（`0`，由 `verify\verify-m3.cmd` 自动注入） |
| `FERRY_ADMIN_USER` | `verify\m4_fixture.py` / `verify\verify_m4.py` 管理员登录账号 | `admin` |
| `FERRY_ADMIN_PASS` | `verify\m4_fixture.py` / `verify\verify_m4.py` 管理员登录密码 | `admin123` |
| `FERRY_SELLER_USER` | `verify\m4_fixture.py` / `verify\verify_m4.py` 售票员登录账号 | `seller1` |
| `FERRY_SELLER_PASS` | `verify\m4_fixture.py` / `verify\verify_m4.py` 售票员登录密码 | `seller123` |

## 相关文档

- [docs/README.md](docs/README.md)：文档总导航与 ADR（0001–0007）索引
- [docs/api.md](docs/api.md)：接口契约与响应示例
- [docs/deviations.md](docs/deviations.md)：实现与需求文档的 27 条口径差异及状态速查
- [docs/reference/GLOSSARY.md](docs/reference/GLOSSARY.md)：项目业务术语与统计口径统一表
- [docs/reference/数据库实践-需求.html](docs/reference/数据库实践-需求.html)：课程原始需求规格（V1.0）
- [docs/archive/PLAN.md](docs/archive/PLAN.md)：初期实施计划归档（保留 `D1`–`D7` 与章节号供注释回溯）
- [temporary/README.md](temporary/README.md)：本地数据库与各模块验收产物目录说明

> 本仓库为《数据库应用实践》课程项目，默认脚本与演示账号面向本地运行、并发演示与答辩场景；非本机临时演示请勿启用 `FERRY_DEMO_MODE=1`。
