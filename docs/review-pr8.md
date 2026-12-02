# PR #8 审阅意见处理记录

- 审阅对象：PR #8 head `5072b3f`（原分支 `feature/module-2-routes-schedules`，未改动）
- 审阅结论：CHANGES_REQUESTED，2 个 P1 / 7 个 P2 / 若干 P3
- 处理方式：按审阅的合并冲突说明，**不修改 PR #8 原分支**，从最新 `main` 新建
  `feature/module-2-routes-schedules-sync` 重新应用 8 个提交，在同一分支上修完全部问题后新开 PR
- 处理结果：P1 全修、P2 全修、P3 全修；另有 1 处按「无法在不改原分支的前提下修」的约束说明

---

## 1. P1（阻断项）

### P1-1 支付与取消班次的竞态 → 已修

- 问题：`payOrder()` 不取班次行锁，与 `cancel()` 交错时会留下「已取消班次上的已支付票」，
  取消结果里退款数还是 0。
- 修复：`OrderService.payOrder()` 先 `scheduleLock.lock(order.getScheduleId())`，
  在锁内重新读取班次并校验「状态仍是售票中」且「`departTime > now`」，
  再执行 `markPaid()` 条件更新（`OrderService.java`）。
- 锁顺序仍是 ADR-0002 的 `schedule → orders → ticket → seat`。
- 回归用例：`OrderServiceTest.班次已取消时支付被拒且不改订单`、
  `班次已发船时支付被拒且不改订单`（断言 `markPaid`/`sellByOrder` 从未被调用）。
- 文档：`docs/adr/0005` 第 2 节补「修订（P1-1）」。

### P1-2 班次详情响应形状与前端读取不一致 → 已修

- 问题：后端返回 `{ schedule, seats }`，前端把 `res.data` 当扁平对象读，航线/船舶/时间/票价/座位统计全空。
- 修复：
  - 前端 `AdminScheduleDetail.vue`：`detail.value = data.schedule`、`seats.value = data.seats`；
  - 文档 `docs/api.md` §8.4.2：写出完整嵌套响应示例与字段表，并注明「不是摊平」；
  - 验收脚本 `verify/verify_m2.py`：新增 9 条**严格**断言（`data.schedule` 是对象、`data.seats` 是数组、
    `schedule.id` 匹配、`seats.length == totalSeats`、`shipName`/`routeName` 非空、`soldSeats`/`remainingSeats` 是数字；
    一旦 `data` 顶层出现扁平 `id` 即判契约漂移）；
  - 浏览器验收 `frontend/e2e/m2-browser.mjs`：新增班次详情页用例（23 条断言），
    包含「票价含数字」这类能击穿 `undefined 元` 假非空的断言。
- 证据：见 PR 正文验收表（verify-m2 97 → 新增详情断言、verify-m2-browser 14 → 37 项）。

## 2. P2

| 编号 | 问题 | 修复 |
|---|---|---|
| P2-1 | 取消班次只看状态，不看实际发船时间 | `cancel()` 锁内加 `departTime.isAfter(now)` 校验，不满足按「已发船的班次不能取消」409；`publish()` 同样加校验，返回 `发船时间已过，不能发布` |
| P2-2 | 区间重叠检查没有按船舶串行化 | 新增 `ConfigLock`（`lockRoute`/`lockShip`，`Propagation.MANDATORY` + 事务断言）；新增/批量在 route、ship 行锁内做重叠判定；编辑按 route→ship→schedule 顺序加锁 |
| P2-3 | 航线/船舶配置修改与班次创建无共享锁 | `RouteService.update/delete` 锁航线行，`ShipService.update/delete` 锁船舶行；建班次在锁内重新读取配置算 `arriveTime`/`totalSeats` |
| P2-4 | 批量生成不拒绝过去日期 | 逐日按同一 `Clock` 校验，过去日期进 `skipped`（`reason = 发船时间早于当前时间`），不落库；文档 §8.4.8 同步 |
| P2-5 | 航线详情的班次行字段不完整（船名 null、已售恒 0） | `RouteService.detail()` 改用 `ScheduleViewAssembler.toRows()`，与班次列表同一实时口径 |
| P2-6 | 分页参数未按文档归一化（page=0/size=0 → 500） | 新增 `common/PageQuery`（page<1→1；size 非 1–100→10），三个列表统一走它；返回类型收敛到 main 已有的 `PageView<T>`，删除自建的 `PageResult` |
| P2-7 | 合并当前 main 时导航与文档冲突 | 已按冲突说明处理：菜单补进 `navigation.js`（`title`/`roles` 字段），`LayoutShell.vue` 只保留 `navigationFor(props.role)`；`docs/api.md` 模块二保持 §8，原「跨模块基础契约」整节后移为 §10 并把 8.1–8.3 改为 10.1–10.3；`database.sql` 同时保留 `user.auth_version` 与两个描述列 |

## 3. P3

| 问题 | 修复 |
|---|---|
| 航线名唯一性只有应用层校验 | `database.sql` 的 `route` 表加 `UNIQUE KEY uk_route_name (route_name)`；应用层预检保留（给友好文案），并发撞库由全局异常处理映射为 409 |
| 票价精度未对齐 `DECIMAL(10,2)` | `AdminForms` 三个票价字段加 `@Digits(integer = 8, fraction = 2)`，文案「票价最多 8 位整数、2 位小数」 |
| 船名长度前后端不一致（前端 100 / 后端与库 50） | `AdminShips.vue` 校验与 `maxlength` 统一为 50，加 `show-word-limit` |
| 批量日期在校验前展开（极大区间卡死） | `scheduleRules.js` 新增 `spanDays()` 只做日期差；`validateDateRange` 先算跨度再决定是否 `expandDates`；`AdminSchedules.vue` 的「共 X 天」预览也改用 `spanDays`，超限不展开并提示超过上限 |
| 编辑过去班次的时间校验前后端不一致 | 统一为「只有发船时间**实际变化**时才校验不能早于当前时间」：后端 `update()` 用 `timeChanged` 守卫，前端 `ignorePast` 逐字比较原值；文档 §8.4.4 写明该口径 |
| `verify-m2.cmd` 探活硬编码 `localhost:8089` | 改为读 `FERRY_BASE`（未设置时默认 `http://localhost:8089`），错误提示打印实际地址 |
| `verify_m2.py` 清理失败不影响退出码 | 新增 `cleanup_failures` 与 `report()`：最终输出「断言失败 N 项 / 清理失败 N 项」，任一非空即 exit 1 |
| `docs/api.md` 第 3 行 trailing whitespace | 版本行改为 `<br>` 硬换行（与 main 一致），`git diff --check` 干净 |
| 详情页未纳入浏览器验收 | `m2-browser.mjs` 增加详情页用例（见 P1-2） |

## 4. 工程建议的落地情况

1. **统一详情契约**：列表 / 详情 / 航线详情三处班次行都来自 `ScheduleViewAssembler`，
   不再维护两套行结构。
2. **时间规则集中**：`create` / `update` / `publish` / `cancel` 都用注入的 `Clock`，
   并按 `departTime` 实时判断，不把状态字段当唯一真相。
3. **锁按真实资源边界**：班次用既有 `ScheduleLock`；区间重叠与配置修改用 `ConfigLock`
   （航线行 / 船舶行），没有引入通用锁框架。
4. **分页入口单次归一化**：`PageQuery` + main 既有的 `PageView<T>`，三个消费者共用。
5. **前端菜单单一来源**：只有 `navigation.js` 一份配置。
6. **测试与缺陷对应**：新增 `PageQueryTest`、支付竞态守卫用例、批量过去日期用例、
   编辑时间口径用例、`spanDays` 用例；并发结论只写在「设计推演」，
   没有用单线程 mock 冒充并发实测。

## 5. 未按建议处理 / 需要说明的一处

- 审阅建议「不修改 PR #8 当前 head、在同步分支重新应用提交」——已完全执行。
  因此 PR #8 仍以 `draft` + `dirty` 状态存在，由维护者在新 PR 验证通过后关闭或标记 superseded；
  本分支没有对它做 merge / rebase / force push。
