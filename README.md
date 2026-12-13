# 轮渡码头客运管理系统

轮渡码头客运管理系统。需求见 `数据库实践-需求.html`，实施计划见 `PLAN.md`，术语见 `GLOSSARY.md`。

技术栈：Spring Boot 4.2.0（Java 21）+ MySQL 8，前端 Vue 3 + Vite + Element Plus。

## 目录

| 路径 | 内容 |
|---|---|
| `database.sql` | 建库建表 + 视图 + 存储过程 + 触发器 + 演示数据（一次执行即可） |
| `docs/api.md` | 接口契约，前后端唯一口径 |
| `docs/adr/` | 不可逆决策记录（表名、并发、座位锁、改签） |
| `backend/` | Spring Boot 服务 |
| `frontend/` | Vue 3 前端 |
| `PLAN.md` | 构建顺序与范围清单 |
| `start.cmd` / `stop.cmd` | Windows 一键启停（后端 8089 + 自建 MySQL 3307） |
| `demo-seed.cmd` / `demo-seed.sql` | 演示数据（17 天常规班次 + 逐小时临近发船靶子 + 预置订单），可重复执行；演示前不必再跑 |

## 跑起来

Windows 上用 `start.cmd` 启动整套（MySQL + 后端 8089），用 `stop.cmd` 停掉。`FERRY_REMEMBER_ME_KEY` 必须自己设一个稳定随机值（系统/用户环境变量，或启动 `start.cmd` 的终端）；没设时 `start.cmd` 会报错退出。只有临时演示机可以设 `FERRY_DEMO_MODE=1`，它才复用内置的开发密钥。
下面是手动步骤，脚本只是把它们串起来。

### 1. 建库

```cmd
REM -P 3307 是仓库内自建实例（start.cmd 的 [1/2] 步会打出 MySQL port = 3307）；root 无密码时去掉 -p
mysql -u root -p -P 3307 --default-character-set=utf8mb4 < database.sql
```
必须带 `--default-character-set=utf8mb4`，否则 Windows 下客户端默认 GBK，中文枚举值会写坏。
⚠️ `database.sql` 第 5 行是无条件的 `DROP DATABASE IF EXISTS ferry_system;`：导入会**先删掉同名库再重建**，库里已有的数据全部丢失。只想补数据或重跑部分脚本时，先确认目标库不是生产/演示要保留的那个，或先手动备份。
端口必须和后端连的是同一个库：`start.cmd` 固定使用仓库内自建实例 **3307**，并把端口写进 `temporary\ferry-db.port`，`demo-seed.cmd` 和各验收脚本都按这个文件对齐。
3306 上若另有 MySQL（例如系统 MySQL80 服务）在监听，`start.cmd` 只会告警、绝不连它——那个库里没有演示数据，连上去登录会全部失败。想消掉这条告警就把 3306 上的服务停掉。
第一次跑 `start.cmd` 时库还没建，后端会启动失败，但 MySQL 会留在后台，导完再跑一次 `start.cmd` 即可。

### 1.1 填充演示数据

```cmd
demo-seed.cmd
```

需要 MySQL 已在运行（端口取 `DB_PORT` → `temporary\ferry-db.port` → 3307）。一次跑完后，**演示当天不用再导库或重新种子**：从当天起向后铺 17 天常规班次（每天 4 条，首日与 `database.sql` 已有的 08:00 班次重合，实际 3 条），再铺一张固定整点网格的“靶子”班次——今天起 8 天内每天 08:00–21:00 每个整点，**优先保障航线 1（155 元，航程 120 分钟）的三船轮转覆盖**：同一钟点只插一班航线 1，插进第一艘空着的船就停。航线 2（225 元，航程 90 分钟）保留常规班次，只有在三艘船都排满航线 1 后、船 3 在该钟点前 90 分钟仍空着的极窄缝隙里才会补一条靶子，绝大多数整点其实只有航线 1。另加两条 9 天后同价班次用于“同价改签”。同时预置一张已支付订单（passenger1，2 张票）和一张售票员代售订单（seller1 代售给 passenger2）。全部 `INSERT IGNORE`，不删任何数据，可反复执行。

靶子网格遵守“同船同时段不冲突”（需求 2.3-1），所以三艘船按钟点轮转分担，一条船连发两班会与自己的上一班重叠。实测 14 个整点里通常落地 12–13 条：`database.sql` 里相对 `NOW()` 生成的班次（+2 天 09:00、+2 天 15:00 等）会占掉船期，个别钟点因此空缺。**演示前请按当天实际时刻确认有一条可买的靶子**，缺的钟点可改用 2 小时窗口演示退票扣 20%。

> 执行后覆盖当天起 17 天的常规班次与 8 天的整点靶子；覆盖期过后再跑一次本脚本即可续期（时间都相对“当天”生成，不写死日期）。

### 2. 起后端（端口 8089）

`start.cmd` 固定使用工作区自建实例（3307），不在就直接拉起；3306 上的 MySQL 只告警、不使用。

第一次跑时自建 MySQL 的数据目录还不存在，`start.cmd` 会直接报 `MySQL data dir missing or not initialized` 并退出，需要先初始化一次（`start.cmd` 的报错提示里也有这条命令）：

```powershell
& "<mysqld 完整路径>" --initialize-insecure --datadir="<仓库路径>\temporary\mysql-local\data" --console
```

初始化只做一次；之后 `start.cmd` 检测到数据目录已存在就正常拉起。

```powershell
$env:FERRY_REMEMBER_ME_KEY = '<稳定随机值>'  # 必填；start.cmd 也在未设置时报错，只有 FERRY_DEMO_MODE=1 才用内置开发密钥
cd backend
mvnw.cmd -B compile
mvnw.cmd -B dependency:build-classpath -Dmdep.outputFile=target/cp.txt
run.cmd
```

`run.cmd` 直接用 `java` 启动（classpath 走 argfile），不经过 `spring-boot-maven-plugin`。
首次构建需要联网下载依赖：`start.cmd` 的首次构建走离线（`-o`，依赖需已在 `~/.m2`），classpath 重建（`target\cp.txt` 缺失或失效）先试离线、失败再联网；下面的手动命令默认联网，`~/.m2` 已预热后可以自己加 `-o` 离线跑。
数据库连接读环境变量 `DB_USERNAME`（默认 root）、`DB_PASSWORD`（自建实例默认空密码，可不设）；端口固定是 `start.cmd` 用的 3307 并写进 `temporary\ferry-db.port`（外部传入的 `DB_PORT` 会被忽略；手动跑 `run.cmd` 时 `DB_PORT` 默认 3306，要自己设成 3307）。
Remember Me 使用 `FERRY_REMEMBER_ME_KEY` 作为签名密钥，变量为空时后端拒绝启动。`start.cmd` 与手动跑 `run.cmd` 都需要你自己设置（`setx FERRY_REMEMBER_ME_KEY "..."` 一次即可）；临时演示机可设 `FERRY_DEMO_MODE=1` 复用内置开发密钥，真实的部署环境不要用。
`stop.cmd` / `stop.ps1` 一键停后端（8089）和自建 MySQL 实例（3307），不碰系统 MySQL80 服务。

### 3. 起前端（端口 5174）

```bash
cd frontend
npm ci        # 依赖版本以已跟踪的 package-lock.json 为准，不要用 npm install
npm run dev
```

Vite 把 `/api` 代理到 `http://localhost:8089`，同源所以 Cookie 和 CSRF 令牌都正常。
生产构建：`npm run build`，产物直接落到 `backend/src/main/resources/static`，后端直接托管。

### 4. 验一验

```bash
cd frontend && npm run test             # 前端用例，条数以命令输出为准
cd backend  && mvnw.cmd -B test           # 后端用例，条数以命令输出为准（含退票手续费、改签窗口、订单结清判据）
verify\verify-db.cmd                   # 干净库导入 database.sql 并自检（8表/3视图/2触发器/1存储过程/500座位）
seed\reset-demo-db.cmd                 # 把演示库重置回「database.sql + 演示数据」的干净基线（演示前用）
verify\verify-m0.cmd                   # 端到端接口验收：CSRF/注册/登录/鉴权/登出，全 assert
verify\verify-m1b.cmd                 # 用户管理、个人中心、改密、最后管理员与会话失效
verify\verify-m1b-browser.cmd         # 真实浏览器：管理员用户管理与三端个人中心
verify\verify-api-doc.cmd              # docs/api.md 里的响应示例 vs 实测响应
verify\verify-m0-browser.cmd           # 真实浏览器：三角色落点 + 登出换账号（需在 frontend 下跑 node e2e/m0-browser.mjs）
verify\verify-m2.cmd                   # 航线/船舶/班次端到端 CRUD、时段冲突、批量生成、取消全额退票、删除守卫
verify\verify-m2-browser.cmd           # 真实浏览器：管理端航线/船舶/班次三页点击与渲染断言
verify\verify-m3.cmd                   # 退改签端到端 + 并发：退改签规则、部分退票、双线程并发 + 退票/取消/改签三路并发 + 视图收入断言
verify\verify-m3-browser.cmd           # 真实浏览器：先造 fixture 订单，再真正提交退票与改签并断言 HTTP 200
python verify\concurrency_m3.py        # 并发演示：50 线程抢同一座位 → 1 成功、49 个 409
python verify\concurrency_cross_schedule_m3.py  # 跨班次并发：一单两票先改签一张，再同时退 A/B 两张，总额必须归零
```

脚本要求后端已在 8089 运行、`database.sql` 已导入，且 `python`（3.8+）在 PATH 上。
浏览器脚本打的是 8089 上后端托管的构建产物，所以要先 `cd frontend && npm run build`
（`npm run dev` 只供开发用）；它们用本机 Chrome / Edge，没设置 `FERRY_CHROME` 时用
Playwright 自带 Chromium，需要先装一次：`cd frontend && npx playwright install chromium`。

两个真实库的集成测试默认不跑（需要 `FERRY_IT_DB=1`、与后端相同的 `DB_PORT` / `DB_PASSWORD` 和已设置的 `FERRY_REMEMBER_ME_KEY`）：

```cmd
set FERRY_IT_DB=1
cd backend && mvnw.cmd -B test -Dtest=ConcurrentRefundIT,SeatOwnershipIT
```
本地 MySQL 数据目录和所有验收日志/截图都在仓库内的 `temporary/`（见
`temporary/README.md`），不进版本库；`start.cmd` 与各验收脚本默认就写到这里，
所以克隆下来跑一遍不会污染仓库外的任何目录。

常用环境变量：

| 变量 | 用途 | 默认 |
|---|---|---|
| `FERRY_MYSQL_BIN` | `mysql` 客户端完整路径 | PATH 里的 `mysql` |
| `FERRY_REMEMBER_ME_KEY` | Remember Me 签名密钥 | 必填，自己设一个稳定随机值；只有 `FERRY_DEMO_MODE=1` 时 `start.cmd` 才用内置的开发密钥 |
| `FERRY_CHROME` | 浏览器可执行文件完整路径 | Playwright 自带 Chromium |
| `DB_PORT` | MySQL 端口 | `start.cmd` 固定 3307 并写进 `temporary\ferry-db.port`（忽略外部传入的 `DB_PORT`）；只跑验收/种子脚本时按 `DB_PORT` → 该文件 → 3307 取值 |
| `DB_PASSWORD` | MySQL root 密码 | 空（自建实例 `--initialize-insecure`，脚本走 `MYSQL_PWD`，不设也能跑） |
| `DB_USERNAME` | MySQL 用户名 | `root` |
| `FERRY_IT_DB` | 设为 `1` 才跑两个真实库集成测试 | 未设（不跑） |
| `FERRY_BASE` | 后端地址 | `http://localhost:8089` |

## 演示账号

| 账号 | 密码 | 角色 |
|---|---|---|
| admin | admin123 | 管理员 |
| seller1 | seller123 | 售票员 |
| 乘客账号 | 123456 | 乘客（演示数据） |
