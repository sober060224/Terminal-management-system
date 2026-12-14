# 轮渡码头客运管理系统 —— 实施计划（历史归档）

> **归档说明**：本文件为项目初期的设计与实施计划基线。截至 2026-12-13，核心模块 M0–M5 已全部实现并合并至 `main`。日常启动、验收命令与当前目录结构请以 [../../README.md](../../README.md) 为准，接口与现行口径请以 [../api.md](../api.md) 和 [../deviations.md](../deviations.md) 为准。本文保留 `D1`–`D7`、`§0`、`§1`、`§1.1`、`§3`、`§4`、`§5`、`§6`、`§7` 节号，供代码注释、ADR 与外部参考许可留痕回溯使用；原初期职责分工与过期目录树已移出。

原始需求见 [../reference/数据库实践-需求.html](../reference/数据库实践-需求.html)（V1.0）。术语统一见 [../reference/GLOSSARY.md](../reference/GLOSSARY.md)；不可逆决策见 `docs/adr/0001`–`0007`（索引见 [../README.md](../README.md)）。

## 0. 已定决策

**D1 技术栈**
后端 **Spring Boot 4.2.0**，Java 21，Maven；Spring Data JPA / Hibernate 7.4 / Spring Security 7.2（session + CSRF）/ Jackson 3.1 / MySQL 8 + mysql-connector-j。前端使用 Vue 3.5 / Vite / Pinia / Vue Router / axios / ECharts 与 `element-plus`（乘客端复用同一套组件，采用大按钮、大卡片布局）。

Spring Boot 4 迁移注意点（立项记录）：
- **Jackson 3**：`ObjectMapper` 位于 `tools.jackson.databind`；注解仍使用 `com.fasterxml.jackson.annotation.*`（`@JsonIgnore` / `@JsonFormat` 不变）。
- **Spring Security 7**：`authorizeHttpRequests` 使用 lambda DSL，`and()` 已彻底移除。
- **Hibernate 7**：`@MappedSuperclass` / `@Column` / `@PrePersist` 不变；方言自动探测，不写 `spring.jpa.database-platform`。
- **starter 命名**：`spring-boot-starter-web` 仍可用（与 `spring-boot-starter-webmvc` 等价）。

**D2 并发控制只做一种：悲观锁。** 所有改座位的操作，事务第一句先 `SELECT ... FROM schedule WHERE id=? FOR UPDATE` 锁住该班次，再动 `seat` / `orders` / `ticket`。全系统锁顺序固定为 `schedule → orders → ticket → seat`，避免死锁（见 ADR-0002）。

**D3 状态用字符串 + CHECK，不用数字码。** 答辩时表里直接可读。

**D4 一个 Vue 应用、三个 layout。** 单个应用按角色分流至 `/admin`、`/seller`、`/`；座位图、订单卡片、检票面板三端复用，不拆成三个工程。

**D5 表名 `order` → `orders`。** `ORDER` 是 MySQL 保留字，改名后 SQL 与 JPA 映射免去反引号；`user` 保持原名（见 ADR-0001）。

**D6 不排工期。** 按 `§3` 的顺序推进，每个里程碑独立可演示；裁剪时只优先砍可选/模拟项。

**D7 业务口径**（细节见 `§1.1`，后续修订以 [../deviations.md](../deviations.md) 为准）：
- 一人一班次一票：判重键是 `ticket.id_card + schedule_id`，**不按账号**（支持帮家人购买与售票员代售）。
- 取消班次：`已支付 → 已退票`（`refund_amount` = 原价、`refund_reason = '班次取消'`）；只有未支付订单进 `已取消`。
- 退票手续费基准：实时比较票所属 `schedule.depart_time` 与服务端 `now()`，不存快照；改签后按新班次计算。
- 收入 = 区间内订单 `orders.total_amount` 的合计（支付写票面合计，退票递减实退，改签改为新票合计）；“退票损失”统计排除改签（`ticket.refund_reason <> '改签'`）。
- 座位图轮询状态，不推 WebSocket；提交撞上已被占座位返回 409 并高亮。
- 改签可链式（A→B→C），但只能从链上最新那张有效票发起——旧票已是 `已退票`。
- 不建第 9 张表（取消通知降级为票面标记，改签留痕复用 `ticket` 字段）。

## 1. 数据库（初始基线，补充列见 `docs/deviations.md` §7、§14 与 `database.sql`）

8 张表对应需求附录，核心追加列如下：

| 表 | 需求字段 | 追加列 | 原因 |
|---|---|---|---|
| `user` | id, username, password, role, name, phone, id_card, status | `create_time` | 需求 1.4 要求“注册时间” |
| `route` | id, route_name, start_port, end_port, duration_min, status | — | 实际库已按偏差 §14 补 `description` 及逻辑删除列 |
| `ship` | id, ship_name, total_seats, ship_type, status | — | 实际库已按偏差 §14 补 `description` 及逻辑删除列 |
| `schedule` | id, route_id, ship_id, depart_time, arrive_time, price, total_seats, sold_seats, status | — | `arrive_time` 由 `depart_time + route.duration_min` 计算后落库 |
| `seat` | id, schedule_id, seat_no, seat_status | `lock_until`, `order_id` | 锁座截止时间与占用订单关联（ADR-0003） |
| `orders` | id, schedule_id, passenger_id, seller_id, total_amount, status, create_time, pay_time | `expire_at` | 下单锁 15 分钟截止时间；表名见 ADR-0001 |
| `ticket` | id, order_id, schedule_id, seat_id, passenger_name, id_card, price, status | `refund_amount`, `refund_reason`, `refund_time`, `changed_from_ticket_id`, `changed_at` | 退票字段与改签链表（ADR-0004）；实际库已按偏差 §7 补 `phone` |
| `check_in` | id, ticket_id, seller_id, check_time, status, fail_reason | — | 需求 4.4 已含 |

核心约束与索引设计思路（实际定义以 `database.sql` 为准）：

```sql
UNIQUE KEY uk_seat (schedule_id, seat_no)
CHECK (seat_status IN ('可选','已售','锁定'))
UNIQUE KEY uk_ship_depart (ship_id, depart_time)   -- 仅拦完全相同时刻，区间重叠由应用层校验（见 §6）
KEY idx_schedule_depart (depart_time, status)
KEY idx_orders_passenger (passenger_id, status)
KEY idx_ticket_schedule (schedule_id, status)
KEY idx_checkin_ticket (ticket_id)
```

一人一班次一票不做唯一索引（MySQL 8 不支持部分唯一索引，且退票后允许复购）：在持有 `schedule` 行锁的事务内查重。

### 1.1 业务细则

| 项 | 初始口径 |
|---|---|
| `check_in.fail_reason` | 固定失败原因枚举；成功时 `status='成功'`、`fail_reason` 为 `NULL`（未支付归并口径见 `docs/deviations.md` §21） |
| 跨零点班次 | 到达时间 = 发船时间 + 航程时长；跨零点加 1 天，前端展示 `+1天`，不支持跨两日 |
| 模拟支付 | `POST /api/orders/{id}/pay` 直接置 `已支付` 并写 `pay_time` |
| 退票金额 | 按单张票的 `ticket.price` 计算手续费，一单多票可部分退票 |
| 部分退票 | `orders.status` 保持 `已支付`，`total_amount` 递减实退现金；票级状态是真相，订单只是汇总 |
| `schedule.sold_seats` | 建表保留该列但不维护；余票与占座按座位/有效票实时统计（ADR-0003） |
| “未完成班次” | `status IN ('待发布','售票中')`；删除航线/船舶遇此类班次拦截 |
| 座位号生成 | 每排 4 座 `A1..A4, B1..B4, ...`，末排不足 4 座按实际补齐 |
| 乘客取消“已支付”订单 | 不允许，只能退票；“取消”仅针对待支付订单 |
| 时区 | 全系统 `Asia/Shanghai`，存储不带时区的 `DATETIME` |
| 身份证 | 18 位正则 + 校验位，服务端校验 |
| 操作日志 | 不建第 9 张表；留痕依赖 `check_in` 与 `ticket` 改签字段 |
| 检票输入订单号 | 一次性核验该单所有未检票船票；输入票号只核验单张 |
| 改签范围 | 限同航线（起止港不变）；差价 = 新班次票价 − 原票价格，多退少补 |

*(注：原 `§2` 为初期能力分工草稿，归档时已省略，以下保留原节号 `§3`–`§6` 以便交叉引用。)*

## 3. 构建顺序

| 档 | 里程碑 | 核心目标 |
|---|---|---|
| M0 | 骨架 | `database.sql` 执行 → 后端启动 → 前端登录页 → 三角色跳转 |
| M1 | 基础数据与用户 | 账号/个人中心/用户管理与权限控制 |
| M2 | 航线/船舶/班次 | 管理端 CRUD、座位自动生成、批量生成与取消退票 |
| M3 | 购票与退改签 | 选座锁座、模拟支付、退票三档手续费、改签多退少补、代买代退 |
| M4 | 检票 | 单票/整单检票、失败提示与记录、乘客船票页 |
| M5 | 统计报表 | 五类报表图表、上座率 `<50%` 标红与 CSV 导出（见 `docs/deviations.md` §27） |
| M6 | 答辩收尾 | 视图 / 存储过程 / 触发器 / `EXPLAIN` / 并发演示与答辩材料 |

**绝不裁剪项**：并发控制、一人一票、退票三档手续费、检票校验、班次状态流转。

## 4. 每个模块的验收要点

- **模块一**：三角色登录后分别进入 `/admin`、`/seller`、`/`；乘客越权访问 `/admin` 返回 403；管理员禁用账号后会话即时失效。
- **模块二**：同船重叠时段新建班次报错；删除存在未完成班次的航线/船舶报错；班次创建后自动生成对应 `total_seats` 行座位。
- **模块三**：50 线程抢同一座位仅 1 成功 49 失败；同身份证同班次重复有效购票被拒；未支付订单超时释放；退票三档手续费准确。
- **模块四**：已检票、非本次班、已退票、已过期等失败原因提示准确并落 `check_in` 记录（另见 `docs/deviations.md` §20–§21）。
- **模块五**：报表统计与数据库 SQL 核对一致；上座率 `<50%` 标红；支持数据导出。

## 5. 数据库实践要点

1. **视图**：`v_seat_state`、`v_schedule_remaining`、`v_seller_performance`。
2. **存储过程**：`sp_generate_schedules(route_id, ship_id, start_date, end_date, price)`（保留于 `database.sql`，接口侧原因见 `docs/deviations.md` §16）。
3. **触发器**：`trg_checkin_unique`（阻止同一 `ticket_id` 重复插入成功检票记录）。
4. **索引与并发**：`idx_schedule_depart` 等核心索引与 `verify/concurrency_m3.py` 50 并发抢座演示。

## 6. 已知风险

| 风险 | 应对 |
|---|---|
| 班次时间**区间重叠**无法用唯一索引拦（只能拦完全相同时刻） | 应用层在事务内查 `WHERE ship_id=? AND NOT (arrive_time<=? OR depart_time>=?)`，并在答辩材料中说明数据库约束边界 |
| 超时释放写成“扫全表” | 座位可见性采用惰性判断（ADR-0003）；定时任务仅做状态清理，晚跑不影响正确性 |
| 统计报表口径漂移 | 统一归口至视图、报表聚合 SQL 与 `verify/verify-m5.cmd` SQL 对账校验 |
| 前端三端工作量 | 单个 Vue 工程按布局区分三端，复用座位图、订单列表等组件 |
| 联调字段不一致 | `docs/api.md` 作为唯一契约 |

## 7. 外部参考与许可说明（历史调研留痕）

以下精简记录保留自项目初期 `PLAN.md §7`，用于回溯第三方参考出处与开源许可边界：

- **既有课程骨架参考**（同作者前置项目 `../Software_Construction/.../com/gdou/marinebio/`）：仅参考通用返回/异常/实体骨架与前端布局思路；安全配置（`SecurityConfig.java`、`AuthenticatedUserValidationFilter.java`）已按 Spring Boot 4.2.0 / Spring Security 7.2 独立重写。
- **`lmf06/Station-ticketing-management-system`**（无公开开源许可）：仅参考购票、退票、改签与统计的业务流程思路，**未复制源码**。
- **`srujanmalakpata/seatlock`**（MIT 许可）：立项阶段曾列为座位状态机候选参考；核对现行代码后，座位占用采用 ADR-0003 的 `seat.order_id` + `stateAt()` 惰性判定，`entity/Seat.java` 不含 `holdFor` / `releaseFrom`，`service/ScheduleLock.java` 与 `service/OrderExpiryJob.java` 均为项目自写实现，**未直接复制其源码**。
- **`zhuatech-han/zhuatech-ticketdesk`**（非商用许可）：仅参考检票台账与失败原因记录形态，**未复制源码**。
