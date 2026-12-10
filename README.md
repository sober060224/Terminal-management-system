# 轮渡码头客运管理系统

数据库实践课程项目。需求见 `数据库实践-需求.html`，实施计划见 `PLAN.md`，术语见 `GLOSSARY.md`。

技术栈：Spring Boot 4.2.0（Java 21）+ MySQL 8，前端 Vue 3 + Vite + Element Plus。

## 目录

| 路径 | 内容 |
|---|---|
| `database.sql` | 建库建表 + 视图 + 存储过程 + 触发器 + 演示数据（一次执行即可） |
| `docs/api.md` | 接口契约，前后端唯一口径（第 8 节是模块二的航线/船舶/班次接口） |
| `docs/adr/` | 不可逆决策记录（表名、并发、座位锁、改签） |
| `backend/` | Spring Boot 服务 |
| `frontend/` | Vue 3 前端 |
| `PLAN.md` | M0–M6 构建顺序与裁剪清单 |
| `start.cmd` / `stop.cmd` | Windows 一键启停（后端 8089 + 自建 MySQL 3307） |
| `demo-seed.cmd` / `demo-seed.sql` | 模块三演示数据（演示当天起 10 天班次 + 临近发船班次 + 预置订单），可指定演示日期，可重复执行 |

## 跑起来

Windows 上先设置 `FERRY_REMEMBER_ME_KEY`（系统/用户环境变量，或启动 `start.cmd` 的终端），再启动整套（MySQL + 后端 8089），用 `stop.cmd` 停掉。
下面是手动步骤，脚本只是把它们串起来。

### 1. 建库

```cmd
REM -P 用 start.cmd 打印的 [1/2] MySQL port = 3306 / 3307（见第 2 步）；自建实例 root 无密码时去掉 -p
mysql -u root -p -P 3307 --default-character-set=utf8mb4 < database.sql
```
必须带 `--default-character-set=utf8mb4`，否则 Windows 下客户端默认 GBK，中文枚举值会写坏。
⚠️ `database.sql` 第 5 行是无条件的 `DROP DATABASE IF EXISTS ferry_system;`：导入会**先删掉同名库再重建**，库里已有的数据全部丢失。只想补数据或重跑部分脚本时，先确认目标库不是生产/演示要保留的那个，或先手动备份。
端口必须和后端连的是同一个库：`start.cmd` 在 3306 已有 MySQL 时复用 3306，否则拉起自建实例 3307，
并把选中的端口写进 `temporary\ferry-db.port`，`demo-seed.cmd` 和各验收脚本都按这个文件对齐。
第一次跑 `start.cmd` 时库还没建，后端会启动失败，但 MySQL 会留在后台，导完再跑一次 `start.cmd` 即可。

### 1.1 填充演示数据（模块三答辩用）

```cmd
demo-seed.cmd                    REM 不带参数 = 演示日期取今天此刻
demo-seed.cmd 2026-12-17 09:00   REM 锚到指定日期 + 时刻：现在种一次，到那天还能直接用
```

需要 MySQL 已在运行（端口取 `DB_PORT` → `temporary\ferry-db.port` → 3307）。参数是「演示日期 [演示时刻]」：不传就是今天此刻；传了就把整套数据锚到那天那个时刻。从演示日期起铺 10 天班次（当天 + 之后 9 天，每天 4 条；锚到今天时首日 08:00 与 `database.sql` 已有的班次重合，实际 3 条）、两条“临近发船”靶子班次（155 元 = 演示时刻后 90 分钟，225 元 = 后 45 分钟）、两条 9 天后同价的改签靶子，并预置一张已支付订单（passenger1，2 张票）和一张售票员代售订单（seller1 代售给 passenger2）。可反复执行：常规班次靠唯一键去重，订单靠“班次 + 乘客”判重；价格 155/225 的靶子班次每次都会被整体替换成新锚点上的，**已被订单或票引用的旧靶子删不掉、会原样留下**，同一次锚点重跑不会重复插，换锚点重跑才会多出新的一对。

限制（答辩前先看这五条）：

- 锚点要取**答辩开始时刻**：155 靶子在「锚点 −30 分钟 ~ 锚点 +90 分钟」之间演示才是“不足 2 小时、扣 20%”，225 靶子在「锚点 −15 分钟 ~ 锚点 +45 分钟」之间才是“不足 1 小时、不能改签”；过了发船时刻就演不了。
- 换一天或换时刻答辩，先重跑一次 `demo-seed.cmd 新日期 新时刻`。旧锚点上没被订单引用的靶子会被替换掉，被引用的会留下。
- 锚到未来某天后答辩**提前**：常规班次和预置订单都还在未来，选座 / 购票 / 全额退 / 改签照常能演；只有「扣 20% 手续费」和「不足 1 小时不能改签」这两段必须重跑种子。
- 答辩**推迟**到锚点之后：预置订单挂的班次可能已经发船，全额退 / 改签会演不了，同样要重跑种子。任何日期变动都重跑一次最稳。
- 演示时刻避开 06:30 和 09:15：靶子会撞上当天 08:00（船 1）/ 10:00（船 3）的常规班次，脚本因唯一键冲突报错退出（退出码 1，此前已插入的班次和订单保留），换个时刻重跑即可。当天重跑且锚点时刻已过时，靶子自动退回 `NOW()+90/45 分钟`。
### 2. 起后端（端口 8089）

`start.cmd` 会先探测 3306 / 3307 哪个 MySQL 在跑，必要时拉起工作区自建实例，再起后端。

第一次跑时自建 MySQL 的数据目录还不存在，`start.cmd` 会直接报 `MySQL data dir missing or not initialized` 并退出，需要先初始化一次（`start.cmd` 的报错提示里也有这条命令）：

```powershell
& "<mysqld 完整路径>" --initialize-insecure --datadir="<仓库路径>\temporary\mysql-local\data" --console
```

初始化只做一次；之后 `start.cmd` 检测到数据目录已存在就正常拉起。

```powershell
$env:FERRY_REMEMBER_ME_KEY = '<稳定随机值>'
cd backend
mvnw.cmd -B compile
mvnw.cmd -B dependency:build-classpath -Dmdep.outputFile=target/cp.txt
run.cmd
```

`run.cmd` 直接用 `java` 启动（classpath 走 argfile），不经过 `spring-boot-maven-plugin`。
首次构建需要联网下载依赖（`start.cmd` 与下面的命令都不带 `-o`）；`~/.m2` 已预热后可以自己加回 `-o` 离线跑。
数据库连接读环境变量 `DB_USERNAME`（默认 root）、`DB_PASSWORD`（自建实例默认空密码，可不设）；端口用 `DB_PORT`（默认 3306，`start.cmd` 探测后会改写并写进 `temporary\ferry-db.port`）。
Remember Me 使用 `FERRY_REMEMBER_ME_KEY` 作为签名密钥，必须设置稳定值；未设置时后端拒绝启动。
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
verify\verify-m0.cmd                   # 端到端接口验收：CSRF/注册/登录/鉴权/登出，全 assert
verify\verify-m1b.cmd                 # 模块一 B：用户管理、个人中心、改密、最后管理员与会话失效
verify\verify-m1b-browser.cmd         # 真实浏览器：管理员用户管理与三端个人中心
verify\verify-api-doc.cmd              # docs/api.md 里的响应示例 vs 实测响应
verify\verify-m0-browser.cmd           # 真实浏览器：三角色落点 + 登出换账号（需在 frontend 下跑 node e2e/m0-browser.mjs）
verify\verify-m2.cmd                   # 模块二端到端：航线/船舶/班次 CRUD、时段冲突、批量生成、取消全额退票、删除守卫
verify\verify-m2-browser.cmd           # 真实浏览器：管理端航线/船舶/班次三页点击与渲染断言
verify\verify-m3.cmd                   # 模块三端到端 + 并发：退改签规则、部分退票、双线程并发 + 退票/取消/改签三路并发 + 视图收入断言
verify\verify-m3-browser.cmd           # 真实浏览器：先造 fixture 订单，再真正提交退票与改签并断言 HTTP 200
python verify\concurrency_m3.py        # 模块三并发演示：50 线程抢同一座位 → 1 成功、49 个 409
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
| `FERRY_REMEMBER_ME_KEY` | Remember Me 签名密钥 | 无（必填，部署时使用稳定随机值） |
| `FERRY_CHROME` | 浏览器可执行文件完整路径 | Playwright 自带 Chromium |
| `DB_PORT` | MySQL 端口 | `start.cmd` 自动探测 3306 / 3307 并写进 `temporary\ferry-db.port`，脚本按 `DB_PORT` → 该文件 → 3307 取值 |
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
